package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.WeatherObservation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Fetches terminal METAR weather from NOAA AviationWeather.gov (unauthenticated, custom User-Agent)
 * with 15-minute caching and time-windowed observation alignment across flight departure/arrival windows.
 */
@Slf4j
@Component
public class AviationWeatherClient {
    private static final String SOURCE_NAME = "NOAA AviationWeather (METAR)";
    private static final String USER_AGENT =
            "AirlineTracker-FlightTruth/2.0 (https://github.com/Praneshrajan137/Airline-Tracking-System)";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private static final Duration CACHE_TTL = Duration.ofMinutes(15);
    private static final int MAX_CACHE_ENTRIES = 500;
    private static final int MAX_NOAA_HOURS = 72;

    public record WeatherQueryResult(
            Map<String, WeatherObservation> selectedByAirport,
            List<WeatherObservation> windowHistory,
            boolean anyWindowAligned) {}

    private record CachedMetarPayload(Map<String, List<WeatherObservation>> byAirport, Instant expiresAt) {}

    private final WebClient webClient;
    private final boolean demoMode;
    private final int maxCallsPerMinute;
    private final AtomicLong windowStartEpochMinute = new AtomicLong(-1L);
    private final AtomicInteger callsInWindow = new AtomicInteger(0);
    private final ConcurrentHashMap<String, CachedMetarPayload> metarCache = new ConcurrentHashMap<>();

    @Autowired
    public AviationWeatherClient(
            @Value("${aviationweather.base-url:https://aviationweather.gov/api/data}") String baseUrl,
            @Value("${demo.enabled:false}") boolean demoMode,
            @Value("${aviationweather.rate-limit.calls-per-minute:60}") int maxCallsPerMinute) {
        this(WebClient.builder().baseUrl(baseUrl).build(), demoMode, maxCallsPerMinute);
    }

    public AviationWeatherClient(WebClient webClient, boolean demoMode, int maxCallsPerMinute) {
        this.webClient = webClient;
        this.demoMode = demoMode;
        this.maxCallsPerMinute = Math.max(1, maxCallsPerMinute);
    }

    public Map<String, WeatherObservation> getObservations(String ident, String originCode, String destCode) {
        return getObservationsForWindow(ident, originCode, destCode, null, null, null, null)
                .selectedByAirport();
    }

    public WeatherQueryResult getObservationsForWindow(
            String ident,
            String originCode,
            String destCode,
            Instant originStart,
            Instant originEnd,
            Instant destStart,
            Instant destEnd) {
        Map<String, WeatherObservation> selected = new LinkedHashMap<>();
        List<WeatherObservation> history = new ArrayList<>();

        String origin = AirportCatalog.toIcao(originCode);
        String dest = AirportCatalog.toIcao(destCode);
        if (origin == null && dest == null) {
            return new WeatherQueryResult(selected, history, false);
        }

        if (demoMode) {
            if (origin != null) {
                WeatherObservation origObs = DemoTelemetryFixtures.weatherFor(ident, origin);
                selected.put(origin, origObs);
                history.add(origObs);
            }
            if (dest != null) {
                WeatherObservation destObs = DemoTelemetryFixtures.weatherFor(ident, dest);
                selected.put(dest, destObs);
                history.add(destObs);
            }
            return new WeatherQueryResult(selected, history, true);
        }

        List<String> ids = List.of(origin, dest).stream().filter(Objects::nonNull).distinct().toList();
        Integer hours = computeHoursWindow(originStart, destStart);
        Map<String, List<WeatherObservation>> fetchedByAirport = fetchOrCacheMetars(ids, hours);

        boolean originAligned = false;
        boolean destAligned = false;

        if (origin != null) {
            WeatherObservation chosenOrigin = selectForAirportWindow(
                    origin, fetchedByAirport.get(origin), originStart, originEnd, history);
            selected.put(origin, chosenOrigin);
            originAligned = Boolean.TRUE.equals(chosenOrigin.getWindowAligned());
        }
        if (dest != null) {
            WeatherObservation chosenDest = selectForAirportWindow(
                    dest, fetchedByAirport.get(dest), destStart, destEnd, history);
            selected.put(dest, chosenDest);
            destAligned = Boolean.TRUE.equals(chosenDest.getWindowAligned());
        }

        return new WeatherQueryResult(selected, history, originAligned && destAligned);
    }

    private Map<String, List<WeatherObservation>> fetchOrCacheMetars(List<String> ids, Integer hours) {
        String cacheKey = String.join(",", ids) + "|h=" + (hours == null ? "latest" : hours);
        Instant now = Instant.now();
        CachedMetarPayload cached = metarCache.get(cacheKey);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return cached.byAirport();
        }

        if (!allowClientRequest()) {
            log.warn("NOAA AviationWeather client budget reached; marking weather UNAVAILABLE");
            return Map.of();
        }

