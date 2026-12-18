import { useState, FormEvent } from 'react';
import { EvidenceReceipt, FlightSummary } from '../types';
import './SummaryPanel.css';

interface SummaryPanelProps {
  ident: string;
  faFlightId: string;
  dataSource: string | null;
  summary: FlightSummary | null;
  evidence?: EvidenceReceipt | null;
  loading: boolean;
  error: { error: string; message: string } | null;
  onRefetch: () => void;
  onAuditExcuse?: (airlineNotice: string) => void;
}

function verificationBadgeLabel(summary: FlightSummary | null, evidence?: EvidenceReceipt | null): string | null {
  const brief = evidence?.brief;
  if (brief) {
    return `${brief.verified_claim_count}/${brief.total_claim_count} claims grounded · ${brief.verification_status}`;
  }
  if (summary?.verification_status) {
    return summary.verification_status;
  }
  return null;
}

export default function SummaryPanel({
  ident,
  faFlightId,
  dataSource,
  summary,
  evidence,
  loading,
  error,
  onRefetch,
  onAuditExcuse,
}: SummaryPanelProps) {
  const [noticeInput, setNoticeInput] = useState('');
  if (!ident) return null;

  const badge = verificationBadgeLabel(summary, evidence);
  const claims = evidence?.brief?.claims ?? [];

  const handleExcuseSubmit = (e: FormEvent) => {
    e.preventDefault();
    if (onAuditExcuse && noticeInput.trim()) {
      onAuditExcuse(noticeInput.trim());
    }
  };

  return (
    <div className="summary-panel">
      <div className="summary-header">
        <div className="summary-title-group">
          <h3 className="summary-title">{dataSource === 'Demo fixture' ? 'Flight summary · demo' : 'Verified disruption brief'}</h3>
          {badge && <span className="verification-badge">{badge}</span>}
        </div>
        {loading && <span className="loading-indicator" role="status">Checking & verifying…</span>}
      </div>

      {error && (
        <div className="summary-error" role="alert">
          <p className="error-title">{error.error}</p>
          <p className="error-message">{error.message}</p>
          <button className="retry-button" onClick={onRefetch}>
            Retry
          </button>
        </div>
      )}

      {summary && (
        <div className="summary-content">
          <p className="summary-text">{summary.summary_text}</p>
          {claims.length > 0 && (
            <ul className="claim-list" aria-label="Evidence-backed claims">
              {claims.map((claim, idx) => (
                <li key={idx} className="claim-item">
                  <span className="claim-category">{claim.category}</span>
                  <span>{claim.statement}</span>
                  <span className="claim-citations">[{claim.citations.join(', ')}]</span>
                </li>
              ))}
            </ul>
          )}
          <p className="summary-meta">
            Generated {new Date(summary.generated_at).toLocaleString()} (your device time)
          </p>
          {dataSource === 'Demo fixture' && (
            <p className="summary-meta">Deterministic demo text for flight instance {faFlightId}; no AI provider was called.</p>
          )}
        </div>
      )}

      {onAuditExcuse && summary && (
        <form className="excuse-audit-form" onSubmit={handleExcuseSubmit}>
          <label className="excuse-audit-label">
            Did the airline cite weather or ATC? Paste their delay message to audit and append to the signed chain:
            <div className="excuse-audit-row">
              <input
                type="text"
                className="excuse-audit-input"
                placeholder="e.g., Flight delayed due to severe NYC weather..."
                value={noticeInput}
                onChange={(e) => setNoticeInput(e.target.value)}
                disabled={loading}
                maxLength={2000}
              />
              <button type="submit" className="retry-button" disabled={loading || !noticeInput.trim()}>
                Audit Excuse
              </button>
            </div>
          </label>
        </form>
      )}

      {loading && !summary && !error && (
        <div className="summary-empty">
          <p>Waiting for this flight’s verified evidence brief…</p>
          <p className="summary-hint">
            The brief and Ed25519-signed SHA-256 evidence snapshot are linked to the selected flight instance.
          </p>
        </div>
      )}
    </div>
  );
}
