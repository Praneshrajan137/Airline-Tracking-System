package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.WeatherObservation;
import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Instant;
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
                4);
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

        // Second identical query is served from the 15-minute cache
        client.getObservations("DAL400", "KORD", "KJFK");
        verify(1, getRequestedFor(urlPathEqualTo("/metar")));
    }

    @Test
    void selectsHistoricalStormInsideFlightWindowEvenIfCurrentSkiesAreVfr() {
        Instant now = Instant.now();
        long stormEpoch = now.minusSeconds(6 * 3600L).getEpochSecond();
        long clearEpoch = now.minusSeconds(1800L).getEpochSecond();
        Instant depScheduled = now.minusSeconds(6 * 3600L);
        Instant depActual = now.minusSeconds(5 * 3600L);

        stubFor(get(urlPathEqualTo("/metar"))
                .withQueryParam("hours", matching("\\d+"))
                .willReturn(okJson(String.format("""
                        [
                          {"icaoId":"KATL","obsTime":%d,"fltCat":"VFR","visib":"10+"},
                          {"icaoId":"KATL","obsTime":%d,"fltCat":"IFR","visib":"1 1/2","wxString":"TSRA","wgst":38,"clouds":[{"cover":"OVC","base":600}]},
                          {"icaoId":"KJFK","obsTime":%d,"fltCat":"VFR","visib":"10+"}
                        ]
                        """, clearEpoch, stormEpoch, clearEpoch))));

        var result = client.getObservationsForWindow(
                "DAL777", "KATL", "KJFK",
                depScheduled, depActual,
                now.minusSeconds(3600L), now.minusSeconds(1800L));

        WeatherObservation orig = result.selectedByAirport().get("KATL");
        assertThat(orig.getFlightCategory()).isEqualTo("IFR");
        assertThat(orig.getWxString()).isEqualTo("TSRA");
        assertThat(orig.getWindowAligned()).isTrue();
        assertThat(orig.getSelectionReason()).isEqualTo("FLIGHT_WINDOW_WORST");
        assertThat(result.anyWindowAligned()).isTrue();
    }

    @Test
    void marksOutsideWindowObservationsAsNotAligned() {
        Instant now = Instant.now();
        long currentEpoch = now.minusSeconds(600L).getEpochSecond();
        Instant oldDep = now.minusSeconds(14 * 3600L);

        stubFor(get(urlPathEqualTo("/metar")).willReturn(okJson(String.format("""
                [
                  {"icaoId":"KATL","obsTime":%d,"fltCat":"VFR","visib":"10+"},
                  {"icaoId":"KJFK","obsTime":%d,"fltCat":"VFR","visib":"10+"}
                ]
                """, currentEpoch, currentEpoch))));

        var result = client.getObservationsForWindow(
                "DAL777", "KATL", "KJFK",
                oldDep, oldDep.plusSeconds(3600),
                oldDep.plusSeconds(7200), oldDep.plusSeconds(10800));

        assertThat(result.selectedByAirport().get("KATL").getWindowAligned()).isFalse();
        assertThat(result.selectedByAirport().get("KATL").getSelectionReason()).isEqualTo("LATEST_ONLY_OUTSIDE_WINDOW");
        assertThat(result.anyWindowAligned()).isFalse();
    }

    @Test
    void enforcesMinuteBudgetAndReturnsUnavailableWhenUpstreamFails() {
        AviationWeatherClient tightClient = new AviationWeatherClient(
                WebClient.builder().baseUrl("http://localhost:" + wireMock.port()).build(),
                false,
                2);
        stubFor(get(urlPathEqualTo("/metar")).willReturn(aResponse().withStatus(503)));

        Map<String, WeatherObservation> first = tightClient.getObservations("UAL123", "KORD", "KLAX");
        Map<String, WeatherObservation> second = tightClient.getObservations("UAL123", "KORD", "KLAX");
        Map<String, WeatherObservation> thirdBlockedByBudget = tightClient.getObservations("UAL123", "KORD", "KLAX");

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
        assertThat(obs.get("KJFK").getWindowAligned()).isTrue();
        verify(0, getRequestedFor(urlPathEqualTo("/metar")));
    }

    @Test
    void parsesTafKnownHazardsAndCorridorIntersectingSigmets() {
        Instant dep = Instant.now().plusSeconds(3600L);
        stubFor(get(urlPathEqualTo("/taf"))
                .withQueryParam("ids", equalTo("KATL,KJFK"))
                .willReturn(okJson("""
                        [
                          {
                            "icaoId": "KJFK",
                            "issueTime": "%s",
                            "validTimeFrom": "%s",
                            "validTimeTo": "%s",
                            "rawTAF": "TAF KJFK 180530Z 1806/1906 04020G32KT 1SM +TSRA OVC005",
                            "fcsts": [{"wxString": "+TSRA", "visib": "1", "clouds": [{"cover": "OVC", "base": 500}]}]
                          }
                        ]
                        """.formatted(
                                dep.minusSeconds(8 * 3600L),
                                dep.minusSeconds(7 * 3600L),
                                dep.plusSeconds(12 * 3600L)))));
        stubFor(get(urlPathEqualTo("/sigmet"))
                .willReturn(okJson("""
                        [
                          {
                            "icaoId": "KZDC",
                            "hazard": "CONVECTIVE",
                            "validTimeFrom": "%s",
                            "validTimeTo": "%s",
                            "rawAirSigmet": "CONVECTIVE SIGMET 42E VA NC",
                            "coords": [{"lat": 37.5, "lon": -78.0}, {"lat": 38.0, "lon": -77.5}]
                          },
                          {
                            "icaoId": "KZSE",
                            "hazard": "TURB",
                            "validTimeFrom": "%s",
                            "validTimeTo": "%s",
                            "rawAirSigmet": "SIGMET PACIFIC NW",
                            "coords": [{"lat": 47.4, "lon": -122.3}]
                          }
                        ]
                        """.formatted(
                                dep.minusSeconds(3600L), dep.plusSeconds(3 * 3600L),
                                dep.minusSeconds(3600L), dep.plusSeconds(3 * 3600L)))));

        var hazards = client.getForecastAndEnrouteHazards("DAL777", "KATL", "KJFK", dep);

        assertThat(hazards).hasSize(2);
        assertThat(hazards.get(0).getHazardType()).isEqualTo("TAF_CONVECTIVE");
        assertThat(hazards.get(0).getAreaOrAirport()).isEqualTo("KJFK");
        assertThat(hazards.get(1).getHazardType()).isEqualTo("SIGMET");
        assertThat(hazards.get(1).getPhenomenon()).isEqualTo("CONVECTIVE");
    }

    @Test
    void refusesLiveTafAndSigmetForFlightsMoreThanSixHoursInThePast() {
        Instant oldFlight = Instant.now().minusSeconds(12 * 3600L);
        var hazards = client.getForecastAndEnrouteHazards("DAL777", "KATL", "KJFK", oldFlight);
        assertThat(hazards).hasSize(1);
        assertThat(hazards.get(0).getHazardType()).isEqualTo("HISTORICAL_HAZARD_UNAVAILABLE");
        verify(0, getRequestedFor(urlPathEqualTo("/taf")));
        verify(0, getRequestedFor(urlPathEqualTo("/sigmet")));
    }
}
