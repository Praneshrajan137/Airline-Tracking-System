package com.airlinetracker.flightdata.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import com.airlinetracker.flightdata.client.AviationWeatherClient;
import com.airlinetracker.flightdata.client.FaaNasStatusClient;
import com.airlinetracker.flightdata.client.FlightAwareClient;
import com.airlinetracker.flightdata.exception.FlightNotFoundException;
import com.airlinetracker.flightdata.exception.RateLimitExceededException;
import com.airlinetracker.flightdata.exception.RateLimitUnavailableException;
import com.airlinetracker.flightdata.exception.SummaryEventUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Retrieves and caches candidates with stale fallback, then publishes multi-source telemetry for selected instances. */
@Slf4j
@Service
public class FlightDataService {
    private static final String STALE_CACHE_NAME = "flight-candidates-stale";

    private final FlightAwareClient flightAwareClient;
    private final AviationWeatherClient weatherClient;
    private final FaaNasStatusClient nasStatusClient;
    private final KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate;
    private final CacheManager cacheManager;
    private final CircuitBreaker circuitBreaker;
    private final Counter cacheMissCounter;
    private final Counter cacheHitCounter;
    private final Counter staleFallbackCounter;
    private final Timer apiDurationTimer;

    @Value("${kafka.topic.flight-data-events:flight-data-events}")
    private String flightDataTopic = "flight-data-events";

    @Autowired
    public FlightDataService(
            FlightAwareClient flightAwareClient,
            AviationWeatherClient weatherClient,
            FaaNasStatusClient nasStatusClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry,
            ObjectProvider<CacheManager> cacheManagerProvider) {
        this(flightAwareClient, weatherClient, nasStatusClient, kafkaTemplate,
                meterRegistry, cbRegistry, cacheManagerProvider.getIfAvailable());
    }

    public FlightDataService(
            FlightAwareClient flightAwareClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry) {
        this(flightAwareClient,
                new AviationWeatherClient("http://localhost:0", true, 60),
                new FaaNasStatusClient("http://localhost:0", true),
                kafkaTemplate, meterRegistry, cbRegistry, (CacheManager) null);
    }

    public FlightDataService(
            FlightAwareClient flightAwareClient,
            AviationWeatherClient weatherClient,
            FaaNasStatusClient nasStatusClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry,
            CacheManager cacheManager) {
        this.flightAwareClient = flightAwareClient;
        this.weatherClient = weatherClient;
        this.nasStatusClient = nasStatusClient;
        this.kafkaTemplate = kafkaTemplate;
        this.cacheManager = cacheManager;
        this.circuitBreaker = cbRegistry.circuitBreaker("flightAwareApi",
                CircuitBreakerConfig.custom().failureRateThreshold(50).slidingWindowSize(5)
                        .minimumNumberOfCalls(5).waitDurationInOpenState(Duration.ofSeconds(30))
                        .permittedNumberOfCallsInHalfOpenState(2)
                        .automaticTransitionFromOpenToHalfOpenEnabled(true).build());
        this.cacheHitCounter = Counter.builder("flight_cache_hits")
                .description("Number of flight data cache hits")
                .tag("service", "flightdata-service").register(meterRegistry);
        this.cacheMissCounter = Counter.builder("flight_cache_misses")
                .description("Number of flight data cache misses")
                .tag("service", "flightdata-service").register(meterRegistry);
        this.staleFallbackCounter = Counter.builder("flight_stale_fallbacks")
                .description("Number of stale cached responses served when upstream failed")
                .tag("service", "flightdata-service").register(meterRegistry);
        this.apiDurationTimer = Timer.builder("flightaware_api_duration")
                .description("Duration of flight provider calls")
                .tag("service", "flightdata-service").register(meterRegistry);
    }

    @Cacheable(value = "flight-candidates", key = "#ident.toUpperCase()")
    public List<FlightData> getFlightsByIdent(String ident) {
        String normalizedIdent = ident.toUpperCase(Locale.ROOT);
        cacheMissCounter.increment();
        try {
            List<FlightData> flights = circuitBreaker.executeSupplier(() ->
                    apiDurationTimer.record(() -> flightAwareClient.getFlightsByIdent(normalizedIdent).block()));
            if (flights == null || flights.isEmpty()) throw new FlightNotFoundException(normalizedIdent);

            Instant checkedAt = Instant.now();
            for (FlightData flight : flights) {
                if (flight.getCheckedAt() == null) flight.setCheckedAt(checkedAt);
                if (flight.getDataSource() == null) flight.setDataSource("FlightAware AeroAPI");
                if (flight.getCacheStatus() == null) flight.setCacheStatus("LIVE");
            }
            storeStaleFallback(normalizedIdent, flights);
            return flights;
        } catch (FlightNotFoundException | RateLimitExceededException | RateLimitUnavailableException ex) {
            throw ex;
        } catch (RuntimeException providerFailure) {
            List<FlightData> stale = readStaleFallback(normalizedIdent);
            if (stale != null && !stale.isEmpty()) {
                staleFallbackCounter.increment();
                log.warn("Serving stale cached candidates for {} due to upstream failure ({})",
                        normalizedIdent, providerFailure.getClass().getSimpleName());
                return stale;
            }
            throw providerFailure;
        }
    }

    public FlightData getFlightByIdent(String ident) {
        List<FlightData> flights = getFlightsByIdent(ident);
        if (flights.size() != 1) {
            throw new AmbiguousFlightException(ident, flights.size());
        }
        return flights.get(0);
    }

