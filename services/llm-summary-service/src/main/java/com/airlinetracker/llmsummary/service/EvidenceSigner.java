package com.airlinetracker.llmsummary.service;

import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.ProvenanceVerificationResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Cryptographic Ed25519 provenance signer and verifier for immutable hash-chained EvidenceReceipts.
 * Uses JDK 25 built-in EdDSA without external security dependencies.
 */
@Slf4j
@Component
public class EvidenceSigner {
    private static final String ALG = "Ed25519";
    public static final String ENVELOPE_V2 = "flighttruth-v2";
    public static final String ENVELOPE_V3 = "flighttruth-v3";
    public static final String GENESIS_HASH = "0".repeat(64);

    private final PrivateKey privateKey;
    private final PublicKey publicKey;
    private final String publicKeyPem;
    private final String signerKeyId;
    private final Set<String> trustedNormalizedPems;

    @Autowired
    public EvidenceSigner(
            @Value("${evidence.signing.private-key-b64:}") String privateKeyBase64,
            @Value("${evidence.signing.public-key-b64:}") String publicKeyBase64,
            @Value("${evidence.signing.trusted-public-keys-b64:}") String trustedPublicKeysCsv,
            @Value("${evidence.signing.require-configured-key:false}") boolean requireConfiguredKey) {
        try {
            if (requireConfiguredKey && (privateKeyBase64 == null || privateKeyBase64.isBlank())) {
                throw new IllegalStateException(
                        "evidence.signing.private-key-b64 is required when evidence.signing.require-configured-key=true (never mint ephemeral signing keys in production).");
            }
            KeyPair pair = loadOrGenerateKeyPair(privateKeyBase64, publicKeyBase64);
            this.privateKey = pair.getPrivate();
            this.publicKey = pair.getPublic();
            this.publicKeyPem = toPem(this.publicKey);
            this.signerKeyId = "ed25519-" + sha256Hex(this.publicKey.getEncoded()).substring(0, 16);
            this.trustedNormalizedPems = buildTrustedSet(this.publicKeyPem, trustedPublicKeysCsv);
            log.info("EvidenceSigner initialized (keyId={}, trustedKeys={})", signerKeyId, trustedNormalizedPems.size());
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to initialize Ed25519 EvidenceSigner", exception);
        }
    }

    public EvidenceSigner(String privateKeyBase64, String publicKeyBase64, String trustedPublicKeysCsv) {
        this(privateKeyBase64, publicKeyBase64, trustedPublicKeysCsv, false);
    }

    public EvidenceSigner(String privateKeyBase64) {
        this(privateKeyBase64, "", "");
    }

    public EvidenceSigner() {
        this("", "", "");
    }

    public String signEnvelope(
            String snapshotId,
            long sequenceNo,
            String previousEvidenceHash,
            String evidenceHash,
            String ruleVersion) {
        String envelope = canonicalEnvelope(snapshotId, sequenceNo, previousEvidenceHash, evidenceHash, ruleVersion);
        return signRawEnvelope(envelope);
    }

    /**
     * Signs a flighttruth-v3 envelope binding both the canonical telemetry/rule evidenceHash
     * and the canonical GroundedBrief SHA-256 briefHash, preventing post-signing brief tampering.
     */
    public String signEnvelopeV3(
            String snapshotId,
            long sequenceNo,
            String previousEvidenceHash,
            String evidenceHash,
            String briefHash,
            String ruleVersion) {
        String envelope = canonicalEnvelopeV3(
                snapshotId, sequenceNo, previousEvidenceHash, evidenceHash, briefHash, ruleVersion);
        return signRawEnvelope(envelope);
    }

    private String signRawEnvelope(String envelope) {
        try {
            Signature sig = Signature.getInstance(ALG);
            sig.initSign(privateKey);
            sig.update(envelope.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sig.sign());
        } catch (Exception exception) {
            throw new IllegalStateException("Failed to sign evidence envelope", exception);
        }
    }

