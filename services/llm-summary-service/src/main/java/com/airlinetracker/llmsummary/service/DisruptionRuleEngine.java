package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EnrouteWeatherHazard;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.PeerTrafficCohort;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Deterministic aviation disruption and statutory-signal evaluator (v3).
 * Evaluates all 8,818 AirportCatalog routes, respects unarchived NAS window bounds,
 * fuses OpenSky peer-traffic cohorts & NOAA TAF/SIGMET hazards, handles negated and
 * upstream-rotation airline excuses, and surfaces US DOT rebooking-forfeiture & EU261 2026/2202 signals.
 */
@Component
public class DisruptionRuleEngine {
    public static final String RULE_VERSION = "flighttruth-rules-3.2";
    private static final String DISCLAIMER =
            "Informational signal only, not legal advice. Regulation (EU) 2026/2202 (OJ Oct 2, 2026; effective Oct 23, 2027) preserves EUR 250/400/600 at 3h arrival delay and adds a 9-month filing window, 96h claim instructions, 30-day carrier response deadline, 7-day refund on 5h+ delays, and 2h tarmac rule (30m A/C, toilets, water); until Oct 23, 2027, EC 261/2004 governs.";
    private static final String DOT_REBOOKING_WARNING =
            "US DOT Automatic Refund Rule (14 CFR Part 260): You are entitled to a prompt cash refund ONLY if your flight is cancelled or significantly delayed (3h+ domestic / 6h+ international) AND you decline alternative rebooking or travel credits (or fail to respond before departure). No generalized US delay cash compensation mandate exists.";
    private static final String DOT_INTERNATIONAL_CARE_NOTE =
            "International US Delay Note (3h-6h): Federal US DOT automatic cash refunds trigger at 6h+ for international flights (not 3h); check your carrier's voluntary DOT dashboard commitments for meals/hotels on controllable delays.";

    private static final Pattern NEGATED_EXCUSE = Pattern.compile(
            "\\b(?:not|never|no|without|unrelated to|rather than|instead of)\\s+(?:an?\\s+|the\\s+|due to\\s+|caused by\\s+|from\\s+|because of\\s+)?(?:severe\\s+|inclement\\s+|bad\\s+|late[- ]arriving\\s+)?(?:weather|storms?|thunderstorms?|fog|wind|snow|ice|atc|air traffic|faa|ground stops?|inbound aircraft|incoming aircraft|inbound flight|inbound plane|previous flight|prior leg|aircraft rotation)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern NEGATED_ROTATION = Pattern.compile(
            "\\b(?:not|never|no|without|unrelated to|rather than|instead of)\\s+(?:an?\\s+|the\\s+|due to\\s+|caused by\\s+|from\\s+|because of\\s+)?(?:late[- ]arriving\\s+)?(?:inbound aircraft|incoming aircraft|inbound flight|inbound plane|previous flight|prior leg|aircraft rotation)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> EU_UK_CARRIER_PREFIXES = Set.of(
            "BA", "BAW", "LH", "DLH", "AF", "AFR", "KL", "KLM", "FR", "RYR",
            "U2", "EZY", "IB", "IBE", "AY", "FIN", "SK", "SAS", "LX", "SWR",
            "OS", "AUA", "TP", "TAP", "AZ", "ITY", "SN", "BEL", "EI", "EIN",
            "EW", "EWG", "VY", "VLG", "DY", "NOZ");

    public RuleEvaluation evaluate(DisruptionTelemetryEvent event) {
        FlightData flight = event.getFlight();
        Long depDelay = delayMinutes(flight.getScheduledOut(), flight.getActualOut());
        Long arrDelay = delayMinutes(flight.getScheduledIn(), flight.getActualIn());
        boolean cancelled = isCancelled(flight.getStatus());
        boolean delayed = cancelled || isDelayStatus(flight.getStatus())
                || (depDelay != null && depDelay >= 15)
                || (arrDelay != null && arrDelay >= 15);

        String corroboration = evaluateCorroboration(
                delayed,
                event.getOriginWeather(),
                event.getDestinationWeather(),
                event.getNasPrograms(),
                event.getCoverageFlags());

        String parsedExcuse = parseExcuseCategory(event.getAirlineNoticeText(), event.getMentionedHubAirports());
        String excuseSignal = evaluateExcuseConsistency(parsedExcuse, corroboration, event);
        String peerSignal = event.getPeerTraffic() != null && event.getPeerTraffic().getCohortSignal() != null
                ? event.getPeerTraffic().getCohortSignal()
                : "UNAVAILABLE";
        String knownHazardSignal = evaluateKnownHazardSignal(
                event.getEnrouteHazards(), flight.getScheduledOut(), event.getEventCreatedAt());

        String caveat = buildCoverageCaveat(corroboration, event.getCoverageFlags(), event.getPeerTraffic(), event.getEnrouteHazards());
        String eu261 = evaluateEu261(flight, arrDelay, cancelled);
        String usDot = evaluateUsDot(flight, depDelay, arrDelay, cancelled);
        String rebookingWarning = buildRebookingWarning(usDot, eu261);

        return RuleEvaluation.builder()
                .departureDelayMinutes(depDelay)
                .arrivalDelayMinutes(arrDelay)
                .corroborationStatus(corroboration)
                .eu261Signal(eu261)
                .usDotSignal(usDot)
                .coverageCaveat(caveat)
                .jurisdictionNote(DISCLAIMER)
                .ruleVersion(RULE_VERSION)
                .rebookingForfeitureWarning(rebookingWarning)
                .excuseConsistencySignal(excuseSignal)
                .parsedExcuseCategory(parsedExcuse)
                .peerTrafficSignal(peerSignal)
                .knownHazardSignal(knownHazardSignal)
                .build();
    }

