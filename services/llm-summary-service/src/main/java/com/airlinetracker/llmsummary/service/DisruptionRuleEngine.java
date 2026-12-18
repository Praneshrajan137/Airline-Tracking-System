package com.airlinetracker.llmsummary.service;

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
import java.util.Map;
import java.util.Set;

/**
 * Deterministic aviation disruption and statutory-signal evaluator.
 * Produces repeatable outputs without LLM involvement and emits INCONCLUSIVE_COVERAGE
 * whenever telemetry coverage is partial or non-US.
 */
@Component
public class DisruptionRuleEngine {
    public static final String RULE_VERSION = "flighttruth-rules-1.0";
    private static final String DISCLAIMER =
            "Informational signal only, not legal advice. Final eligibility depends on operating carrier, ticket contract, and official airline records.";

    private static final Set<String> EU_UK_EEA_PREFIXES = Set.of(
            "EB", "ED", "EE", "EF", "EG", "EH", "EI", "EK", "EL", "EN", "EP",
            "ES", "ET", "EV", "EY", "LB", "LC", "LD", "LE", "LF", "LG", "LH",
            "LI", "LJ", "LK", "LM", "LO", "LP", "LR", "LS", "LZ", "BI");

    private static final Set<String> EU_UK_CARRIER_PREFIXES = Set.of(
            "BA", "BAW", "LH", "DLH", "AF", "AFR", "KL", "KLM", "FR", "RYR",
            "U2", "EZY", "IB", "IBE", "AY", "FIN", "SK", "SAS", "LX", "SWR",
            "OS", "AUA", "TP", "TAP", "AZ", "ITY", "SN", "BEL", "EI", "EIN",
            "EW", "EWG", "VY", "VLG", "DY", "NOZ");

    private static final Map<String, double[]> AIRPORT_COORDS = Map.ofEntries(
            Map.entry("KORD", new double[]{41.9742, -87.9073}),
            Map.entry("KLAX", new double[]{33.9416, -118.4085}),
            Map.entry("KJFK", new double[]{40.6413, -73.7781}),
            Map.entry("KLGA", new double[]{40.7769, -73.8740}),
            Map.entry("KEWR", new double[]{40.6895, -74.1745}),
            Map.entry("KATL", new double[]{33.6407, -84.4277}),
            Map.entry("KSFO", new double[]{37.6213, -122.3790}),
            Map.entry("KSEA", new double[]{47.4502, -122.3088}),
            Map.entry("KDFW", new double[]{32.8998, -97.0403}),
            Map.entry("KDEN", new double[]{39.8561, -104.6737}),
            Map.entry("KBOS", new double[]{42.3656, -71.0096}),
            Map.entry("KMIA", new double[]{25.7959, -80.2870}),
            Map.entry("EGLL", new double[]{51.4700, -0.4543}),
            Map.entry("LFPG", new double[]{49.0097, 2.5479}),
            Map.entry("EDDF", new double[]{50.0379, 8.5622}),
            Map.entry("EHAM", new double[]{52.3105, 4.7683}),
            Map.entry("LEMD", new double[]{40.4983, -3.5676}),
            Map.entry("LIRF", new double[]{41.8003, 12.2389})
    );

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

        return RuleEvaluation.builder()
                .departureDelayMinutes(depDelay)
                .arrivalDelayMinutes(arrDelay)
                .corroborationStatus(corroboration)
                .eu261Signal(eu261)
                .usDotSignal(usDot)
                .coverageCaveat(caveat)
                .jurisdictionNote(DISCLAIMER)
                .ruleVersion(RULE_VERSION)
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
        if (nasPrograms != null && !nasPrograms.isEmpty()) {
            return "NAS_OR_SEVERE_WX_PRESENT";
        }
        if (isSevereWeather(originWx) || isSevereWeather(destWx)) {
            return "NAS_OR_SEVERE_WX_PRESENT";
        }
        boolean faaCovered = coverage != null && ("US_FAA_COVERED".equals(coverage.getFaaNasCoverage())
                || "DEMO_FIXTURE".equals(coverage.getFaaNasCoverage()));
        boolean weatherReady = isWeatherPresent(originWx) && isWeatherPresent(destWx);
        if (faaCovered && weatherReady) {
            return "LOCAL_WX_CLEAR_NO_NAS";
        }
        return "INCONCLUSIVE_COVERAGE";
    }

    private static String buildCoverageCaveat(String corroboration, TelemetryCoverageFlags coverage) {
        if ("LOCAL_WX_CLEAR_NO_NAS".equals(corroboration)) {
            return "Origin/destination terminal METAR and FAA NAS show no local weather or ground program; en-route ATC flow or upstream aircraft maintenance/crew turns cannot be ruled out from terminal feeds alone.";
        }
        if ("INCONCLUSIVE_COVERAGE".equals(corroboration)) {
            String faa = coverage != null ? coverage.getFaaNasCoverage() : "UNKNOWN";
            String wx = coverage != null ? coverage.getWeatherCoverage() : "UNKNOWN";
            return "Coverage is partial (FAA NAS=" + faa + ", Weather=" + wx + "); delay cause cannot be inferred as controllable.";
        }
        if ("NAS_OR_SEVERE_WX_PRESENT".equals(corroboration)) {
            return "Active FAA NAS program or adverse terminal weather was observed in captured snapshots.";
        }
        return "No active delay or cancellation exceeded the 15-minute threshold in captured records.";
    }

    private static String evaluateEu261(FlightData flight, Long arrDelay, boolean cancelled) {
        String origin = normalizeCode(flight.getOrigin());
        String dest = normalizeCode(flight.getDestination());
        boolean originEu = isEuUkAirport(origin);
        boolean destEu = isEuUkAirport(dest);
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
        Double km = distanceKm(origin, dest);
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

    public static boolean isUsAirport(String icao) {
        if (icao == null || icao.length() < 3) return false;
        if (icao.length() == 4) {
            return icao.startsWith("K") || icao.startsWith("PH") || icao.startsWith("PA")
                    || icao.startsWith("TJ") || icao.startsWith("PG");
        }
        return false;
    }

    private static boolean isEuUkAirport(String icao) {
        if (icao == null || icao.length() < 2) return false;
        return EU_UK_EEA_PREFIXES.contains(icao.substring(0, 2));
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

    private static Double distanceKm(String origin, String dest) {
        double[] c1 = AIRPORT_COORDS.get(origin);
        double[] c2 = AIRPORT_COORDS.get(dest);
        if (c1 == null || c2 == null) return null;
        double lat1 = Math.toRadians(c1[0]);
        double lat2 = Math.toRadians(c2[0]);
        double dLat = lat2 - lat1;
        double dLon = Math.toRadians(c2[1] - c1[1]);
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * 6371.0 * Math.asin(Math.sqrt(h));
    }
}
