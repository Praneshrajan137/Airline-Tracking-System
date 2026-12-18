package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.WeatherObservation;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.util.Map;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

class AviationWeatherClientTest {
    private WireMockServer wireMock;
    private AviationWeatherClient client;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(0);
        wireMock.start();
        configureFor("localhost", wireMock.port());
        client = new AviationWeatherClient(
                WebClient.builder().baseUrl("http://localhost:" + wireMock.port()).build(),
                false,
                2);
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void parsesMetarJsonWithFractionsCeilingsAndUserAgent() {
        stubFor(get(urlPathEqualTo("/metar"))
                .withQueryParam("ids", equalTo("KORD,KJFK"))
                .withQueryParam("format", equalTo("json"))
                .withHeader("User-Agent", containing("AirlineTracker-FlightTruth"))
                .willReturn(okJson("""
                        [
                          {
                            "icaoId": "KORD",
                            "obsTime": 1734480000,
                            "rawOb": "KORD 180000Z 27012KT 10SM FEW250",
                            "wdir": 270,
                            "wspd": 12,
                            "wgst": null,
                            "visib": "10+",
                            "fltCat": "VFR",
                            "clouds": [{"cover": "FEW", "base": 25000}]
                          },
                          {
                            "icaoId": "KJFK",
                            "obsTime": 1734480000,
                            "rawOb": "KJFK 180000Z 04018G28KT 1 1/2SM -RA BR OVC008",
                            "wdir": 40,
                            "wspd": 18,
                            "wgst": 28,
                            "visib": "1 1/2",
                            "wxString": "-RA BR",
                            "fltCat": "IFR",
                            "clouds": [{"cover": "SCT", "base": 400}, {"cover": "OVC", "base": 800}]
                          }
                        ]
                        """)));

        Map<String, WeatherObservation> obs = client.getObservations("DAL400", "KORD", "KJFK");

        assertThat(obs).containsKeys("KORD", "KJFK");
        assertThat(obs.get("KORD").getFlightCategory()).isEqualTo("VFR");
        assertThat(obs.get("KORD").getVisibilityStatuteMi()).isEqualTo(10.0);
        assertThat(obs.get("KORD").getCeilingFt()).isNull();
        assertThat(obs.get("KORD").getCoverageStatus()).isEqualTo("METAR_AVAILABLE");

        assertThat(obs.get("KJFK").getFlightCategory()).isEqualTo("IFR");
        assertThat(obs.get("KJFK").getVisibilityStatuteMi()).isEqualTo(1.5);
        assertThat(obs.get("KJFK").getWindGustKt()).isEqualTo(28);
        assertThat(obs.get("KJFK").getCeilingFt()).isEqualTo(800);
        assertThat(obs.get("KJFK").getWxString()).isEqualTo("-RA BR");
    }

    @Test
    void enforcesMinuteBudgetAndReturnsUnavailableWhenUpstreamFails() {
        stubFor(get(urlPathEqualTo("/metar")).willReturn(aResponse().withStatus(503)));

        Map<String, WeatherObservation> first = client.getObservations("UAL123", "KORD", "KLAX");
        Map<String, WeatherObservation> second = client.getObservations("UAL123", "KORD", "KLAX");
        Map<String, WeatherObservation> thirdBlockedByBudget = client.getObservations("UAL123", "KORD", "KLAX");

        assertThat(first.get("KORD").getCoverageStatus()).isEqualTo("UNAVAILABLE");
        assertThat(second.get("KLAX").getCoverageStatus()).isEqualTo("UNAVAILABLE");
        assertThat(thirdBlockedByBudget.get("KORD").getCoverageStatus()).isEqualTo("UNAVAILABLE");
        verify(2, getRequestedFor(urlPathEqualTo("/metar")));
    }

    @Test
    void demoModeServesLocalFixturesWithoutExternalRequests() {
        AviationWeatherClient demoClient = new AviationWeatherClient("http://localhost:" + wireMock.port(), true, 60);

        Map<String, WeatherObservation> obs = demoClient.getObservations("DL400", "KATL", "KJFK");

        assertThat(obs.get("KJFK").getFlightCategory()).isEqualTo("MVFR");
        assertThat(obs.get("KJFK").getCoverageStatus()).isEqualTo("DEMO_FIXTURE");
        verify(0, getRequestedFor(urlPathEqualTo("/metar")));
    }
}
