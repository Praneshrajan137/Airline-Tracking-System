package com.airlinetracker.llmsummary;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.kafka.annotation.EnableKafka;

/**
 * Provenance, Deterministic Disruption Rules & Grounded-Claim Verifier Service.
 */
@SpringBootApplication
@EnableKafka
public class LlmSummaryServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(LlmSummaryServiceApplication.class, args);
    }
}
