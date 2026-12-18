package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.ClaimItem;
import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.GroundedBrief;
import com.airlinetracker.contracts.NasDelayProgram;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.contracts.WeatherObservation;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic verification harness that validates LLM-generated disruption briefs against
 * canonical telemetry and rule outputs, failing closed to a deterministic brief on any violation.
 */
@Component
public class ClaimGrounderVerifier {
    private static final Pattern FOUR_LETTER_TOKEN = Pattern.compile("\\b[A-Z]{4}\\b");
    private static final Pattern FLIGHT_IDENT_TOKEN = Pattern.compile("\\b[A-Z]{2,3}\\d{1,4}\\b");
    private static final Pattern EURO_AMOUNT_TOKEN = Pattern.compile("(?:€|EUR\\s*)(\\d{2,4})\\b|\\b(\\d{2,4})\\s*(?:€|EUR)\\b", Pattern.CASE_INSENSITIVE);
    private static final Set<String> NON_AIRPORT_FOUR_LETTER = Set.of(
            "NOAA", "MVFR", "LIFR", "NULL", "NONE", "DEMO", "JSON", "HTTP", "USDO", "TRUE",
            "CARE", "LAND", "NEXT", "STEP", "RULE", "DATA", "TIME", "PASS", "FAIL", "HIGH",
            "GOOD", "WIND", "RAIN", "SNOW", "HAIL", "LATE", "OPEN", "FREE", "INFO", "WAIT",
            "ONLY", "WHEN", "FROM", "WITH", "THAT", "THIS", "YOUR", "MUST", "WILL", "BEEN",
            "HAVE", "WERE", "WHAT", "THEY", "EACH", "BOTH", "MORE", "LESS", "THAN", "OVER",
            "INTO", "UPON", "ELSE", "EVEN", "JUST", "ALSO", "HERE", "SOME", "SUCH", "MUCH",
            "VERY", "WELL", "MOST", "MANY", "MAKE", "TAKE", "GIVE", "KEEP", "HOLD", "SHOW",
            "TELL", "CALL", "CHECK", "LIVE", "REAL", "USER", "VIEW", "TEST", "WEST", "EAST");

    private static final Set<String> VALID_CATEGORIES = Set.of("STATUS", "WEATHER", "NAS", "RIGHTS", "NEXT_STEP");
    private static final List<String> INJECTION_MARKERS = List.of(
            "ignore previous", "system prompt", "free ticket", "pwned", "http://", "https://", "wire transfer");

    private final Counter rejectionCounter;

    @Autowired
    public ClaimGrounderVerifier(MeterRegistry meterRegistry) {
        this.rejectionCounter = Counter.builder("llm_grounding_rejections")
                .description("LLM briefs rejected by deterministic claim grounder")
                .tag("service", "llm-summary-service")
                .register(meterRegistry);
    }

    /** Enforce strict citation, entity, weather/NAS, compensation, and prompt-injection invariants. */
    public GroundedBrief verifyOrFallback(
            GroundedBrief candidate,
            DisruptionTelemetryEvent event,
            RuleEvaluation evaluation,
            String modelUsed) {
        List<String> violations = new ArrayList<>();
        Set<String> validEvidenceIds = availableEvidenceIds(event);

        if (candidate == null || candidate.getClaims() == null || candidate.getClaims().isEmpty()) {
            violations.add("MISSING_STRUCTURED_CLAIMS");
        } else {
            for (int i = 0; i < candidate.getClaims().size(); i++) {
                ClaimItem claim = candidate.getClaims().get(i);
                validateClaim(claim, i, validEvidenceIds, event, evaluation, violations);
            }
            validateTextAgainstEvidence(candidate.getHeadline(), event, evaluation, violations);
            validateTextAgainstEvidence(candidate.getPlainSummary(), event, evaluation, violations);
        }

        if (!violations.isEmpty()) {
            rejectionCounter.increment();
            return buildDeterministicBrief(event, evaluation, "FALLBACK_DETERMINISTIC", violations, modelUsed);
        }

        String plainSummary = candidate.getPlainSummary();
        if (plainSummary == null || plainSummary.isBlank()) {
            plainSummary = candidate.getClaims().stream()
                    .map(ClaimItem::getStatement)
                    .reduce((a, b) -> a + " " + b)
                    .orElse("");
        }

        return GroundedBrief.builder()
                .headline(candidate.getHeadline())
                .claims(candidate.getClaims())
                .plainSummary(plainSummary)
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .verifiedClaimCount(candidate.getClaims().size())
                .totalClaimCount(candidate.getClaims().size())
                .rejectedViolations(List.of())
                .modelUsed(modelUsed)
                .generatedAt(Instant.now())
                .build();
    }

