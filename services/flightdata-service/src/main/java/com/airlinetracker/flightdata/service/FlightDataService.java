package com.airlinetracker.flightdata.service;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EnrouteWeatherHazard;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.PeerTrafficCohort;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import com.airlinetracker.flightdata.client.AviationWeatherClient;
import com.airlinetracker.flightdata.client.FaaNasStatusClient;
import com.airlinetracker.flightdata.client.FlightAwareClient;
import com.airlinetracker.flightdata.client.PeerTrafficProvider;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Retrieves and caches candidates with stale fallback, then publishes time-aligned multi-source telemetry. */
@Slf4j
@Service
public class FlightDataService {
    private static final String STALE_CACHE_NAME = "flight-candidates-stale";
    private static final Pattern FOUR_LETTER = Pattern.compile("\\b([A-Z]{4})\\b");
    private static final Pattern NEGATED_ROTATION = Pattern.compile(
            "\\b(?:not|never|no|without|unrelated to|rather than|instead of)\\s+(?:an?\\s+|the\\s+|due to\\s+|caused by\\s+|from\\s+|because of\\s+)?(?:late[- ]arriving\\s+)?(?:inbound aircraft|incoming aircraft|inbound flight|inbound plane|previous flight|prior leg|aircraft rotation)\\b[^.;\\n]*",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CONTEXT_IATA = Pattern.compile(
            "(?i)(?:\\bat|\\bin|\\bfrom|\\bthrough|\\bvia|\\binto|\\bnear|\\()\\s*(?-i:([A-Z]{3}))\\b");
    private static final Set<String> NON_AIRPORT_THREE = Set.of(
            "UTC", "GMT", "EST", "CST", "MST", "PST", "FAA", "DOT", "NAS", "ATC", "SMS", "API", "NYC", "USA", "ETA", "NOT", "THE", "AND", "FOR");
    private static final Set<String> NON_AIRPORT_FOUR = Set.of(
            "NOAA", "MVFR", "LIFR", "NULL", "NONE", "DEMO", "JSON", "HTTP", "USDO", "WAIT", "WIND", "RAIN", "SNOW", "CREW", "LATE");

    private final FlightAwareClient flightAwareClient;
    private final AviationWeatherClient weatherClient;
    private final FaaNasStatusClient nasStatusClient;
    private final KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate;
    private final CacheManager cacheManager;
    private final TelemetryArchiveService archiveService;
    private final PeerTrafficProvider peerTrafficProvider;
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
            ObjectProvider<CacheManager> cacheManagerProvider,
            ObjectProvider<TelemetryArchiveService> archiveServiceProvider,
            ObjectProvider<PeerTrafficProvider> peerTrafficProvider) {
        this(flightAwareClient, weatherClient, nasStatusClient, kafkaTemplate,
                meterRegistry, cbRegistry, cacheManagerProvider.getIfAvailable(),
                archiveServiceProvider.getIfAvailable(), peerTrafficProvider.getIfAvailable());
    }

    public FlightDataService(
            FlightAwareClient flightAwareClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry) {
        this(flightAwareClient,
                new AviationWeatherClient("http://localhost:0", true, 60),
                new FaaNasStatusClient("http://localhost:0", true),
                kafkaTemplate, meterRegistry, cbRegistry, (CacheManager) null, null, null);
    }

    public FlightDataService(
            FlightAwareClient flightAwareClient,
            AviationWeatherClient weatherClient,
            FaaNasStatusClient nasStatusClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry,
            CacheManager cacheManager) {
        this(flightAwareClient, weatherClient, nasStatusClient, kafkaTemplate,
                meterRegistry, cbRegistry, cacheManager, null, null);
    }

    public FlightDataService(
            FlightAwareClient flightAwareClient,
            AviationWeatherClient weatherClient,
            FaaNasStatusClient nasStatusClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry,
            CacheManager cacheManager,
            TelemetryArchiveService archiveService) {
        this(flightAwareClient, weatherClient, nasStatusClient, kafkaTemplate,
                meterRegistry, cbRegistry, cacheManager, archiveService, null);
    }

