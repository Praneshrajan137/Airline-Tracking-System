package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.PeerTrafficCohort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * License-clean ADS-B peer traffic client powered by adsb.lol v2 API (ODbL 1.0).
 * Commercial and derivative reuse is permitted under ODbL 1.0 with attribution and Share-Alike.
 *
 * <p>Live v2 point queries reflect current airspace ONLY (within ±30 minutes of now); older
 * flight windows return {@code OUT_OF_RANGE} rather than falsely projecting current traffic
 * onto past flights. Counts are scored against empirical airport-hour {@code p10} baselines
 * when supplied, and otherwise return {@code UNSCORED_NO_AIRPORT_BASELINE}.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "adsb.provider", havingValue = "adsblol", matchIfMissing = true)
public class AdsbLolTrafficClient implements PeerTrafficProvider {
    public static final String SOURCE_NAME = "adsb.lol v2 API (ODbL 1.0 — 20nm low-altitude/surface proximity count, not exact departures)";
    public static final String DATA_LICENSE = "ODbL-1.0";
    private static final int RADIUS_NM = 20;
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);
    private static final Duration LIVE_WINDOW_TOLERANCE = Duration.ofMinutes(30);
    private static final int MAX_CACHE_ENTRIES = 250;
    private static final ObjectMapper JSON = new ObjectMapper();

    private record CachedSnapshot(List<String> callsigns, Instant expiresAt) {}

    private final WebClient apiClient;
    private final boolean enabled;
    private final boolean demoMode;
    private final int maxCallsPerDay;
    private final Map<String, Integer> airportHourBaselineP10;
    private final AtomicLong dayBucket = new AtomicLong(-1L);
    private final AtomicInteger callsToday = new AtomicInteger(0);
    private final ConcurrentHashMap<String, CachedSnapshot> snapshotCache = new ConcurrentHashMap<>();

    @Autowired
    public AdsbLolTrafficClient(
            @Value("${adsb.adsblol.base-url:https://api.adsb.lol}") String baseUrl,
            @Value("${adsb.adsblol.enabled:true}") boolean enabled,
            @Value("${demo.enabled:false}") boolean demoMode,
            @Value("${adsb.adsblol.rate-limit.calls-per-day:400}") int maxCallsPerDay) {
        this(WebClient.builder().baseUrl(baseUrl).build(), enabled, demoMode, maxCallsPerDay, Map.of());
    }

    public AdsbLolTrafficClient(
            WebClient apiClient,
            boolean enabled,
            boolean demoMode,
            int maxCallsPerDay,
            Map<String, Integer> airportHourBaselineP10) {
        this.apiClient = apiClient;
        this.enabled = enabled;
        this.demoMode = demoMode;
        this.maxCallsPerDay = Math.max(1, maxCallsPerDay);
        this.airportHourBaselineP10 = airportHourBaselineP10 == null ? Map.of() : Map.copyOf(airportHourBaselineP10);
    }

    @Override
    public PeerTrafficCohort fetchPeerCohort(
            String ident,
            String originCode,
            String destCode,
            Instant scheduledOut,
            Instant actualOut,
            Instant scheduledIn,
            Instant actualIn) {
        String origin = AirportCatalog.toIcao(originCode);
        String dest = AirportCatalog.toIcao(destCode);

        if (demoMode) {
            return DemoTelemetryFixtures.peerTrafficFor(ident, origin, dest);
        }
        if (!enabled || (origin == null && dest == null)) {
            return unavailableCohort(origin, dest, null, null, "UNAVAILABLE");
        }

        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        Instant depAnchor = actualOut != null ? actualOut : scheduledOut;
        if (depAnchor == null || Math.abs(Duration.between(depAnchor, now).toMinutes()) > LIVE_WINDOW_TOLERANCE.toMinutes()) {
            return unavailableCohort(origin, dest, depAnchor, null, "OUT_OF_RANGE");
        }

        List<String> originNearby = origin != null ? queryRadius(origin, ident) : null;
        List<String> destNearby = dest != null ? queryRadius(dest, ident) : null;
        if (originNearby == null && destNearby == null) {
            return unavailableCohort(origin, dest, now.minus(Duration.ofMinutes(5)), now, "UNAVAILABLE");
        }

        int originCount = originNearby != null ? originNearby.size() : 0;
        int destCount = destNearby != null ? destNearby.size() : 0;
        Set<String> samples = new LinkedHashSet<>();
        if (originNearby != null) originNearby.stream().limit(4).forEach(samples::add);
        if (destNearby != null) destNearby.stream().limit(4).forEach(samples::add);

        int utcHour = now.atZone(ZoneOffset.UTC).getHour();
        Integer originP10 = origin != null ? airportHourBaselineP10.get(origin + "|" + utcHour) : null;
        String signal = scoreWithBaseline(originCount, destCount, originP10);

        return PeerTrafficCohort.builder()
                .originAirport(origin)
                .destinationAirport(dest)
                .originDeparturesObserved(originNearby != null ? originCount : null)
                .destinationArrivalsObserved(destNearby != null ? destCount : null)
                .sampleCallsigns(samples.stream().limit(5).toList())
                .windowBegin(now.minus(Duration.ofMinutes(5)))
                .windowEnd(now)
                .cohortSignal(signal)
                .source(SOURCE_NAME)
                .dataLicense(DATA_LICENSE)
                .baselineP10Movements(originP10)
                .build();
    }

    static String scoreWithBaseline(int originCount, int destCount, Integer originBaselineP10) {
        int maxObserved = Math.max(originCount, destCount);
        if (maxObserved == 0) {
            return "NO_MOVEMENTS_OBSERVED";
        }
        if (originBaselineP10 == null || originBaselineP10 <= 0) {
            return "UNSCORED_NO_AIRPORT_BASELINE";
        }
        return originCount >= originBaselineP10 ? "NORMAL_TRAFFIC_OPERATING" : "REDUCED_TRAFFIC_OBSERVED";
    }

    private List<String> queryRadius(String icao, String excludeIdent) {
        var infoOpt = AirportCatalog.findByCode(icao);
        if (infoOpt.isEmpty()) {
            return null;
        }
        var info = infoOpt.get();
        Instant now = Instant.now();
        CachedSnapshot cached = snapshotCache.get(icao);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return filterIdent(cached.callsigns(), excludeIdent);
        }
        if (!allowCall()) {
            return null;
        }
        try {
            String body = apiClient.get()
                    .uri("/v2/point/{lat}/{lon}/{dist}", info.latitude(), info.longitude(), RADIUS_NM)
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(TIMEOUT)
                    .block();
            List<String> callsigns = parseAircraftCallsigns(body);
            if (snapshotCache.size() >= MAX_CACHE_ENTRIES) {
                snapshotCache.clear();
            }
            snapshotCache.put(icao, new CachedSnapshot(callsigns, now.plus(CACHE_TTL)));
            return filterIdent(callsigns, excludeIdent);
        } catch (Exception exception) {
            log.debug("adsb.lol radius query failed for {} ({})", icao, exception.getClass().getSimpleName());
            return null;
        }
    }

    static List<String> parseAircraftCallsigns(String jsonBody) {
        List<String> out = new ArrayList<>();
        if (jsonBody == null || jsonBody.isBlank()) return out;
        try {
            JsonNode root = JSON.readTree(jsonBody);
            JsonNode ac = root.path("ac");
            if (!ac.isArray()) return out;
            Set<String> unique = new LinkedHashSet<>();
            for (JsonNode aircraft : ac) {
                // Exclude high-altitude cruise overflights (>10,000 ft baro) when altitude is reported so 20nm proximity counts reflect terminal operations.
                JsonNode altNode = aircraft.get("alt_baro");
                if (altNode != null && altNode.isNumber() && altNode.asInt() > 10_000) {
                    continue;
                }
                String cs = aircraft.path("flight").asText("").trim().toUpperCase(Locale.ROOT);
                if (!cs.isEmpty()) {
                    unique.add(cs);
                } else {
                    String hex = aircraft.path("hex").asText("").trim().toUpperCase(Locale.ROOT);
                    if (!hex.isEmpty()) unique.add("HEX-" + hex);
                }
            }
            out.addAll(unique);
        } catch (Exception ignored) {
            return List.of();
        }
        return out;
    }

    private static List<String> filterIdent(List<String> callsigns, String excludeIdent) {
        if (excludeIdent == null || excludeIdent.isBlank()) return callsigns;
        String upper = excludeIdent.trim().toUpperCase(Locale.ROOT);
        return callsigns.stream().filter(cs -> !cs.equals(upper)).toList();
    }

    private boolean allowCall() {
        long currentDay = Instant.now().getEpochSecond() / 86_400L;
        long previous = dayBucket.get();
        if (previous != currentDay && dayBucket.compareAndSet(previous, currentDay)) {
            callsToday.set(0);
        }
        return callsToday.incrementAndGet() <= maxCallsPerDay;
    }

    private static PeerTrafficCohort unavailableCohort(
            String origin, String dest, Instant begin, Instant end, String signal) {
        return PeerTrafficCohort.builder()
                .originAirport(origin)
                .destinationAirport(dest)
                .sampleCallsigns(List.of())
                .windowBegin(begin)
                .windowEnd(end)
                .cohortSignal(signal)
                .source(SOURCE_NAME)
                .dataLicense(DATA_LICENSE)
                .build();
    }
}
