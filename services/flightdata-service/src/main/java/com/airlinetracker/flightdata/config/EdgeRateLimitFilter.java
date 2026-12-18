package com.airlinetracker.flightdata.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Edge token-bucket rate limiter backed by Redis Lua scripts.
 * Uses Nginx-supplied X-Real-IP when present and fails closed if Redis is unavailable.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
@ConditionalOnProperty(name = "edge.rate-limit.enabled", havingValue = "true")
public class EdgeRateLimitFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(EdgeRateLimitFilter.class);
    private static final String TOKEN_BUCKET_LUA = """
            local key = KEYS[1]
            local capacity = tonumber(ARGV[1])
            local rate = tonumber(ARGV[2])
            local nowMs = tonumber(ARGV[3])
            local data = redis.call('HMGET', key, 'tokens', 'ts')
            local tokens = tonumber(data[1])
            local lastMs = tonumber(data[2])
            if tokens == nil or lastMs == nil then
                tokens = capacity
                lastMs = nowMs
            else
                local elapsedSec = math.max(0, nowMs - lastMs) / 1000.0
                tokens = math.min(capacity, tokens + elapsedSec * rate)
                lastMs = nowMs
            end
            local allowed = 0
            if tokens >= 1 then
                tokens = tokens - 1
                allowed = 1
            end
            redis.call('HMSET', key, 'tokens', tokens, 'ts', lastMs)
            redis.call('EXPIRE', key, math.max(60, math.ceil(capacity / math.max(rate, 0.001)) * 2))
            return allowed
            """;
    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>(TOKEN_BUCKET_LUA, Long.class);

    private final ObjectProvider<StringRedisTemplate> redisProvider;
    private final int flightBurstCapacity;
    private final int summaryBurstCapacity;
    private final int replenishRate;

    public EdgeRateLimitFilter(
            ObjectProvider<StringRedisTemplate> redisProvider,
            @Value("${edge.rate-limit.flight-burst-capacity:100}") int flightBurstCapacity,
            @Value("${edge.rate-limit.summary-burst-capacity:5}") int summaryBurstCapacity,
            @Value("${edge.rate-limit.replenish-rate:1}") int replenishRate) {
        this.redisProvider = redisProvider;
        this.flightBurstCapacity = flightBurstCapacity;
        this.summaryBurstCapacity = summaryBurstCapacity;
        this.replenishRate = replenishRate;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (HttpMethod.OPTIONS.matches(request.getMethod())) return true;
        String path = request.getRequestURI();
        if (path == null) return true;
        return !(path.startsWith("/api/v1/flight/")
                || path.startsWith("/api/v1/audit/")
                || path.startsWith("/api/v1/corroborate")
                || path.startsWith("/api/v1/provenance/"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String path = request.getRequestURI();
        boolean isSummaryOrEvidence = path.contains("/summary") || path.contains("/evidence")
                || path.startsWith("/api/v1/audit/") || path.startsWith("/api/v1/corroborate");
        String bucket = isSummaryOrEvidence ? "summary" : "flight";
        int capacity = isSummaryOrEvidence ? summaryBurstCapacity : flightBurstCapacity;
        String clientKey = resolveClientAddress(request);
        String redisKey = "edge:ratelimit:" + bucket + ":" + clientKey;

        StringRedisTemplate redis = redisProvider.getIfAvailable();
        if (redis == null) {
            writeError(response, HttpStatus.SERVICE_UNAVAILABLE, "Rate limiter unavailable",
                    "Edge request limits are temporarily unavailable.");
            return;
        }

        try {
            Long allowed = redis.execute(SCRIPT, List.of(redisKey),
                    Integer.toString(capacity),
                    Integer.toString(replenishRate),
                    Long.toString(System.currentTimeMillis()));
            if (allowed == null) {
                writeError(response, HttpStatus.SERVICE_UNAVAILABLE, "Rate limiter unavailable",
                        "Edge request limits could not be verified.");
                return;
            }
            if (allowed == 0L) {
                writeError(response, HttpStatus.TOO_MANY_REQUESTS, "Rate limit exceeded",
                        "Too many requests from this client. Please retry shortly.");
                return;
            }
        } catch (Exception exception) {
            log.error("Edge rate limiter store failed; rejecting request", exception);
            writeError(response, HttpStatus.SERVICE_UNAVAILABLE, "Rate limiter unavailable",
                    "Edge request limits are temporarily unavailable.");
            return;
        }

        filterChain.doFilter(request, response);
    }

    static String resolveClientAddress(HttpServletRequest request) {
        String proxyAddress = request.getHeader("X-Real-IP");
        if (proxyAddress != null && !proxyAddress.isBlank()) {
            return proxyAddress.trim();
        }
        String remoteAddress = request.getRemoteAddr();
        return remoteAddress != null && !remoteAddress.isBlank() ? remoteAddress : "unknown-client";
    }

    private static void writeError(HttpServletResponse response, HttpStatus status, String error, String message)
            throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(String.format(
                "{\"status\":%d,\"error\":\"%s\",\"message\":\"%s\"}",
                status.value(), error, message));
    }
}
