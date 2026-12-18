package com.airlinetracker.flightdata.controller;

import com.airlinetracker.flightdata.config.EdgeSecurityConfig;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(SummaryEdgeProxyController.class)
@Import({EdgeSecurityConfig.class, SummaryEdgeProxyControllerTest.CacheConfig.class})
@TestPropertySource(properties = "edge.rate-limit.enabled=false")
class SummaryEdgeProxyControllerTest {

    private static WireMockServer wireMock;

    @TestConfiguration
    static class CacheConfig {
        @Bean
        CacheManager cacheManager() {
            return new ConcurrentMapCacheManager("flight-candidates", "flight-candidates-stale", "weather-metar", "nas-status");
        }
    }

    @Autowired
    private MockMvc mockMvc;

    @BeforeAll
    static void startWireMock() {
        wireMock = new WireMockServer(0);
        wireMock.start();
    }

    @AfterAll
    static void stopWireMock() {
        if (wireMock != null) {
            wireMock.stop();
        }
    }

    @DynamicPropertySource
    static void registerUpstreamUrl(DynamicPropertyRegistry registry) {
        registry.add("summary.service.base-url", () -> "http://localhost:" + wireMock.port());
    }

    @BeforeEach
    void resetStubs() {
        wireMock.resetAll();
    }

    @Test
    void proxiesInstanceSummaryAndUpstreamErrors() throws Exception {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/v1/flight/DAL777/summary/DAL777-2026"))
                .willReturn(okJson("{\"ident\":\"DAL777\",\"fa_flight_id\":\"DAL777-2026\",\"summary\":\"Delayed 210 minutes.\"}")));

        mockMvc.perform(get("/api/v1/flight/DAL777/summary/DAL777-2026"))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.fa_flight_id").value("DAL777-2026"))
                .andExpect(jsonPath("$.summary").value("Delayed 210 minutes."));

        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/v1/flight/DAL777/summary/MISSING"))
                .willReturn(aResponse().withStatus(404).withHeader("Content-Type", "application/json")
                        .withBody("{\"error\":\"Summary not found\"}")));

        mockMvc.perform(get("/api/v1/flight/DAL777/summary/MISSING"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("Summary not found"));
    }

    @Test
    void proxiesEvidenceReceiptJson() throws Exception {
        String receiptJson = """
                {
                  "ident": "DAL777",
                  "fa_flight_id": "DAL777-2026",
                  "evidence_hash": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                  "hash_algorithm": "SHA-256"
                }
                """;
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/v1/flight/DAL777/evidence/DAL777-2026"))
                .willReturn(okJson(receiptJson)));

        mockMvc.perform(get("/api/v1/flight/DAL777/evidence/DAL777-2026"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evidence_hash").value("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"))
                .andExpect(jsonPath("$.hash_algorithm").value("SHA-256"));
    }

    @Test
    void proxiesEvidenceSseStream() throws Exception {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/v1/flight/DAL777/evidence/DAL777-2026/stream"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", MediaType.TEXT_EVENT_STREAM_VALUE)
                        .withBody("event: evidence-ready\ndata: {\"ident\":\"DAL777\",\"evidence_hash\":\"abc123\"}\n\n")));

        MvcResult mvcResult = mockMvc.perform(get("/api/v1/flight/DAL777/evidence/DAL777-2026/stream"))
                .andExpect(request().asyncStarted())
                .andReturn();

        mockMvc.perform(asyncDispatch(mvcResult))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(content().string(containsString("event: evidence-ready")))
                .andExpect(content().string(containsString("\"evidence_hash\":\"abc123\"")));
    }

    @Test
    void returns503WhenSummaryUpstreamIsUnreachable() throws Exception {
        WireMockServer deadServer = new WireMockServer(0);
        deadServer.start();
        int closedPort = deadServer.port();
        deadServer.stop();

        MockMvc isolatedMvc = MockMvcBuilders
                .standaloneSetup(new SummaryEdgeProxyController("http://localhost:" + closedPort))
                .build();

        isolatedMvc.perform(get("/api/v1/flight/DAL777/evidence/DAL777-2026"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.status").value(503))
                .andExpect(jsonPath("$.error").value("Summary service unavailable"));
    }

    @Test
    void forwardsAfterSeqQueryParamForExcuseAuditUpdates() throws Exception {
        wireMock.stubFor(WireMock.get(urlPathEqualTo("/api/v1/flight/DAL777/summary/DAL777-2026"))
                .withQueryParam("afterSeq", WireMock.equalTo("1"))
                .willReturn(okJson("{\"ident\":\"DAL777\",\"fa_flight_id\":\"DAL777-2026\",\"summary\":\"Updated seq 2.\"}")));

        mockMvc.perform(get("/api/v1/flight/DAL777/summary/DAL777-2026").param("afterSeq", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value("Updated seq 2."));
    }
}
