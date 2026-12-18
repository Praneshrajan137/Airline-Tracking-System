package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.PeerTrafficCohort;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

class AdsbLolTrafficClientTest {
    private WireMockServer wireMock;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(0);
        wireMock.start();
        configureFor("localhost", wireMock.port());
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void queriesAdsbLolWithOdblAttributionCachesAndScoresOnlyWhenBaselinePresent() {
        stubFor(get(urlPathMatching("/v2/point/.*"))
                .willReturn(okJson("""
                        {
                          "now": 1797600000,
                          "ac": [
                            {"hex": "a1", "flight": "DAL777 "},
                            {"hex": "a2", "flight": "UAL402 "},
                            {"hex": "a3", "flight": "AAL188 ", "alt_baro": 3200},
                            {"hex": "a4", "flight": "SWA219 ", "alt_baro": "ground"},
                            {"hex": "a5", "flight": "JBU999 ", "alt_baro": 35000}
                          ]
                        }
                        """)));

        String baseUrl = "http://localhost:" + wireMock.port();
        Instant now = Instant.now();

        // Without calibrated baseline, MUST return UNSCORED_NO_AIRPORT_BASELINE (never false normalcy)
        AdsbLolTrafficClient unscoredClient = new AdsbLolTrafficClient(
                WebClient.builder().baseUrl(baseUrl).build(), true, false, 20, Map.of());
        PeerTrafficCohort unscored = unscoredClient.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", now.minusSeconds(300), now, null, null);
        assertThat(unscored.getCohortSignal()).isEqualTo("UNSCORED_NO_AIRPORT_BASELINE");
        assertThat(unscored.getDataLicense()).isEqualTo("ODbL-1.0");
        assertThat(unscored.getOriginDeparturesObserved()).isEqualTo(3); // excludes DAL777

        // Repeat within 5m hits cache
        unscoredClient.fetchPeerCohort("DAL777", "KATL", "KJFK", now.minusSeconds(300), now, null, null);
        verify(2, getRequestedFor(urlPathMatching("/v2/point/.*"))); // 1 origin + 1 dest

        // With empirical baseline p10=4, 3 observed -> REDUCED_TRAFFIC_OBSERVED; p10=2 -> NORMAL_TRAFFIC_OPERATING
        int utcHour = now.atZone(ZoneOffset.UTC).getHour();
        AdsbLolTrafficClient scoredClient = new AdsbLolTrafficClient(
                WebClient.builder().baseUrl(baseUrl).build(), true, false, 20,
                Map.of("KATL|" + utcHour, 4));
        PeerTrafficCohort reduced = scoredClient.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", now.minusSeconds(300), now, null, null);
        assertThat(reduced.getCohortSignal()).isEqualTo("REDUCED_TRAFFIC_OBSERVED");
        assertThat(reduced.getBaselineP10Movements()).isEqualTo(4);
    }

    @Test
    void returnsOutOfRangeForPastFlightsAndDegradesOn429() {
        String baseUrl = "http://localhost:" + wireMock.port();
        AdsbLolTrafficClient client = new AdsbLolTrafficClient(
                WebClient.builder().baseUrl(baseUrl).build(), true, false, 20, Map.of());

        Instant sixHoursAgo = Instant.now().minusSeconds(6 * 3600L);
        PeerTrafficCohort past = client.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", sixHoursAgo, sixHoursAgo.plusSeconds(1800), null, null);
        assertThat(past.getCohortSignal()).isEqualTo("OUT_OF_RANGE");
        verify(0, getRequestedFor(urlPathMatching("/v2/point/.*")));

        stubFor(get(urlPathMatching("/v2/point/.*")).willReturn(aResponse().withStatus(429)));
        Instant now = Instant.now();
        PeerTrafficCohort limited = client.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", now.minusSeconds(120), now, null, null);
        assertThat(limited.getCohortSignal()).isEqualTo("UNAVAILABLE");
    }
}