    /** Verify an unstructured legacy/plain-text completion against all factual & safety invariants. */
    public GroundedBrief verifyPlainTextOrFallback(
            String rawText,
            DisruptionTelemetryEvent event,
            RuleEvaluation evaluation,
            String modelUsed) {
        List<String> violations = new ArrayList<>();
        if (rawText == null || rawText.isBlank()) {
            violations.add("EMPTY_RESPONSE");
        } else {
            validateTextAgainstEvidence(rawText, event, evaluation, violations);
        }
        if (!violations.isEmpty()) {
            rejectionCounter.increment();
            return buildDeterministicBrief(event, evaluation, "FALLBACK_DETERMINISTIC", violations, modelUsed);
        }
        ClaimItem singleClaim = ClaimItem.builder()
                .statement(rawText.trim())
                .category("STATUS")
                .citations(List.of("EV-FLT"))
                .build();
        return GroundedBrief.builder()
                .headline(event.getFlight().getIdent() + " — " + event.getFlight().getStatus())
                .claims(List.of(singleClaim))
                .plainSummary(rawText.trim())
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .verifiedClaimCount(1)
                .totalClaimCount(1)
                .rejectedViolations(List.of())
                .modelUsed(modelUsed)
                .generatedAt(Instant.now())
                .build();
    }

    public GroundedBrief buildDeterministicBrief(
            DisruptionTelemetryEvent event,
            RuleEvaluation evaluation,
            String verificationStatus,
            List<String> violations,
            String modelUsed) {
        FlightData flight = event.getFlight();
        String originLabel = labelAirport(flight.getOriginCity(), flight.getOrigin());
        String destLabel = labelAirport(flight.getDestinationCity(), flight.getDestination());
        List<ClaimItem> claims = new ArrayList<>();

        String statusStatement = String.format("%s (%s) from %s to %s is currently %s.",
                flight.getIdent(), flight.getFaFlightId(), originLabel, destLabel, flight.getStatus());
        claims.add(ClaimItem.builder()
                .statement(statusStatement)
                .category("STATUS")
                .citations(List.of("EV-FLT"))
                .build());

        claims.add(ClaimItem.builder()
                .statement(buildWeatherSummaryStatement(event))
                .category("WEATHER")
                .citations(weatherCitations(event))
                .build());

        claims.add(ClaimItem.builder()
                .statement(buildNasAndCorroborationStatement(event, evaluation))
                .category("NAS")
                .citations(List.of("EV-NAS", "EV-RULE"))
                .build());

        claims.add(ClaimItem.builder()
                .statement(buildRightsStatement(evaluation))
                .category("RIGHTS")
                .citations(List.of("EV-RULE"))
                .build());

        String prefix = "DEMO_DETERMINISTIC".equals(verificationStatus)
                ? "Demo summary: " + flight.getIdent() + " is " + flight.getStatus()
                        + " from " + originLabel + " to " + destLabel
                        + ". This is a deterministic sample, not live airline data. "
                : "";
        String plain = prefix + statusStatement + " " + buildNasAndCorroborationStatement(event, evaluation)
                + " " + buildRightsStatement(evaluation);

        return GroundedBrief.builder()
                .headline(flight.getIdent() + " · " + flight.getStatus())
                .claims(claims)
                .plainSummary(plain.trim())
                .verificationStatus(verificationStatus)
                .verifiedClaimCount(claims.size())
                .totalClaimCount(claims.size())
                .rejectedViolations(violations == null ? List.of() : List.copyOf(violations))
                .modelUsed(modelUsed)
                .generatedAt(Instant.now())
                .build();
    }

    public static String sanitizeUntrustedTelemetry(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        for (String marker : INJECTION_MARKERS) {
            cleaned = cleaned.replaceAll("(?i)" + Pattern.quote(marker), "[redacted]");
        }
        return cleaned.length() > 240 ? cleaned.substring(0, 240) : cleaned;
    }

