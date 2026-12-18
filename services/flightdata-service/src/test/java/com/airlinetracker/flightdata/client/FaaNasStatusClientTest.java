package com.airlinetracker.flightdata.client;

import com.github.tomakehurst.wiremock.WireMockServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static org.assertj.core.api.Assertions.assertThat;

class FaaNasStatusClientTest {
    private WireMockServer wireMock;
    private FaaNasStatusClient client;

    @BeforeEach
    void setUp() {
        wireMock = new WireMockServer(0);
        wireMock.start();
        configureFor("localhost", wireMock.port());
        client = new FaaNasStatusClient(
                WebClient.builder().baseUrl("http://localhost:" + wireMock.port()).build(),
                false);
    }

    @AfterEach
    void tearDown() {
        wireMock.stop();
    }

    @Test
    void parsesGroundDelayAndGroundStopProgramsFromXml() {
        stubFor(get(urlEqualTo("/airport-status-information")).willReturn(okXml("""
                <AIRPORT_STATUS_INFORMATION>
                  <Update_Time>Fri Dec 18 00:06:34 2026 GMT</Update_Time>
                  <Delay_type>
                    <Name>Ground Delay Programs</Name>
                    <Ground_Delay_List>
                      <Ground_Delay>
                        <ARPT>SFO</ARPT>
                        <Reason>low ceilings</Reason>
                        <Avg>39 minutes</Avg>
                        <Max>1 hour and 40 minutes</Max>
                      </Ground_Delay>
                    </Ground_Delay_List>
                  </Delay_type>
                  <Delay_type>
                    <Name>Ground Stop Programs</Name>
                    <Ground_Stop_List>
                      <Program>
                        <ARPT>ORD</ARPT>
                        <Reason>thunderstorms</Reason>
                        <End_Time>7:45 pm CST</End_Time>
                      </Program>
                    </Ground_Stop_List>
                  </Delay_type>
                </AIRPORT_STATUS_INFORMATION>
                """)));

        var result = client.checkAirports("UAL123", "KORD", "KSFO");

        assertThat(result.coverageStatus()).isEqualTo("US_FAA_COVERED");
        assertThat(result.matchingPrograms()).hasSize(2);
        assertThat(result.matchingPrograms().get(0).getAirportCode()).isEqualTo("SFO");
        assertThat(result.matchingPrograms().get(0).getAvgDelayMinutes()).isEqualTo(39);
        assertThat(result.matchingPrograms().get(0).getMaxDelayMinutes()).isEqualTo(100);
        assertThat(result.matchingPrograms().get(1).getAirportCode()).isEqualTo("ORD");
        assertThat(result.matchingPrograms().get(1).getProgramType()).isEqualTo("GROUND_STOP");
    }

    @Test
    void marksInternationalRoutesAsNonUsWithoutCallingFaaFeed() {
        var result = client.checkAirports("BA999", "EGLL", "LFPG");

        assertThat(result.coverageStatus()).isEqualTo("NON_US_NO_FAA_FEED");
        assertThat(result.matchingPrograms()).isEmpty();
        verify(0, getRequestedFor(urlEqualTo("/airport-status-information")));
    }

    @Test
    void rejectsXmlDoctypeEntitiesAndFailsGracefully() {
        stubFor(get(urlEqualTo("/airport-status-information")).willReturn(ok("""
                <?xml version="1.0"?>
                <!DOCTYPE foo [ <!ENTITY xxe SYSTEM "file:///etc/passwd"> ]>
                <AIRPORT_STATUS_INFORMATION><Reason>&xxe;</Reason></AIRPORT_STATUS_INFORMATION>
                """)));

        var result = client.checkAirports("UAL123", "KORD", "KLAX");

        assertThat(result.coverageStatus()).isEqualTo("FAA_FEED_UNAVAILABLE");
        assertThat(result.matchingPrograms()).isEmpty();
    }
}
