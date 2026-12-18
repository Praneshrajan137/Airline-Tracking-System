package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.PeerTrafficCohort;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Instant;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

class OpenSkyTrafficClientTest {
    private WireMockServer wireMock;
    private OpenSkyTrafficClient client;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(0);
        wireMock.start();
        configureFor("localhost", wireMock.port());
        String baseUrl = "http://localhost:" + wireMock.port();
        client = new OpenSkyTrafficClient(
                WebClient.builder().baseUrl(baseUrl).build(),
                WebClient.builder().baseUrl(baseUrl + "/token").build(),
                "", "", true, false, 10);
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void fetchesPeerDeparturesAndArrivalsUsingOAuthAndCachesWindow() {
        String baseUrl = "http://localhost:" + wireMock.port();
        OpenSkyTrafficClient oauthClient = new OpenSkyTrafficClient(
                WebClient.builder().baseUrl(baseUrl).build(),
                WebClient.builder().baseUrl(baseUrl + "/token").build(),
                "client-id-1", "secret-1", true, false, 10);

        stubFor(post(urlEqualTo("/token"))
                .willReturn(okJson("{\"access_token\":\"tok-123\",\"expires_in\":300}")));
        stubFor(get(urlPathEqualTo("/flights/departure"))
                .withQueryParam("airport", equalTo("KATL"))
                .withHeader("Authorization", equalTo("Bearer tok-123"))
                .willReturn(okJson("""
                        [
                          {"callsign":"DAL777 ","icao24":"a1"},
                          {"callsign":"UAL402 ","icao24":"a2"},
                          {"callsign":"AAL188 ","icao24":"a3"},
                          {"callsign":"JBU512 ","icao24":"a4"},
                          {"callsign":"SWA219 ","icao24":"a5"},
                          {"callsign":"FFT301 ","icao24":"a6"}
                        ]
                        """)));
        stubFor(get(urlPathEqualTo("/flights/arrival"))
                .withQueryParam("airport", equalTo("KJFK"))
                .willReturn(okJson("""
                        [
                          {"callsign":"BAW178 ","icao24":"b1"},
                          {"callsign":"AFR008 ","icao24":"b2"}
                        ]
                        """)));

        Instant dep = Instant.now().minusSeconds(3 * 3600L);
        Instant arr = Instant.now().minusSeconds(3600L);

        PeerTrafficCohort cohort = oauthClient.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", dep, dep.plusSeconds(1800), arr, arr.plusSeconds(600));

        assertThat(cohort.getCohortSignal()).isEqualTo("UNSCORED_NO_AIRPORT_BASELINE");
        assertThat(cohort.getDataLicense()).isEqualTo("LICENSE-ATTESTED-OPENSKY");
        assertThat(cohort.getOriginDeparturesObserved()).isEqualTo(5); // excludes DAL777 itself
        assertThat(cohort.getDestinationArrivalsObserved()).isEqualTo(2);
        assertThat(cohort.getSampleCallsigns()).contains("UAL402", "BAW178");

        // Second lookup uses 30m window cache
        oauthClient.fetchPeerCohort("DAL777", "KATL", "KJFK", dep, dep.plusSeconds(1800), arr, arr.plusSeconds(600));
        verify(1, postRequestedFor(urlEqualTo("/token")));
        verify(1, getRequestedFor(urlPathEqualTo("/flights/departure")));
    }

    @Test
    void blocksLiveOpenSkyCallsWhenLicenseAttestationIsMissing() {
        String baseUrl = "http://localhost:" + wireMock.port();
        OpenSkyTrafficClient unattested = new OpenSkyTrafficClient(
                WebClient.builder().baseUrl(baseUrl).build(),
                WebClient.builder().baseUrl(baseUrl + "/token").build(),
                "id", "secret", true, false, false, 10);
        Instant dep = Instant.now().minusSeconds(3 * 3600L);
        PeerTrafficCohort cohort = unattested.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", dep, dep.plusSeconds(1800), dep.plusSeconds(7200), null);
        assertThat(cohort.getCohortSignal()).isEqualTo("DISABLED_LICENSE_REQUIRED");
        verify(0, postRequestedFor(urlEqualTo("/token")));
        verify(0, getRequestedFor(urlPathEqualTo("/flights/departure")));
    }

    @Test
    void returnsOutOfRangeForFutureFlightsAndDegradesGracefullyOn429() {
        Instant future = Instant.now().plusSeconds(3600L);
        PeerTrafficCohort futureCohort = client.fetchPeerCohort(
                "UAL123", "KORD", "KLAX", future, null, future.plusSeconds(14400), null);
        assertThat(futureCohort.getCohortSignal()).isEqualTo("OUT_OF_RANGE");
        verify(0, getRequestedFor(urlPathEqualTo("/flights/departure")));

        stubFor(get(urlPathEqualTo("/flights/departure")).willReturn(aResponse().withStatus(429)));
        stubFor(get(urlPathEqualTo("/flights/arrival")).willReturn(aResponse().withStatus(429)));
        Instant past = Instant.now().minusSeconds(7200L);
        PeerTrafficCohort rateLimited = client.fetchPeerCohort(
                "DAL777", "KATL", "KJFK", past, past.plusSeconds(1800), past.plusSeconds(3600), null);
        assertThat(rateLimited.getCohortSignal()).isEqualTo("UNAVAILABLE");
    }
}
