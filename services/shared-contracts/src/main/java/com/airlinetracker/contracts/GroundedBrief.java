package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;
import java.util.List;

/** Verified brief where every claim traces to deterministic EvidenceSnapshot entries. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class GroundedBrief implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("headline")
    private String headline;

    @JsonProperty("claims")
    private List<ClaimItem> claims;

    @JsonProperty("plain_summary")
    private String plainSummary;

    /** VERIFIED_ALL_CLAIMS, FALLBACK_DETERMINISTIC, or DEMO_DETERMINISTIC. */
    @JsonProperty("verification_status")
    private String verificationStatus;

    @JsonProperty("verified_claim_count")
    private int verifiedClaimCount;

    @JsonProperty("total_claim_count")
    private int totalClaimCount;

    @JsonProperty("rejected_violations")
    private List<String> rejectedViolations;

    @JsonProperty("model_used")
    private String modelUsed;

    @JsonProperty("generated_at")
    private Instant generatedAt;

    @JsonProperty("airline_claimed_cause")
    private String airlineClaimedCause;

    @JsonProperty("contradiction_verdict")
    private String contradictionVerdict;

    @JsonProperty("traveler_decision_guidance")
    private String travelerDecisionGuidance;
}
