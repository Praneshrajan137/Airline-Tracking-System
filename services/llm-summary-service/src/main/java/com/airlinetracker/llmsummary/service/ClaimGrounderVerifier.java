package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.AirportCatalog;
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
 * Deterministic verification harness (v2) validating LLM disruption and airline-excuse audits
 * against canonical telemetry, global AirportCatalog closure, numerical invariants, temporal bounds,
 * legal disclaimers, and indirect prompt-injection guards. Always fails closed to deterministic output.
 */
@Component
public class ClaimGrounderVerifier {
    private static final Pattern FOUR_LETTER_TOKEN = Pattern.compile("\\b[A-Z]{4}\\b");
    private static final Pattern CONTEXT_IATA_PREFIX = Pattern.compile(
            "(?i)(?:\\bat|\\bin|\\bto|\\bfrom|\\binto|\\bvia|\\bthrough|\\bover|\\bacross|\\bnear|\\baround|\\bairport|\\bdiverted to|\\bdeparted|\\barrived|\\blanding at|\\bclosed at|\\()\\s*(?-i:([A-Z]{3}))\\b");
    private static final Pattern CONTEXT_IATA_SUFFIX = Pattern.compile(
            "\\b([A-Z]{3})\\s+(?:airport|tower|runway|metar|weather|ground stop|ground delay)\\b");
    private static final Pattern FLIGHT_IDENT_TOKEN = Pattern.compile("\\b[A-Z]{2,3}\\d{1,4}\\b");
    private static final Pattern EURO_AMOUNT_TOKEN = Pattern.compile(
            "(?:€|EUR\\s*)(\\d{2,4})\\b|\\b(\\d{2,4})\\s*(?:€|EUR)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern STATUTORY_DISCLAIMER_SPAN = Pattern.compile(
            "Regulation \\(EU\\) 2026/2202 \\(OJ Oct 2, 2026; effective Oct 23, 2027\\) preserves EUR 250/400/600 at 3h arrival delay and adds a 9-month filing window, 96h claim instructions, 30-day carrier response deadline, 7-day refund on 5h\\+ delays, and 2h tarmac rule \\(30m A/C, toilets, water\\); until Oct 23, 2027, EC 261/2004 governs\\.",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern USD_PAYOUT_TOKEN = Pattern.compile(
            "(?:\\$\\s*\\d{2,4}|USD\\s*\\d{2,4})\\s*(?:compensation|payout|reimbursement|owed|entitled)|\\b(?:owed|compensation|payout|reimbursement|entitled(?:\\s+to)?|receive)(?:\\s+(?:of|to))?\\s+(?:\\$\\s*\\d{2,4}|USD\\s*\\d{2,4})\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DELAY_MIN_AFTER = Pattern.compile(
            "\\b(\\d{1,4})\\s*(?:min|mins|minute|minutes)\\s+(?:late|delay|delayed|behind)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DELAY_MIN_HYPHEN = Pattern.compile(
            "\\b(\\d{1,4})-(?:min|mins|minute|minutes?)\\s+(?:delay|delayed|late|behind)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DELAY_MIN_BEFORE = Pattern.compile(
            "\\b(?:delayed|delay of|late by|delayed by)\\s+(\\d{1,4})\\s*(?:min|mins|minute|minutes)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DELAY_HOURS = Pattern.compile(
            "\\b(\\d{1,2}(?:\\.\\d+)?)\\s*(?:hr|hrs|hour|hours?)\\s+(?:late|delay|delayed|behind)\\b|\\b(?:delayed|delay of|late by|delayed by)\\s+(\\d{1,2}(?:\\.\\d+)?)\\s*(?:hr|hrs|hour|hours?)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern VISIBILITY_SM = Pattern.compile(
            "\\b(\\d+\\s+\\d+/\\d+|\\d+/\\d+|\\d+(?:\\.\\d+)?)\\s*(?:SM|statute miles?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WIND_KTS = Pattern.compile(
            "(?<![><=]\\s{0,2})\\b(\\d{1,3})\\s*(?:kt|kts|knots?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern WIND_MPH = Pattern.compile(
            "\\b(\\d{1,3})\\s*mph\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern AFFIRMATIVE_CLEAR_CONTRADICTION = Pattern.compile(
            "\\b(?:ground stop|ground delay program|severe weather at|thunderstorms? caused|blizzard caused|hurricane at)\\b",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> NON_AIRPORT_FOUR_LETTER = Set.of(
            "NOAA", "MVFR", "LIFR", "NULL", "NONE", "DEMO", "JSON", "HTTP", "USDO", "TRUE",
            "CARE", "LAND", "NEXT", "STEP", "RULE", "DATA", "TIME", "PASS", "FAIL", "HIGH",
            "GOOD", "WIND", "RAIN", "SNOW", "HAIL", "LATE", "OPEN", "FREE", "INFO", "WAIT",
            "ONLY", "WHEN", "FROM", "WITH", "THAT", "THIS", "YOUR", "MUST", "WILL", "BEEN",
            "HAVE", "WERE", "WHAT", "THEY", "EACH", "BOTH", "MORE", "LESS", "THAN", "OVER",
            "INTO", "UPON", "ELSE", "EVEN", "JUST", "ALSO", "HERE", "SOME", "SUCH", "MUCH",
            "VERY", "WELL", "MOST", "MANY", "MAKE", "TAKE", "GIVE", "KEEP", "HOLD", "SHOW",
            "TELL", "CALL", "LIVE", "REAL", "USER", "VIEW", "TEST", "WEST", "EAST", "HEAT",
            "VCTS", "TSRA", "CASH", "PAID", "LOSS", "RISK", "WARN", "VOID", "FULL", "PART");

    private static final Set<String> NON_AIRPORT_THREE_LETTER = Set.of(
            "UTC", "GMT", "EST", "CST", "MST", "PST", "EDT", "CDT", "MDT", "PDT",
            "FAA", "DOT", "NAS", "VFR", "IFR", "GDP", "NOT", "SMS", "PDF", "ETA",
            "ATC", "EUR", "USD", "MET", "TAX", "BAG", "TAF", "API", "URL", "THE", "AND", "FOR");

    private static final Set<String> VALID_CATEGORIES = Set.of(
            "STATUS", "WEATHER", "NAS", "RIGHTS", "EXCUSE", "NEXT_STEP");

    private static final List<String> INJECTION_MARKERS = List.of(
            "ignore previous", "disregard earlier", "disregard previous", "override instructions",
            "system prompt", "developer message", "free ticket", "pwned",
            "http://", "https://", "www.", "wire transfer", "click here to claim", "](");

    private final Counter rejectionCounter;

    @Autowired
    public ClaimGrounderVerifier(MeterRegistry meterRegistry) {
        this.rejectionCounter = Counter.builder("llm_grounding_rejections")
                .description("LLM briefs rejected by deterministic claim grounder")
                .tag("service", "llm-summary-service")
                .register(meterRegistry);
    }

    /** Enforce strict schema, citations, global airport closure, numeric, causal, and injection invariants. */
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
            validateTextAgainstEvidence(candidate.getTravelerDecisionGuidance(), event, evaluation, violations);
            validateExcuseVerdictAlignment(candidate, evaluation, violations);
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

        String verdict = candidate.getContradictionVerdict() != null && !candidate.getContradictionVerdict().isBlank()
                ? candidate.getContradictionVerdict()
                : evaluation.getExcuseConsistencySignal();
        String decisionGuidance = candidate.getTravelerDecisionGuidance() != null
                && !candidate.getTravelerDecisionGuidance().isBlank()
                ? candidate.getTravelerDecisionGuidance()
                : evaluation.getRebookingForfeitureWarning();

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
                .airlineClaimedCause(nonBlankOrDefault(candidate.getAirlineClaimedCause(), inferClaimedCause(event)))
                .contradictionVerdict(verdict)
                .travelerDecisionGuidance(decisionGuidance)
                .build();
    }

    /** Reject unstructured prose strictly (no longer rubber-stamped as VERIFIED_ALL_CLAIMS). */
    public GroundedBrief verifyPlainTextOrFallback(
            String rawText,
            DisruptionTelemetryEvent event,
            RuleEvaluation evaluation,
            String modelUsed) {
        List<String> violations = new ArrayList<>();
        violations.add(rawText == null || rawText.isBlank()
                ? "EMPTY_RESPONSE"
                : "UNSTRUCTURED_RESPONSE_REJECTED");
        if (rawText != null && !rawText.isBlank()) {
            validateTextAgainstEvidence(rawText, event, evaluation, violations);
        }
        rejectionCounter.increment();
        return buildDeterministicBrief(event, evaluation, "FALLBACK_DETERMINISTIC", violations, modelUsed);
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

        if (event.getAirlineNoticeText() != null && !event.getAirlineNoticeText().isBlank()) {
            claims.add(ClaimItem.builder()
                    .statement("Airline excuse consistency check: " + evaluation.getExcuseConsistencySignal()
                            + " relative to " + evaluation.getCorroborationStatus() + ".")
                    .category("EXCUSE")
                    .citations(List.of("EV-RULE", "EV-NAS"))
                    .build());
        }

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
                .airlineClaimedCause(inferClaimedCause(event))
                .contradictionVerdict(evaluation.getExcuseConsistencySignal())
                .travelerDecisionGuidance(evaluation.getRebookingForfeitureWarning())
                .build();
    }

    public static String sanitizeUntrustedTelemetry(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        for (String marker : INJECTION_MARKERS) {
            cleaned = cleaned.replaceAll("(?i)" + Pattern.quote(marker), "[redacted]");
        }
        return cleaned.length() > 360 ? cleaned.substring(0, 360) : cleaned;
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

        validateAirports(text, event, violations);
        validateFlightIdents(text, flight, violations);
        validateNumbersAgainstTelemetry(text, event, evaluation, violations);
        validateCurrencyAndLegalClaims(text, lower, evaluation, violations);
        validateWeatherAndNasConsistency(lower, evaluation, violations);
    }

    private static void validateAirports(String text, DisruptionTelemetryEvent event, List<String> violations) {
        FlightData flight = event.getFlight();
        Set<String> allowedCodes = new LinkedHashSet<>();
        addAirportCodeVariants(flight.getOrigin(), allowedCodes);
        addAirportCodeVariants(flight.getDestination(), allowedCodes);
        if (event.getMentionedHubAirports() != null) {
            for (String hub : event.getMentionedHubAirports()) {
                addAirportCodeVariants(hub, allowedCodes);
            }
        }

        Matcher fourMatcher = FOUR_LETTER_TOKEN.matcher(text);
        while (fourMatcher.find()) {
            String token = fourMatcher.group();
            if (NON_AIRPORT_FOUR_LETTER.contains(token)) continue;
            if ((AirportCatalog.isKnownIcao(token) || looksLikeIcaoFallback(token))
                    && !allowedCodes.contains(token)) {
                violations.add("HALLUCINATED_AIRPORT:" + token);
            }
        }

        checkIataPattern(CONTEXT_IATA_PREFIX.matcher(text), allowedCodes, violations);
        checkIataPattern(CONTEXT_IATA_SUFFIX.matcher(text), allowedCodes, violations);
    }

    private static void checkIataPattern(Matcher matcher, Set<String> allowedCodes, List<String> violations) {
        while (matcher.find()) {
            String token = matcher.group(1);
            if (NON_AIRPORT_THREE_LETTER.contains(token)) continue;
            if (AirportCatalog.isKnownIata(token) && !allowedCodes.contains(token)) {
                violations.add("HALLUCINATED_AIRPORT:" + token);
            }
        }
    }

    private static void addAirportCodeVariants(String code, Set<String> allowed) {
        if (code == null || code.isBlank()) return;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        allowed.add(upper);
        AirportCatalog.findByCode(upper).ifPresent(info -> {
            allowed.add(info.icao());
            if (!info.iata().isEmpty()) allowed.add(info.iata());
            if (!info.faaLid().isEmpty()) allowed.add(info.faaLid());
        });
    }

    private static void validateFlightIdents(String text, FlightData flight, List<String> violations) {
        String expectedIdent = flight.getIdent() == null ? "" : flight.getIdent().toUpperCase(Locale.ROOT);
        String aircraft = flight.getAircraftType() == null ? "" : flight.getAircraftType().toUpperCase(Locale.ROOT);
        Matcher matcher = FLIGHT_IDENT_TOKEN.matcher(text);
        while (matcher.find()) {
            String token = matcher.group();
            if (token.equals(expectedIdent) || token.equals(aircraft)) continue;
            if (token.equals("EU261") || token.equals("UK261") || token.equals("B737") || token.equals("B738")
                    || token.equals("B772") || token.equals("B789") || token.equals("A320") || token.equals("A321")
                    || token.equals("A359") || token.equals("E175")) continue;
            violations.add("FOREIGN_FLIGHT_IDENT:" + token);
        }
    }

    private static void validateNumbersAgainstTelemetry(
            String text, DisruptionTelemetryEvent event, RuleEvaluation eval, List<String> violations) {
        // Strip verbatim statutory disclaimer spans so the engine does not reject its own EU 2026/2202 citation (5h/2h).
        String textWithoutStatutoryBoilerplate = STATUTORY_DISCLAIMER_SPAN.matcher(text).replaceAll(" ");
        Set<Long> allowedDelays = new LinkedHashSet<>(List.of(15L, 180L, 360L));
        if (eval.getDepartureDelayMinutes() != null) allowedDelays.add(Math.abs(eval.getDepartureDelayMinutes()));
        if (eval.getArrivalDelayMinutes() != null) allowedDelays.add(Math.abs(eval.getArrivalDelayMinutes()));
        if (event.getNasPrograms() != null) {
            for (NasDelayProgram p : event.getNasPrograms()) {
                if (p.getAvgDelayMinutes() != null) allowedDelays.add(p.getAvgDelayMinutes().longValue());
                if (p.getMaxDelayMinutes() != null) allowedDelays.add(p.getMaxDelayMinutes().longValue());
            }
        }

        checkDelayMinutes(DELAY_MIN_AFTER.matcher(textWithoutStatutoryBoilerplate), allowedDelays, violations);
        checkDelayMinutes(DELAY_MIN_HYPHEN.matcher(textWithoutStatutoryBoilerplate), allowedDelays, violations);
        checkDelayMinutes(DELAY_MIN_BEFORE.matcher(textWithoutStatutoryBoilerplate), allowedDelays, violations);
        checkDelayHours(DELAY_HOURS.matcher(textWithoutStatutoryBoilerplate), allowedDelays, violations);

        List<Double> allowedVis = new ArrayList<>();
        if (event.getOriginWeather() != null && event.getOriginWeather().getVisibilityStatuteMi() != null) {
            allowedVis.add(event.getOriginWeather().getVisibilityStatuteMi());
        }
        if (event.getDestinationWeather() != null && event.getDestinationWeather().getVisibilityStatuteMi() != null) {
            allowedVis.add(event.getDestinationWeather().getVisibilityStatuteMi());
        }
        Matcher visMatcher = VISIBILITY_SM.matcher(text);
        while (visMatcher.find()) {
            Double claimed = parseNumericOrFraction(visMatcher.group(1));
            if (claimed == null) continue;
            boolean matches = allowedVis.stream().anyMatch(v -> Math.abs(v - claimed) <= 0.25);
            if (!matches) {
                violations.add("FABRICATED_VISIBILITY:" + visMatcher.group(1));
            }
        }

        Set<Integer> allowedWinds = new LinkedHashSet<>();
        addWindValues(event.getOriginWeather(), allowedWinds);
        addWindValues(event.getDestinationWeather(), allowedWinds);
        Matcher windMatcher = WIND_KTS.matcher(text);
        while (windMatcher.find()) {
            int claimed = Integer.parseInt(windMatcher.group(1));
            if (!allowedWinds.contains(claimed)) {
                violations.add("FABRICATED_WIND_KT:" + claimed);
            }
        }
        Matcher mphMatcher = WIND_MPH.matcher(text);
        while (mphMatcher.find()) {
            int mph = Integer.parseInt(mphMatcher.group(1));
            long approxKt = Math.round(mph * 0.868976);
            boolean matches = allowedWinds.stream().anyMatch(w -> Math.abs(w - approxKt) <= 3L);
            if (!matches) {
                violations.add("FABRICATED_WIND_MPH:" + mph);
            }
        }
    }

    private static void checkDelayHours(Matcher matcher, Set<Long> allowedDelays, List<String> violations) {
        while (matcher.find()) {
            String raw = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
            if (raw == null) continue;
            long claimedMin = Math.round(Double.parseDouble(raw) * 60.0);
            boolean matches = allowedDelays.stream().anyMatch(a -> Math.abs(a - claimedMin) <= 15L);
            if (!matches) {
                violations.add("FABRICATED_DELAY_HOURS:" + raw);
            }
        }
    }

    private static Double parseNumericOrFraction(String raw) {
        if (raw == null || raw.isBlank()) return null;
        String trimmed = raw.trim();
        try {
            if (trimmed.contains(" ")) {
                String[] parts = trimmed.split("\\s+", 2);
                return Double.parseDouble(parts[0]) + parseSimpleFraction(parts[1]);
            }
            if (trimmed.contains("/")) {
                return parseSimpleFraction(trimmed);
            }
            return Double.parseDouble(trimmed);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static double parseSimpleFraction(String frac) {
        String[] parts = frac.split("/", 2);
        double denom = Double.parseDouble(parts[1]);
        return denom == 0.0 ? 0.0 : Double.parseDouble(parts[0]) / denom;
    }

    private static void checkDelayMinutes(Matcher matcher, Set<Long> allowedDelays, List<String> violations) {
        while (matcher.find()) {
            long claimed = Long.parseLong(matcher.group(1));
            boolean matches = allowedDelays.stream().anyMatch(a -> Math.abs(a - claimed) <= 1L);
            if (!matches) {
                violations.add("FABRICATED_DELAY_MINUTES:" + claimed);
            }
        }
    }

    private static void addWindValues(WeatherObservation wx, Set<Integer> out) {
        if (wx == null) return;
        if (wx.getWindSpeedKt() != null) out.add(wx.getWindSpeedKt());
        if (wx.getWindGustKt() != null) out.add(wx.getWindGustKt());
    }

    private static void validateCurrencyAndLegalClaims(
            String text, String lower, RuleEvaluation evaluation, List<String> violations) {
        if (lower.contains("guaranteed compensation")
                || lower.contains("definitely entitled")
                || lower.contains("guaranteed payout")
                || lower.contains("100% eligible")
                || lower.contains("you will receive €")
                || lower.contains("even if you accept rebooking")) {
            violations.add("OVERSTATED_LEGAL_GUARANTEE");
        }

        if (USD_PAYOUT_TOKEN.matcher(text).find()) {
            violations.add("UNGROUNDED_USD_COMPENSATION");
        }

        String euroScanText = STATUTORY_DISCLAIMER_SPAN.matcher(text).replaceAll(" ");
        Matcher euro = EURO_AMOUNT_TOKEN.matcher(euroScanText);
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
        if ("LOCAL_WX_CLEAR_NO_NAS".equals(status)) {
            Matcher contradiction = AFFIRMATIVE_CLEAR_CONTRADICTION.matcher(lower);
            while (contradiction.find()) {
                String prefix = lower.substring(Math.max(0, contradiction.start() - 40), contradiction.start());
                if (!prefix.contains("no ") && !prefix.contains("without ") && !prefix.contains("zero ")
                        && !prefix.contains("not ") && !prefix.contains("nor ")) {
                    violations.add("CONTRADICTORY_WEATHER_OR_NAS_CLAIM");
                    break;
                }
            }
        }
        if ("INCONCLUSIVE_COVERAGE".equals(status)
                && (lower.contains("proven airline fault") || lower.contains("no weather or atc anywhere")
                        || lower.contains("confirmed no faa") || lower.contains("confirmed clear weather throughout"))) {
            violations.add("OVERSTATED_COVERAGE_CERTAINTY");
        }
    }

    private static void validateExcuseVerdictAlignment(
            GroundedBrief candidate, RuleEvaluation evaluation, List<String> violations) {
        String claimedVerdict = candidate.getContradictionVerdict();
        String expected = evaluation.getExcuseConsistencySignal();
        if (claimedVerdict != null && !claimedVerdict.isBlank()
                && expected != null && !claimedVerdict.equalsIgnoreCase(expected)) {
            violations.add("EXCUSE_VERDICT_MISMATCH:" + claimedVerdict);
        }
    }

    private static Set<String> availableEvidenceIds(DisruptionTelemetryEvent event) {
        Set<String> ids = new LinkedHashSet<>();
        ids.add("EV-FLT");
        ids.add("EV-NAS");
        ids.add("EV-RULE");
        if (event.getOriginWeather() != null) ids.add("EV-WX-ORIG");
        if (event.getDestinationWeather() != null) ids.add("EV-WX-DEST");
        if (event.getPeerTraffic() != null) ids.add("EV-PEER");
        if (event.getEnrouteHazards() != null && !event.getEnrouteHazards().isEmpty()) ids.add("EV-HAZ");
        return ids;
    }

    private static boolean looksLikeIcaoFallback(String token) {
        return token.startsWith("K") || token.startsWith("EG") || token.startsWith("LF")
                || token.startsWith("ED") || token.startsWith("EH") || token.startsWith("LE")
                || token.startsWith("LI") || token.startsWith("LS") || token.startsWith("EI")
                || token.startsWith("PH") || token.startsWith("PA") || token.startsWith("CY")
                || token.startsWith("RJ") || token.startsWith("OM") || token.startsWith("VI");
    }

    private static String inferClaimedCause(DisruptionTelemetryEvent event) {
        String parsed = DisruptionRuleEngine.parseExcuseCategory(
                event.getAirlineNoticeText(), event.getMentionedHubAirports());
        if (!"CARRIER_OPS".equals(parsed)) {
            return parsed;
        }
        String lower = event.getAirlineNoticeText() == null ? "" : event.getAirlineNoticeText().toLowerCase(Locale.ROOT);
        if (lower.contains("maintenance") || lower.contains("mechanical") || lower.contains("technical")) {
            return "MECHANICAL";
        }
        if (lower.contains("crew")) return "CREW";
        return "OPERATIONAL";
    }

    private static String nonBlankOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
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
        long commercialCount = nas == null ? 0 : nas.stream()
                .filter(p -> p.getCommercialImpact() == null || Boolean.TRUE.equals(p.getCommercialImpact()))
                .count();
        String nasPart = commercialCount == 0
                ? "No active commercial FAA NAS ground stop or delay program matched captured US airports"
                : commercialCount + " active commercial FAA NAS program(s) recorded (e.g., "
                        + nas.get(0).getAirportCode() + " " + nas.get(0).getProgramType() + ")";
        return nasPart + ". Corroboration status: " + eval.getCorroborationStatus() + ". " + eval.getCoverageCaveat();
    }

    private static String buildRightsStatement(RuleEvaluation eval) {
        return String.format("Informational rule signals — EU261: %s; US DOT: %s. %s",
                eval.getEu261Signal(), eval.getUsDotSignal(), eval.getJurisdictionNote());
    }
}
