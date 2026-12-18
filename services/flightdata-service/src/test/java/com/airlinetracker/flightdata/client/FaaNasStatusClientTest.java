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
    void parsesGroundDelayGroundStopVariantsAndCachesSnapshot() {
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
                      <Ground_Stop>
                        <ARPT>OGG</ARPT>
                        <Reason>runway congestion</Reason>
                        <End>10:15 am HST</End>
                      </Ground_Stop>
                    </Ground_Stop_List>
                  </Delay_type>
                </AIRPORT_STATUS_INFORMATION>
                """)));

        var result = client.checkAirports("HAL123", "PHOG", "KSFO");

        assertThat(result.coverageStatus()).isEqualTo("US_FAA_COVERED");
        assertThat(result.matchingPrograms()).hasSize(2);
        assertThat(result.matchingPrograms().get(0).getAirportCode()).isEqualTo("SFO");
        assertThat(result.matchingPrograms().get(0).getCommercialImpact()).isTrue();
        assertThat(result.matchingPrograms().get(1).getAirportCode()).isEqualTo("OGG");
        assertThat(result.matchingPrograms().get(1).getProgramType()).isEqualTo("GROUND_STOP");
        assertThat(result.matchingPrograms().get(1).getEffectiveWindow()).isEqualTo("10:15 am HST");

        // Verify 5-minute TTL cache prevents repeated network calls
        client.checkAirports("HAL123", "PHOG", "KSFO");
        verify(1, getRequestedFor(urlEqualTo("/airport-status-information")));
    }

    @Test
    void classifiesStandingGaAndVtolNotamsAsNonCommercial() {
        stubFor(get(urlEqualTo("/airport-status-information")).willReturn(okXml("""
                <AIRPORT_STATUS_INFORMATION>
                  <Delay_type>
                    <Name>Airport Closures</Name>
                    <Airport_Closure_List>
                      <Airport>
                        <ARPT>LAX</ARPT>
                        <Reason>!LAX 05/277 LAX AD AP CLSD TO NON SKED TRANSIENT GA ACFT EXC 24HR PPR</Reason>
                        <Start>May 27 at 18:26 UTC.</Start>
                        <Reopen>May 28 at 16:00 UTC.</Reopen>
                      </Airport>
                      <Airport>
                        <ARPT>HNL</ARPT>
                        <Reason>!HNL 11/427 HNL AD AP CLSD TO V-22 VTOL</Reason>
                        <Start>Nov 26 at 12:48 UTC.</Start>
                        <Reopen>Dec 29 at 18:00 UTC.</Reopen>
                      </Airport>
                      <Airport>
                        <ARPT>PNS</ARPT>
                        <Reason>!PNS 12/035 PNS AD AP CLSD EXC HEL OPS</Reason>
                        <Start>Dec 18 at 06:00 UTC.</Start>
                        <Reopen>Dec 18 at 11:00 UTC.</Reopen>
                      </Airport>
                    </Airport_Closure_List>
                  </Delay_type>
                </AIRPORT_STATUS_INFORMATION>
                """)));

        var laxHnl = client.checkAirports("DAL777", "KLAX", "PHNL");
        assertThat(laxHnl.matchingPrograms()).hasSize(2);
        assertThat(laxHnl.matchingPrograms()).allMatch(p -> Boolean.FALSE.equals(p.getCommercialImpact()));
        assertThat(laxHnl.matchingPrograms()).allMatch(p -> "NON_COMMERCIAL_NOTAM".equals(p.getClassification()));

        var pns = client.checkAirports("DAL10", "KPNS", "KATL");
        assertThat(pns.matchingPrograms()).hasSize(1);
        assertThat(pns.matchingPrograms().get(0).getCommercialImpact()).isTrue();
        assertThat(pns.matchingPrograms().get(0).getClassification()).isEqualTo("COMMERCIAL_CLOSURE");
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