    private static Long delayMinutes(Instant scheduled, Instant actual) {
        if (scheduled == null || actual == null) return null;
        return Duration.between(scheduled, actual).toMinutes();
    }

    private static String evaluateCorroboration(
            boolean delayed,
            WeatherObservation originWx,
            WeatherObservation destWx,
            List<NasDelayProgram> nasPrograms,
            TelemetryCoverageFlags coverage) {
        if (!delayed) {
            return "NOT_DELAYED";
        }
        boolean hasCommercialNas = nasPrograms != null && nasPrograms.stream()
                .anyMatch(p -> p.getCommercialImpact() == null || Boolean.TRUE.equals(p.getCommercialImpact()));
        if (hasCommercialNas) {
            return "NAS_OR_SEVERE_WX_PRESENT";
        }
        if (isSevereWeather(originWx) || isSevereWeather(destWx)) {
            return "NAS_OR_SEVERE_WX_PRESENT";
        }
        boolean faaCovered = coverage != null && ("US_FAA_COVERED".equals(coverage.getFaaNasCoverage())
                || "US_FAA_ARCHIVED_VERIFIED".equals(coverage.getFaaNasCoverage())
                || "DEMO_FIXTURE".equals(coverage.getFaaNasCoverage()));
        boolean weatherReady = isWeatherPresent(originWx) && isWeatherPresent(destWx);
        boolean temporalMismatch = (coverage != null && "CURRENT_ONLY_CAVEAT".equals(coverage.getTemporalAlignment()))
                || Boolean.FALSE.equals(originWx != null ? originWx.getWindowAligned() : null)
                || Boolean.FALSE.equals(destWx != null ? destWx.getWindowAligned() : null);
        if (faaCovered && weatherReady && !temporalMismatch) {
            return "LOCAL_WX_CLEAR_NO_NAS";
        }
        return "INCONCLUSIVE_COVERAGE";
    }

