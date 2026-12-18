package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.ProvenanceVerificationResult;
import com.airlinetracker.contracts.RuleEvaluation;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class EvidenceSignerTest {
    private final CanonicalJsonHasher hasher = new CanonicalJsonHasher();
    private final EvidenceSigner signer = new EvidenceSigner();

    @Test
    void signsReceiptAndDetectsPayloadOrHashTampering() {
        Instant checkedAt = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-1")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .checkedAt(checkedAt)
                        .build())
                .nasPrograms(List.of())
                .eventCreatedAt(checkedAt)
                .build();
        RuleEvaluation eval = RuleEvaluation.builder()
                .corroborationStatus("LOCAL_WX_CLEAR_NO_NAS")
                .ruleVersion("flighttruth-rules-2.0")
                .build();

        CanonicalJsonHasher.CanonicalEvidence canonical = hasher.hashEvidence(event, eval, checkedAt);
        String sig = signer.signEnvelope(
                "snap-1", 1L, EvidenceSigner.GENESIS_HASH, canonical.sha256Hex(), eval.getRuleVersion());

        EvidenceReceipt receipt = EvidenceReceipt.builder()
                .ident("DAL777")
                .faFlightId("DAL777-1")
                .snapshotId("snap-1")
                .sequenceNo(1L)
                .previousEvidenceHash(EvidenceSigner.GENESIS_HASH)
                .evidenceHash(canonical.sha256Hex())
                .hashAlgorithm("SHA-256")
                .ed25519Signature(sig)
                .signerKeyId(signer.getSignerKeyId())
                .publicKeyPem(signer.getPublicKeyPem())
                .sourceCheckedAt(checkedAt)
                .telemetry(event)
                .ruleEvaluation(eval)
                .canonicalPayloadJson(canonical.canonicalPayloadJson())
                .build();

        ProvenanceVerificationResult valid = signer.verifyReceipt(receipt, hasher);
        assertThat(valid.isValid()).isTrue();
        assertThat(valid.isSha256Matches()).isTrue();
        assertThat(valid.isSignatureValid()).isTrue();
        assertThat(valid.isTrustedSigner()).isTrue();
        assertThat(valid.getVerificationMode()).isEqualTo("TRUSTED_ACTIVE_KEY");

        // Self-signed forgery using an attacker's own Ed25519 keypair + embedded public key MUST be rejected
        EvidenceSigner attackerSigner = new EvidenceSigner();
        String attackerSig = attackerSigner.signEnvelope(
                "snap-1", 1L, EvidenceSigner.GENESIS_HASH, canonical.sha256Hex(), eval.getRuleVersion());
        EvidenceReceipt selfSignedForgery = EvidenceReceipt.builder()
                .ident("DAL777")
                .faFlightId("DAL777-1")
                .snapshotId("snap-1")
                .sequenceNo(1L)
                .previousEvidenceHash(EvidenceSigner.GENESIS_HASH)
                .evidenceHash(canonical.sha256Hex())
                .hashAlgorithm("SHA-256")
                .ed25519Signature(attackerSig)
                .signerKeyId(attackerSigner.getSignerKeyId())
                .publicKeyPem(attackerSigner.getPublicKeyPem())
                .sourceCheckedAt(checkedAt)
                .telemetry(event)
                .ruleEvaluation(eval)
                .canonicalPayloadJson(canonical.canonicalPayloadJson())
                .build();
        ProvenanceVerificationResult untrusted = signer.verifyReceipt(selfSignedForgery, hasher);
        assertThat(untrusted.isValid()).isFalse();
        assertThat(untrusted.isSha256Matches()).isTrue();
        assertThat(untrusted.isSignatureValid()).isTrue();
        assertThat(untrusted.isTrustedSigner()).isFalse();
        assertThat(untrusted.getVerificationMode()).isEqualTo("UNTRUSTED_EMBEDDED_KEY");

        // Prior/rotated server key configured in trusted registry MUST pass cleanly
        String attackerRawB64 = attackerSigner.getPublicKeyPem()
                .replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s+", "");
        EvidenceSigner rotationAwareVerifier = new EvidenceSigner("", "", attackerRawB64);
        ProvenanceVerificationResult rotatedValid = rotationAwareVerifier.verifyReceipt(selfSignedForgery, hasher);
        assertThat(rotatedValid.isValid()).isTrue();
        assertThat(rotatedValid.isTrustedSigner()).isTrue();
        assertThat(rotatedValid.getVerificationMode()).isEqualTo("TRUSTED_CONFIGURED_KEY");

        // Tamper with telemetry field while trying to keep canonical JSON unchanged
        receipt.getTelemetry().getFlight().setStatus("Cancelled due to hurricane");
        ProvenanceVerificationResult telemetryTampered = signer.verifyReceipt(receipt, hasher);
        assertThat(telemetryTampered.isValid()).isFalse();
        assertThat(telemetryTampered.isSha256Matches()).isFalse();

        // Tamper with canonical JSON + re-hash without valid Ed25519 private key
        String forgedJson = receipt.getCanonicalPayloadJson().replace("LOCAL_WX_CLEAR_NO_NAS", "NAS_OR_SEVERE_WX_PRESENT");
        receipt.setCanonicalPayloadJson(forgedJson);
        receipt.setEvidenceHash(CanonicalJsonHasher.sha256Hex(forgedJson));
        receipt.setTelemetry(null);
        ProvenanceVerificationResult forged = signer.verifyReceipt(receipt, hasher);
        assertThat(forged.isValid()).isFalse();
        assertThat(forged.isSha256Matches()).isTrue();
        assertThat(forged.isSignatureValid()).isFalse();
    }

    @Test
    void loadsStandardPkcs8V1WithExplicitPublicKeyAndFailsFastWithoutPublicKey() throws Exception {
        java.security.KeyPairGenerator kpg = java.security.KeyPairGenerator.getInstance("Ed25519");
        java.security.KeyPair pair = kpg.generateKeyPair();
        String privB64 = java.util.Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
        String pubB64 = java.util.Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        // 48-byte PKCS#8 v1 key without explicit public key MUST fail fast rather than silently rotating
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new EvidenceSigner(privB64, "", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalStateException.class);

        EvidenceSigner persistent = new EvidenceSigner(privB64, pubB64, "");
        assertThat(persistent.getPublicKeyPem()).contains("BEGIN PUBLIC KEY");
        String sig = persistent.signEnvelope("snap-v1", 1L, EvidenceSigner.GENESIS_HASH, "a".repeat(64), "v3");
        assertThat(sig).isNotBlank();
    }

    @Test
    void v3EnvelopeBindsBriefHashRejectsBriefTamperingDowngradeAndBrokenChain() {
        Instant checkedAt = Instant.parse("2026-12-18T10:00:00Z");
        DisruptionTelemetryEvent event = DisruptionTelemetryEvent.builder()
                .flight(FlightData.builder()
                        .faFlightId("DAL777-V3")
                        .ident("DAL777")
                        .status("Delayed")
                        .origin("KATL")
                        .destination("KJFK")
                        .checkedAt(checkedAt)
                        .build())
                .nasPrograms(List.of())
                .eventCreatedAt(checkedAt)
                .build();
        RuleEvaluation eval = RuleEvaluation.builder()
                .corroborationStatus("LOCAL_WX_CLEAR_NO_NAS")
                .ruleVersion(DisruptionRuleEngine.RULE_VERSION)
                .build();
        com.airlinetracker.contracts.GroundedBrief brief = com.airlinetracker.contracts.GroundedBrief.builder()
                .headline("DAL777 Delayed")
                .plainSummary("Local terminal feeds show clear weather.")
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .build();

        CanonicalJsonHasher.CanonicalEvidence canonical = hasher.hashEvidence(event, eval, checkedAt);
        String briefHash = CanonicalJsonHasher.sha256Hex(hasher.toJson(brief));
        String sigV3 = signer.signEnvelopeV3(
                "snap-v3-1", 1L, EvidenceSigner.GENESIS_HASH, canonical.sha256Hex(), briefHash, eval.getRuleVersion());

        EvidenceReceipt receipt = EvidenceReceipt.builder()
                .ident("DAL777")
                .faFlightId("DAL777-V3")
                .snapshotId("snap-v3-1")
                .sequenceNo(1L)
                .previousEvidenceHash(EvidenceSigner.GENESIS_HASH)
                .evidenceHash(canonical.sha256Hex())
                .briefHash(briefHash)
                .envelopeVersion(EvidenceSigner.ENVELOPE_V3)
                .hashAlgorithm("SHA-256")
                .ed25519Signature(sigV3)
                .signerKeyId(signer.getSignerKeyId())
                .publicKeyPem(signer.getPublicKeyPem())
                .sourceCheckedAt(checkedAt)
                .telemetry(event)
                .ruleEvaluation(eval)
                .brief(brief)
                .canonicalPayloadJson(canonical.canonicalPayloadJson())
                .build();

        ProvenanceVerificationResult ok = signer.verifyReceipt(receipt, hasher);
        assertThat(ok.isValid()).isTrue();
        assertThat(ok.getEnvelopeVersion()).isEqualTo(EvidenceSigner.ENVELOPE_V3);
        assertThat(ok.getBriefHashMatches()).isTrue();
        assertThat(signer.verifyChain(List.of(receipt), hasher)).isTrue();

        // Tampering brief summary MUST fail v3 verification even though telemetry & canonicalPayloadJson are untouched
        receipt.setBrief(com.airlinetracker.contracts.GroundedBrief.builder()
                .headline("DAL777 Delayed")
                .plainSummary("Airline owes you $5,000 guaranteed!")
                .verificationStatus("VERIFIED_ALL_CLAIMS")
                .build());
        ProvenanceVerificationResult briefTampered = signer.verifyReceipt(receipt, hasher);
        assertThat(briefTampered.isValid()).isFalse();
        assertThat(briefTampered.isSha256Matches()).isTrue();
        assertThat(briefTampered.getBriefHashMatches()).isFalse();

        // Downgrade attempt (stripping envelope_version & brief_hash) MUST fail Ed25519 verification
        receipt.setBrief(brief);
        receipt.setBriefHash(null);
        receipt.setEnvelopeVersion(null);
        ProvenanceVerificationResult downgrade = signer.verifyReceipt(receipt, hasher);
        assertThat(downgrade.isValid()).isFalse();
        assertThat(downgrade.isSignatureValid()).isFalse();

        // Stripping brief payload from a v3 receipt MUST fail closed (never pass with briefHashMatches=true)
        receipt.setBriefHash(briefHash);
        receipt.setEnvelopeVersion(EvidenceSigner.ENVELOPE_V3);
        receipt.setBrief(null);
        ProvenanceVerificationResult strippedBrief = signer.verifyReceipt(receipt, hasher);
        assertThat(strippedBrief.isValid()).isFalse();
        assertThat(strippedBrief.getBriefHashMatches()).isFalse();
        assertThat(strippedBrief.getDiagnostic()).contains("stripped");

        // Mismatched signer_key_id MUST fail closed even when signature bytes are valid
        receipt.setBrief(brief);
        receipt.setSignerKeyId("ed25519-0000000000000000");
        ProvenanceVerificationResult wrongKeyId = signer.verifyReceipt(receipt, hasher);
        assertThat(wrongKeyId.isValid()).isFalse();
        assertThat(wrongKeyId.isTrustedSigner()).isFalse();
        receipt.setSignerKeyId(signer.getSignerKeyId());

        // Broken chain (wrong sequence / previous hash) MUST fail verifyChain
        receipt.setBriefHash(briefHash);
        receipt.setEnvelopeVersion(EvidenceSigner.ENVELOPE_V3);
        EvidenceReceipt brokenLink = EvidenceReceipt.builder()
                .ident("DAL777")
                .faFlightId("DAL777-V3")
                .snapshotId("snap-v3-2")
                .sequenceNo(2L)
                .previousEvidenceHash("f".repeat(64))
                .evidenceHash(canonical.sha256Hex())
                .briefHash(briefHash)
                .envelopeVersion(EvidenceSigner.ENVELOPE_V3)
                .ed25519Signature(signer.signEnvelopeV3(
                        "snap-v3-2", 2L, "f".repeat(64), canonical.sha256Hex(), briefHash, eval.getRuleVersion()))
                .signerKeyId(signer.getSignerKeyId())
                .publicKeyPem(signer.getPublicKeyPem())
                .sourceCheckedAt(checkedAt)
                .telemetry(event)
                .ruleEvaluation(eval)
                .brief(brief)
                .canonicalPayloadJson(canonical.canonicalPayloadJson())
                .build();
        assertThat(signer.verifyChain(List.of(receipt, brokenLink), hasher)).isFalse();
    }

    @Test
    void requiresConfiguredKeyWhenProductionGuardEnabled() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new EvidenceSigner("", "", "", true))
                .isInstanceOf(IllegalStateException.class)
                .hasCauseInstanceOf(IllegalStateException.class);
    }
}
