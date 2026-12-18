import { EvidenceReceipt, WeatherObservation } from '../types';
import './EvidencePanel.css';

interface EvidencePanelProps {
  evidence: EvidenceReceipt | null;
}

function formatCorroborationLabel(status: string | null | undefined): string {
  switch (status) {
    case 'LOCAL_WX_CLEAR_NO_NAS':
      return 'Local terminal weather VFR/clear · No active commercial FAA NAS ground program';
    case 'NAS_OR_SEVERE_WX_PRESENT':
      return 'Active commercial FAA NAS program or adverse terminal weather observed';
    case 'INCONCLUSIVE_COVERAGE':
      return 'Inconclusive coverage · External feeds partial, outside window, or non-US airspace';
    case 'NOT_DELAYED':
      return 'On-schedule / below 15-min disruption threshold';
    default:
      return status || 'Unavailable';
  }
}

function formatExcuseLabel(signal: string | null | undefined): string | null {
  switch (signal) {
    case 'EXCUSE_UNCORROBORATED_LOCAL_CLEAR':
      return 'Excuse Audit: Airline weather/ATC claim NOT corroborated by terminal sensors or commercial FAA NAS';
    case 'EXCUSE_CORROBORATED_BY_TELEMETRY':
      return 'Excuse Audit: Airline weather/ATC claim corroborated by FAA/NOAA records';
    case 'EXCUSE_INCONCLUSIVE_COVERAGE':
      return 'Excuse Audit: Inconclusive sensor coverage for stated excuse';
    case 'EXCUSE_NON_WEATHER_CLAIM':
      return 'Excuse Audit: Airline stated carrier-operational/mechanical cause';
    case 'EXCUSE_UPSTREAM_CORROBORATED':
      return 'Excuse Audit: Upstream hub rotation claim corroborated by hub weather/NAS telemetry';
    case 'EXCUSE_UPSTREAM_UNCORROBORATED':
      return 'Excuse Audit: Mentioned upstream hub had clear aligned weather — verify tail-number rotation log';
    case 'EXCUSE_UPSTREAM_REQUIRES_TAIL_CHECK':
      return 'Excuse Audit: Upstream/inbound rotation claimed — requires aircraft tail-number rotation check';
    case 'EXCUSE_UNSPECIFIED_CAUSE':
      return 'Excuse Audit: Supplied notice did not specify weather/ATC vs. carrier cause';
    default:
      return null;
  }
}

function formatPeerTrafficLine(evidence: EvidenceReceipt): string | null {
  const peer = evidence.telemetry?.peer_traffic;
  if (!peer) return null;
  const licenseTag = peer.data_license ? ` [${peer.data_license}]` : '';
  if (peer.cohort_signal === 'OUT_OF_RANGE' || peer.cohort_signal === 'UNAVAILABLE' || peer.cohort_signal === 'DISABLED_LICENSE_REQUIRED') {
    return `Peer Airport Traffic (${peer.source ?? 'ADS-B peer feed'}${licenseTag}): ${peer.cohort_signal}`;
  }
  const deps = peer.origin_departures_observed ?? '—';
  const arrs = peer.destination_arrivals_observed ?? '—';
  const samples = peer.sample_callsigns?.length ? ` (e.g., ${peer.sample_callsigns.slice(0, 3).join(', ')})` : '';
  const baselineNote = peer.cohort_signal === 'UNSCORED_NO_AIRPORT_BASELINE'
    ? ' — unscored pending airport-hour baseline'
    : '';
  return `Peer Airport Traffic (${peer.cohort_signal}${licenseTag}): ${deps} origin / ${arrs} dest observed${samples}${baselineNote}`;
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
    wx.window_aligned === false ? 'Outside flight window' : wx.selection_reason ? `Window: ${wx.selection_reason}` : null,
  ].filter(Boolean);
  return `${label}: ${parts.join(' · ')}`;
}