        try {
            String body = webClient.get()
                    .uri(uriBuilder -> {
                        var builder = uriBuilder.path("/metar")
                                .queryParam("ids", String.join(",", ids))
                                .queryParam("format", "json");
                        if (hours != null) {
                            builder = builder.queryParam("hours", hours);
                        }
                        return builder.build();
                    })
                    .header("User-Agent", USER_AGENT)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(TIMEOUT)
                    .block();
            Map<String, List<WeatherObservation>> parsed = parseMetarWindow(body);
            if (!parsed.isEmpty()) {
                if (metarCache.size() >= MAX_CACHE_ENTRIES) {
                    metarCache.clear();
                }
                metarCache.put(cacheKey, new CachedMetarPayload(parsed, now.plus(CACHE_TTL)));
            }
            return parsed;
        } catch (Exception exception) {
            log.warn("NOAA METAR fetch failed for {} ({})", ids, exception.getClass().getSimpleName());
            return Map.of();
        }
    }

    Map<String, WeatherObservation> parseMetarArray(String jsonBody) {
        Map<String, List<WeatherObservation>> window = parseMetarWindow(jsonBody);
        Map<String, WeatherObservation> latestOnly = new LinkedHashMap<>();
        window.forEach((code, list) -> {
            if (!list.isEmpty()) {
                latestOnly.put(code, list.get(0));
            }
        });
        return latestOnly;
    }

    Map<String, List<WeatherObservation>> parseMetarWindow(String jsonBody) {
        Map<String, List<WeatherObservation>> parsed = new LinkedHashMap<>();
        if (jsonBody == null || jsonBody.isBlank()) return parsed;
        try {
            JsonNode root = JSON.readTree(jsonBody);
            if (!root.isArray()) return parsed;
            for (JsonNode node : root) {
                String code = firstNonBlank(node, "icaoId", "stationId");
                if (code == null) continue;
                String upper = code.toUpperCase(Locale.ROOT);
                WeatherObservation obs = WeatherObservation.builder()
                        .airportCode(upper)
                        .flightCategory(nonBlankOrDefault(node.path("fltCat").asText(null), "UNKNOWN"))
                        .visibilityStatuteMi(parseVisibility(node.get("visib")))
                        .windDirDegrees(nullableInt(node.get("wdir")))
                        .windSpeedKt(nullableInt(node.get("wspd")))
                        .windGustKt(nullableInt(node.get("wgst")))
                        .ceilingFt(extractCeilingFt(node.get("clouds")))
                        .wxString(nonBlankOrNull(node.path("wxString").asText(null)))
                        .rawMetar(nonBlankOrNull(node.path("rawOb").asText(null)))
                        .observedAt(parseObsTime(node.get("obsTime")))
                        .source(SOURCE_NAME)
                        .coverageStatus("METAR_AVAILABLE")
                        .build();
                parsed.computeIfAbsent(upper, ignored -> new ArrayList<>()).add(obs);
            }
            // Keep observations ordered newest first per station
            parsed.values().forEach(list -> list.sort(Comparator.comparing(
                    WeatherObservation::getObservedAt, Comparator.nullsLast(Comparator.reverseOrder()))));
        } catch (Exception exception) {
            log.warn("Failed to parse NOAA METAR JSON payload ({})", exception.getClass().getSimpleName());
        }
        return parsed;
    }

    private static WeatherObservation selectForAirportWindow(
            String airportCode,
            List<WeatherObservation> observations,
            Instant windowStart,
            Instant windowEnd,
            List<WeatherObservation> historyOut) {
        if (observations == null || observations.isEmpty()) {
            return unavailable(airportCode);
        }

        if (windowStart == null) {
            WeatherObservation latest = copyWithWindowMeta(observations.get(0), true, "LATEST_CURRENT", 1);
            historyOut.add(latest);
            return latest;
        }

        Instant bufferedStart = windowStart.minus(Duration.ofHours(2));
        Instant effectiveEnd = windowEnd != null ? windowEnd : windowStart.plus(Duration.ofHours(3));
        Instant bufferedEnd = effectiveEnd.plus(Duration.ofHours(1));

        List<WeatherObservation> inWindow = observations.stream()
                .filter(obs -> obs.getObservedAt() != null
                        && !obs.getObservedAt().isBefore(bufferedStart)
                        && !obs.getObservedAt().isAfter(bufferedEnd))
                .toList();

        if (!inWindow.isEmpty()) {
            historyOut.addAll(inWindow);
            Instant midpoint = bufferedStart.plus(Duration.between(bufferedStart, bufferedEnd).dividedBy(2));
            WeatherObservation worstOrClosest = inWindow.stream()
                    .max(Comparator
                            .comparingInt(AviationWeatherClient::severityRank)
                            .thenComparingInt(obs -> obs.getWindGustKt() != null ? obs.getWindGustKt() : 0)
                            .thenComparing(Comparator.comparingLong(
                                    (WeatherObservation obs) -> Math.abs(Duration.between(obs.getObservedAt(), midpoint).toMinutes()))
                                    .reversed()))
                    .orElse(inWindow.get(0));
            String reason = severityRank(worstOrClosest) > 1 ? "FLIGHT_WINDOW_WORST" : "FLIGHT_WINDOW_CLOSEST";
            return copyWithWindowMeta(worstOrClosest, true, reason, inWindow.size());
        }

        WeatherObservation latestFallback = copyWithWindowMeta(
                observations.get(0), false, "LATEST_ONLY_OUTSIDE_WINDOW", observations.size());
        historyOut.add(latestFallback);
        return latestFallback;
    }

    private static int severityRank(WeatherObservation obs) {
        if (obs == null) return 0;
        String wx = obs.getWxString() == null ? "" : obs.getWxString().toUpperCase(Locale.ROOT);
        if (wx.contains("TS") || wx.contains("FZ") || wx.contains("GR")) return 5;
        String cat = obs.getFlightCategory() == null ? "" : obs.getFlightCategory().toUpperCase(Locale.ROOT);
        return switch (cat) {
            case "LIFR" -> 4;
            case "IFR" -> 3;
            case "MVFR" -> 2;
            case "VFR" -> 1;
            default -> 0;
        };
    }

    private static Integer computeHoursWindow(Instant originStart, Instant destStart) {
        Instant earliest = null;
        if (originStart != null && destStart != null) {
            earliest = originStart.isBefore(destStart) ? originStart : destStart;
        } else if (originStart != null) {
            earliest = originStart;
        } else if (destStart != null) {
            earliest = destStart;
        }
        if (earliest == null) return null;
        long hoursBack = Duration.between(earliest.minus(Duration.ofHours(2)), Instant.now()).toHours() + 1;
        if (hoursBack <= 0) return 2;
        return (int) Math.min(MAX_NOAA_HOURS, Math.max(2L, hoursBack));
    }

    private static WeatherObservation copyWithWindowMeta(
            WeatherObservation base, boolean aligned, String reason, int count) {
        return WeatherObservation.builder()
                .airportCode(base.getAirportCode())
                .flightCategory(base.getFlightCategory())
                .visibilityStatuteMi(base.getVisibilityStatuteMi())
                .windDirDegrees(base.getWindDirDegrees())
                .windSpeedKt(base.getWindSpeedKt())
                .windGustKt(base.getWindGustKt())
                .ceilingFt(base.getCeilingFt())
                .wxString(base.getWxString())
                .rawMetar(base.getRawMetar())
                .observedAt(base.getObservedAt())
                .source(base.getSource())
                .coverageStatus(base.getCoverageStatus())
                .windowAligned(aligned)
                .selectionReason(reason)
                .windowObservationCount(count)
                .build();
    }

    private boolean allowClientRequest() {
        long currentMinute = Instant.now().getEpochSecond() / 60L;
        long previous = windowStartEpochMinute.get();
        if (previous != currentMinute && windowStartEpochMinute.compareAndSet(previous, currentMinute)) {
            callsInWindow.set(0);
        }
        return callsInWindow.incrementAndGet() <= maxCallsPerMinute;
    }

    static Double parseVisibility(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return node.asDouble();
        String raw = node.asText("").trim().replace("+", "");
        if (raw.isEmpty()) return null;
        try {
            if (raw.contains(" ")) {
                String[] parts = raw.split("\\s+", 2);
                return Double.parseDouble(parts[0]) + parseFraction(parts[1]);
            }
            if (raw.contains("/")) {
                return parseFraction(raw);
            }
            return Double.parseDouble(raw);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static double parseFraction(String fraction) {
        String[] parts = fraction.split("/", 2);
        if (parts.length != 2) return Double.parseDouble(fraction);
        double denominator = Double.parseDouble(parts[1]);
        return denominator == 0 ? 0.0 : Double.parseDouble(parts[0]) / denominator;
    }

    static Integer extractCeilingFt(JsonNode clouds) {
        if (clouds == null || !clouds.isArray()) return null;
        Integer lowestCeiling = null;
        for (JsonNode layer : clouds) {
            String cover = layer.path("cover").asText("").toUpperCase(Locale.ROOT);
            if (!"BKN".equals(cover) && !"OVC".equals(cover) && !"VV".equals(cover)) continue;
            Integer base = nullableInt(layer.get("base"));
            if (base != null && (lowestCeiling == null || base < lowestCeiling)) {
                lowestCeiling = base;
            }
        }
        return lowestCeiling;
    }

    private static Instant parseObsTime(JsonNode node) {
        if (node == null || node.isNull()) return null;
        if (node.isNumber()) return Instant.ofEpochSecond(node.asLong());
        try {
            return Instant.parse(node.asText());
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Integer nullableInt(JsonNode node) {
        return node != null && node.isNumber() ? node.asInt() : null;
    }

    private static WeatherObservation unavailable(String code) {
        return WeatherObservation.builder()
                .airportCode(code)
                .flightCategory("UNKNOWN")
                .source(SOURCE_NAME)
                .coverageStatus("UNAVAILABLE")
                .windowAligned(false)
                .selectionReason("UNAVAILABLE")
                .windowObservationCount(0)
                .build();
    }

    private static String firstNonBlank(JsonNode node, String... fields) {
        for (String field : fields) {
            String value = nonBlankOrNull(node.path(field).asText(null));
            if (value != null) return value;
        }
        return null;
    }

    private static String nonBlankOrDefault(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value.trim();
    }

    private static String nonBlankOrNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