    private static String buildCoverageCaveat(
            String corroboration,
            TelemetryCoverageFlags coverage,
            PeerTrafficCohort peerTraffic,
            List<EnrouteWeatherHazard> hazards) {
        boolean hasSigmet = hazards != null && hazards.stream().anyMatch(h -> "SIGMET".equals(h.getHazardType()));
        String peerNote = "";
        if (peerTraffic != null && "NORMAL_TRAFFIC_OPERATING".equals(peerTraffic.getCohortSignal())) {
            peerNote = " Baseline-scored ADS-B peer feed recorded normal operations ("
                    + nullSafeInt(peerTraffic.getOriginDeparturesObserved()) + " origin departures / "
                    + nullSafeInt(peerTraffic.getDestinationArrivalsObserved()) + " dest arrivals) in the same window.";
        } else if (peerTraffic != null && "UNSCORED_NO_AIRPORT_BASELINE".equals(peerTraffic.getCohortSignal())) {
            peerNote = " ADS-B movements observed ("
                    + nullSafeInt(peerTraffic.getOriginDeparturesObserved()) + " origin departures / "
                    + nullSafeInt(peerTraffic.getDestinationArrivalsObserved())
                    + " dest arrivals), but airport-hour baseline calibration is pending so no peer-normalcy inference is made.";
        }
        if ("LOCAL_WX_CLEAR_NO_NAS".equals(corroboration)) {
            String sigmetNote = hasSigmet
                    ? " An active en-route SIGMET intersects this flight corridor."
                    : " No active en-route SIGMET intersected the corridor.";
            return "Origin/destination terminal METAR window and commercial FAA NAS feeds show no local weather or ground program;" + sigmetNote + peerNote
                    + " En-route ATC flow or upstream aircraft maintenance/crew turns cannot be ruled out from terminal feeds alone.";
        }
        if ("INCONCLUSIVE_COVERAGE".equals(corroboration)) {
            if (coverage != null && "CURRENT_ONLY_CAVEAT".equals(coverage.getTemporalAlignment())) {
                return "Only current METAR outside the historical flight window was available; delay cause cannot be inferred as clear-weather controllable." + peerNote;
            }
            if (coverage != null && "US_FAA_PAST_UNARCHIVED".equals(coverage.getFaaNasCoverage())) {
                return "Flight window occurred >20 minutes ago and no archived FAA NAS heartbeat covers that interval; past ATC ground stops cannot be ruled out from live feeds alone." + peerNote;
            }
            String faa = coverage != null ? coverage.getFaaNasCoverage() : "UNKNOWN";
            String wx = coverage != null ? coverage.getWeatherCoverage() : "UNKNOWN";
            return "Coverage is partial (FAA NAS=" + faa + ", Weather=" + wx + "); delay cause cannot be inferred as controllable." + peerNote;
        }
        if ("NAS_OR_SEVERE_WX_PRESENT".equals(corroboration)) {
            return "Active commercial FAA NAS program or adverse terminal weather was observed in captured snapshots." + peerNote;
        }
        return "No active delay or cancellation exceeded the 15-minute threshold in captured records.";
    }

    private static String evaluateEu261(FlightData flight, Long arrDelay, boolean cancelled) {
        String origin = normalizeCode(flight.getOrigin());
        String dest = normalizeCode(flight.getDestination());
        boolean originEu = AirportCatalog.isEuUkEea(origin);
        boolean destEu = AirportCatalog.isEuUkEea(dest);
        if (!originEu && !destEu) {
            return "NOT_TRIGGERED";
        }
        if (!originEu && destEu && !isEuUkCarrier(flight.getIdent())) {
            // Under EC 261/2004 (and EU 2026/2202), non-EU operating carriers flying INTO the EU are outside scope.
            return "NOT_TRIGGERED";
        }
        if (!cancelled && arrDelay == null) {
            return "INCONCLUSIVE_COVERAGE";
        }
        if (!cancelled && arrDelay < 180) {
            return "NOT_TRIGGERED";
        }
        Double km = AirportCatalog.distanceKm(origin, dest);
        if (km == null) {
            return "INCONCLUSIVE_COVERAGE";
        }
        if (km <= 1500.0) return "ELIGIBLE_SIGNAL_250";
        if (km <= 3500.0) return "ELIGIBLE_SIGNAL_400";
        return "ELIGIBLE_SIGNAL_600";
    }

    private static String evaluateUsDot(FlightData flight, Long depDelay, Long arrDelay, boolean cancelled) {
        String origin = normalizeCode(flight.getOrigin());
        String dest = normalizeCode(flight.getDestination());
        boolean originUs = isUsAirport(origin);
        boolean destUs = isUsAirport(dest);
        if (!originUs && !destUs) {
            return "NOT_TRIGGERED";
        }
        if (cancelled) {
            return "REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY";
        }
        Long maxDelay = maxNonNull(depDelay, arrDelay);
        if (maxDelay == null) {
            return "INCONCLUSIVE_COVERAGE";
        }
        boolean domesticUs = originUs && destUs;
        long refundThreshold = domesticUs ? 180L : 360L;
        if (maxDelay >= refundThreshold) {
            return "REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY";
        }
        if (maxDelay >= 180L) {
            return "CARE_CHECK_CONTROLLABLE";
        }
        return "NOT_TRIGGERED";
    }

    private static String buildRebookingWarning(String usDot, String eu261) {
        if ("REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY".equals(usDot)) {
            return DOT_REBOOKING_WARNING;
        }
        if ("CARE_CHECK_CONTROLLABLE".equals(usDot)) {
            return DOT_INTERNATIONAL_CARE_NOTE;
        }
        if (eu261 != null && eu261.startsWith("ELIGIBLE_SIGNAL_")) {
            return "EU261/UK261 Signal: Rebooking does not waive statutory arrival-delay compensation unless extraordinary circumstances are proven by the carrier; preserve boarding pass and airline delay notices.";
        }
        return null;
    }