function buildDisputePacketMarkdown(evidence: EvidenceReceipt): string {
  const flight = evidence.telemetry?.flight;
  const evalData = evidence.rule_evaluation;
  const origWx = evidence.telemetry?.origin_weather;
  const destWx = evidence.telemetry?.destination_weather;
  const nas = evidence.telemetry?.nas_programs ?? [];
  const commercialNas = nas.filter((p) => p.commercial_impact !== false);
  const nonCommercialNas = nas.filter((p) => p.commercial_impact === false);
  const brief = evidence.brief;

  return [
    `# FlightTruth Disruption Evidence & Trip-Delay Proof Packet`,
    ``,
    `- **Flight:** ${evidence.ident} (\`${evidence.fa_flight_id}\`)`,
    `- **Route:** ${flight?.origin ?? '—'} → ${flight?.destination ?? '—'}`,
    `- **Status:** ${flight?.status ?? '—'} (${flight?.data_source ?? 'Unknown source'})`,
    `- **Scheduled / Actual Departure:** ${flight?.scheduled_out ?? '—'} / ${flight?.actual_out ?? '—'}`,
    `- **Scheduled / Actual Arrival:** ${flight?.scheduled_in ?? '—'} / ${flight?.actual_in ?? '—'}`,
    `- **Captured At:** ${evidence.source_checked_at ?? evidence.generated_at ?? '—'}`,
    ``,
    `## 1. Independent Open-Telemetry Corroboration`,
    `- **Corroboration Status:** \`${evalData?.corroboration_status ?? 'UNKNOWN'}\``,
    `- **Temporal Alignment:** \`${evidence.telemetry?.coverage_flags?.temporal_alignment ?? 'UNKNOWN'}\``,
    `- **Departure / Arrival Delay:** ${evalData?.departure_delay_minutes ?? '—'} min / ${evalData?.arrival_delay_minutes ?? '—'} min`,
    `- **${weatherLine('Origin METAR', origWx)}**${origWx?.raw_metar ? ` (\`${origWx.raw_metar}\`)` : ''}`,
    `- **${weatherLine('Destination METAR', destWx)}**${destWx?.raw_metar ? ` (\`${destWx.raw_metar}\`)` : ''}`,
    `- **Commercial FAA NAS Programs:** ${
      commercialNas.length === 0
        ? 'None active for captured US airports'
        : commercialNas.map((p) => `${p.airport_code} ${p.program_type} (${p.reason ?? 'unspecified'})`).join('; ')
    }`,
    ...(nonCommercialNas.length > 0
      ? [`- **Background Non-Commercial NOTAMs (Excluded from commercial disruption):** ${nonCommercialNas.map((p) => `${p.airport_code}: ${p.reason}`).join('; ')}`]
      : []),
    ...(formatPeerTrafficLine(evidence) ? [`- **${formatPeerTrafficLine(evidence)}**`] : []),
    ...(evalData?.known_hazard_signal ? [`- **Forecast / Known-Hazard Signal (TAF/SIGMET):** \`${evalData.known_hazard_signal}\``] : []),
    ...(evidence.telemetry?.enroute_hazards?.length
      ? evidence.telemetry.enroute_hazards.map((h) => `- **${h.hazard_type} (${h.area_or_airport}):** ${h.summary ?? h.phenomenon}`)
      : []),
    ...(evidence.telemetry?.airline_notice_text
      ? [``, `## 2. Airline Disruption Notice Audit`, `- **Supplied Notice:** "${evidence.telemetry.airline_notice_text}"`, `- **Parsed Category:** \`${evalData?.parsed_excuse_category ?? '—'}\``, `- **Consistency Signal:** \`${evalData?.excuse_consistency_signal ?? '—'}\``]
      : []),
    ``,
    `## 3. Informational Statutory Signals (Not Legal Advice)`,
    `- **US DOT Signal:** \`${evalData?.us_dot_signal ?? '—'}\``,
    `- **EU261 / UK261 Signal:** \`${evalData?.eu261_signal ?? '—'}\``,
    ...(evalData?.rebooking_forfeiture_warning ? [`- **Decision Alert:** ${evalData.rebooking_forfeiture_warning}`] : []),
    `- **Coverage Caveat:** ${evalData?.coverage_caveat ?? '—'}`,
    `- **Disclaimer:** ${evalData?.jurisdiction_note ?? 'Informational signal only, not legal advice.'}`,
    ``,
    `## 4. Card-Insurance & Carrier Delay Verification Letter Template`,
    `> Credit-card benefit administrators (e.g., Chase Card Benefit Services / Virginia Surety, Amex AIG) commonly deny trip-delay claims without an official carrier delay-reason letter or reject pre-forecasted "Known Hazards". Request this exact statement from the airline:`,
    `>`,
    `> *"Please provide a formal Delay Verification Letter on airline letterhead confirming flight ${evidence.ident} (${flight?.origin ?? '—'} to ${flight?.destination ?? '—'}) scheduled departure ${flight?.scheduled_out ?? '—'}, actual departure/cancellation status (${flight?.status ?? '—'}), total delay duration, and the specific operational/weather/ATC cause."*`,
    ``,
    `## 5. Verified Claims (${brief?.verification_status ?? 'UNKNOWN'})`,
    ...(brief?.claims?.map((c) => `- **[${c.category}]** ${c.statement} _(${c.citations.join(', ')})_`) ?? ['- No structured claims available.']),
    ``,
    `## 6. Cryptographic Provenance Envelope`,
    `- **Canonical Payload Algorithm:** ${evidence.hash_algorithm || 'SHA-256'} (${evidence.envelope_version || 'flighttruth-v2'})`,
    `- **Evidence Hash:** \`${evidence.evidence_hash}\``,
    ...(evidence.brief_hash ? [`- **Brief Hash (bound in v3 envelope):** \`${evidence.brief_hash}\``] : []),
    `- **Chain Sequence / Previous Hash:** #${evidence.sequence_no ?? 1} / \`${evidence.previous_evidence_hash ?? 'GENESIS'}\``,
    `- **Ed25519 Key ID:** \`${evidence.signer_key_id ?? 'N/A'}\``,
    `- **Ed25519 Signature:** \`${evidence.ed25519_signature ?? 'N/A'}\``,
    ``,
    `_Verify this packet's companion \`.json\` receipt via FlightTruth Verify Receipt or \`POST /api/v1/provenance/verify\`._`,
  ].join('\n');
}

