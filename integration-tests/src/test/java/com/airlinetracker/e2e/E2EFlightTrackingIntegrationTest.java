package com.airlinetracker.e2e;

import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.FlightSummaryResponse;
import com.airlinetracker.e2e.util.HealthCheckUtil;
import com.github.tomakehurst.wiremock.client.WireMock;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
// Testcontainers not needed - Docker Compose runs separately

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.*;
import static org.awaitility.Awaitility.await;

/**
 * End-to-End Integration Test for Airline Tracking System
 * Phase 5: E2E Integration Testing
 * 
 * Tests the complete flow:
 * API Gateway → FlightData Service → Redis Cache → Kafka → LLM Summary Service → PostgreSQL
 * 
 * Requires the Compose stack described in integration-tests/README.md to be running:
 * Run: docker-compose -f docker-compose.e2e.yml up -d
 * 
 * Tests against real infrastructure:
 * - Service Registry (Eureka)
 * - API Gateway
 * - FlightData Service
 * - LLM Summary Service
 * - PostgreSQL
 * - Redis
 * - Kafka + Zookeeper
 * - WireMock (for FlightAware & OpenAI APIs)
 */
@Slf4j
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("E2E Flight Tracking Integration Test Suite")
class E2EFlightTrackingIntegrationTest {

    private static final String EDGE_BASE_URL = setting("E2E_EDGE_URL", setting("E2E_API_GATEWAY_URL", "http://localhost:8080"));
    private static final String EDGE_HEALTH_URL = setting("E2E_FLIGHTDATA_HEALTH_URL", EDGE_BASE_URL + "/actuator/health");
    private static final String SUMMARY_HEALTH_URL = setting("E2E_SUMMARY_HEALTH_URL", "http://localhost:8082/actuator/health");
    private static final String WIREMOCK_HOST = setting("E2E_WIREMOCK_HOST", "localhost");
    private static final int WIREMOCK_PORT = Integer.parseInt(setting("E2E_WIREMOCK_PORT", "8089"));

    private static RestTemplate restTemplate;
    private static com.github.tomakehurst.wiremock.client.WireMock wireMockClient;

