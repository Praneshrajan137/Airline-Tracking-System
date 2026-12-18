import { useState } from 'react';
import FlightSearch from './components/FlightSearch';
import FlightCandidates from './components/FlightCandidates';
import FlightResult from './components/FlightResult';
import SummaryPanel from './components/SummaryPanel';
import EvidencePanel from './components/EvidencePanel';
import DirectAuditPanel from './components/DirectAuditPanel';
import ReceiptVerifierPanel from './components/ReceiptVerifierPanel';
import ErrorDisplay from './components/ErrorDisplay';
import { useFlightSearch } from './hooks/useFlightSearch';
import { useFlightSummary } from './hooks/useFlightSummary';
import { EvidenceReceipt } from './types';
import './App.css';

type AppMode = 'search' | 'direct' | 'verify';

function App() {
  const [mode, setMode] = useState<AppMode>('search');
  const [directReceipt, setDirectReceipt] = useState<EvidenceReceipt | null>(null);
  const {
    candidates,
    flight,
    loading: searchLoading,
    error: searchError,
    search,
    selectFlight,
  } = useFlightSearch();
  const {
    summary,
    evidence,
    loading: summaryLoading,
    error: summaryError,
    refetch: refetchSummary,
    auditExcuse,
  } = useFlightSummary(flight?.ident ?? null, flight?.fa_flight_id ?? null);
  const [hasSearched, setHasSearched] = useState(false);

  const handleSearch = (ident: string) => {
    setMode('search');
    setHasSearched(true);
    search(ident);
  };

  const handleDirectAuditComplete = (receipt: EvidenceReceipt) => {
    setDirectReceipt(receipt);
  };

  return (
    <div className="app">
      <header className="app-header">
        <div className="header-left">
          <p className="eyebrow">FLIGHTTRUTH · VERIFIABLE DISRUPTION PROVENANCE</p>
          <h1 className="app-title"><span aria-hidden="true">✈</span> Airline Tracker</h1>
          <p className="app-subtitle">Time-aligned weather &amp; FAA NAS corroboration, airline excuse auditing, and Ed25519-signed disruption proof.</p>
        </div>
        <span className="guest-badge">No account required</span>
      </header>

      <main className="app-main">
        <nav className="mode-tabs" aria-label="Verification modes">
          <button
            type="button"
            className={`mode-tab${mode === 'search' ? ' active' : ''}`}
            onClick={() => setMode('search')}
          >
            Flight Lookup
          </button>
          <button
            type="button"
            className={`mode-tab${mode === 'direct' ? ' active' : ''}`}
            onClick={() => setMode('direct')}
          >
            Direct Excuse Audit ($0 Open Telemetry)
          </button>
          <button
            type="button"
            className={`mode-tab${mode === 'verify' ? ' active' : ''}`}
            onClick={() => setMode('verify')}
          >
            Verify Receipt (.json)
          </button>
        </nav>

        {mode === 'search' && (
          <>
            <section className="search-section" aria-label="Find a flight">
              <FlightSearch onSearch={handleSearch} loading={searchLoading} />
              <p className="search-help">Search a flight number such as UAL123 or DAL777. Choose the dated route when multiple matches appear.</p>
            </section>

            {searchLoading && (
              <div className="loading-state" role="status" aria-live="polite">
                <div className="spinner" />
                <p>Checking matching flight instances…</p>
              </div>
            )}

            {searchError && !searchLoading && <ErrorDisplay error={searchError} />}

            {!searchLoading && candidates.length > 1 && (
              <FlightCandidates
                candidates={candidates}
                selectedId={flight?.fa_flight_id ?? null}
                onSelect={selectFlight}
              />
            )}

            {flight && !searchLoading && (
              <div className="results-section">
                <FlightResult flight={flight} />
                <div className="summary-section">
                  <SummaryPanel
                    ident={flight.ident}
                    faFlightId={flight.fa_flight_id}
                    dataSource={flight.data_source}
                    summary={summary}
                    evidence={evidence}
                    loading={summaryLoading}
                    error={summaryError}
                    onRefetch={refetchSummary}
                    onAuditExcuse={auditExcuse}
                  />
                </div>
                <EvidencePanel evidence={evidence} />
              </div>
            )}

            {!hasSearched && !searchLoading && (
              <div className="empty-state">
                <div className="empty-icon" aria-hidden="true">✈</div>
                <h2>Verify a flight &amp; capture disruption proof</h2>
                <p>Inspect reported schedules in airport-local time, cross-check time-aligned NOAA terminal weather and commercial FAA ground programs, and export an Ed25519-signed proof packet.</p>
                <div className="examples">
                  <span className="examples-label">Try a sample:</span>
                  {['UAL123', 'DAL777', 'BA178', 'DL400'].map((ident) => (
                    <button key={ident} className="example-btn" onClick={() => handleSearch(ident)}>
                      {ident}
                    </button>
                  ))}
                </div>
                <p className="sample-note">The local demo uses clearly labeled sample records. Direct Excuse Audit works against live NOAA/FAA feeds without paid FlightAware keys.</p>
              </div>
            )}
          </>
        )}

        {mode === 'direct' && (
          <div className="results-section">
            <DirectAuditPanel onAuditComplete={handleDirectAuditComplete} />
            {directReceipt && directReceipt.telemetry?.flight && (
              <>
                <FlightResult flight={directReceipt.telemetry.flight} />
                <SummaryPanel
                  ident={directReceipt.ident}
                  faFlightId={directReceipt.fa_flight_id}
                  dataSource={directReceipt.telemetry.flight.data_source}
                  summary={{
                    ident: directReceipt.ident,
                    fa_flight_id: directReceipt.fa_flight_id,
                    summary_text: directReceipt.brief?.plain_summary ?? '',
                    generated_at: directReceipt.generated_at ?? new Date().toISOString(),
                    evidence_hash: directReceipt.evidence_hash,
                    verification_status: directReceipt.brief?.verification_status ?? null,
                  }}
                  evidence={directReceipt}
                  loading={false}
                  error={null}
                  onRefetch={() => {}}
                />
                <EvidencePanel evidence={directReceipt} />
              </>
            )}
          </div>
        )}

        {mode === 'verify' && <ReceiptVerifierPanel />}
      </main>

      <footer className="app-footer">
        <p>Airport-local time is shown when source timezone data is available; otherwise device local time is labeled. Statutory signals are informational only and never legal advice.</p>
      </footer>
    </div>
  );
}

export default App;
