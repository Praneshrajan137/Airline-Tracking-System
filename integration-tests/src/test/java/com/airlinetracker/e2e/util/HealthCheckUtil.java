package com.airlinetracker.e2e.util;

import lombok.extern.slf4j.Slf4j;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;

import java.time.Duration;
import java.util.Map;

/**
 * Utility class for health check operations across the 2-service FlightTruth stack.
 */
@Slf4j
public class HealthCheckUtil {

    private static final RestTemplate restTemplate = new RestTemplate();
    private static final int MAX_RETRIES = 30;
    private static final Duration RETRY_INTERVAL = Duration.ofSeconds(2);

    public static boolean waitForHealthy(String serviceName, String healthUrl) {
        log.info("Waiting for {} to be healthy at {}", serviceName, healthUrl);

        for (int i = 0; i < MAX_RETRIES; i++) {
            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> health = restTemplate.getForObject(healthUrl, Map.class);

                if (health != null && "UP".equals(health.get("status"))) {
                    log.info("{} is healthy (attempt {}/{})", serviceName, i + 1, MAX_RETRIES);
                    return true;
                }

                log.debug("{} health check returned: {} (attempt {}/{})",
                        serviceName, health, i + 1, MAX_RETRIES);

            } catch (RestClientException e) {
                log.debug("{} not ready yet: {} (attempt {}/{})",
                        serviceName, e.getMessage(), i + 1, MAX_RETRIES);
            }

            try {
                Thread.sleep(RETRY_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("Health check interrupted for {}", serviceName);
                return false;
            }
        }

        log.error("{} did not become healthy after {} retries", serviceName, MAX_RETRIES);
        return false;
    }

    public static boolean waitForAllServices(String edgeHealthUrl, String summaryHealthUrl) {
        log.info("Starting health checks for all services...");

        boolean allHealthy = true;
        allHealthy &= waitForHealthy("FlightData Edge Service", edgeHealthUrl);
        allHealthy &= waitForHealthy("Provenance Verifier Service", summaryHealthUrl);

        if (allHealthy) {
            log.info("All services are healthy and ready for testing");
        } else {
            log.error("Some services failed health checks");
        }

        return allHealthy;
    }
}