    public FlightDataService(
            FlightAwareClient flightAwareClient,
            AviationWeatherClient weatherClient,
            FaaNasStatusClient nasStatusClient,
            KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate,
            MeterRegistry meterRegistry,
            CircuitBreakerRegistry cbRegistry,
            CacheManager cacheManager,
            TelemetryArchiveService archiveService,
            PeerTrafficProvider peerTrafficProvider) {
        this.flightAwareClient = flightAwareClient;
        this.weatherClient = weatherClient;
        this.nasStatusClient = nasStatusClient;
        this.kafkaTemplate = kafkaTemplate;
        this.cacheManager = cacheManager;
        this.archiveService = archiveService;
        this.peerTrafficProvider = peerTrafficProvider;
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

            Instant checkedAt = Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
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

    public void requestSummary(FlightData flightData) {
        requestSummary(flightData, null);
    }

    /** Assemble time-aligned cross-source telemetry and publish the selected flight instance for verification. */
    public void requestSummary(FlightData flightData, String airlineNotice) {
        DisruptionTelemetryEvent event = buildTelemetryEvent(flightData, airlineNotice);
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
        return buildTelemetryEvent(flightData, null);
    }

    public DisruptionTelemetryEvent buildTelemetryEvent(FlightData flightData, String airlineNotice) {
        String origin = flightData.getOrigin();
        String destination = flightData.getDestination();
        Instant origStart = flightData.getScheduledOut();
        Instant origEnd = flightData.getActualOut() != null ? flightData.getActualOut() : origStart;
        Instant destStart = flightData.getScheduledIn();
        Instant destEnd = flightData.getActualIn() != null ? flightData.getActualIn() : destStart;

        AviationWeatherClient.WeatherQueryResult weatherResult = weatherClient.getObservationsForWindow(
                flightData.getIdent(), origin, destination, origStart, origEnd, destStart, destEnd);
        Map<String, WeatherObservation> weatherMap = weatherResult.selectedByAirport();
        WeatherObservation originWeather = lookupWeather(weatherMap, origin);
        WeatherObservation destinationWeather = lookupWeather(weatherMap, destination);

        FaaNasStatusClient.NasQueryResult nasResult = nasStatusClient.checkAirports(
                flightData.getIdent(), origin, destination);
        List<com.airlinetracker.contracts.NasDelayProgram> mergedNasPrograms = mergeArchivedNasPrograms(
                nasResult, origin, destination, origStart, destEnd != null ? destEnd : origEnd);
        String effectiveFaaCoverage = resolveEffectiveFaaCoverage(
                nasResult.coverageStatus(), origStart, origEnd, destStart, destEnd);

        String weatherCoverage = summarizeWeatherCoverage(originWeather, destinationWeather);
        String temporalAlignment = summarizeTemporalAlignment(
                originWeather, destinationWeather, effectiveFaaCoverage);
        String notes = buildCoverageNotes(effectiveFaaCoverage, weatherCoverage, temporalAlignment);

        String cleanNotice = (airlineNotice == null || airlineNotice.isBlank()) ? null : airlineNotice.trim();
        List<String> mentionedHubs = extractMentionedHubAirports(cleanNotice, origin, destination);
        List<WeatherObservation> hubWeather = fetchHubWeather(flightData.getIdent(), mentionedHubs, origStart, origEnd);
        List<EnrouteWeatherHazard> enrouteHazards = weatherClient.getForecastAndEnrouteHazards(
                flightData.getIdent(), origin, destination, origStart);
        PeerTrafficCohort peerTraffic = peerTrafficProvider != null
                ? peerTrafficProvider.fetchPeerCohort(
                        flightData.getIdent(), origin, destination, origStart, origEnd, destStart, destEnd)
                : null;

        return DisruptionTelemetryEvent.builder()
                .flight(flightData)
                .originWeather(originWeather)
                .destinationWeather(destinationWeather)
                .nasPrograms(mergedNasPrograms)
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage(effectiveFaaCoverage)
                        .weatherCoverage(weatherCoverage)
                        .temporalAlignment(temporalAlignment)
                        .notes(notes)
                        .build())
                .eventCreatedAt(Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MILLIS))
                .airlineNoticeText(cleanNotice)
                .weatherWindowHistory(weatherResult.windowHistory())
                .peerTraffic(peerTraffic)
                .enrouteHazards(enrouteHazards)
                .mentionedHubAirports(mentionedHubs)
                .hubWeather(hubWeather)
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