    public ProvenanceVerificationResult verifyReceipt(EvidenceReceipt receipt, CanonicalJsonHasher hasher) {
        if (receipt == null) {
            return ProvenanceVerificationResult.builder()
                    .valid(false)
                    .diagnostic("Receipt payload is empty.")
                    .build();
        }
        String expectedSha = receipt.getEvidenceHash();
        String computedFromCanonical = receipt.getCanonicalPayloadJson() != null
                ? CanonicalJsonHasher.sha256Hex(receipt.getCanonicalPayloadJson())
                : null;
        String computedFromStructured = null;
        if (receipt.getTelemetry() != null && receipt.getRuleEvaluation() != null) {
            computedFromStructured = hasher.hashEvidence(
                    receipt.getTelemetry(), receipt.getRuleEvaluation(), receipt.getSourceCheckedAt()).sha256Hex();
        }

        boolean shaMatches = expectedSha != null
                && expectedSha.equals(computedFromCanonical)
                && (computedFromStructured == null || expectedSha.equals(computedFromStructured));

        boolean isV3 = ENVELOPE_V3.equals(receipt.getEnvelopeVersion()) || receipt.getBriefHash() != null;
        String envelopeVersion = isV3 ? ENVELOPE_V3 : ENVELOPE_V2;
        String expectedBriefHash = receipt.getBriefHash();
        String computedBriefHash = receipt.getBrief() != null
                ? CanonicalJsonHasher.sha256Hex(hasher.toJson(receipt.getBrief()))
                : null;
        Boolean briefHashMatches = isV3
                ? (expectedBriefHash != null && !expectedBriefHash.isBlank()
                        && computedBriefHash != null
                        && expectedBriefHash.equals(computedBriefHash))
                : null;

        boolean sigValid = false;
        boolean trustedSigner = false;
        String verificationMode = "NONE";
        String sigDiagnostic;
        if (receipt.getEd25519Signature() == null || receipt.getEd25519Signature().isBlank()) {
            sigDiagnostic = "Missing Ed25519 signature.";
        } else {
            String embeddedPem = receipt.getPublicKeyPem();
            PublicKey verifyKey;
            if (embeddedPem == null || embeddedPem.isBlank()) {
                verifyKey = this.publicKey;
                trustedSigner = true;
                verificationMode = "TRUSTED_ACTIVE_KEY";
            } else {
                verifyKey = resolveVerificationKey(embeddedPem);
                String normalizedEmbedded = normalizePem(embeddedPem);
                if (normalizedEmbedded.equals(normalizePem(this.publicKeyPem))) {
                    trustedSigner = true;
                    verificationMode = "TRUSTED_ACTIVE_KEY";
                } else if (trustedNormalizedPems.contains(normalizedEmbedded)) {
                    trustedSigner = true;
                    verificationMode = "TRUSTED_CONFIGURED_KEY";
                } else {
                    trustedSigner = false;
                    verificationMode = "UNTRUSTED_EMBEDDED_KEY";
                }
            }

            String ruleVersion = receipt.getRuleEvaluation() != null ? receipt.getRuleEvaluation().getRuleVersion() : "";
            String prevHash = receipt.getPreviousEvidenceHash() != null ? receipt.getPreviousEvidenceHash() : GENESIS_HASH;
            long seq = receipt.getSequenceNo() != null ? receipt.getSequenceNo() : 1L;
            String envelope = isV3
                    ? canonicalEnvelopeV3(receipt.getSnapshotId(), seq, prevHash, expectedSha, expectedBriefHash, ruleVersion)
                    : canonicalEnvelope(receipt.getSnapshotId(), seq, prevHash, expectedSha, ruleVersion);
            sigValid = verifySignature(verifyKey, envelope, receipt.getEd25519Signature());
            if (verifyKey != null && receipt.getSignerKeyId() != null && !receipt.getSignerKeyId().isBlank()) {
                String derivedKeyId = "ed25519-" + sha256Hex(verifyKey.getEncoded()).substring(0, 16);
                if (!derivedKeyId.equals(receipt.getSignerKeyId())) {
                    trustedSigner = false;
                    sigValid = false;
                }
            }
            if (!sigValid) {
                sigDiagnostic = "Ed25519 signature or signer_key_id verification failed against canonical " + envelopeVersion + " envelope.";
            } else if (!trustedSigner) {
                sigDiagnostic = "Cryptographic signature matches the receipt's embedded key, but that key is NOT in FlightTruth's trusted signer registry (possible self-signed forgery).";
            } else if ("TRUSTED_CONFIGURED_KEY".equals(verificationMode)) {
                sigDiagnostic = "SHA-256 canonical hash and rotated trusted server Ed25519 signature verified (" + envelopeVersion + ").";
            } else {
                sigDiagnostic = "SHA-256 canonical hash and active server Ed25519 signature verified (" + envelopeVersion + ").";
            }
        }

        boolean briefOk = !isV3 || Boolean.TRUE.equals(briefHashMatches);
        String finalDiag;
        if (!shaMatches) {
            finalDiag = "SHA-256 mismatch: receipt telemetry or canonical payload was altered after sealing.";
        } else if (!briefOk) {
            finalDiag = computedBriefHash == null
                    ? "Brief SHA-256 check failed: GroundedBrief payload was stripped from this flighttruth-v3 receipt."
                    : "Brief SHA-256 mismatch: GroundedBrief summary, claims, or verdict was altered after sealing.";
        } else {
            finalDiag = sigDiagnostic;
        }

        return ProvenanceVerificationResult.builder()
                .valid(shaMatches && briefOk && sigValid && trustedSigner)
                .sha256Matches(shaMatches)
                .signatureValid(sigValid)
                .trustedSigner(trustedSigner)
                .verificationMode(verificationMode)
                .expectedSha256(expectedSha)
                .computedSha256(computedFromStructured != null ? computedFromStructured : computedFromCanonical)
                .signerKeyId(receipt.getSignerKeyId())
                .sequenceNo(receipt.getSequenceNo())
                .previousEvidenceHash(receipt.getPreviousEvidenceHash())
                .envelopeVersion(envelopeVersion)
                .briefHashMatches(briefHashMatches)
                .diagnostic(finalDiag)
                .build();
    }

