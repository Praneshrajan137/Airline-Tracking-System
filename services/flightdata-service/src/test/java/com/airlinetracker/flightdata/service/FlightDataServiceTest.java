package com.airlinetracker.flightdata.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.flightdata.client.AviationWeatherClient;
import com.airlinetracker.flightdata.client.FaaNasStatusClient;
import com.airlinetracker.flightdata.client.FlightAwareClient;
import com.airlinetracker.flightdata.exception.SummaryEventUnavailableException;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.kafka.core.KafkaTemplate;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unit Test for FlightDataService - Custom Metrics
 * 
 * Source: PRD.md NFR-4 (Observability)
 * 
 * Required Custom Metrics:
 * 1. flight_cache_hits_total - Counter for cache hits
 * 2. flight_cache_misses_total - Counter for cache misses
 * 3. flightaware_api_duration_seconds - Timer for API call duration
 * 
 * Test Pattern: RED → GREEN → REFACTOR
 */
@ExtendWith(MockitoExtension.class)
class FlightDataServiceTest {

    @Mock
    private FlightAwareClient flightAwareClient;

    @Mock
    private KafkaTemplate<String, DisruptionTelemetryEvent> kafkaTemplate;

    private MeterRegistry meterRegistry;
    private CircuitBreakerRegistry circuitBreakerRegistry;
    private FlightDataService flightDataService;

    @BeforeEach
    void setUp() {
        // Use SimpleMeterRegistry for testing
        meterRegistry = new SimpleMeterRegistry();

        // Create circuit breaker registry
        circuitBreakerRegistry = CircuitBreakerRegistry.ofDefaults();

        // Create service with mocked dependencies and real registries
        flightDataService = new FlightDataService(
            flightAwareClient,
            kafkaTemplate,
            meterRegistry,
            circuitBreakerRegistry
        );
    }

    /**
     * TEST 1: Cache Miss Counter
     * 
     * Requirement (PRD.md NFR-4):
     * - Counter: flight_cache_misses_total
     * - Incremented when: Cache miss occurs (API called)
     * 
     * Scenario:
     * - Call getFlightByIdent() which results in cache miss
     * - Counter should increment by 1
     */
    @Test
    void shouldIncrementCacheMissCounter_WhenCacheMissOccurs() {
        // Arrange
        String ident = "UAL123";
        FlightData mockFlightData = FlightData.builder()
                .faFlightId("UAL123-1234567890")
                .ident("UAL123")
                .status("En-Route")
                .origin("KORD")
                .destination("KLAX")
                .scheduledOut(Instant.now())
                .build();

        when(flightAwareClient.getFlightsByIdent(ident))
                .thenReturn(Mono.just(List.of(mockFlightData)));
        // Get initial count (note: Micrometer adds _total suffix for Prometheus export)
        Counter cacheMissCounter = meterRegistry.counter("flight_cache_misses", "service", "flightdata-service");
        double initialCount = cacheMissCounter.count();

        // Act: Simulate cache miss (direct call to service, bypassing @Cacheable)
        flightDataService.getFlightByIdentUncached(ident);

        // Assert: Counter incremented
        double finalCount = cacheMissCounter.count();
        assertThat(finalCount).isEqualTo(initialCount + 1);
    }

    /**
     * TEST 2: Cache Hit Counter
     * 
     * Requirement (PRD.md NFR-4):
     * - Counter: flight_cache_hits_total
     * - Incremented when: Cache hit occurs (no API call)
     * 
     * Note: This will be tested in integration test with real cache
     * Here we test the metric increment logic directly
     */
    @Test
    void shouldIncrementCacheHitCounter_WhenCacheHitOccurs() {
        // Arrange
        Counter cacheHitCounter = meterRegistry.counter("flight_cache_hits", "service", "flightdata-service");
        double initialCount = cacheHitCounter.count();

        // Act: Simulate cache hit (method that increments counter)
        flightDataService.recordCacheHit();

        // Assert: Counter incremented
        double finalCount = cacheHitCounter.count();
        assertThat(finalCount).isEqualTo(initialCount + 1);
    }

