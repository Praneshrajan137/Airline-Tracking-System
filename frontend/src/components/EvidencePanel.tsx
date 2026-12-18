import { EvidenceReceipt, WeatherObservation } from '../types';
import './EvidencePanel.css';

interface EvidencePanelProps {
  evidence: EvidenceReceipt | null;
}

function formatCorroborationLabel(status: string | null | undefined): string {
  switch (status) {
    case 'LOCAL_WX_CLEAR_NO_NAS':
      return 'Local terminal weather VFR/clear · No active FAA NAS ground program';
    case 'NAS_OR_SEVERE_WX_PRESENT':
      return 'Active FAA NAS program or adverse terminal weather observed';
    case 'INCONCLUSIVE_COVERAGE':
      return 'Inconclusive coverage · External feeds partial or non-US airspace';
    case 'NOT_DELAYED':
      return 'On-schedule / below 15-min disruption threshold';
    default:
      return status || 'Unavailable';
  }
}

function weatherLine(label: string, wx: WeatherObservation | null | undefined): string {
  if (!wx) return `${label}: unavailable`;
  if (wx.coverage_status === 'UNAVAILABLE') return `${label} (${wx.airport_code || '—'}): METAR unavailable`;
  const parts = [
    wx.airport_code || '—',
    wx.flight_category || 'UNKNOWN',
    wx.visibility_statute_mi !== null ? `${wx.visibility_statute_mi} SM` : null,
    wx.wind_speed_kt !== null ? `Wind ${wx.wind_speed_kt}${wx.wind_gust_kt ? `G${wx.wind_gust_kt}` : ''} kt` : null,
    wx.ceiling_ft !== null ? `Ceiling ${wx.ceiling_ft} ft` : null,
  ].filter(Boolean);
  return `${label}: ${parts.join(' · ')}`;
}

export default function EvidencePanel({ evidence }: EvidencePanelProps) {
  if (!evidence) return null;

  const evalData = evidence.rule_evaluation;
  const telemetry = evidence.telemetry;
  const coverage = telemetry?.coverage_flags;
  const nasPrograms = telemetry?.nas_programs ?? [];

  const downloadReceipt = () => {
    const payload = JSON.stringify(evidence, null, 2);
    const blob = new Blob([payload], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = `flighttruth-evidence-${evidence.ident}-${evidence.fa_flight_id}.json`;
    document.body.appendChild(anchor);
    anchor.click();
    document.body.removeChild(anchor);
    URL.revokeObjectURL(url);
  };

  return (
    <section className="evidence-panel" aria-labelledby="evidence-panel-title">
      <div className="evidence-header">
        <div>
          <p className="evidence-kicker">CRYPTOGRAPHIC DISRUPTION PROVENANCE</p>
          <h3 id="evidence-panel-title" className="evidence-title">Cross-Source Evidence & Rights Signals</h3>
        </div>
        <button type="button" className="receipt-download-btn" onClick={downloadReceipt}>
          Download SHA-256 Receipt (.json)
        </button>
      </div>

      {evalData && (
        <div className="evidence-block">
          <div className="corroboration-row">
            <span className={`corroboration-badge status-${(evalData.corroboration_status || 'unknown').toLowerCase()}`}>
              {formatCorroborationLabel(evalData.corroboration_status)}
            </span>
          </div>
          {evalData.coverage_caveat && <p className="evidence-caveat">{evalData.coverage_caveat}</p>}
          <div className="signal-grid">
            <div className="signal-card">
              <span className="signal-label">EU261 / UK261 signal</span>
              <span className="signal-value">{evalData.eu261_signal}</span>
            </div>
            <div className="signal-card">
              <span className="signal-label">US DOT signal</span>
              <span className="signal-value">{evalData.us_dot_signal}</span>
            </div>
            <div className="signal-card">
              <span className="signal-label">Computed delay</span>
              <span className="signal-value">
                {evalData.arrival_delay_minutes !== null
                  ? `Arr ${evalData.arrival_delay_minutes} min`
                  : evalData.departure_delay_minutes !== null
                    ? `Dep ${evalData.departure_delay_minutes} min`
                    : 'Not reported'}
              </span>
            </div>
          </div>
          {evalData.jurisdiction_note && <p className="legal-disclaimer">{evalData.jurisdiction_note}</p>}
        </div>
      )}

      {telemetry && (
        <div className="evidence-block">
          <h4 className="evidence-subheading">Captured Telemetry Sources</h4>
          <ul className="telemetry-list">
            <li>{weatherLine('Origin weather', telemetry.origin_weather)}</li>
            <li>{weatherLine('Destination weather', telemetry.destination_weather)}</li>
            <li>
              FAA NAS Status:{' '}
              {coverage?.faa_nas_coverage === 'NON_US_NO_FAA_FEED'
                ? 'Non-US route — FAA NAS ground program feed does not apply'
                : nasPrograms.length > 0
                  ? nasPrograms.map((p) => `${p.airport_code} ${p.program_type} (${p.reason || 'unspecified'})`).join('; ')
                  : `No active US FAA ground stop/delay (${coverage?.faa_nas_coverage || 'unknown'})`}
            </li>
          </ul>
        </div>
      )}

      <div className="evidence-hash-bar">
        <span className="hash-label">{evidence.hash_algorithm || 'SHA-256'} Digest:</span>
        <code className="hash-value">{evidence.evidence_hash}</code>
      </div>
    </section>
  );
}