    private static String setting(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    @BeforeAll
    static void setupAll() {
        log.info("=".repeat(80));
        log.info("PHASE 5: E2E INTEGRATION TEST SUITE - INITIALIZATION");
        log.info("=".repeat(80));

        // Initialize REST client
        restTemplate = new RestTemplate();

        // Configure WireMock client
        wireMockClient = new WireMock(WIREMOCK_HOST, WIREMOCK_PORT);
        WireMock.configureFor(WIREMOCK_HOST, WIREMOCK_PORT);

        // Wait for all services to be healthy
        log.info("Waiting for all services to become healthy...");
        boolean allHealthy = HealthCheckUtil.waitForAllServices(EDGE_HEALTH_URL, SUMMARY_HEALTH_URL);

        if (!allHealthy) {
            throw new RuntimeException("❌ Not all services became healthy - cannot proceed with tests");
        }

        log.info("✅ All services are healthy - ready to execute E2E tests");
        log.info("=".repeat(80));
    }

    @BeforeEach
    void setup() {
        // Reset WireMock stubs before each test
        wireMockClient.resetMappings();
        log.info("🔄 WireMock stubs reset");
    }

    @AfterEach
    void teardown() {
        log.info("✅ Test completed\n");
    }

    @AfterAll
    static void teardownAll() {
        log.info("=".repeat(80));
        log.info("E2E INTEGRATION TEST SUITE - COMPLETED");
        log.info("=".repeat(80));
    }

    // ===========================================
    // TEST 1: HAPPY PATH - COMPLETE FLOW
    // ===========================================

    @Test
    @Order(1)
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    @DisplayName("Test 1: Should complete full flight tracking flow end-to-end")
    void shouldCompleteFullFlightTrackingFlowEndToEnd() throws Exception {
        log.info("📋 TEST 1: Happy Path - Complete Flow");
        log.info("-".repeat(80));

        // ARRANGE
        String testIdent = "UAL123";
        String faFlightId = "UAL123-1678886400-airline-0123";

        log.info("🎯 Testing flight: {}", testIdent);

        // Mock FlightAware API response (persistent - matches multiple requests)
        stubFor(get(urlPathEqualTo("/flights/" + testIdent))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(createFlightDataJson(testIdent, faFlightId))));

        log.info("✅ FlightAware API mocked");

        // Mock OpenAI API response (persistent - matches multiple requests)
        stubFor(post(urlPathEqualTo("/v1/chat/completions"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(createOpenAIResponseJson(testIdent))));

        log.info("✅ OpenAI API mocked");

        // ACT - Step 1: Request flight data via API Gateway
        log.info("🚀 Step 1: Requesting flight data via API Gateway...");
        FlightData candidate = findSingleCandidate(testIdent);
        assertThat(candidate.getFaFlightId()).isEqualTo(faFlightId);
        ResponseEntity<FlightData> flightDataResponse = restTemplate.getForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + testIdent + "/instance/" + faFlightId,
                FlightData.class
        );

        // ASSERT - Step 1: Verify flight data returned
        log.info("🔍 Step 1: Verifying flight data response...");
        assertThat(flightDataResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(flightDataResponse.getBody()).isNotNull();
        assertThat(flightDataResponse.getBody().getIdent()).isEqualTo(testIdent);
        assertThat(flightDataResponse.getBody().getFaFlightId()).isEqualTo(faFlightId);
        assertThat(flightDataResponse.getBody().getOrigin()).isEqualTo("KORD");
        assertThat(flightDataResponse.getBody().getDestination()).isEqualTo("KLAX");
        assertThat(flightDataResponse.getBody().getStatus()).contains("En-Route");

        log.info("✅ Step 1 PASSED: Flight data retrieved successfully");

        // Queue summary generation after the selected stable flight ID is known.
        queueSelectedSummary(testIdent, faFlightId);
        log.info("🔍 Step 2: Kafka event published (verified via consumer processing)");

        // ASSERT - Step 3: Verify LLM summary generated and saved to DB
        log.info("⏳ Step 3: Waiting for LLM summary to be generated (up to 30s)...");
        await()
                .atMost(Duration.ofSeconds(30))
                .pollInterval(Duration.ofSeconds(2))
                .untilAsserted(() -> {
                    try {
                        ResponseEntity<FlightSummaryResponse> summaryResponse = restTemplate.getForEntity(
                                EDGE_BASE_URL + "/api/v1/flight/" + testIdent + "/summary/" + faFlightId,
                                FlightSummaryResponse.class
                        );

                        assertThat(summaryResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
                        assertThat(summaryResponse.getBody()).isNotNull();
                        assertThat(summaryResponse.getBody().getIdent()).isEqualTo(testIdent);
                        assertThat(summaryResponse.getBody().getSummaryText())
                                .isNotNull()
                                .contains("United Flight 123")
                                .contains("En Route");

                        log.info("✅ Step 3 PASSED: LLM summary generated and saved");
                    } catch (RestClientException e) {
                        log.debug("Summary not ready yet, retrying...");
                        throw e;
                    }
                });

        // ACT - Step 4: Request summary via API Gateway (second time for cache verification)
        log.info("🚀 Step 4: Requesting summary again to verify it's cached...");
        ResponseEntity<FlightSummaryResponse> summaryResponse = restTemplate.getForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + testIdent + "/summary/" + faFlightId,
                FlightSummaryResponse.class
        );

        // ASSERT - Step 4: Verify summary returned instantly
        assertThat(summaryResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(summaryResponse.getBody()).isNotNull();
        assertThat(summaryResponse.getBody().getFaFlightId()).isEqualTo(faFlightId);
        assertThat(summaryResponse.getBody().getSummaryText()).contains("United Flight 123");

        log.info("✅ Step 4 PASSED: Summary retrieved from database");

        // VERIFY PERFORMANCE: Second request to flight data should be faster (from Redis cache)
        log.info("⏱️  Step 5: Performance check - Cache hit test...");
        long startTime = System.currentTimeMillis();
        ResponseEntity<FlightData> cachedResponse = restTemplate.getForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + testIdent + "/instance/" + faFlightId,
                FlightData.class
        );
        long duration = System.currentTimeMillis() - startTime;

        assertThat(cachedResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(duration).as("Cache hit should be fast (< 1000ms)").isLessThan(1000);

        log.info("✅ Step 5 PASSED: Cache hit completed in {}ms", duration);

        // Verify FlightAware API was called only ONCE (subsequent requests served from cache)
        verify(exactly(1), getRequestedFor(urlPathMatching("/flights/" + testIdent)));
        log.info("✅ Verified: FlightAware API called only once (cache working)");

        log.info("🎉 TEST 1 COMPLETE: Full E2E flow successful!");
    }

    // ===========================================
    // TEST 2: CACHE HIT PERFORMANCE
    // ===========================================

    @Test
    @Order(2)
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    @DisplayName("Test 2: Should serve subsequent requests from cache under 500ms")
    void shouldServeSubsequentRequestsFromCacheUnder500ms() throws Exception {
        log.info("📋 TEST 2: Cache Hit Performance");
        log.info("-".repeat(80));

        // ARRANGE
        String testIdent = "DAL456";
        String faFlightId = "DAL456-1678886401-airline-0456";

        log.info("🎯 Testing cache performance for flight: {}", testIdent);

        // Mock FlightAware API (persistent - matches multiple requests)
        stubFor(get(urlPathEqualTo("/flights/" + testIdent))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(createFlightDataJson(testIdent, faFlightId))));

        // ACT - First request (cache miss)
        log.info("🚀 Making first request (cache miss)...");
        long firstRequestStart = System.currentTimeMillis();
        ResponseEntity<FlightData> firstResponse = restTemplate.getForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + testIdent,
                FlightData.class
        );
        long firstRequestDuration = System.currentTimeMillis() - firstRequestStart;

        // ASSERT - First request successful
        assertThat(firstResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        log.info("✅ First request completed in {}ms (cache miss)", firstRequestDuration);

        // Wait a moment for cache to propagate
        Thread.sleep(500);

        // ACT - Second request (cache hit)
        log.info("🚀 Making second request (cache hit)...");
        long secondRequestStart = System.currentTimeMillis();
        ResponseEntity<FlightData> secondResponse = restTemplate.getForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + testIdent,
                FlightData.class
        );
        long secondRequestDuration = System.currentTimeMillis() - secondRequestStart;

        // ASSERT - Second request faster and from cache
        assertThat(secondResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(secondResponse.getBody()).isNotNull();
        assertThat(secondResponse.getBody().getIdent()).isEqualTo(testIdent);

        // Performance assertion
        assertThat(secondRequestDuration)
                .as("Cache hit should be under 500ms")
                .isLessThan(500);

        log.info("✅ Second request completed in {}ms (cache hit)", secondRequestDuration);
        log.info("📊 Performance improvement: {}ms → {}ms", firstRequestDuration, secondRequestDuration);

        // Verify FlightAware API was called only ONCE
        verify(exactly(1), getRequestedFor(urlPathMatching("/flights/" + testIdent)));
        log.info("✅ Verified: FlightAware API called only once");

        log.info("🎉 TEST 2 COMPLETE: Cache performance verified!");
    }

    // ===========================================
    // TEST 3: ERROR HANDLING - FLIGHT NOT FOUND
    // ===========================================

    @Test
    @Order(3)
    @Timeout(value = 15, unit = TimeUnit.SECONDS)
    @DisplayName("Test 3: Should return 404 when flight not found")
    void shouldReturn404WhenFlightNotFound() {
        log.info("📋 TEST 3: Error Handling - Flight Not Found");
        log.info("-".repeat(80));

        // ARRANGE
        String testIdent = "ZZZ9999";

        log.info("🎯 Testing error handling for invalid flight: {}", testIdent);

        // Mock FlightAware API to return 404
        stubFor(get(urlPathEqualTo("/flights/" + testIdent))
                .willReturn(aResponse()
                        .withStatus(404)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\": \"Flight not found\"}")));

        log.info("✅ FlightAware API mocked to return 404");

        // ACT & ASSERT
        log.info("🚀 Requesting invalid flight...");

        assertThatThrownBy(() ->
                restTemplate.getForEntity(
                        EDGE_BASE_URL + "/api/v1/flight/" + testIdent,
                        FlightData.class
                )
        )
                .isInstanceOfAny(HttpClientErrorException.NotFound.class, HttpClientErrorException.class)
                .satisfies(ex -> {
                    HttpClientErrorException httpEx = (HttpClientErrorException) ex;
                    assertThat(httpEx.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                    log.info("✅ Received expected 404 Not Found");
                });

        log.info("🎉 TEST 3 COMPLETE: 404 error handling verified!");
    }

    // ===========================================
    // TEST 4: ERROR HANDLING - FLIGHTAWARE API DOWN
    // ===========================================

    @Test
    @Order(4)
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    @DisplayName("Test 4: Should handle FlightAware API failure gracefully")
    void shouldHandleFlightAwareAPIFailureGracefully() {
        log.info("📋 TEST 4: Error Handling - FlightAware API Down");
        log.info("-".repeat(80));

        // ARRANGE
        String testIdent = "UAL789";

        log.info("🎯 Testing error handling for FlightAware API failure: {}", testIdent);

        // Mock FlightAware API to return 500 Internal Server Error
        stubFor(get(urlPathEqualTo("/flights/" + testIdent))
                .willReturn(aResponse()
                        .withStatus(500)
                        .withHeader("Content-Type", "application/json")
                        .withBody("{\"error\": \"Internal Server Error\"}")));

        log.info("✅ FlightAware API mocked to return 500");

        // ACT & ASSERT
        log.info("🚀 Requesting flight when API is down...");

        assertThatThrownBy(() ->
                restTemplate.getForEntity(
                        EDGE_BASE_URL + "/api/v1/flight/" + testIdent,
                        FlightData.class
                )
        )
                .isInstanceOfAny(HttpServerErrorException.class, RestClientException.class)
                .satisfies(ex -> {
                    if (ex instanceof HttpServerErrorException) {
                        HttpServerErrorException httpEx = (HttpServerErrorException) ex;
                        assertThat(httpEx.getStatusCode().is5xxServerError()).isTrue();
                        log.info("✅ Received expected 5xx Server Error");
                    } else {
                        log.info("✅ Received RestClientException (connection failure)");
                    }
                });

        log.info("🎉 TEST 4 COMPLETE: API failure handling verified!");
    }

    // ===========================================
    // TEST 5: ERROR HANDLING - OPENAI RATE LIMIT
    // ===========================================

    @Test
    @Order(5)
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    @DisplayName("Test 5: Should honor Retry-After when OpenAI rate limits")
    void shouldHandleOpenAIRateLimitWithExponentialBackoff() throws Exception {
        log.info("📋 TEST 5: Error Handling - OpenAI Rate Limit");
        log.info("-".repeat(80));

        // ARRANGE
        String testIdent = "UAL999";
        String faFlightId = "UAL999-1678886402-airline-0999";

        log.info("🎯 Testing OpenAI rate limit handling for flight: {}", testIdent);

        // Mock FlightAware API (successful)
        stubFor(get(urlPathEqualTo("/flights/" + testIdent))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(createFlightDataJson(testIdent, faFlightId))));

        log.info("✅ FlightAware API mocked (success)");

        // Mock OpenAI API - First request returns 429 (rate limit), second succeeds
        stubFor(post(urlPathEqualTo("/v1/chat/completions"))
                .inScenario("Rate Limit Recovery")
                .whenScenarioStateIs("Started")
                .willReturn(aResponse()
                        .withStatus(429)
                        .withHeader("Content-Type", "application/json")
                        .withHeader("Retry-After", "2")
                        .withBody("{\"error\": {\"message\": \"Rate limit exceeded\", \"type\": \"rate_limit_error\"}}"))
                .willSetStateTo("Rate Limit Passed"));

        stubFor(post(urlPathEqualTo("/v1/chat/completions"))
                .inScenario("Rate Limit Recovery")
                .whenScenarioStateIs("Rate Limit Passed")
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "application/json")
                        .withBody(createOpenAIResponseJson(testIdent))));

        log.info("✅ OpenAI API mocked (rate limit → success)");

        // ACT - Trigger the flow
        FlightData candidate = findSingleCandidate(testIdent);
        assertThat(candidate.getFaFlightId()).isEqualTo(faFlightId);
        log.info("🚀 Requesting flight data (will trigger async LLM processing)...");
        ResponseEntity<FlightData> flightDataResponse = restTemplate.getForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + testIdent,
                FlightData.class
        );

        // ASSERT - Flight data retrieved
        assertThat(flightDataResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        log.info("✅ Flight data retrieved");

        long queuedAt = System.nanoTime();
        queueSelectedSummary(testIdent, faFlightId);

        // Wait for LLM summary to be generated (with retry logic)
        log.info("⏳ Waiting for LLM summary with retry logic (up to 45s)...");

        await()
                .atMost(Duration.ofSeconds(45))
                .pollInterval(Duration.ofSeconds(3))
                .untilAsserted(() -> {
                    try {
                        ResponseEntity<FlightSummaryResponse> summaryResponse = restTemplate.getForEntity(
                                EDGE_BASE_URL + "/api/v1/flight/" + testIdent + "/summary/" + faFlightId,
                                FlightSummaryResponse.class
                        );

                        assertThat(summaryResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
                        assertThat(summaryResponse.getBody()).isNotNull();
                        assertThat(summaryResponse.getBody().getSummaryText())
                                .isNotNull()
                                .contains("United Flight 999");

                        log.info("✅ LLM summary successfully generated after rate limit recovery");
                    } catch (RestClientException e) {
                        log.debug("Summary not ready yet (rate limit recovery in progress), retrying...");
                        throw e;
                    }
                });

        // Verify retry happened (OpenAI API should be called at least twice)
        verify(moreThanOrExactly(2), postRequestedFor(urlPathMatching("/v1/chat/completions")));
        long recoveryDelayMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - queuedAt);
        assertThat(recoveryDelayMs).isGreaterThanOrEqualTo(2_000L);
        log.info("✅ Verified: OpenAI API was retried after rate limit");

        log.info("🎉 TEST 5 COMPLETE: Rate limit recovery verified!");
    }

    // ===========================================
    // HELPER METHODS
    // ===========================================

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.Order(6)
    void persistsAndServesSha256EvidenceReceiptAcrossProxy() {
        var flightStub = com.github.tomakehurst.wiremock.client.WireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.get(
                                com.github.tomakehurst.wiremock.client.WireMock.urlMatching(".*/flights/EVD601"))
                        .atPriority(1)
                        .willReturn(com.github.tomakehurst.wiremock.client.WireMock.okJson("""
                                {
                                  "flights": [
                                    {
                                      "ident": "EVD601",
                                      "fa_flight_id": "EVD601-2026",
                                      "operator": "DAL",
                                      "status": "Delayed",
                                      "departure_delay": 12600,
                                      "arrival_delay": 12600,
                                      "origin": {
                                        "code": "JFK",
                                        "code_icao": "KJFK",
                                        "city": "New York",
                                        "name": "John F Kennedy Intl",
                                        "timezone": "America/New_York"
                                      },
                                      "destination": {
                                        "code": "LAX",
                                        "code_icao": "KLAX",
                                        "city": "Los Angeles",
                                        "name": "Los Angeles Intl",
                                        "timezone": "America/Los_Angeles"
                                      },
                                      "scheduled_out": "2026-12-18T12:00:00Z",
                                      "estimated_out": "2026-12-18T15:30:00Z"
                                    }
                                  ]
                                }
                                """)));
        var openAiStub = com.github.tomakehurst.wiremock.client.WireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(
                                com.github.tomakehurst.wiremock.client.WireMock.urlMatching(".*/chat/completions"))
                        .withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.containing("EVD601"))
                        .atPriority(1)
                        .willReturn(com.github.tomakehurst.wiremock.client.WireMock.okJson("""
                                {
                                  "id": "chatcmpl-evd601",
                                  "choices": [
                                    {
                                      "message": {
                                        "role": "assistant",
                                        "content": "{\\"headline\\":\\"EVD601 delayed 210 min (JFK to LAX)\\",\\"claims\\":[{\\"statement\\":\\"EVD601 departed JFK 210 minutes late.\\",\\"category\\":\\"STATUS\\",\\"citations\\":[\\"EV-FLT\\"]},{\\"statement\\":\\"Disruption rule engine recorded EV-RULE status.\\",\\"category\\":\\"RIGHTS\\",\\"citations\\":[\\"EV-RULE\\"]}],\\"plain_summary\\":\\"EVD601 from JFK to LAX is delayed 210 minutes.\\"}"
                                      }
                                    }
                                  ]
                                }
                                """)));
        try {
            FlightData candidate = findSingleCandidate("EVD601");
            assertThat(candidate.getFaFlightId()).isEqualTo("EVD601-2026");

            queueSelectedSummary("EVD601", candidate.getFaFlightId());

            org.awaitility.Awaitility.await()
                    .atMost(java.time.Duration.ofSeconds(30))
                    .pollInterval(java.time.Duration.ofMillis(500))
                    .ignoreExceptionsInstanceOf(RestClientException.class)
                    .untilAsserted(() -> {
                        ResponseEntity<com.airlinetracker.contracts.EvidenceReceipt> first = restTemplate.getForEntity(
                                EDGE_BASE_URL + "/api/v1/flight/EVD601/evidence/" + candidate.getFaFlightId(),
                                com.airlinetracker.contracts.EvidenceReceipt.class);
                        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
                        com.airlinetracker.contracts.EvidenceReceipt receipt = first.getBody();
                        assertThat(receipt).isNotNull();
                        assertThat(receipt.getHashAlgorithm()).isEqualTo("SHA-256");
                        assertThat(receipt.getEvidenceHash()).matches("^[0-9a-f]{64}$");
                        assertThat(receipt.getEd25519Signature()).isNotBlank();
                        assertThat(receipt.getPublicKeyPem()).contains("BEGIN PUBLIC KEY");
                        assertThat(receipt.getSequenceNo()).isEqualTo(1L);
                        assertThat(receipt.getRuleEvaluation()).isNotNull();
                        assertThat(receipt.getBrief()).isNotNull();

                        ResponseEntity<com.airlinetracker.contracts.ProvenanceVerificationResult> verified = restTemplate.postForEntity(
                                EDGE_BASE_URL + "/api/v1/provenance/verify",
                                receipt,
                                com.airlinetracker.contracts.ProvenanceVerificationResult.class);
                        assertThat(verified.getStatusCode()).isEqualTo(HttpStatus.OK);
                        assertThat(verified.getBody()).isNotNull();
                        assertThat(verified.getBody().isValid()).isTrue();
                        assertThat(verified.getBody().isSha256Matches()).isTrue();
                        assertThat(verified.getBody().isSignatureValid()).isTrue();

                        ResponseEntity<com.airlinetracker.contracts.EvidenceReceipt> second = restTemplate.getForEntity(
                                EDGE_BASE_URL + "/api/v1/flight/EVD601/evidence/" + candidate.getFaFlightId(),
                                com.airlinetracker.contracts.EvidenceReceipt.class);
                        assertThat(second.getBody()).isNotNull();
                        assertThat(second.getBody().getEvidenceHash()).isEqualTo(receipt.getEvidenceHash());
                    });
        } finally {
            com.github.tomakehurst.wiremock.client.WireMock.removeStub(flightStub);
            com.github.tomakehurst.wiremock.client.WireMock.removeStub(openAiStub);
        }
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.Order(7)
    void routesPermanentConsumerFailureToBrokerDeadLetterTopic() {
        var flightStub = com.github.tomakehurst.wiremock.client.WireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.get(
                                com.github.tomakehurst.wiremock.client.WireMock.urlMatching(".*/flights/DLT701"))
                        .atPriority(1)
                        .willReturn(com.github.tomakehurst.wiremock.client.WireMock.okJson("""
                                {
                                  "flights": [
                                    {
                                      "ident": "DLT701",
                                      "fa_flight_id": "DLT701-2026",
                                      "operator": "UAL",
                                      "status": "Delayed",
                                      "departure_delay": 3600,
                                      "origin": {
                                        "code": "ORD",
                                        "code_icao": "KORD",
                                        "city": "Chicago",
                                        "name": "O'Hare Intl",
                                        "timezone": "America/Chicago"
                                      },
                                      "destination": {
                                        "code": "DEN",
                                        "code_icao": "KDEN",
                                        "city": "Denver",
                                        "name": "Denver Intl",
                                        "timezone": "America/Denver"
                                      },
                                      "scheduled_out": "2026-12-18T14:00:00Z"
                                    }
                                  ]
                                }
                                """)));
        var badRequestStub = com.github.tomakehurst.wiremock.client.WireMock.stubFor(
                com.github.tomakehurst.wiremock.client.WireMock.post(
                                com.github.tomakehurst.wiremock.client.WireMock.urlMatching(".*/chat/completions"))
                        .withRequestBody(com.github.tomakehurst.wiremock.client.WireMock.containing("DLT701"))
                        .atPriority(1)
                        .willReturn(com.github.tomakehurst.wiremock.client.WireMock.aResponse()
                                .withStatus(400)
                                .withHeader("Content-Type", "application/json")
                                .withBody("{\"error\":{\"message\":\"Permanent invalid request for DLT test\"}}")));

        java.util.Properties consumerProps = new java.util.Properties();
        consumerProps.put(org.apache.kafka.clients.consumer.ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                setting("E2E_KAFKA_BOOTSTRAP", "localhost:29092"));
        consumerProps.put(org.apache.kafka.clients.consumer.ConsumerConfig.GROUP_ID_CONFIG,
                "e2e-dlt-verifier-" + java.util.UUID.randomUUID());
        consumerProps.put(org.apache.kafka.clients.consumer.ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        consumerProps.put(org.apache.kafka.clients.consumer.ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
                org.apache.kafka.common.serialization.StringDeserializer.class.getName());
        consumerProps.put(org.apache.kafka.clients.consumer.ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG,
                org.apache.kafka.common.serialization.StringDeserializer.class.getName());

        try (var consumer = new org.apache.kafka.clients.consumer.KafkaConsumer<String, String>(consumerProps)) {
            consumer.subscribe(List.of("flight-data-events.DLT"));
            FlightData candidate = findSingleCandidate("DLT701");
            queueSelectedSummary("DLT701", candidate.getFaFlightId());

            java.util.concurrent.atomic.AtomicBoolean foundDltRecord = new java.util.concurrent.atomic.AtomicBoolean(false);
            org.awaitility.Awaitility.await()
                    .atMost(java.time.Duration.ofSeconds(30))
                    .pollInterval(java.time.Duration.ofMillis(300))
                    .until(() -> {
                        var records = consumer.poll(java.time.Duration.ofMillis(400));
                        for (var record : records) {
                            if (record.value() != null && record.value().contains("DLT701")) {
                                foundDltRecord.set(true);
                                return true;
                            }
                        }
                        return foundDltRecord.get();
                    });
            assertThat(foundDltRecord.get()).isTrue();
        } finally {
            com.github.tomakehurst.wiremock.client.WireMock.removeStub(flightStub);
            com.github.tomakehurst.wiremock.client.WireMock.removeStub(badRequestStub);
        }
    }

    private FlightData findSingleCandidate(String ident) {
        ResponseEntity<List<FlightData>> response = restTemplate.exchange(
                EDGE_BASE_URL + "/api/v1/flight/" + ident + "/candidates",
                org.springframework.http.HttpMethod.GET,
                null,
                new ParameterizedTypeReference<List<FlightData>>() {}
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotNull().hasSize(1);
        return response.getBody().get(0);
    }

    private void queueSelectedSummary(String ident, String faFlightId) {
        ResponseEntity<Map> response = restTemplate.postForEntity(
                EDGE_BASE_URL + "/api/v1/flight/" + ident + "/instance/" + faFlightId + "/summary/retry",
                null,
                Map.class
        );
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(response.getBody()).containsEntry("fa_flight_id", faFlightId);
    }

    /**
     * Create mock FlightAware API JSON response
     */
    private String createFlightDataJson(String ident, String faFlightId) {
        return String.format("""
                {"flights": [{
                    "fa_flight_id": "%s",
                    "ident": "%s",
                    "status": "En-Route / In Flight",
                    "scheduled_out": "2023-03-15T12:00:00Z",
                    "actual_out": "2023-03-15T12:05:00Z",
                    "scheduled_in": "2023-03-15T18:30:00Z",
                    "origin": "KORD",
                    "destination": "KLAX",
                    "aircraft_type": "B738",
                    "latitude": 39.8,
                    "longitude": -98.6,
                    "altitude": 35000,
                    "groundspeed": 450
                }]}
                """, faFlightId, ident);
    }

    /**
     * Create mock OpenAI API JSON response
     */
    private String createOpenAIResponseJson(String ident) {
        String flightNumber = ident.substring(3); // Extract number part
        String rawBriefJson = String.format(
                """
                {"headline":"United Flight %s (%s) En Route","claims":[{"statement":"United Flight %s (%s) is currently En Route from KORD to KLAX.","category":"STATUS","citations":["EV-FLT"]}],"plain_summary":"United Flight %s (%s) is currently En Route from Chicago (KORD) to Los Angeles (KLAX).","airline_claimed_cause":"NONE","contradiction_verdict":"NO_AIRLINE_EXCUSE_SUPPLIED","traveler_decision_guidance":"Track live flight updates."}""",
                flightNumber, ident, flightNumber, ident, flightNumber, ident);
        String contentJson = rawBriefJson.replace("\\", "\\\\").replace("\"", "\\\"");
        return String.format("""
                {
                    "id": "chatcmpl-test",
                    "object": "chat.completion",
                    "created": %d,
                    "model": "gpt-6-luna",
                    "choices": [{
                        "index": 0,
                        "message": {
                            "role": "assistant",
                            "content": "%s"
                        },
                        "finish_reason": "stop"
                    }],
                    "usage": {
                        "prompt_tokens": 100,
                        "completion_tokens": 50,
                        "total_tokens": 150
                    }
                }
                """, Instant.now().getEpochSecond(), contentJson);
    }
}

