package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/**
 * Structured adjudication response for ClaimTech, card-benefit, and parametric insurance callers,
 * backed by an Ed25519-signed SHA-256 EvidenceReceipt without AeroAPI redistribution.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class CorroborationResponse implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("claim_reference_id")
    private String claimReferenceId;

    @JsonProperty("ident")
    private String ident;

    @JsonProperty("fa_flight_id")
    private String faFlightId;

    @JsonProperty("corroboration_status")
    private String corroborationStatus;

    @JsonProperty("excuse_consistency_signal")
    private String excuseConsistencySignal;

    @JsonProperty("parsed_excuse_category")
    private String parsedExcuseCategory;

    @JsonProperty("peer_traffic_signal")
    private String peerTrafficSignal;

    @JsonProperty("known_hazard_signal")
    private String knownHazardSignal;

    @JsonProperty("eu261_signal")
    private String eu261Signal;

    @JsonProperty("us_dot_signal")
    private String usDotSignal;

    @JsonProperty("faa_nas_coverage")
    private String faaNasCoverage;

    @JsonProperty("temporal_alignment")
    private String temporalAlignment;

    @JsonProperty("evidence_hash")
    private String evidenceHash;

    @JsonProperty("ed25519_signature")
    private String ed25519Signature;

    @JsonProperty("signer_key_id")
    private String signerKeyId;

    @JsonProperty("receipt")
    private EvidenceReceipt receipt;
}
