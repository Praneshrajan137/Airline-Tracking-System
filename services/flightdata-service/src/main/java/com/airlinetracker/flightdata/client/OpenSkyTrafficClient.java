package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.PeerTrafficCohort;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.BodyInserters;
import org.springframework.web.reactive.function.client.WebClient;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Queries OpenSky Network ADS-B airport departure/arrival cohorts ONLY when explicitly
 * enabled AND accompanied by a written commercial/operational license attestation.
 *
 * <p>OpenSky's Terms of Use prohibit commercial/for-profit use and operational REST API
 * integrations without prior written authorization (opensky-network.org). Disabled by
 * default; use {@link AdsbLolTrafficClient} (ODbL 1.0) for license-clean deployments.</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(name = "adsb.provider", havingValue = "opensky")
public class OpenSkyTrafficClient implements PeerTrafficProvider {
    private static final String SOURCE_NAME = "OpenSky Network ADS-B";
    private static final String DATA_LICENSE = "LICENSE-ATTESTED-OPENSKY";
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private static final Duration CACHE_TTL = Duration.ofMinutes(30);
    private static final int MAX_CACHE_ENTRIES = 500;
    private static final ObjectMapper JSON = new ObjectMapper();

    private record CachedMovements(List<String> callsigns, Instant expiresAt) {}
    private record CachedToken(String token, Instant expiresAt) {}

    private final WebClient apiClient;
    private final WebClient authClient;
    private final String clientId;
    private final String clientSecret;
    private final boolean enabled;
    private final boolean licenseAttested;
    private final boolean demoMode;
    private final int maxCallsPerDay;
    private final AtomicLong dayBucket = new AtomicLong(-1L);
    private final AtomicInteger callsToday = new AtomicInteger(0);
    private final ConcurrentHashMap<String, CachedMovements> movementCache = new ConcurrentHashMap<>();
    private final AtomicReference<CachedToken> oauthToken = new AtomicReference<>();

    @Autowired
    public OpenSkyTrafficClient(
            @Value("${opensky.base-url:https://opensky-network.org/api}") String baseUrl,
            @Value("${opensky.auth-url:https://auth.opensky-network.org/auth/realms/opensky-network/protocol/openid-connect/token}") String authUrl,
            @Value("${opensky.client-id:}") String clientId,
            @Value("${opensky.client-secret:}") String clientSecret,
            @Value("${opensky.enabled:false}") boolean enabled,
            @Value("${opensky.license-attested:false}") boolean licenseAttested,
            @Value("${demo.enabled:false}") boolean demoMode,
            @Value("${opensky.rate-limit.calls-per-day:80}") int maxCallsPerDay) {
        this(WebClient.builder().baseUrl(baseUrl).build(),
                WebClient.builder().baseUrl(authUrl).build(),
                clientId, clientSecret, enabled, licenseAttested, demoMode, maxCallsPerDay);
    }

    /** Backwards-compatible constructor for tests (assumes licenseAttested matches enabled). */
    public OpenSkyTrafficClient(
            WebClient apiClient,
            WebClient authClient,
            String clientId,
            String clientSecret,
            boolean enabled,
            boolean demoMode,
            int maxCallsPerDay) {
        this(apiClient, authClient, clientId, clientSecret, enabled, enabled, demoMode, maxCallsPerDay);
    }

    public OpenSkyTrafficClient(
            WebClient apiClient,
            WebClient authClient,
            String clientId,
            String clientSecret,
            boolean enabled,
            boolean licenseAttested,
            boolean demoMode,
            int maxCallsPerDay) {
        this.apiClient = apiClient;
        this.authClient = authClient;
        this.clientId = clientId == null ? "" : clientId.trim();
        this.clientSecret = clientSecret == null ? "" : clientSecret.trim();
        this.enabled = enabled;
        this.licenseAttested = licenseAttested;
        this.demoMode = demoMode;
        this.maxCallsPerDay = Math.max(1, maxCallsPerDay);
    }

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
        if (!enabled) {
            return unavailableCohort(origin, dest, null, null, "UNAVAILABLE");
        }
        if (!licenseAttested) {
            log.warn("OpenSky client enabled without opensky.license-attested=true; blocking live call to respect OpenSky Terms of Use");
            return unavailableCohort(origin, dest, null, null, "DISABLED_LICENSE_REQUIRED");
        }
        if (origin == null && dest == null) {
            return unavailableCohort(null, null, null, null, "UNAVAILABLE");
        }

        Instant depAnchor = scheduledOut != null ? scheduledOut : actualOut;
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        if (depAnchor == null || depAnchor.isAfter(now.minus(Duration.ofMinutes(15)))
                || depAnchor.isBefore(now.minus(Duration.ofDays(30)))) {
            return unavailableCohort(origin, dest, depAnchor, null, "OUT_OF_RANGE");
        }

        Instant depWinBegin = depAnchor.minus(Duration.ofMinutes(45));
        Instant depWinEnd = minInstant(depAnchor.plus(Duration.ofMinutes(45)), now);
        Instant arrAnchor = actualIn != null ? actualIn : scheduledIn;
        Instant arrWinBegin = arrAnchor != null ? arrAnchor.minus(Duration.ofMinutes(45)) : depWinBegin;
        Instant arrWinEnd = arrAnchor != null ? minInstant(arrAnchor.plus(Duration.ofMinutes(45)), now) : depWinEnd;

