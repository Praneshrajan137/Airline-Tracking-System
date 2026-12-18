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
}