    /** Validates an ordered evidence history for signature validity and unbroken genesis->head hash chaining. */
    public boolean verifyChain(java.util.List<EvidenceReceipt> orderedReceipts, CanonicalJsonHasher hasher) {
        if (orderedReceipts == null || orderedReceipts.isEmpty()) {
            return false;
        }
        String expectedPrev = GENESIS_HASH;
        long expectedSeq = 1L;
        for (EvidenceReceipt receipt : orderedReceipts) {
            if (receipt == null) return false;
            Long seq = receipt.getSequenceNo();
            if (seq == null || seq != expectedSeq) return false;
            if (!expectedPrev.equals(receipt.getPreviousEvidenceHash())) return false;
            if (!verifyReceipt(receipt, hasher).isValid()) return false;
            expectedPrev = receipt.getEvidenceHash();
            expectedSeq++;
        }
        return true;
    }

    public String getPublicKeyPem() {
        return publicKeyPem;
    }

    public String getSignerKeyId() {
        return signerKeyId;
    }

    static String canonicalEnvelope(
            String snapshotId,
            long sequenceNo,
            String previousEvidenceHash,
            String evidenceHash,
            String ruleVersion) {
        return String.join("|",
                ENVELOPE_V2,
                snapshotId == null ? "" : snapshotId,
                Long.toString(sequenceNo),
                previousEvidenceHash == null ? GENESIS_HASH : previousEvidenceHash,
                evidenceHash == null ? "" : evidenceHash,
                ruleVersion == null ? "" : ruleVersion);
    }

    static String canonicalEnvelopeV3(
            String snapshotId,
            long sequenceNo,
            String previousEvidenceHash,
            String evidenceHash,
            String briefHash,
            String ruleVersion) {
        return String.join("|",
                ENVELOPE_V3,
                snapshotId == null ? "" : snapshotId,
                Long.toString(sequenceNo),
                previousEvidenceHash == null ? GENESIS_HASH : previousEvidenceHash,
                evidenceHash == null ? "" : evidenceHash,
                briefHash == null ? "" : briefHash,
                ruleVersion == null ? "" : ruleVersion);
    }

    private PublicKey resolveVerificationKey(String pem) {
        if (pem == null || pem.isBlank()) {
            return this.publicKey;
        }
        try {
            String stripped = pem
                    .replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replaceAll("\\s+", "");
            byte[] encoded = Base64.getDecoder().decode(stripped);
            return KeyFactory.getInstance(ALG).generatePublic(new X509EncodedKeySpec(encoded));
        } catch (Exception exception) {
            return null;
        }
    }

    private static boolean verifySignature(PublicKey key, String envelope, String sigBase64) {
        if (key == null) return false;
        try {
            Signature sig = Signature.getInstance(ALG);
            sig.initVerify(key);
            sig.update(envelope.getBytes(StandardCharsets.UTF_8));
            return sig.verify(Base64.getDecoder().decode(sigBase64));
        } catch (Exception ignored) {
            return false;
        }
    }

