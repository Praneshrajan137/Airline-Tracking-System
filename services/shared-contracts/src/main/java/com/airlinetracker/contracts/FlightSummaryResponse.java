package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/** Backward-compatible summary response enriched with verification status and evidence hash. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class FlightSummaryResponse implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("ident")
    private String ident;

    @JsonProperty("fa_flight_id")
    private String faFlightId;

    @JsonProperty("summary_text")
    private String summaryText;

    @JsonProperty("generated_at")
    private Instant generatedAt;

    @JsonProperty("evidence_hash")
    private String evidenceHash;

    @JsonProperty("verification_status")
    private String verificationStatus;
}
