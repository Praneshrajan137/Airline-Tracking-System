package com.airlinetracker.flightdata;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Flight Data Edge & Telemetry Ingestion Service.
 * Exposes the public guest edge API, Redis token-bucket rate limiting,
 * multi-source open aviation telemetry, and Kafka event publishing.
 */
@SpringBootApplication
@EnableCaching
@EnableScheduling
public class FlightDataServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(FlightDataServiceApplication.class, args);
    }
}
