package com.airlinetracker.flightdata.client;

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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Fetches terminal METAR weather from NOAA AviationWeather.gov (unauthenticated, custom User-Agent).
 * Returns explicit UNAVAILABLE observations rather than failing flight lookups when upstream weather fails.
 */
@Slf4j
@Component
public class AviationWeatherClient {
    private static final String SOURCE_NAME = "NOAA AviationWeather (METAR)";
    private static final String USER_AGENT =
            "AirlineTracker-FlightTruth/1.0 (https://github.com/Praneshrajan137/Airline-Tracking-System)";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(4);

    private final WebClient webClient;
    private final boolean demoMode;
    private final int maxCallsPerMinute;
    private final AtomicLong windowStartEpochMinute = new AtomicLong(-1L);
    private final AtomicInteger callsInWindow = new AtomicInteger(0);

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

    public Map<String, WeatherObservation> getObservations(String ident, String originIcao, String destIcao) {
        Map<String, WeatherObservation> result = new LinkedHashMap<>();
        String origin = normalizeIcao(originIcao);
        String dest = normalizeIcao(destIcao);
        if (origin == null && dest == null) return result;

        if (demoMode) {
            if (origin != null) result.put(origin, DemoTelemetryFixtures.weatherFor(ident, origin));
            if (dest != null) result.put(dest, DemoTelemetryFixtures.weatherFor(ident, dest));
            return result;
        }

        List<String> ids = List.of(origin, dest).stream().filter(Objects::nonNull).distinct().toList();
        if (!allowClientRequest()) {
            log.warn("NOAA AviationWeather client budget reached; marking weather UNAVAILABLE");
            ids.forEach(id -> result.put(id, unavailable(id)));
            return result;
        }

        try {
            String body = webClient.get()
                    .uri(uriBuilder -> uriBuilder.path("/metar")
                            .queryParam("ids", String.join(",", ids))
                            .queryParam("format", "json")
                            .build())
                    .header("User-Agent", USER_AGENT)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(TIMEOUT)
                    .block();
            Map<String, WeatherObservation> parsed = parseMetarArray(body);
            for (String id : ids) {
                result.put(id, parsed.getOrDefault(id, unavailable(id)));
            }
        } catch (Exception exception) {
            log.warn("NOAA METAR fetch failed for {} ({})", ids, exception.getClass().getSimpleName());
            for (String id : ids) {
                result.put(id, unavailable(id));
            }
        }
        return result;
    }

    Map<String, WeatherObservation> parseMetarArray(String jsonBody) {
        Map<String, WeatherObservation> parsed = new LinkedHashMap<>();
        if (jsonBody == null || jsonBody.isBlank()) return parsed;
        try {
            JsonNode root = JSON.readTree(jsonBody);
            if (!root.isArray()) return parsed;
            for (JsonNode node : root) {
                String code = firstNonBlank(node, "icaoId", "stationId");
                if (code == null) continue;
                String upper = code.toUpperCase(Locale.ROOT);
                parsed.put(upper, WeatherObservation.builder()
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
                        .build());
            }
        } catch (Exception exception) {
            log.warn("Failed to parse NOAA METAR JSON payload ({})", exception.getClass().getSimpleName());
        }
        return parsed;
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
                .build();
    }

    private static String normalizeIcao(String code) {
        if (code == null || code.isBlank()) return null;
        String trimmed = code.trim().toUpperCase(Locale.ROOT);
        return trimmed.length() == 3 ? "K" + trimmed : trimmed;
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
