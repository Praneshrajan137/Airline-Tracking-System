package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class DisruptionRuleEngineTest {
    private final DisruptionRuleEngine engine = new DisruptionRuleEngine();

    @Test
    void detectsClearLocalWeatherWithUsFaaCoverageAndIgnoresStandingGaNotams() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        NasDelayProgram nonCommercialLax = NasDelayProgram.builder()
                .airportCode("LAX")
                .programType("AIRPORT_CLOSURE")
                .reason("!LAX AD AP CLSD TO NON SKED TRANSIENT GA ACFT")
                .commercialImpact(false)
                .classification("NON_COMMERCIAL_NOTAM")
                .build();

        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-1")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KLAX")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(210 * 60L))
                        .scheduledIn(base.plusSeconds(120 * 60L))
                        .actualIn(base.plusSeconds(330 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KLAX").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .nasPrograms(List.of(nonCommercialLax))
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage("US_FAA_COVERED")
                        .weatherCoverage("METAR_AVAILABLE")
                        .temporalAlignment("FLIGHT_WINDOW_MATCHED")
                        .build())
                .airlineNoticeText("Delta regrets flight DAL777 was delayed due to severe weather at JFK.")
                .build();

        RuleEvaluation eval = engine.evaluate(event);

        assertThat(eval.getDepartureDelayMinutes()).isEqualTo(210L);
        assertThat(eval.getArrivalDelayMinutes()).isEqualTo(210L);
        assertThat(eval.getCorroborationStatus()).isEqualTo("LOCAL_WX_CLEAR_NO_NAS");
        assertThat(eval.getEu261Signal()).isEqualTo("NOT_TRIGGERED");
        assertThat(eval.getUsDotSignal()).isEqualTo("REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY");
        assertThat(eval.getRebookingForfeitureWarning()).contains("decline alternative rebooking");
        assertThat(eval.getExcuseConsistencySignal()).isEqualTo("EXCUSE_UNCORROBORATED_LOCAL_CLEAR");
        assertThat(eval.getCoverageCaveat()).contains("en-route");
    }

    @Test
    void detectsActiveNasOrIfrWeatherAsCorroboratedConstraint() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("UAL100-1")
                        .ident("UAL100")
                        .status("Delayed")
                        .origin("KORD")
                        .destination("KSFO")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(65 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KORD").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KSFO").flightCategory("IFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .nasPrograms(List.of(NasDelayProgram.builder()
                        .airportCode("SFO").programType("GROUND_DELAY").reason("low ceilings")
                        .avgDelayMinutes(39).commercialImpact(true).build()))
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("US_FAA_COVERED").weatherCoverage("METAR_AVAILABLE").build())
                .build();

        RuleEvaluation eval = engine.evaluate(event);

        assertThat(eval.getCorroborationStatus()).isEqualTo("NAS_OR_SEVERE_WX_PRESENT");
        assertThat(eval.getUsDotSignal()).isEqualTo("NOT_TRIGGERED");
    }

    @Test
    void emitsInconclusiveWhenCurrentMetarIsOutsideFlightWindow() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("UAL200-1")
                        .ident("UAL200")
                        .status("Delayed")
                        .origin("KORD")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(120 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KORD").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(false).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(false).build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage("US_FAA_COVERED")
                        .weatherCoverage("METAR_AVAILABLE")
                        .temporalAlignment("CURRENT_ONLY_CAVEAT")
                        .build())
                .build();

        RuleEvaluation eval = engine.evaluate(event);

        assertThat(eval.getCorroborationStatus()).isEqualTo("INCONCLUSIVE_COVERAGE");
        assertThat(eval.getCoverageCaveat()).contains("outside the historical flight window");
    }

    @Test
    void enforcesEu261BoundaryAcrossGlobalCatalogRoutes() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent justBelow = euOutboundFlight("BA179", "EGLL", "KJFK", base, 179);
        DisruptionTelemetryEvent atThreshold = euOutboundFlight("BA180", "EGLL", "KJFK", base, 180);
        DisruptionTelemetryEvent zurichLondon = euOutboundFlight("LX318", "LSZH", "EGLL", base, 195);

        RuleEvaluation belowEval = engine.evaluate(justBelow);
        RuleEvaluation atEval = engine.evaluate(atThreshold);
        RuleEvaluation zrhEval = engine.evaluate(zurichLondon);

        assertThat(belowEval.getEu261Signal()).isEqualTo("NOT_TRIGGERED");
        assertThat(belowEval.getCorroborationStatus()).isEqualTo("INCONCLUSIVE_COVERAGE");
        assertThat(atEval.getEu261Signal()).isEqualTo("ELIGIBLE_SIGNAL_600");
        assertThat(atEval.getCorroborationStatus()).isEqualTo("INCONCLUSIVE_COVERAGE");
        assertThat(zrhEval.getEu261Signal()).isEqualTo("ELIGIBLE_SIGNAL_250");
    }

    @Test
    void blocksFalseClearSkyAccusationWhenPastWindowLacksNasArchiveHeartbeat() {
        Instant base = Instant.parse("2026-12-18T06:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-UNARCHIVED")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(190 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KATL").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage("US_FAA_PAST_UNARCHIVED")
                        .weatherCoverage("METAR_AVAILABLE")
                        .temporalAlignment("FLIGHT_WINDOW_MATCHED")
                        .build())
                .airlineNoticeText("Delayed due to ATC ground stop at JFK.")
                .build();

        RuleEvaluation unarchivedEval = engine.evaluate(event);
        assertThat(unarchivedEval.getCorroborationStatus()).isEqualTo("INCONCLUSIVE_COVERAGE");
        assertThat(unarchivedEval.getExcuseConsistencySignal()).isEqualTo("EXCUSE_INCONCLUSIVE_COVERAGE");
        assertThat(unarchivedEval.getCoverageCaveat()).contains("no archived FAA NAS heartbeat");

        event.getCoverageFlags().setFaaNasCoverage("US_FAA_ARCHIVED_VERIFIED");
        RuleEvaluation archivedEval = engine.evaluate(event);
        assertThat(archivedEval.getCorroborationStatus()).isEqualTo("LOCAL_WX_CLEAR_NO_NAS");
        assertThat(archivedEval.getExcuseConsistencySignal()).isEqualTo("EXCUSE_UNCORROBORATED_LOCAL_CLEAR");
    }

    @Test
    void handlesNegatedWeatherExcusesUpstreamHubRotationKnownHazardsAndIntlCareRules() {
        Instant base = Instant.parse("2026-12-18T14:00:00Z");

        // 1. Negated weather + mechanical excuse MUST NOT be misclassified as WEATHER
        DisruptionTelemetryEvent negatedWeather = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-NEG")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(200 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KATL").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder()
                        .faaNasCoverage("US_FAA_COVERED")
                        .weatherCoverage("METAR_AVAILABLE")
                        .temporalAlignment("FLIGHT_WINDOW_MATCHED")
                        .build())
                .peerTraffic(com.airlinetracker.contracts.PeerTrafficCohort.builder()
                        .cohortSignal("NORMAL_TRAFFIC_OPERATING")
                        .originDeparturesObserved(12)
                        .destinationArrivalsObserved(11)
                        .build())
                .enrouteHazards(List.of(com.airlinetracker.contracts.EnrouteWeatherHazard.builder()
                        .hazardType("TAF_CONVECTIVE")
                        .areaOrAirport("KJFK")
                        .issuedAt(base.minusSeconds(8 * 3600L))
                        .build()))
                .airlineNoticeText("Delay was not due to weather; caused by aircraft maintenance inspection.")
                .build();

        RuleEvaluation negEval = engine.evaluate(negatedWeather);
        assertThat(negEval.getParsedExcuseCategory()).isEqualTo("CARRIER_OPS");
        assertThat(negEval.getExcuseConsistencySignal()).isEqualTo("EXCUSE_NON_WEATHER_CLAIM");
        assertThat(negEval.getPeerTrafficSignal()).isEqualTo("NORMAL_TRAFFIC_OPERATING");
        assertThat(negEval.getKnownHazardSignal()).isEqualTo("FORECASTED_BEFORE_DEPARTURE");
        assertThat(negEval.getCoverageCaveat()).contains("Baseline-scored ADS-B peer feed recorded normal operations");
        assertThat(negEval.getJurisdictionNote()).contains("preserves EUR 250/400/600").doesNotContain("EUR 300");

        // 1b. Negated upstream rotation phrase MUST NOT trigger UPSTREAM_ROTATION
        DisruptionTelemetryEvent negatedRotation = DisruptionTelemetryEvent.builder()
                .flight(negatedWeather.getFlight())
                .originWeather(negatedWeather.getOriginWeather())
                .destinationWeather(negatedWeather.getDestinationWeather())
                .mentionedHubAirports(List.of("KDEN"))
                .nasPrograms(List.of())
                .coverageFlags(negatedWeather.getCoverageFlags())
                .airlineNoticeText("Not an inbound aircraft from DEN; maintenance team replaced valve.")
                .build();
        RuleEvaluation negRotEval = engine.evaluate(negatedRotation);
        assertThat(negRotEval.getParsedExcuseCategory()).isEqualTo("CARRIER_OPS");

        // 1c. Negated weather + positive inbound aircraft MUST still detect UPSTREAM_ROTATION
        DisruptionTelemetryEvent posRotation = DisruptionTelemetryEvent.builder()
                .flight(negatedWeather.getFlight())
                .originWeather(negatedWeather.getOriginWeather())
                .destinationWeather(negatedWeather.getDestinationWeather())
                .mentionedHubAirports(List.of("KDEN"))
                .nasPrograms(List.of())
                .coverageFlags(negatedWeather.getCoverageFlags())
                .airlineNoticeText("Not weather; inbound aircraft delayed in DEN.")
                .build();
        assertThat(engine.evaluate(posRotation).getParsedExcuseCategory()).isEqualTo("UPSTREAM_ROTATION");

        // 1d. Past flight >6h with empty hazard list MUST emit HISTORICAL_HAZARD_UNAVAILABLE
        DisruptionTelemetryEvent pastNoHazard = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-PAST-HAZ")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .scheduledOut(base.minusSeconds(12 * 3600L))
                        .actualOut(base.minusSeconds(9 * 3600L))
                        .build())
                .eventCreatedAt(base)
                .nasPrograms(List.of())
                .build();
        assertThat(engine.evaluate(pastNoHazard).getKnownHazardSignal()).isEqualTo("HISTORICAL_HAZARD_UNAVAILABLE");

        // 2. Upstream hub rotation checks mentioned hub weather instead of rejecting hub airport
        DisruptionTelemetryEvent upstreamStorm = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("UAL500-HUB")
                        .ident("UAL500")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(120 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KATL").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .mentionedHubAirports(List.of("KDEN"))
                .hubWeather(List.of(WeatherObservation.builder().airportCode("KDEN").flightCategory("LIFR").wxString("SN").coverageStatus("METAR_AVAILABLE").windowAligned(true).build()))
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("US_FAA_COVERED").weatherCoverage("METAR_AVAILABLE").temporalAlignment("FLIGHT_WINDOW_MATCHED").build())
                .airlineNoticeText("Incoming aircraft delayed due to snow storm in DEN.")
                .build();

        RuleEvaluation hubEval = engine.evaluate(upstreamStorm);
        assertThat(hubEval.getParsedExcuseCategory()).isEqualTo("COMPOUND_WEATHER_ROTATION");
        assertThat(hubEval.getExcuseConsistencySignal()).isEqualTo("EXCUSE_UPSTREAM_CORROBORATED");

        // 3. 3.5h international US delay does NOT claim automatic cash refund (federal threshold is 6h+ intl)
        DisruptionTelemetryEvent intlCareOnly = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("UAL888-INTL")
                        .ident("UAL888")
                        .status("Delayed")
                        .origin("KJFK")
                        .destination("EGLL")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(210 * 60L))
                        .build())
                .nasPrograms(List.of())
                .build();
        RuleEvaluation intlEval = engine.evaluate(intlCareOnly);
        assertThat(intlEval.getUsDotSignal()).isEqualTo("CARE_CHECK_CONTROLLABLE");
        assertThat(intlEval.getRebookingForfeitureWarning()).contains("6h+ for international flights");

        // 4. Compound ATC + upstream rotation notice keeps explicit ATC cause (does not swallow into UPSTREAM_ROTATION)
        DisruptionTelemetryEvent compoundAtc = DisruptionTelemetryEvent.builder()
                .flight(negatedWeather.getFlight())
                .originWeather(negatedWeather.getOriginWeather())
                .destinationWeather(negatedWeather.getDestinationWeather())
                .nasPrograms(List.of())
                .coverageFlags(negatedWeather.getCoverageFlags())
                .airlineNoticeText("FAA ground stop delayed our incoming aircraft at ORD.")
                .build();
        RuleEvaluation compoundEval = engine.evaluate(compoundAtc);
        assertThat(compoundEval.getParsedExcuseCategory()).isEqualTo("COMPOUND_ATC_ROTATION");
        assertThat(compoundEval.getExcuseConsistencySignal()).isEqualTo("EXCUSE_UNCORROBORATED_LOCAL_CLEAR");

        // 5. Non-EU operating carrier flying INTO the EU is outside EC 261/2004 / EU 2026/2202 scope (NOT_TRIGGERED)
        DisruptionTelemetryEvent nonEuInbound = euOutboundFlight("DAL123", "KJFK", "EGLL", base, 240);
        assertThat(engine.evaluate(nonEuInbound).getEu261Signal()).isEqualTo("NOT_TRIGGERED");
    }

    @Test
    void claimGrounderAllowsVerbatimStatutoryDisclaimerWhileBlockingPayoutGuarantees() {
        Instant base = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent usFlight = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-DISC")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .scheduledOut(base)
                        .actualOut(base.plusSeconds(210 * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode("KATL").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .destinationWeather(WeatherObservation.builder().airportCode("KJFK").flightCategory("VFR").coverageStatus("METAR_AVAILABLE").windowAligned(true).build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("US_FAA_COVERED").weatherCoverage("METAR_AVAILABLE").temporalAlignment("FLIGHT_WINDOW_MATCHED").build())
                .build();
        RuleEvaluation eval = engine.evaluate(usFlight);
        ClaimGrounderVerifier verifier = new ClaimGrounderVerifier(new io.micrometer.core.instrument.simple.SimpleMeterRegistry());
        com.airlinetracker.contracts.GroundedBrief briefWithDisclaimer = com.airlinetracker.contracts.GroundedBrief.builder()
                .headline("DAL777 Delayed")
                .claims(List.of(com.airlinetracker.contracts.ClaimItem.builder()
                        .statement(eval.getJurisdictionNote())
                        .category("RIGHTS")
                        .citations(List.of("EV-RULE"))
                        .build()))
                .plainSummary(eval.getJurisdictionNote())
                .build();
        assertThat(verifier.verifyOrFallback(briefWithDisclaimer, usFlight, eval, "gpt-6-luna").getVerificationStatus())
                .isEqualTo("VERIFIED_ALL_CLAIMS");
    }

    private static DisruptionTelemetryEvent euOutboundFlight(
            String ident, String origin, String dest, Instant base, int arrDelayMin) {
        return DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId(ident + "-1")
                        .ident(ident)
                        .status("Landed")
                        .origin(origin)
                        .destination(dest)
                        .scheduledIn(base)
                        .actualIn(base.plusSeconds(arrDelayMin * 60L))
                        .build())
                .originWeather(WeatherObservation.builder().airportCode(origin).flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .destinationWeather(WeatherObservation.builder().airportCode(dest).flightCategory("VFR").coverageStatus("METAR_AVAILABLE").build())
                .nasPrograms(List.of())
                .coverageFlags(TelemetryCoverageFlags.builder().faaNasCoverage("NON_US_NO_FAA_FEED").weatherCoverage("METAR_AVAILABLE").build())
                .build();
    }
}
