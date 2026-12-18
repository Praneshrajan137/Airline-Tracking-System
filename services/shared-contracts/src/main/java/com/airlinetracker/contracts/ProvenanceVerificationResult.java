package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;

/** Result of cryptographic verification of an exported EvidenceReceipt (SHA-256 + Ed25519). */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProvenanceVerificationResult implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("valid")
    private boolean valid;

    @JsonProperty("sha256_matches")
    private boolean sha256Matches;

    @JsonProperty("signature_valid")
    private boolean signatureValid;

    @JsonProperty("trusted_signer")
    private boolean trustedSigner;

    @JsonProperty("verification_mode")
    private String verificationMode;

    @JsonProperty("expected_sha256")
    private String expectedSha256;

    @JsonProperty("computed_sha256")
    private String computedSha256;

    @JsonProperty("signer_key_id")
    private String signerKeyId;

    @JsonProperty("sequence_no")
    private Long sequenceNo;

    @JsonProperty("previous_evidence_hash")
    private String previousEvidenceHash;

    @JsonProperty("envelope_version")
    private String envelopeVersion;

    @JsonProperty("brief_hash_matches")
    private Boolean briefHashMatches;

    @JsonProperty("diagnostic")
    private String diagnostic;
}