    private List<com.airlinetracker.contracts.NasDelayProgram> mergeArchivedNasPrograms(
            FaaNasStatusClient.NasQueryResult liveResult,
            String origin,
            String destination,
            Instant windowStart,
            Instant windowEnd) {
        List<com.airlinetracker.contracts.NasDelayProgram> live = liveResult.matchingPrograms();
        if (archiveService == null || "DEMO_FIXTURE".equals(liveResult.coverageStatus())
                || "NON_US_NO_FAA_FEED".equals(liveResult.coverageStatus()) || windowStart == null) {
            return live;
        }
        Instant bufferedStart = windowStart.minus(Duration.ofHours(2));
        Instant bufferedEnd = (windowEnd != null ? windowEnd : windowStart.plus(Duration.ofHours(4))).plus(Duration.ofHours(1));
        List<com.airlinetracker.contracts.NasDelayProgram> archived = archiveService.queryArchivedPrograms(
                origin, destination, bufferedStart, bufferedEnd);
        if (archived.isEmpty()) return live;
        Map<String, com.airlinetracker.contracts.NasDelayProgram> combined = new LinkedHashMap<>();
        live.forEach(p -> combined.put(p.getAirportCode() + "|" + p.getProgramType() + "|" + p.getReason(), p));
        archived.forEach(p -> combined.putIfAbsent(p.getAirportCode() + "|" + p.getProgramType() + "|" + p.getReason(), p));
        return new ArrayList<>(combined.values());
    }

    private String resolveEffectiveFaaCoverage(
            String rawFaaCoverage,
            Instant origStart,
            Instant origEnd,
            Instant destStart,
            Instant destEnd) {
        if (!"US_FAA_COVERED".equals(rawFaaCoverage)) {
            return rawFaaCoverage;
        }
        Instant pastCutoff = Instant.now().minus(Duration.ofMinutes(20));
        Instant depEnd = origEnd != null ? origEnd : origStart;
        Instant arrEnd = destEnd != null ? destEnd : destStart;
        boolean pastWindow = (depEnd != null && depEnd.isBefore(pastCutoff))
                || (arrEnd != null && arrEnd.isBefore(pastCutoff));
        if (!pastWindow) {
            return rawFaaCoverage;
        }
        Instant windowStart = origStart != null ? origStart : destStart;
        Instant windowEnd = arrEnd != null ? arrEnd : depEnd;
        if (archiveService != null && windowStart != null && windowEnd != null) {
            boolean covered = archiveService.hasArchiveCoverage(
                    windowStart.minus(Duration.ofMinutes(30)),
                    windowEnd.plus(Duration.ofMinutes(15)));
            if (covered) {
                return "US_FAA_ARCHIVED_VERIFIED";
            }
        }
        return "US_FAA_PAST_UNARCHIVED";
    }

    static List<String> extractMentionedHubAirports(String notice, String originCode, String destCode) {
        if (notice == null || notice.isBlank()) return List.of();
        Set<String> excluded = new LinkedHashSet<>();
        addExcludedCodeVariants(originCode, excluded);
        addExcludedCodeVariants(destCode, excluded);

        String trimmed = NEGATED_ROTATION.matcher(notice.trim()).replaceAll(" ");
        Set<String> hubs = new LinkedHashSet<>();
        Matcher four = FOUR_LETTER.matcher(trimmed);
        while (four.find() && hubs.size() < 2) {
            String token = four.group(1);
            if (!NON_AIRPORT_FOUR.contains(token) && AirportCatalog.isKnownIcao(token) && !excluded.contains(token)) {
                hubs.add(token);
            }
        }
        Matcher three = CONTEXT_IATA.matcher(trimmed);
        while (three.find() && hubs.size() < 2) {
            String token = three.group(1);
            if (!NON_AIRPORT_THREE.contains(token) && AirportCatalog.isKnownIata(token) && !excluded.contains(token)) {
                String icao = AirportCatalog.toIcao(token);
                if (icao != null && !excluded.contains(icao)) hubs.add(icao);
            }
        }
        return List.copyOf(hubs);
    }