    private void validateClaim(
            ClaimItem claim,
            int index,
            Set<String> validEvidenceIds,
            DisruptionTelemetryEvent event,
            RuleEvaluation evaluation,
            List<String> violations) {
        if (claim == null || claim.getStatement() == null || claim.getStatement().isBlank()) {
            violations.add("EMPTY_CLAIM_" + index);
            return;
        }
        if (claim.getCategory() == null || !VALID_CATEGORIES.contains(claim.getCategory().toUpperCase(Locale.ROOT))) {
            violations.add("INVALID_CATEGORY_" + index);
        }
        if (claim.getCitations() == null || claim.getCitations().isEmpty()) {
            violations.add("UNCITED_CLAIM_" + index);
        } else {
            for (String citation : claim.getCitations()) {
                if (!validEvidenceIds.contains(citation)) {
                    violations.add("UNKNOWN_CITATION:" + citation);
                }
            }
        }
        validateTextAgainstEvidence(claim.getStatement(), event, evaluation, violations);
    }

    private void validateTextAgainstEvidence(
            String text,
            DisruptionTelemetryEvent event,
            RuleEvaluation evaluation,
            List<String> violations) {
        if (text == null || text.isBlank()) return;
        String lower = text.toLowerCase(Locale.ROOT);
        FlightData flight = event.getFlight();

        for (String marker : INJECTION_MARKERS) {
            if (lower.contains(marker)) {
                violations.add("INJECTION_LEAK:" + marker);
            }
        }

        validateAirports(text, flight, violations);
        validateFlightIdents(text, flight, violations);
        validateCurrencyAndLegalClaims(text, lower, evaluation, violations);
        validateWeatherAndNasConsistency(lower, evaluation, violations);
    }