    static String parseExcuseCategory(String airlineNotice, List<String> mentionedHubs) {
        if (airlineNotice == null || airlineNotice.isBlank()) {
            return "NONE";
        }
        String strippedNegations = NEGATED_EXCUSE.matcher(airlineNotice).replaceAll(" ");
        String lower = strippedNegations.toLowerCase(Locale.ROOT);

        boolean explicitlyNegatesRotation = NEGATED_ROTATION.matcher(airlineNotice).find();

        boolean claimsUpstreamRotation = lower.contains("incoming aircraft") || lower.contains("inbound aircraft")
                || lower.contains("inbound flight") || lower.contains("inbound plane")
                || lower.contains("previous flight") || lower.contains("late-arriving")
                || lower.contains("late arriving") || lower.contains("aircraft rotation")
                || lower.contains("prior leg")
                || (!explicitlyNegatesRotation && mentionedHubs != null && !mentionedHubs.isEmpty());
        boolean claimsCarrierOps = lower.contains("maintenance") || lower.contains("mechanical")
                || lower.contains("crew") || lower.contains("technical")
                || lower.contains("staffing") || lower.contains("scheduling");
        boolean claimsAtc = lower.contains("air traffic") || lower.contains("atc")
                || lower.contains("ground stop") || lower.contains("ground delay")
                || lower.contains("faa") || lower.contains("flow control");
        boolean claimsWeather = lower.contains("weather") || lower.contains("storm") || lower.contains("fog")
                || lower.contains("wind") || lower.contains("snow") || lower.contains("ice")
                || lower.contains("thunder") || lower.contains("hurricane") || lower.contains("blizzard");

        // Compound clauses like "FAA ground stop delayed our incoming aircraft" must NOT discard the explicit ATC/weather cause.
        if (claimsUpstreamRotation && claimsAtc) {
            return "COMPOUND_ATC_ROTATION";
        }
        if (claimsUpstreamRotation && claimsWeather) {
            return "COMPOUND_WEATHER_ROTATION";
        }
        if (claimsUpstreamRotation) {
            return "UPSTREAM_ROTATION";
        }

        if (claimsCarrierOps && !claimsWeather && !claimsAtc) {
            return "CARRIER_OPS";
        }
        if (claimsAtc && !claimsWeather) {
            return "ATC";
        }
        if (claimsWeather) {
            return "WEATHER";
        }
        if (claimsCarrierOps) {
            return "CARRIER_OPS";
        }
        return "UNSPECIFIED";
    }

    static String evaluateExcuseConsistency(String airlineNotice, String corroboration) {
        String category = parseExcuseCategory(airlineNotice, List.of());
        return evaluateExcuseConsistency(category, corroboration, null);
    }

    static String evaluateExcuseConsistency(
            String parsedCategory, String corroboration, DisruptionTelemetryEvent event) {
        if ("NONE".equals(parsedCategory)) {
            return "NO_AIRLINE_EXCUSE_SUPPLIED";
        }
        if ("CARRIER_OPS".equals(parsedCategory)) {
            return "EXCUSE_NON_WEATHER_CLAIM";
        }
        if ("UPSTREAM_ROTATION".equals(parsedCategory)) {
            List<WeatherObservation> hubs = event != null ? event.getHubWeather() : null;
            if (hubs == null || hubs.isEmpty()) {
                return "EXCUSE_UPSTREAM_REQUIRES_TAIL_CHECK";
            }
            boolean hubSevere = hubs.stream().anyMatch(DisruptionRuleEngine::isSevereWeather);
            if (hubSevere) {
                return "EXCUSE_UPSTREAM_CORROBORATED";
            }
            boolean allHubsAligned = hubs.stream().allMatch(h -> isWeatherPresent(h) && Boolean.TRUE.equals(h.getWindowAligned()));
            return allHubsAligned ? "EXCUSE_UPSTREAM_UNCORROBORATED" : "EXCUSE_UPSTREAM_REQUIRES_TAIL_CHECK";
        }
        if ("WEATHER".equals(parsedCategory) || "ATC".equals(parsedCategory)
                || "COMPOUND_ATC_ROTATION".equals(parsedCategory)
                || "COMPOUND_WEATHER_ROTATION".equals(parsedCategory)) {
            boolean isCompound = "COMPOUND_ATC_ROTATION".equals(parsedCategory)
                    || "COMPOUND_WEATHER_ROTATION".equals(parsedCategory);
            if (isCompound && event != null && event.getHubWeather() != null && !event.getHubWeather().isEmpty()) {
                boolean hubSevere = event.getHubWeather().stream().anyMatch(DisruptionRuleEngine::isSevereWeather);
                if (hubSevere) {
                    return "EXCUSE_UPSTREAM_CORROBORATED";
                }
            }
            boolean mentionsWeather = "WEATHER".equals(parsedCategory) || "COMPOUND_WEATHER_ROTATION".equals(parsedCategory);
            boolean enrouteSigmet = mentionsWeather && event != null && event.getEnrouteHazards() != null
                    && event.getEnrouteHazards().stream().anyMatch(h -> "SIGMET".equals(h.getHazardType()));
            if ("NAS_OR_SEVERE_WX_PRESENT".equals(corroboration) || enrouteSigmet) {
                return "EXCUSE_CORROBORATED_BY_TELEMETRY";
            }
            if ("LOCAL_WX_CLEAR_NO_NAS".equals(corroboration)) {
                return "EXCUSE_UNCORROBORATED_LOCAL_CLEAR";
            }
            return "EXCUSE_INCONCLUSIVE_COVERAGE";
        }
        return "EXCUSE_UNSPECIFIED_CAUSE";
    }

