package com.airlinetracker.llmsummary.consumer;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.llmsummary.service.SummaryService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consumes selected-flight DisruptionTelemetryEvent messages and persists verified evidence. */
@Component
@Slf4j
public class FlightDataConsumer {

    private final SummaryService summaryService;

    @Autowired
    public FlightDataConsumer(SummaryService summaryService) {
        this.summaryService = summaryService;
    }

    @KafkaListener(
            topics = "${kafka.topics.flight-data-events:flight-data-events}",
            groupId = "${spring.kafka.consumer.group-id:llm-summary-service}",
            containerFactory = "kafkaListenerContainerFactory"
    )
    public void consumeFlightData(DisruptionTelemetryEvent event) {
        if (event == null || event.getFlight() == null) {
            throw new IllegalArgumentException("Received Kafka event without flight payload");
        }
        log.info("Consumed telemetry event for {} ({})",
                event.getFlight().getIdent(), event.getFlight().getFaFlightId());
        summaryService.processTelemetryEvent(event);
    }
}