    /**
     * TEST 3: FlightAware API Duration Timer
     * 
     * Requirement (PRD.md NFR-4):
     * - Timer: flightaware_api_duration_seconds
     * - Records: Duration of FlightAware API calls
     * - Purpose: Monitor API performance (PRD target: < 3s for cache miss)
     * 
     * Scenario:
     * - Call API via service
     * - Timer should record the duration
     */
    @Test
    void shouldRecordApiCallDuration_WhenCallingFlightAwareApi() {
        // Arrange
        String ident = "DAL456";
        FlightData mockFlightData = FlightData.builder()
                .faFlightId("DAL456-1234567890")
                .ident("DAL456")
                .status("Scheduled")
                .origin("KATL")
                .destination("KJFK")
                .scheduledOut(Instant.now())
                .build();

        when(flightAwareClient.getFlightsByIdent(ident))
                .thenReturn(Mono.just(List.of(mockFlightData)));
        // Get timer before call
        Timer apiTimer = meterRegistry.timer("flightaware_api_duration", "service", "flightdata-service");
        long initialCount = apiTimer.count();

        // Act: Call service (which calls FlightAware API)
        flightDataService.getFlightByIdentUncached(ident);

        // Assert: Timer recorded the call
        long finalCount = apiTimer.count();
        assertThat(finalCount).isEqualTo(initialCount + 1);
        
        // Assert: Duration was recorded (should be > 0)
        assertThat(apiTimer.totalTime(java.util.concurrent.TimeUnit.NANOSECONDS)).isGreaterThan(0);
    }

    /**
     * TEST 4: Multiple Cache Misses
     * 
     * Verify counter increments correctly for multiple calls
     */
    @Test
    void shouldIncrementCacheMissCounterMultipleTimes_WhenMultipleCacheMissesOccur() {
        // Arrange
        FlightData mockFlightData = FlightData.builder()
                .faFlightId("TEST123-1234567890")
                .ident("TEST123")
                .status("Landed")
                .build();

        when(flightAwareClient.getFlightsByIdent(anyString()))
                .thenReturn(Mono.just(List.of(mockFlightData)));
        Counter cacheMissCounter = meterRegistry.counter("flight_cache_misses", "service", "flightdata-service");
        double initialCount = cacheMissCounter.count();

        // Act: Make 3 calls (3 cache misses)
        flightDataService.getFlightByIdentUncached("TEST123");
        flightDataService.getFlightByIdentUncached("TEST456");
        flightDataService.getFlightByIdentUncached("TEST789");

        // Assert: Counter incremented 3 times
        double finalCount = cacheMissCounter.count();
        assertThat(finalCount).isEqualTo(initialCount + 3);
    }

    /**
     * TEST 5: Verify Metric Names Follow Prometheus Naming Convention
     * 
     * Source: Prometheus best practices
     * - Metric names should use underscores
     * - Should end with unit suffix (_total for counters, _seconds for timers)
     */
    @Test
    void shouldUseCorrectMetricNames_ForPrometheusExport() {
        // Act: Trigger metrics creation
        flightDataService.recordCacheHit();
        
        FlightData mockFlightData = FlightData.builder()
                .faFlightId("METRIC123-1234567890")
                .ident("METRIC123")
                .status("En-Route")
                .build();
        when(flightAwareClient.getFlightsByIdent(anyString()))
                .thenReturn(Mono.just(List.of(mockFlightData)));
        flightDataService.getFlightByIdentUncached("METRIC123");

        // Assert: Metrics exist with correct names (base names, Micrometer adds _total suffix for Prometheus)
        assertThat(meterRegistry.find("flight_cache_hits").counter()).isNotNull();
        assertThat(meterRegistry.find("flight_cache_misses").counter()).isNotNull();
        assertThat(meterRegistry.find("flightaware_api_duration").timer()).isNotNull();
    }

    @Test
    void wrapsKafkaFailureWhenQueueingSummaryRetry() {
        FlightData flight = FlightData.builder().faFlightId("UAL123-1").ident("UAL123").origin("KORD").destination("KLAX").build();
        CompletableFuture<org.springframework.kafka.support.SendResult<String, DisruptionTelemetryEvent>> failedSend =
                new CompletableFuture<>();
        failedSend.completeExceptionally(new IllegalStateException("Kafka unavailable"));
        when(kafkaTemplate.send(anyString(), anyString(), any(DisruptionTelemetryEvent.class))).thenReturn(failedSend);

        assertThatThrownBy(() -> flightDataService.requestSummary(flight))
                .isInstanceOf(SummaryEventUnavailableException.class)
                .hasMessage("Summary event could not be delivered")
                .hasCauseInstanceOf(java.util.concurrent.ExecutionException.class);
    }

    @Test
    void publishesEnrichedTelemetryEventForExplicitlySelectedFlight() {
        FlightData selected = FlightData.builder()
                .faFlightId("UAL123-SELECTED")
                .ident("UAL123")
                .status("Scheduled")
                .origin("KORD")
                .destination("KLAX")
                .build();
        when(kafkaTemplate.send(anyString(), anyString(), any(DisruptionTelemetryEvent.class)))
                .thenReturn(CompletableFuture.completedFuture(null));

        flightDataService.requestSummary(selected);

        verify(kafkaTemplate).send(eq("flight-data-events"), eq("UAL123-SELECTED"), argThat(event ->
                event.getFlight().getFaFlightId().equals("UAL123-SELECTED")
                        && event.getOriginWeather() != null
                        && event.getCoverageFlags() != null));
        verifyNoMoreInteractions(kafkaTemplate);
    }