    private static void addExcludedCodeVariants(String code, Set<String> excluded) {
        if (code == null || code.isBlank()) return;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        excluded.add(upper);
        AirportCatalog.findByCode(upper).ifPresent(info -> {
            excluded.add(info.icao());
            if (!info.iata().isEmpty()) excluded.add(info.iata());
            if (!info.faaLid().isEmpty()) excluded.add(info.faaLid());
        });
    }

    private List<WeatherObservation> fetchHubWeather(
            String ident, List<String> hubs, Instant start, Instant end) {
        if (hubs == null || hubs.isEmpty()) return List.of();
        Instant hubStart = start != null ? start.minus(Duration.ofHours(3)) : null;
        Instant hubEnd = end != null ? end : start;
        String hub1 = hubs.get(0);
        String hub2 = hubs.size() > 1 ? hubs.get(1) : null;
        var res = weatherClient.getObservationsForWindow(ident, hub1, hub2, hubStart, hubEnd, hubStart, hubEnd);
        List<WeatherObservation> list = new ArrayList<>();
        WeatherObservation w1 = lookupWeather(res.selectedByAirport(), hub1);
        if (w1 != null) list.add(w1);
        if (hub2 != null) {
            WeatherObservation w2 = lookupWeather(res.selectedByAirport(), hub2);
            if (w2 != null) list.add(w2);
        }
        return List.copyOf(list);
    }

    private static WeatherObservation lookupWeather(Map<String, WeatherObservation> map, String code) {
        if (code == null || code.isBlank()) return null;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        WeatherObservation direct = map.get(upper);
        if (direct != null) return direct;
        String icao = AirportCatalog.toIcao(upper);
        return icao != null ? map.get(icao) : null;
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

    private static String summarizeTemporalAlignment(
            WeatherObservation origin, WeatherObservation destination, String faaCoverage) {
        if ("DEMO_FIXTURE".equals(faaCoverage)) return "DEMO_FIXTURE";
        boolean origAligned = origin != null && Boolean.TRUE.equals(origin.getWindowAligned());
        boolean destAligned = destination != null && Boolean.TRUE.equals(destination.getWindowAligned());
        if (origAligned && destAligned) return "FLIGHT_WINDOW_MATCHED";
        if (isAvailable(origin) || isAvailable(destination)) return "CURRENT_ONLY_CAVEAT";
        return "PARTIAL";
    }

    private static boolean isAvailable(WeatherObservation wx) {
        return wx != null && ("METAR_AVAILABLE".equals(wx.getCoverageStatus())
                || "DEMO_FIXTURE".equals(wx.getCoverageStatus()));
    }

    private static String buildCoverageNotes(
            String faaCoverage, String weatherCoverage, String temporalAlignment) {
        if ("NON_US_NO_FAA_FEED".equals(faaCoverage)) {
            return "Route includes non-US airspace; FAA NAS ground-program feed does not cover non-US airports.";
        }
        if ("US_FAA_PAST_UNARCHIVED".equals(faaCoverage)) {
            return "Flight window ended >20m ago with no archived FAA NAS heartbeat covering that interval; past ATC ground programs cannot be ruled out from live feeds alone.";
        }
        if ("FAA_FEED_UNAVAILABLE".equals(faaCoverage) || "UNAVAILABLE".equals(weatherCoverage) || "PARTIAL".equals(weatherCoverage)) {
            return "One or more open telemetry feeds were unavailable or partial at check time.";
        }
        if ("CURRENT_ONLY_CAVEAT".equals(temporalAlignment)) {
            return "Current METAR fell outside the scheduled departure/arrival window; historical storm conditions cannot be ruled out.";
        }
        if ("DEMO_FIXTURE".equals(faaCoverage)) {
            return "Demo profile uses local sample telemetry; no external aviation feeds were contacted.";
        }
        if ("US_FAA_ARCHIVED_VERIFIED".equals(faaCoverage)) {
            return "Archived FAA NAS heartbeats and time-aligned terminal METARs cover the historical flight window.";
        }
        return "Terminal METAR window and FAA NAS airport status captured for origin and destination.";
    }
}
