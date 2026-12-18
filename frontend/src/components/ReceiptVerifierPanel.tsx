import { useState, ChangeEvent, FormEvent } from 'react';
import { ProvenanceVerificationResult } from '../types';
import { fetchJsonWithTimeout } from '../api';

async function sha256HexBrowser(text: string): Promise<string | null> {
  if (typeof crypto === 'undefined' || !crypto.subtle) return null;
  const bytes = new TextEncoder().encode(text);
  const digest = await crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, '0'))
    .join('');
}

export default function ReceiptVerifierPanel() {
  const [rawJson, setRawJson] = useState('');
  const [localShaMatch, setLocalShaMatch] = useState<boolean | null>(null);
  const [serverResult, setServerResult] = useState<ProvenanceVerificationResult | null>(null);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const handleFile = async (e: ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const text = await file.text();
    setRawJson(text);
    setServerResult(null);
    setErrorMsg(null);
  };

  const handleVerify = async (e: FormEvent) => {
    e.preventDefault();
    setLoading(true);
    setErrorMsg(null);
    setServerResult(null);
    setLocalShaMatch(null);

    let parsed: Record<string, unknown>;
    try {
      parsed = JSON.parse(rawJson) as Record<string, unknown>;
    } catch {
      setErrorMsg('Input is not valid JSON.');
      setLoading(false);
      return;
    }

    if (typeof parsed.canonical_payload_json === 'string' && typeof parsed.evidence_hash === 'string') {
      const localHex = await sha256HexBrowser(parsed.canonical_payload_json);
      if (localHex !== null) {
        setLocalShaMatch(localHex === parsed.evidence_hash);
      }
    }

    try {
      const { response, data } = await fetchJsonWithTimeout<ProvenanceVerificationResult>(
        '/api/v1/provenance/verify',
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: rawJson,
        },
        10_000,
      );
      if (!response.ok || !data) {
        setErrorMsg(`Verification request returned HTTP ${response.status}.`);
        return;
      }
      setServerResult(data);
    } catch {
      setErrorMsg('Could not reach provenance verification endpoint.');
    } finally {
      setLoading(false);
    }
  };

  return (
    <section className="verifier-panel" aria-label="Verify signed disruption receipt">
      <h2 className="panel-heading">Verify Tamper-Evident Receipt (.json)</h2>
      <p className="panel-subheading">
        Upload or paste any exported FlightTruth <code>.json</code> receipt to verify both its canonical <code>SHA-256</code> hash and <code>Ed25519</code> signature.
      </p>
      <form onSubmit={handleVerify}>
        <label className="file-upload-label">
          Choose receipt JSON file
          <input type="file" accept=".json,application/json" onChange={handleFile} />
        </label>
        <textarea
          className="verifier-textarea"
          rows={6}
          value={rawJson}
          onChange={(e) => setRawJson(e.target.value)}
          placeholder="Or paste exported EvidenceReceipt JSON here..."
        />
        <button type="submit" className="search-button" disabled={loading || !rawJson.trim()}>
          {loading ? 'Verifying...' : 'Verify Cryptographic Integrity'}
        </button>
      </form>

      {errorMsg && <p className="validation-error" role="alert">{errorMsg}</p>}

      {serverResult && (
        <div className={`verify-result ${serverResult.valid ? 'verify-valid' : 'verify-invalid'}`} role="status">
          <strong>{serverResult.valid ? 'VALID SIGNED RECEIPT' : 'TAMPER OR SIGNATURE FAILURE'}</strong>
          <p>{serverResult.diagnostic}</p>
          <ul>
            <li>Canonical SHA-256 Match: {serverResult.sha256_matches ? 'PASS' : 'FAIL'}</li>
            {typeof serverResult.brief_hash_matches === 'boolean' && (
              <li>GroundedBrief SHA-256 Match ({serverResult.envelope_version || 'v3'}): {serverResult.brief_hash_matches ? 'PASS' : 'FAIL (BRIEF TAMPERED)'}</li>
            )}
            <li>Ed25519 Signature Match: {serverResult.signature_valid ? 'PASS' : 'FAIL'}</li>
            {typeof serverResult.trusted_signer === 'boolean' && (
              <li>Trusted Server Signer Key: {serverResult.trusted_signer ? 'PASS' : 'FAIL (UNTRUSTED KEY)'}</li>
            )}
            {localShaMatch !== null && (
              <li>Browser WebCrypto SHA-256 Check: {localShaMatch ? 'PASS' : 'FAIL'}</li>
            )}
            {serverResult.signer_key_id && <li>Signer Key ID: <code>{serverResult.signer_key_id}</code></li>}
          </ul>
        </div>
      )}
    </section>
  );
}