export default function EvidencePanel({ evidence }: EvidencePanelProps) {
  if (!evidence) return null;

  const evalData = evidence.rule_evaluation;
  const telemetry = evidence.telemetry;
  const coverage = telemetry?.coverage_flags;
  const nasPrograms = telemetry?.nas_programs ?? [];
  const commercialNas = nasPrograms.filter((p) => p.commercial_impact !== false);
  const nonCommercialNas = nasPrograms.filter((p) => p.commercial_impact === false);
  const excuseLabel = formatExcuseLabel(evalData?.excuse_consistency_signal);

  const triggerDownload = (content: string, filename: string, mime: string) => {
    const blob = new Blob([content], { type: mime });
    const url = URL.createObjectURL(blob);
    const anchor = document.createElement('a');
    anchor.href = url;
    anchor.download = filename;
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
        <div className="evidence-actions">
          <button
            type="button"
            className="receipt-download-btn"
            onClick={() => triggerDownload(
              JSON.stringify(evidence, null, 2),
              `flighttruth-evidence-${evidence.ident}-${evidence.fa_flight_id}.json`,
              'application/json',
            )}
          >
            Download SHA-256 Receipt (.json)
          </button>
          <button
            type="button"
            className="packet-download-btn"
            onClick={() => triggerDownload(
              buildDisputePacketMarkdown(evidence),
              `flighttruth-dispute-packet-${evidence.ident}-${evidence.fa_flight_id}.md`,
              'text/markdown',
            )}
          >
            Download Dispute Packet (.md)
          </button>
        </div>
      </div>

      {evalData && (
        <div className="evidence-block">
          <div className="corroboration-row">
            <span className={`corroboration-badge status-${(evalData.corroboration_status || 'unknown').toLowerCase()}`}>
              {formatCorroborationLabel(evalData.corroboration_status)}
            </span>
            {coverage?.temporal_alignment && (
              <span className="temporal-badge">{coverage.temporal_alignment}</span>
            )}
          </div>
          {excuseLabel && (
            <p className={`excuse-audit-banner signal-${(evalData.excuse_consistency_signal || '').toLowerCase()}`}>
              {excuseLabel}
            </p>
          )}
          {evalData.coverage_caveat && <p className="evidence-caveat">{evalData.coverage_caveat}</p>}
          {evalData.rebooking_forfeiture_warning && (
            <div className="decision-alert" role="note">
              <strong>Gate Decision Alert:</strong> {evalData.rebooking_forfeiture_warning}
            </div>
          )}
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
              Commercial FAA NAS Status:{' '}
              {coverage?.faa_nas_coverage === 'NON_US_NO_FAA_FEED'
                ? 'Non-US route — FAA NAS ground program feed does not apply'
                : commercialNas.length > 0
                  ? commercialNas.map((p) => `${p.airport_code} ${p.program_type} (${p.reason || 'unspecified'})`).join('; ')
                  : `No active commercial US FAA ground stop/delay (${coverage?.faa_nas_coverage || 'unknown'})`}
            </li>
            {nonCommercialNas.length > 0 && (
              <li className="non-commercial-notam">
                Background non-commercial NOTAMs (excluded from commercial delay corroboration):{' '}
                {nonCommercialNas.map((p) => `${p.airport_code}: ${p.reason}`).join('; ')}
              </li>
            )}
            {evidence && formatPeerTrafficLine(evidence) && (
              <li>{formatPeerTrafficLine(evidence)}</li>
            )}
            {evalData?.known_hazard_signal && (
              <li>
                Forecast / Known-Hazard Check (TAF/SIGMET): <code>{evalData.known_hazard_signal}</code>
                {telemetry?.enroute_hazards && telemetry.enroute_hazards.length > 0
                  ? ` — ${telemetry.enroute_hazards[0].hazard_type} (${telemetry.enroute_hazards[0].area_or_airport})`
                  : ''}
              </li>
            )}
          </ul>
        </div>
      )}

      <div className="evidence-hash-bar">
        <div className="hash-row">
          <span className="hash-label">{evidence.hash_algorithm || 'SHA-256'} Digest:</span>
          <code className="hash-value">{evidence.evidence_hash}</code>
        </div>
        {evidence.ed25519_signature && (
          <div className="hash-row">
            <span className="hash-label">
              Ed25519 Signed{evidence.sequence_no ? ` · Seq #${evidence.sequence_no}` : ''}{evidence.signer_key_id ? ` · ${evidence.signer_key_id}` : ''}:
            </span>
            <code className="hash-value">{evidence.ed25519_signature}</code>
          </div>
        )}
      </div>
    </section>
  );
}