    private static KeyPair loadOrGenerateKeyPair(String privateKeyBase64, String publicKeyBase64) throws Exception {
        if (privateKeyBase64 == null || privateKeyBase64.isBlank()) {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance(ALG);
            return kpg.generateKeyPair();
        }
        byte[] pkcs8 = decodeBase64OrPem(privateKeyBase64, "PRIVATE KEY");
        KeyFactory kf = KeyFactory.getInstance(ALG);
        PrivateKey priv = kf.generatePrivate(new PKCS8EncodedKeySpec(pkcs8));

        PublicKey pub = null;
        if (publicKeyBase64 != null && !publicKeyBase64.isBlank()) {
            byte[] spki = decodeBase64OrPem(publicKeyBase64, "PUBLIC KEY");
            pub = kf.generatePublic(new X509EncodedKeySpec(spki));
        } else {
            byte[] spkiEmbedded = extractEd25519PublicFromPkcs8(pkcs8);
            if (spkiEmbedded != null) {
                pub = kf.generatePublic(new X509EncodedKeySpec(spkiEmbedded));
            }
        }
        if (pub == null) {
            throw new IllegalStateException(
                    "PKCS#8 Ed25519 private key lacks embedded public key bytes (RFC 8410 v2); supply evidence.signing.public-key-b64 explicitly rather than falling back to an ephemeral key.");
        }
        verifyKeyPairConsistency(priv, pub);
        return new KeyPair(pub, priv);
    }

    private static void verifyKeyPairConsistency(PrivateKey priv, PublicKey pub) throws Exception {
        byte[] probe = "flighttruth-key-consistency-probe".getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance(ALG);
        signer.initSign(priv);
        signer.update(probe);
        byte[] sig = signer.sign();

        Signature verifier = Signature.getInstance(ALG);
        verifier.initVerify(pub);
        verifier.update(probe);
        if (!verifier.verify(sig)) {
            throw new IllegalStateException("Configured Ed25519 public key does not match configured private key");
        }
    }

    private static Set<String> buildTrustedSet(String activePem, String trustedCsv) {
        Set<String> set = new LinkedHashSet<>();
        set.add(normalizePem(activePem));
        if (trustedCsv != null && !trustedCsv.isBlank()) {
            for (String token : trustedCsv.split(",")) {
                String trimmed = token.trim();
                if (trimmed.isEmpty()) continue;
                try {
                    byte[] encoded = decodeBase64OrPem(trimmed, "PUBLIC KEY");
                    PublicKey key = KeyFactory.getInstance(ALG).generatePublic(new X509EncodedKeySpec(encoded));
                    set.add(normalizePem(toPem(key)));
                } catch (Exception exception) {
                    throw new IllegalStateException("Invalid entry in evidence.signing.trusted-public-keys-b64", exception);
                }
            }
        }
        return Set.copyOf(set);
    }

    private static byte[] decodeBase64OrPem(String raw, String pemLabel) {
        String cleaned = raw
                .replace("-----BEGIN " + pemLabel + "-----", "")
                .replace("-----END " + pemLabel + "-----", "")
                .replaceAll("\\s+", "");
        return Base64.getDecoder().decode(cleaned);
    }

    private static String normalizePem(String pem) {
        return pem == null ? "" : pem.replaceAll("\\s+", "");
    }

    private static byte[] extractEd25519PublicFromPkcs8(byte[] pkcs8) {
        // RFC 8410 v2 PKCS8 carries a 32-byte public key after tag 0x81 0x21 0x00 at the tail
        if (pkcs8.length >= 35 && pkcs8[pkcs8.length - 35] == (byte) 0x81
                && pkcs8[pkcs8.length - 34] == 0x21 && pkcs8[pkcs8.length - 33] == 0x00) {
            byte[] header = new byte[]{0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
            byte[] spki = new byte[header.length + 32];
            System.arraycopy(header, 0, spki, 0, header.length);
            System.arraycopy(pkcs8, pkcs8.length - 32, spki, header.length, 32);
            return spki;
        }
        return null;
    }

    private static String toPem(PublicKey key) {
        String b64 = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(key.getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----";
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception exception) {
            return "unknown";
        }
    }
}