    /** Assemble cross-source telemetry and publish the selected flight instance for verification. */
    public void requestSummary(FlightData flightData) {
        DisruptionTelemetryEvent event = buildTelemetryEvent(flightData);
        try {
            CompletableFuture<SendResult<String, DisruptionTelemetryEvent>> published = kafkaTemplate.send(
                    flightDataTopic, flightData.getFaFlightId(), event);
            if (published == null) throw new IllegalStateException("Kafka returned no publish result");
            published.get(3, TimeUnit.SECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SummaryEventUnavailableException("Summary event publication was interrupted", exception);
        } catch (ExecutionException | TimeoutException | RuntimeException exception) {
            throw new SummaryEventUnavailableException("Summary event could not be delivered", exception);
        }
    }

    public DisruptionTelemetryEvent buildTelemetryEvent(FlightData flightData) {
        String origin = flightData.getOrigin();
        String destination = flightData.getDestination();
        Map<String, WeatherObservation> weatherMap = weatherClient.getObservations(
                flightData.getIdent(), origin, destination);
        WeatherObservation originWeather = lookupWeather(weatherMap, origin);
        WeatherObservation destinationWeather = lookupWeather(weatherMap, destination);
        FaaNasStatusClient.NasQueryResult nasResult = nasStatusClient.checkAirports(
                flightData.getIdent(), origin, destination);

        String weatherCoverage = summarizeWeatherCoverage(originWeather, destinationWeather);
        String notes = buildCoverageNotes(nasResult.coverageStatus(), weatherCoverage);

        return DisruptionTelemetryEvent.builder()
                .flight(flightData)
                .originWeather(originWeather)
                .destinationWeather(destinationWeather)
                .nasPrograms(nasResult.matchingPrograms())
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage(nasResult.coverageStatus())
                        .weatherCoverage(weatherCoverage)
                        .notes(notes)
                        .build())
                .eventCreatedAt(Instant.now())
                .build();
    }

    public FlightData getFlightByIdentUncached(String ident) {
        cacheMissCounter.increment();
        List<FlightData> flights = circuitBreaker.executeSupplier(() ->
                apiDurationTimer.record(() -> flightAwareClient.getFlightsByIdent(ident).block()));
        if (flights == null || flights.isEmpty()) throw new FlightNotFoundException(ident);
        return flights.get(0);
    }

    public void recordCacheHit() {
        cacheHitCounter.increment();
    }

    private void storeStaleFallback(String key, List<FlightData> flights) {
        if (cacheManager == null) return;
        Cache cache = cacheManager.getCache(STALE_CACHE_NAME);
        if (cache != null) {
            cache.put(key, flights);
        }
    }

    @SuppressWarnings("unchecked")
    private List<FlightData> readStaleFallback(String key) {
        if (cacheManager == null) return null;
        Cache cache = cacheManager.getCache(STALE_CACHE_NAME);
        if (cache == null) return null;
        List<FlightData> cached = cache.get(key, List.class);
        if (cached == null || cached.isEmpty()) return null;
        return cached.stream()
                .map(item -> FlightData.builder()
                        .faFlightId(item.getFaFlightId())
                        .ident(item.getIdent())
                        .status(item.getStatus())
                        .scheduledOut(item.getScheduledOut())
                        .actualOut(item.getActualOut())
                        .scheduledIn(item.getScheduledIn())
                        .actualIn(item.getActualIn())
                        .origin(item.getOrigin())
                        .destination(item.getDestination())
                        .originName(item.getOriginName())
                        .originCity(item.getOriginCity())
                        .originTimezone(item.getOriginTimezone())
                        .destinationName(item.getDestinationName())
                        .destinationCity(item.getDestinationCity())
                        .destinationTimezone(item.getDestinationTimezone())
                        .aircraftType(item.getAircraftType())
                        .latitude(item.getLatitude())
                        .longitude(item.getLongitude())
                        .altitude(item.getAltitude())
                        .groundspeed(item.getGroundspeed())
                        .lastPositionAt(item.getLastPositionAt())
                        .checkedAt(item.getCheckedAt())
                        .dataSource(item.getDataSource())
                        .cacheStatus("CACHE_STALE_FALLBACK")
                        .build())
                .toList();
    }

    private static WeatherObservation lookupWeather(Map<String, WeatherObservation> map, String code) {
        if (code == null || code.isBlank()) return null;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        WeatherObservation direct = map.get(upper);
        if (direct != null) return direct;
        return upper.length() == 3 ? map.get("K" + upper) : null;
    }

    private static String summarizeWeatherCoverage(WeatherObservation origin, WeatherObservation destination) {
        boolean origAvail = isAvailable(origin);
        boolean destAvail = isAvailable(destination);
        if (origAvail && destAvail) {
            return "DEMO_FIXTURE".equals(origin.getCoverageStatus()) ? "DEMO_FIXTURE" : "METAR_AVAILABLE";
        }
        if (origAvail || destAvail) return "PARTIAL";
        return "UNAVAILABLE";
    }

    private static boolean isAvailable(WeatherObservation wx) {
        return wx != null && ("METAR_AVAILABLE".equals(wx.getCoverageStatus())
                || "DEMO_FIXTURE".equals(wx.getCoverageStatus()));
    }

    private static String buildCoverageNotes(String faaCoverage, String weatherCoverage) {
        if ("NON_US_NO_FAA_FEED".equals(faaCoverage)) {
            return "Route includes non-US airspace; FAA NAS ground-program feed does not cover non-US airports.";
        }
        if ("FAA_FEED_UNAVAILABLE".equals(faaCoverage) || "UNAVAILABLE".equals(weatherCoverage) || "PARTIAL".equals(weatherCoverage)) {
            return "One or more open telemetry feeds were unavailable or partial at check time.";
        }
        if ("DEMO_FIXTURE".equals(faaCoverage)) {
            return "Demo profile uses local sample telemetry; no external aviation feeds were contacted.";
        }
        return "Terminal METAR and FAA NAS airport status captured for origin and destination.";
    }
}