    @Test
    void servesStaleCachedCandidatesWhenUpstreamProviderFailsAfterPriorLookup() {
        CacheManager cacheManager = new ConcurrentMapCacheManager("flight-candidates", "flight-candidates-stale");
        FlightDataService serviceWithFallback = new FlightDataService(
                flightAwareClient,
                new AviationWeatherClient("http://localhost:0", true, 60),
                new FaaNasStatusClient("http://localhost:0", true),
                kafkaTemplate,
                meterRegistry,
                circuitBreakerRegistry,
                cacheManager);
        FlightData initial = FlightData.builder()
                .faFlightId("UAL123-CACHED")
                .ident("UAL123")
                .status("En-Route / In Flight")
                .origin("KORD")
                .destination("KLAX")
                .build();
        when(flightAwareClient.getFlightsByIdent("UAL123"))
                .thenReturn(Mono.just(List.of(initial)))
                .thenReturn(Mono.error(new IllegalStateException("FlightAware 503")));

        List<FlightData> live = serviceWithFallback.getFlightsByIdent("UAL123");
        assertThat(live.get(0).getCacheStatus()).isEqualTo("LIVE");

        List<FlightData> fallback = serviceWithFallback.getFlightsByIdent("UAL123");
        assertThat(fallback).hasSize(1);
        assertThat(fallback.get(0).getFaFlightId()).isEqualTo("UAL123-CACHED");
        assertThat(fallback.get(0).getCacheStatus()).isEqualTo("CACHE_STALE_FALLBACK");
        assertThat(fallback.get(0).getCheckedAt()).isEqualTo(live.get(0).getCheckedAt());
        assertThat(meterRegistry.counter("flight_stale_fallbacks", "service", "flightdata-service").count())
                .isEqualTo(1.0);
    }

    @Test
    void marksPastUsFlightUnarchivedWhenNoNasHeartbeatCoversWindowAndArchivedWhenCovered() {
        AviationWeatherClient weatherMock = mock(AviationWeatherClient.class);
        FaaNasStatusClient nasMock = mock(FaaNasStatusClient.class);
        TelemetryArchiveService archiveMock = mock(TelemetryArchiveService.class);

        FlightDataService service = new FlightDataService(
                flightAwareClient, weatherMock, nasMock, kafkaTemplate,
                meterRegistry, circuitBreakerRegistry, null, archiveMock);

        Instant schedOut = Instant.now().minusSeconds(4 * 3600L);
        Instant actualOut = Instant.now().minusSeconds(2 * 3600L);
        FlightData pastFlight = FlightData.builder()
                .faFlightId("DAL777-PAST")
                .ident("DAL777")
                .status("Delayed")
                .origin("KATL")
                .destination("KJFK")
                .scheduledOut(schedOut)
                .actualOut(actualOut)
                .scheduledIn(schedOut.plusSeconds(7200))
                .actualIn(actualOut.plusSeconds(7200))
                .build();

        when(weatherMock.getObservationsForWindow(any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new AviationWeatherClient.WeatherQueryResult(java.util.Map.of(), List.of(), true));
        when(nasMock.checkAirports("DAL777", "KATL", "KJFK"))
                .thenReturn(new FaaNasStatusClient.NasQueryResult(List.of(), "US_FAA_COVERED"));
        when(archiveMock.queryArchivedPrograms(any(), any(), any(), any())).thenReturn(List.of());
        when(archiveMock.hasArchiveCoverage(any(), any())).thenReturn(false).thenReturn(true);

        DisruptionTelemetryEvent unarchived = service.buildTelemetryEvent(pastFlight, "Delayed due to ATC");
        assertThat(unarchived.getCoverageFlags().getFaaNasCoverage()).isEqualTo("US_FAA_PAST_UNARCHIVED");

        DisruptionTelemetryEvent archived = service.buildTelemetryEvent(pastFlight, "Delayed due to ATC");
        assertThat(archived.getCoverageFlags().getFaaNasCoverage()).isEqualTo("US_FAA_ARCHIVED_VERIFIED");
    }

    @Test
    void extractsMentionedUpstreamHubAirportsWithoutFalsePositivesOnCommonWords() {
        List<String> hubs = FlightDataService.extractMentionedHubAirports(
                "Incoming aircraft delayed in DEN due to ATC; unrelated to ATL or JFK.",
                "KATL", "KJFK");
        assertThat(hubs).containsExactly("KDEN");

        List<String> none = FlightDataService.extractMentionedHubAirports(
                "Not weather at all; delayed for crew scheduling.", "KATL", "KJFK");
        assertThat(none).isEmpty();

        List<String> negatedHub = FlightDataService.extractMentionedHubAirports(
                "Not an inbound aircraft from DEN; maintenance replaced hydraulic valve.", "KATL", "KJFK");
        assertThat(negatedHub).isEmpty();
    }
}

