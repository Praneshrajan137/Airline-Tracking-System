package com.airlinetracker.flightdata.controller;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.flightdata.config.EdgeSecurityConfig;
import com.airlinetracker.flightdata.service.FlightDataService;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ProvenanceEdgeController.class)
@Import({EdgeSecurityConfig.class, ProvenanceEdgeControllerTest.CacheConfig.class})
@TestPropertySource(properties = {"edge.rate-limit.enabled=false", "demo.enabled=true"})
class ProvenanceEdgeControllerTest {

    private static WireMockServer wireMock;

    @TestConfiguration
    static class CacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("flight-candidates", "flight-candidates-stale");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private FlightDataService flightDataService;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(0);
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) wireMock.stop();
    }

    @DynamicPropertySource
    static void registerUpstreamUrl(DynamicPropertyRegistry registry) {
        registry.add("summary.service.base-url", () -> "http://localhost:" + wireMock.port());
    }

    @BeforeEach
    void reset() {
        wireMock.resetAll();
    }

    @Test
    void runsDirectAuditWithoutFlightAwareKeysAndProxiesVerification() throws Exception {
        when(flightDataService.buildTelemetryEvent(any(FlightData.class), eq("Delayed due to weather at JFK")))
                .thenAnswer(inv -> DisruptionTelemetryEvent.builder()
                        .flight(inv.getArgument(0))
                        .airlineNoticeText(inv.getArgument(1))
                        .build());

        wireMock.stubFor(WireMock.post(urlPathEqualTo("/api/v1/audit/direct"))
                .willReturn(okJson("{\"ident\":\"DAL777\",\"evidence_hash\":\"abc\",\"ed25519_signature\":\"sig1\"}")));

        mockMvc.perform(post("/api/v1/audit/direct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "ident": "DAL777",
                                  "origin": "LAX",
                                  "destination": "JFK",
                                  "scheduled_out": "2026-12-18T10:00:00Z",
                                  "actual_out": "2026-12-18T13:30:00Z",
                                  "airline_notice": "Delayed due to weather at JFK"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ident").value("DAL777"))
                .andExpect(jsonPath("$.ed25519_signature").value("sig1"));

        wireMock.verify(postRequestedFor(urlPathEqualTo("/api/v1/audit/direct"))
                .withRequestBody(WireMock.containing("KLAX"))
                .withRequestBody(WireMock.containing("KJFK")));

        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/v1/provenance/public-key"))
                .willReturn(okJson("{\"algorithm\":\"Ed25519\",\"signer_key_id\":\"ed25519-test\"}")));

        mockMvc.perform(get("/api/v1/provenance/public-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.algorithm").value("Ed25519"));
    }

    @Test
    void corroboratesB2bClaimsAndEnforcesApiKeyWhenConfigured() throws Exception {
        when(flightDataService.buildTelemetryEvent(any(FlightData.class), eq("Delayed due to weather at JFK")))
                .thenAnswer(inv -> DisruptionTelemetryEvent.builder()
                        .flight(inv.getArgument(0))
                        .airlineNoticeText(inv.getArgument(1))
                        .build());

        wireMock.stubFor(WireMock.post(urlPathEqualTo("/api/v1/audit/direct"))
                .willReturn(okJson("""
                        {
                          "ident":"DAL777",
                          "fa_flight_id":"DAL777-DIRECT-1",
                          "evidence_hash":"abcd1234",
                          "ed25519_signature":"sig-b2b",
                          "signer_key_id":"ed25519-test",
                          "telemetry":{
                            "coverage_flags":{"faa_nas_coverage":"US_FAA_ARCHIVED_VERIFIED","temporal_alignment":"FLIGHT_WINDOW_MATCHED"}
                          },
                          "rule_evaluation":{
                            "corroboration_status":"LOCAL_WX_CLEAR_NO_NAS",
                            "excuse_consistency_signal":"EXCUSE_UNCORROBORATED_LOCAL_CLEAR",
                            "parsed_excuse_category":"WEATHER",
                            "peer_traffic_signal":"NORMAL_TRAFFIC_OPERATING",
                            "known_hazard_signal":"NO_KNOWN_FORECAST_HAZARD",
                            "eu261_signal":"NOT_TRIGGERED",
                            "us_dot_signal":"REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY"
                          }
                        }
                        """)));

        mockMvc.perform(post("/api/v1/corroborate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "claim_reference_id": "CLM-2026-991",
                                  "ident": "DAL777",
                                  "origin": "LAX",
                                  "destination": "JFK",
                                  "scheduled_out": "2026-12-18T10:00:00Z",
                                  "actual_out": "2026-12-18T13:30:00Z",
                                  "airline_notice": "Delayed due to weather at JFK"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.claim_reference_id").value("CLM-2026-991"))
                .andExpect(jsonPath("$.corroboration_status").value("LOCAL_WX_CLEAR_NO_NAS"))
                .andExpect(jsonPath("$.peer_traffic_signal").value("NORMAL_TRAFFIC_OPERATING"))
                .andExpect(jsonPath("$.ed25519_signature").value("sig-b2b"));

        // Verify constant-time B2B API key enforcement when configured
        var securedController = new ProvenanceEdgeController(
                flightDataService, "http://localhost:" + wireMock.port(), true, "secret-b2b-key");
        var isolatedMvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(securedController).build();
        isolatedMvc.perform(post("/api/v1/corroborate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ident\":\"DAL777\",\"origin\":\"LAX\",\"destination\":\"JFK\"}"))
                .andExpect(status().isUnauthorized());
        isolatedMvc.perform(post("/api/v1/corroborate")
                        .header("X-FlightTruth-B2B-Key", "secret-b2b-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ident\":\"DAL777\",\"origin\":\"LAX\",\"destination\":\"JFK\",\"airline_notice\":\"Delayed due to weather at JFK\"}"))
                .andExpect(status().isOk());

        // Verify fail-closed 503 when requireB2bApiKey=true and key is blank (production guard)
        var unconfiguredProdController = new ProvenanceEdgeController(
                flightDataService, "http://localhost:" + wireMock.port(), false, "", true);
        var prodMvc = org.springframework.test.web.servlet.setup.MockMvcBuilders
                .standaloneSetup(unconfiguredProdController).build();
        prodMvc.perform(post("/api/v1/corroborate")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ident\":\"DAL777\",\"origin\":\"LAX\",\"destination\":\"JFK\"}"))
                .andExpect(status().isServiceUnavailable());
    }
}