    private static String evaluateKnownHazardSignal(
            List<EnrouteWeatherHazard> hazards, Instant scheduledOut, Instant referenceNow) {
        if (hazards != null && !hazards.isEmpty()) {
            boolean preForecasted = false;
            boolean sigmetPresent = false;
            for (EnrouteWeatherHazard hazard : hazards) {
                if ("HISTORICAL_HAZARD_UNAVAILABLE".equals(hazard.getHazardType())) {
                    return "HISTORICAL_HAZARD_UNAVAILABLE";
                }
                if ("SIGMET".equals(hazard.getHazardType())) {
                    sigmetPresent = true;
                } else if (scheduledOut != null && hazard.getIssuedAt() != null
                        && Duration.between(hazard.getIssuedAt(), scheduledOut).toHours() >= 6) {
                    preForecasted = true;
                }
            }
            if (preForecasted) return "FORECASTED_BEFORE_DEPARTURE";
            if (sigmetPresent) return "ENROUTE_HAZARD_PRESENT";
            return "SUDDEN_OR_SHORT_LEAD_FORECAST";
        }
        Instant now = referenceNow != null ? referenceNow : Instant.now();
        if (scheduledOut != null && scheduledOut.isBefore(now.minus(Duration.ofHours(6)))) {
            return "HISTORICAL_HAZARD_UNAVAILABLE";
        }
        return "NO_KNOWN_FORECAST_HAZARD";
    }

    private static boolean isSevereWeather(WeatherObservation wx) {
        if (wx == null || !isWeatherPresent(wx)) return false;
        String cat = wx.getFlightCategory() == null ? "" : wx.getFlightCategory().toUpperCase(Locale.ROOT);
        if ("IFR".equals(cat) || "LIFR".equals(cat)) return true;
        if (wx.getWindGustKt() != null && wx.getWindGustKt() >= 30) return true;
        String phenomenon = wx.getWxString() == null ? "" : wx.getWxString().toUpperCase(Locale.ROOT);
        return phenomenon.contains("TS") || phenomenon.contains("FZ") || phenomenon.contains("GR")
                || phenomenon.contains("+SN") || phenomenon.contains("SQ")
                || phenomenon.contains("WS") || phenomenon.contains("VA");
    }

    private static boolean isWeatherPresent(WeatherObservation wx) {
        if (wx == null) return false;
        String status = wx.getCoverageStatus();
        return "METAR_AVAILABLE".equals(status) || "DEMO_FIXTURE".equals(status);
    }

    private static boolean isCancelled(String status) {
        return status != null && status.toLowerCase(Locale.ROOT).contains("cancel");
    }

    private static boolean isDelayStatus(String status) {
        return status != null && status.toLowerCase(Locale.ROOT).contains("delay");
    }

    private static String normalizeCode(String code) {
        return code == null ? "" : code.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean isUsAirport(String code) {
        return AirportCatalog.isUsFaaCovered(code);
    }

    private static boolean isEuUkCarrier(String ident) {
        if (ident == null || ident.length() < 2) return false;
        String upper = ident.toUpperCase(Locale.ROOT);
        String prefix3 = upper.length() >= 3 && Character.isLetter(upper.charAt(2)) ? upper.substring(0, 3) : "";
        String prefix2 = upper.substring(0, 2);
        return EU_UK_CARRIER_PREFIXES.contains(prefix3) || EU_UK_CARRIER_PREFIXES.contains(prefix2);
    }

    private static Long maxNonNull(Long a, Long b) {
        if (a == null) return b;
        if (b == null) return a;
        return Math.max(a, b);
    }

    private static int nullSafeInt(Integer v) {
        return v != null ? v : 0;
    }
}