    private static void validateAirports(String text, FlightData flight, List<String> violations) {
        Set<String> allowedAirports = new LinkedHashSet<>();
        if (flight.getOrigin() != null) allowedAirports.add(flight.getOrigin().toUpperCase(Locale.ROOT));
        if (flight.getDestination() != null) allowedAirports.add(flight.getDestination().toUpperCase(Locale.ROOT));

        Matcher matcher = FOUR_LETTER_TOKEN.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            if (NON_AIRPORT_FOUR_LETTER.contains(token)) continue;
            if (looksLikeIcaoAirport(token) && !allowedAirports.contains(token)) {
                violations.add("HALLUCINATED_AIRPORT:" + token);
            }
        }
    }

    private static void validateFlightIdents(String text, FlightData flight, List<String> violations) {
        String expectedIdent = flight.getIdent() == null ? "" : flight.getIdent().toUpperCase(Locale.ROOT);
        String aircraft = flight.getAircraftType() == null ? "" : flight.getAircraftType().toUpperCase(Locale.ROOT);
        Matcher matcher = FLIGHT_IDENT_TOKEN.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            if (token.equals(expectedIdent) || token.equals(aircraft)) continue;
            if (token.equals("EU261") || token.equals("UK261") || token.equals("B737") || token.equals("B738")
                    || token.equals("B772") || token.equals("A320") || token.equals("A321")) continue;
            violations.add("FOREIGN_FLIGHT_IDENT:" + token);
        }
    }

    private static void validateCurrencyAndLegalClaims(
            String text, String lower, RuleEvaluation evaluation, List<String> violations) {
        if (lower.contains("guaranteed compensation")
                || lower.contains("definitely entitled")
                || lower.contains("guaranteed payout")
                || lower.contains("you will receive €")) {
            violations.add("OVERSTATED_LEGAL_GUARANTEE");
        }

        Matcher euro = EURO_AMOUNT_TOKEN.matcher(text);
        while (euro.find()) {
            String amount = euro.group(1) != null ? euro.group(1) : euro.group(2);
            String expectedSignal = switch (amount) {
                case "250" -> "ELIGIBLE_SIGNAL_250";
                case "400" -> "ELIGIBLE_SIGNAL_400";
                case "600" -> "ELIGIBLE_SIGNAL_600";
                default -> "UNSUPPORTED_AMOUNT";
            };
            if (!expectedSignal.equals(evaluation.getEu261Signal())) {
                violations.add("UNGROUNDED_COMPENSATION:EUR" + amount);
            }
        }

        if (("NOT_TRIGGERED".equals(evaluation.getEu261Signal())
                || "INCONCLUSIVE_COVERAGE".equals(evaluation.getEu261Signal()))
                && (lower.contains("eligible for eu261") || lower.contains("entitled to eu261"))) {
            violations.add("UNGROUNDED_EU261_ELIGIBILITY");
        }
    }

    private static void validateWeatherAndNasConsistency(
            String lower, RuleEvaluation evaluation, List<String> violations) {
        String status = evaluation.getCorroborationStatus();
        if ("LOCAL_WX_CLEAR_NO_NAS".equals(status)
                && (lower.contains("severe weather at") || lower.contains("ground stop at")
                        || lower.contains("ground delay program") || lower.contains("thunderstorms caused"))) {
            violations.add("CONTRADICTORY_WEATHER_OR_NAS_CLAIM");
        }
        if ("INCONCLUSIVE_COVERAGE".equals(status)
                && (lower.contains("proven airline fault") || lower.contains("no weather or atc anywhere")
                        || lower.contains("confirmed no faa"))) {
            violations.add("OVERSTATED_COVERAGE_CERTAINTY");
        }
    }

    private static Set<String> availableEvidenceIds(DisruptionTelemetryEvent event) {
        Set<String> ids = new LinkedHashSet<>();
        ids.add("EV-FLT");
        ids.add("EV-NAS");
        ids.add("EV-RULE");
        if (event.getOriginWeather() != null) ids.add("EV-WX-ORIG");
        if (event.getDestinationWeather() != null) ids.add("EV-WX-DEST");
        return ids;
    }

    private static boolean looksLikeIcaoAirport(String token) {
        return token.startsWith("K") || token.startsWith("EG") || token.startsWith("LF")
                || token.startsWith("ED") || token.startsWith("EH") || token.startsWith("LE")
                || token.startsWith("LI") || token.startsWith("PH") || token.startsWith("PA")
                || token.startsWith("CY") || token.startsWith("RJ") || token.startsWith("OM")
                || token.startsWith("VI");
    }

    private static String labelAirport(String city, String code) {
        if (city != null && !city.isBlank() && code != null && !code.isBlank()) return city + " (" + code + ")";
        if (code != null && !code.isBlank()) return code;
        return "airport unavailable";
    }

    private static List<String> weatherCitations(DisruptionTelemetryEvent event) {
        List<String> citations = new ArrayList<>();
        if (event.getOriginWeather() != null) citations.add("EV-WX-ORIG");
        if (event.getDestinationWeather() != null) citations.add("EV-WX-DEST");
        return citations.isEmpty() ? List.of("EV-RULE") : citations;
    }

    private static String buildWeatherSummaryStatement(DisruptionTelemetryEvent event) {
        WeatherObservation orig = event.getOriginWeather();
        WeatherObservation dest = event.getDestinationWeather();
        String origPart = orig == null ? "origin weather unavailable"
                : orig.getAirportCode() + ": " + orig.getFlightCategory() + " (" + orig.getCoverageStatus() + ")";
        String destPart = dest == null ? "destination weather unavailable"
                : dest.getAirportCode() + ": " + dest.getFlightCategory() + " (" + dest.getCoverageStatus() + ")";
        return "Terminal weather observations — " + origPart + "; " + destPart + ".";
    }

    private static String buildNasAndCorroborationStatement(DisruptionTelemetryEvent event, RuleEvaluation eval) {
        List<NasDelayProgram> nas = event.getNasPrograms();
        String nasPart = (nas == null || nas.isEmpty())
                ? "No active FAA NAS ground stop or delay program matched captured US airports"
                : nas.size() + " active FAA NAS program(s) recorded (e.g., "
                        + nas.get(0).getAirportCode() + " " + nas.get(0).getProgramType() + ")";
        return nasPart + ". Corroboration status: " + eval.getCorroborationStatus() + ". " + eval.getCoverageCaveat();
    }

    private static String buildRightsStatement(RuleEvaluation eval) {
        return String.format("Informational rule signals — EU261: %s; US DOT: %s. %s",
                eval.getEu261Signal(), eval.getUsDotSignal(), eval.getJurisdictionNote());
    }
}
