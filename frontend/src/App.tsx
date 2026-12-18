import { useState } from 'react';
import FlightSearch from './components/FlightSearch';
import FlightCandidates from './components/FlightCandidates';
import FlightResult from './components/FlightResult';
import SummaryPanel from './components/SummaryPanel';
import EvidencePanel from './components/EvidencePanel';
import ErrorDisplay from './components/ErrorDisplay';
import { useFlightSearch } from './hooks/useFlightSearch';
import { useFlightSummary } from './hooks/useFlightSummary';
import './App.css';

function App() {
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
  } = useFlightSummary(flight?.ident ?? null, flight?.fa_flight_id ?? null);
  const [hasSearched, setHasSearched] = useState(false);

  const handleSearch = (ident: string) => {
    setHasSearched(true);
    search(ident);
  };

  return (
    <div className="app">
      <header className="app-header">
        <div className="header-left">
          <p className="eyebrow">FLIGHTTRUTH · VERIFIABLE DISRUPTION PROVENANCE</p>
          <h1 className="app-title"><span aria-hidden="true">✈</span> Airline Tracker</h1>
          <p className="app-subtitle">Cross-source flight status, terminal weather, FAA NAS constraints, and SHA-256 disruption evidence.</p>
        </div>
        <span className="guest-badge">No account required</span>
      </header>

      <main className="app-main">
        <section className="search-section" aria-label="Find a flight">
          <FlightSearch onSearch={handleSearch} loading={searchLoading} />
          <p className="search-help">Search a flight number such as UAL123 or DAL777. Live results cover the provider's available window; choose the dated route when multiple matches appear.</p>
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
              />
            </div>
            <EvidencePanel evidence={evidence} />
          </div>
        )}

        {!hasSearched && !searchLoading && (
          <div className="empty-state">
            <div className="empty-icon" aria-hidden="true">✈</div>
            <h2>Verify a flight & capture disruption proof</h2>
            <p>Inspect reported schedules in airport-local time, cross-check NOAA terminal weather and FAA ground programs, and export a timestamped SHA-256 evidence receipt.</p>
            <div className="examples">
              <span className="examples-label">Try a sample:</span>
              {['UAL123', 'DAL777', 'BA178', 'DL400'].map((ident) => (
                <button key={ident} className="example-btn" onClick={() => handleSearch(ident)}>
                  {ident}
                </button>
              ))}
            </div>
            <p className="sample-note">The local demo uses clearly labeled sample records. Live search requires FlightAware/OpenAI keys for flight status and uses open NOAA/FAA feeds when enabled.</p>
          </div>
        )}
      </main>

      <footer className="app-footer">
        <p>Airport-local time is shown when source timezone data is available; otherwise device local time is labeled. Statutory signals are informational only and never legal advice.</p>
      </footer>
    </div>
  );
}

export default App;
