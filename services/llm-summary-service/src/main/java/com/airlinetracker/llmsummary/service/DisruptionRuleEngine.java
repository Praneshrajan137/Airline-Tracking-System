package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.TelemetryCoverageFlags;
import com.airlinetracker.contracts.WeatherObservation;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Deterministic aviation disruption and statutory-signal evaluator.
 * Evaluates all 8,818 AirportCatalog routes, separates commercial FAA disruptions from standing
 * GA/VTOL NOTAMs, rejects unaligned instantaneous weather for past delays, and supplies US DOT
 * rebooking-forfeiture decision warnings.
 */
@Component
public class DisruptionRuleEngine {
    public static final String RULE_VERSION = "flighttruth-rules-2.0";
    private static final String DISCLAIMER =
            "Informational signal only, not legal advice. Final eligibility depends on operating carrier, ticket contract, and official airline records.";
    private static final String DOT_REBOOKING_WARNING =
            "US DOT Automatic Refund Rule: You are entitled to a prompt cash refund ONLY if your flight is cancelled or significantly delayed (3h+ domestic / 6h+ international) AND you decline alternative rebooking or travel credits. No generalized US delay cash compensation mandate exists.";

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

        String caveat = buildCoverageCaveat(corroboration, event.getCoverageFlags());
        String eu261 = evaluateEu261(flight, arrDelay, cancelled);
        String usDot = evaluateUsDot(flight, depDelay, arrDelay, cancelled);
        String rebookingWarning = buildRebookingWarning(usDot, eu261);
        String excuseSignal = evaluateExcuseConsistency(event.getAirlineNoticeText(), corroboration);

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

    private static String buildCoverageCaveat(String corroboration, TelemetryCoverageFlags coverage) {
        if ("LOCAL_WX_CLEAR_NO_NAS".equals(corroboration)) {
            return "Origin/destination terminal METAR window and commercial FAA NAS feeds show no local weather or ground program; en-route ATC flow or upstream aircraft maintenance/crew turns cannot be ruled out from terminal feeds alone.";
        }
        if ("INCONCLUSIVE_COVERAGE".equals(corroboration)) {
            if (coverage != null && "CURRENT_ONLY_CAVEAT".equals(coverage.getTemporalAlignment())) {
                return "Only current METAR outside the historical flight window was available; delay cause cannot be inferred as clear-weather controllable.";
            }
            if (coverage != null && "US_FAA_PAST_UNARCHIVED".equals(coverage.getFaaNasCoverage())) {
                return "Flight window occurred >20 minutes ago and no archived FAA NAS heartbeat covers that interval; past ATC ground stops cannot be ruled out from live feeds alone.";
            }
            String faa = coverage != null ? coverage.getFaaNasCoverage() : "UNKNOWN";
            String wx = coverage != null ? coverage.getWeatherCoverage() : "UNKNOWN";
            return "Coverage is partial (FAA NAS=" + faa + ", Weather=" + wx + "); delay cause cannot be inferred as controllable.";
        }
        if ("NAS_OR_SEVERE_WX_PRESENT".equals(corroboration)) {
            return "Active commercial FAA NAS program or adverse terminal weather was observed in captured snapshots.";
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
            return "INCONCLUSIVE_COVERAGE";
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
        if ("REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY".equals(usDot)
                || "CARE_CHECK_CONTROLLABLE".equals(usDot)) {
            return DOT_REBOOKING_WARNING;
        }
        if (eu261 != null && eu261.startsWith("ELIGIBLE_SIGNAL_")) {
            return "EU261/UK261 Signal: Rebooking does not waive statutory arrival-delay compensation unless extraordinary circumstances are proven by the carrier; preserve boarding pass and airline delay notices.";
        }
        return null;
    }

    static String evaluateExcuseConsistency(String airlineNotice, String corroboration) {
        if (airlineNotice == null || airlineNotice.isBlank()) {
            return "NO_AIRLINE_EXCUSE_SUPPLIED";
        }
        String lower = airlineNotice.toLowerCase(Locale.ROOT);
        boolean claimsWeatherOrAtc = lower.contains("weather") || lower.contains("storm") || lower.contains("fog")
                || lower.contains("wind") || lower.contains("snow") || lower.contains("ice")
                || lower.contains("thunder") || lower.contains("air traffic") || lower.contains("atc")
                || lower.contains("ground stop") || lower.contains("faa");
        boolean claimsCarrierOps = lower.contains("maintenance") || lower.contains("mechanical")
                || lower.contains("crew") || lower.contains("aircraft") || lower.contains("technical");

        if (!claimsWeatherOrAtc) {
            return claimsCarrierOps ? "EXCUSE_NON_WEATHER_CLAIM" : "EXCUSE_UNSPECIFIED_CAUSE";
        }
        if ("LOCAL_WX_CLEAR_NO_NAS".equals(corroboration)) {
            return "EXCUSE_UNCORROBORATED_LOCAL_CLEAR";
        }
        if ("NAS_OR_SEVERE_WX_PRESENT".equals(corroboration)) {
            return "EXCUSE_CORROBORATED_BY_TELEMETRY";
        }
        return "EXCUSE_INCONCLUSIVE_COVERAGE";
    }

    private static boolean isSevereWeather(WeatherObservation wx) {
        if (wx == null || !isWeatherPresent(wx)) return false;
        String cat = wx.getFlightCategory() == null ? "" : wx.getFlightCategory().toUpperCase(Locale.ROOT);
        if ("IFR".equals(cat) || "LIFR".equals(cat)) return true;
        if (wx.getWindGustKt() != null && wx.getWindGustKt() >= 30) return true;
        String phenomenon = wx.getWxString() == null ? "" : wx.getWxString().toUpperCase(Locale.ROOT);
        return phenomenon.contains("TS") || phenomenon.contains("FZ") || phenomenon.contains("GR");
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
}