        List<String> originDeps = origin != null && depWinBegin.isBefore(depWinEnd)
                ? queryMovements("/flights/departure", origin, depWinBegin, depWinEnd, ident)
                : null;
        List<String> destArrs = dest != null && arrWinBegin.isBefore(arrWinEnd) && !arrWinBegin.isAfter(now.minus(Duration.ofMinutes(10)))
                ? queryMovements("/flights/arrival", dest, arrWinBegin, arrWinEnd, ident)
                : null;

        if (originDeps == null && destArrs == null) {
            return unavailableCohort(origin, dest, depWinBegin, depWinEnd, "UNAVAILABLE");
        }

        int depCount = originDeps != null ? originDeps.size() : 0;
        int arrCount = destArrs != null ? destArrs.size() : 0;
        Set<String> samples = new LinkedHashSet<>();
        if (originDeps != null) originDeps.stream().limit(4).forEach(samples::add);
        if (destArrs != null) destArrs.stream().limit(4).forEach(samples::add);

        int maxObserved = Math.max(depCount, arrCount);
        // Never infer NORMAL_TRAFFIC_OPERATING from a fixed count (e.g., 5 ops/90m is near-halt at ATL/JFK/ORD).
        // Emit UNSCORED_NO_AIRPORT_BASELINE until empirical airport-hour baseline percentiles are calibrated (Stage 3).
        String signal = maxObserved == 0 ? "NO_MOVEMENTS_OBSERVED" : "UNSCORED_NO_AIRPORT_BASELINE";

        return PeerTrafficCohort.builder()
                .originAirport(origin)
                .destinationAirport(dest)
                .originDeparturesObserved(originDeps != null ? depCount : null)
                .destinationArrivalsObserved(destArrs != null ? arrCount : null)
                .sampleCallsigns(samples.stream().limit(5).toList())
                .windowBegin(depWinBegin)
                .windowEnd(depWinEnd)
                .cohortSignal(signal)
                .source(SOURCE_NAME)
                .dataLicense(DATA_LICENSE)
                .build();
    }

    private List<String> queryMovements(
            String path, String icao, Instant begin, Instant end, String excludeIdent) {
        long beginBucket = (begin.getEpochSecond() / 900L) * 900L;
        long endBucket = Math.max(beginBucket + 900L, (end.getEpochSecond() / 900L) * 900L);
        String key = path + "|" + icao + "|" + beginBucket + "|" + endBucket;
        Instant now = Instant.now();

        CachedMovements cached = movementCache.get(key);
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return filterIdent(cached.callsigns(), excludeIdent);
        }

        if (!allowCall()) {
            return null;
        }

        try {
            String token = resolveBearerToken();
            var req = apiClient.get()
                    .uri(uriBuilder -> uriBuilder.path(path)
                            .queryParam("airport", icao)
                            .queryParam("begin", begin.getEpochSecond())
                            .queryParam("end", end.getEpochSecond())
                            .build());
            if (token != null) {
                req = req.header("Authorization", "Bearer " + token);
            }
            String body = req.retrieve()
                    .bodyToMono(String.class)
                    .timeout(TIMEOUT)
                    .block();
            List<String> callsigns = parseCallsigns(body);
            if (movementCache.size() >= MAX_CACHE_ENTRIES) {
                movementCache.clear();
            }
            movementCache.put(key, new CachedMovements(callsigns, now.plus(CACHE_TTL)));
            return filterIdent(callsigns, excludeIdent);
        } catch (Exception exception) {
            log.debug("OpenSky peer-traffic query failed for {} ({})", icao, exception.getClass().getSimpleName());
            return null;
        }
    }

    private String resolveBearerToken() {
        if (clientId.isEmpty() || clientSecret.isEmpty() || authClient == null) {
            return null;
        }
        Instant now = Instant.now();
        CachedToken current = oauthToken.get();
        if (current != null && now.isBefore(current.expiresAt())) {
            return current.token();
        }
        try {
            String body = authClient.post()
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(BodyInserters.fromFormData("grant_type", "client_credentials")
                            .with("client_id", clientId)
                            .with("client_secret", clientSecret))
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(TIMEOUT)
                    .block();
            if (body == null || body.isBlank()) return null;
            JsonNode json = JSON.readTree(body);
            String accessToken = json.path("access_token").asText(null);
            long expiresIn = json.path("expires_in").asLong(300L);
            if (accessToken != null && !accessToken.isBlank()) {
                oauthToken.set(new CachedToken(accessToken, now.plusSeconds(Math.max(30L, expiresIn - 30L))));
                return accessToken;
            }
        } catch (Exception exception) {
            log.debug("OpenSky OAuth token fetch failed ({})", exception.getClass().getSimpleName());
        }
        return null;
    }

    static List<String> parseCallsigns(String jsonBody) {
        List<String> callsigns = new ArrayList<>();
        if (jsonBody == null || jsonBody.isBlank()) return callsigns;
        try {
            JsonNode root = JSON.readTree(jsonBody);
            if (!root.isArray()) return callsigns;
            Set<String> unique = new LinkedHashSet<>();
            for (JsonNode node : root) {
                String cs = node.path("callsign").asText("").trim().toUpperCase(Locale.ROOT);
                if (!cs.isEmpty()) {
                    unique.add(cs);
                } else {
                    String icao24 = node.path("icao24").asText("").trim().toUpperCase(Locale.ROOT);
                    if (!icao24.isEmpty()) unique.add("HEX-" + icao24);
                }
            }
            callsigns.addAll(unique);
        } catch (Exception ignored) {
            return List.of();
        }
        return callsigns;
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

    private static Instant minInstant(Instant a, Instant b) {
        return a.isBefore(b) ? a : b;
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
                .build();
    }
}
