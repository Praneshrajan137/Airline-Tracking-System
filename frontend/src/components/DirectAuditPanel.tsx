import { useState, FormEvent } from 'react';
import { EvidenceReceipt, ApiError } from '../types';
import { fetchJsonWithTimeout } from '../api';

interface DirectAuditPanelProps {
  onAuditComplete: (receipt: EvidenceReceipt) => void;
}

const TIMEZONE_OPTIONS = [
  { value: 'UTC', label: 'UTC (Coordinated Universal Time)' },
  { value: 'America/New_York', label: 'US Eastern (JFK / ATL / MIA / EWR)' },
  { value: 'America/Chicago', label: 'US Central (ORD / DFW / IAH)' },
  { value: 'America/Denver', label: 'US Mountain (DEN / SLC)' },
  { value: 'America/Los_Angeles', label: 'US Pacific (LAX / SFO / SEA)' },
  { value: 'America/Anchorage', label: 'US Alaska (ANC / FAI)' },
  { value: 'Pacific/Honolulu', label: 'US Hawaii (HNL / OGG)' },
  { value: 'Europe/London', label: 'UK / London (LHR / LGW)' },
  { value: 'Europe/Paris', label: 'Central Europe (CDG / FRA / AMS / ZRH)' },
  { value: 'Asia/Dubai', label: 'Gulf (DXB / AUH)' },
  { value: 'Asia/Tokyo', label: 'Japan (HND / NRT)' },
];

export function wallTimeToUtcIso(wallTime: string, timeZone: string): string | null {
  const trimmed = wallTime.trim();
  if (!trimmed) return null;
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(trimmed);
  if (!match) return null;
  const [, y, m, d, hh, mm] = match.map(Number);
  if (timeZone === 'UTC') {
    return new Date(Date.UTC(y, m - 1, d, hh, mm, 0, 0)).toISOString();
  }
  const utcGuess = Date.UTC(y, m - 1, d, hh, mm, 0, 0);
  const offsetAt = (epochMs: number) => {
    const parts = new Intl.DateTimeFormat('en-US', {
      timeZone,
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit',
      hour12: false,
    }).formatToParts(new Date(epochMs));
    const val = (type: string) => Number(parts.find((p) => p.type === type)?.value ?? 0);
    const hour = val('hour') === 24 ? 0 : val('hour');
    const zoneAsUtc = Date.UTC(val('year'), val('month') - 1, val('day'), hour, val('minute'), 0, 0);
    return zoneAsUtc - epochMs;
  };
  const firstPass = utcGuess - offsetAt(utcGuess);
  const secondPass = utcGuess - offsetAt(firstPass);
  return new Date(secondPass).toISOString();
}

function defaultUtcWallOffset(hoursFromNow: number): string {
  const date = new Date(Date.now() + hoursFromNow * 3600_000);
  date.setSeconds(0, 0);
  return date.toISOString().slice(0, 16);
}

export default function DirectAuditPanel({ onAuditComplete }: DirectAuditPanelProps) {
  const [ident, setIdent] = useState('DAL777');
  const [origin, setOrigin] = useState('KLAX');
  const [destination, setDestination] = useState('KJFK');
  const [status, setStatus] = useState<'Delayed' | 'Cancelled'>('Delayed');
  const [timeZone, setTimeZone] = useState('UTC');
  const [scheduledOut, setScheduledOut] = useState(() => defaultUtcWallOffset(-6));
  const [actualOut, setActualOut] = useState(() => defaultUtcWallOffset(-2.5));
  const [scheduledIn, setScheduledIn] = useState('');
  const [actualIn, setActualIn] = useState('');
  const [airlineNotice, setAirlineNotice] = useState(
    'Delta regrets flight DAL777 was delayed 3.5 hours due to severe NYC weather. Click here to accept rebooking.',
  );
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<ApiError | null>(null);

  const handleSubmit = async (e: FormEvent) => {
    e.preventDefault();
    setLoading(true);
    setError(null);
    try {
      const payload = {
        ident: ident.trim().toUpperCase(),
        origin: origin.trim().toUpperCase(),
        destination: destination.trim().toUpperCase(),
        scheduled_out: wallTimeToUtcIso(scheduledOut, timeZone),
        actual_out: status === 'Cancelled' ? null : wallTimeToUtcIso(actualOut, timeZone),
        scheduled_in: wallTimeToUtcIso(scheduledIn, timeZone),
        actual_in: status === 'Cancelled' ? null : wallTimeToUtcIso(actualIn, timeZone),
        status,
        airline_notice: airlineNotice.trim() || null,
      };
      const { response, data } = await fetchJsonWithTimeout<EvidenceReceipt | ApiError>(
        '/api/v1/audit/direct',
        {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify(payload),
        },
        15_000,
      );
      if (!response.ok || !data || !('evidence_hash' in data)) {
        const apiErr = (data && 'message' in data)
          ? (data as ApiError)
          : { error: 'Direct audit failed', message: `Server returned HTTP ${response.status}.` };
        setError(apiErr);
        return;
      }
      onAuditComplete(data as EvidenceReceipt);
    } catch {
      setError({ error: 'Connection failed', message: 'Could not reach the FlightTruth direct audit endpoint.' });
    } finally {
      setLoading(false);
    }
  };

  return (
    <form className="direct-audit-panel" onSubmit={handleSubmit} aria-label="Direct open-telemetry disruption audit">
      <h2 className="panel-heading">Direct Open-Telemetry Disruption &amp; Excuse Audit</h2>
      <p className="panel-subheading">
        Verify any route and delay window directly against open NOAA METAR/TAF/SIGMET, FAA NAS, and license-clean ADS-B (adsb.lol ODbL 1.0) peer telemetry (zero FlightAware keys needed), and audit the airline&apos;s stated reason.
      </p>
      <div className="direct-grid">
        <label className="field-label">
          Flight number
          <input value={ident} onChange={(e) => setIdent(e.target.value.toUpperCase())} required maxLength={7} />
        </label>
        <label className="field-label">
          Origin (ICAO/IATA)
          <input value={origin} onChange={(e) => setOrigin(e.target.value.toUpperCase())} required maxLength={4} />
        </label>
        <label className="field-label">
          Destination (ICAO/IATA)
          <input value={destination} onChange={(e) => setDestination(e.target.value.toUpperCase())} required maxLength={4} />
        </label>
        <label className="field-label">
          Disruption status
          <select value={status} onChange={(e) => setStatus(e.target.value as 'Delayed' | 'Cancelled')}>
            <option value="Delayed">Delayed</option>
            <option value="Cancelled">Cancelled</option>
          </select>
        </label>
        <label className="field-label">
          Time entry zone (Boarding pass / UTC)
          <select value={timeZone} onChange={(e) => setTimeZone(e.target.value)}>
            {TIMEZONE_OPTIONS.map((opt) => (
              <option key={opt.value} value={opt.value}>{opt.label}</option>
            ))}
          </select>
        </label>
        <label className="field-label">
          Scheduled departure
          <input type="datetime-local" value={scheduledOut} onChange={(e) => setScheduledOut(e.target.value)} />
        </label>
        {status !== 'Cancelled' && (
          <label className="field-label">
            Actual / estimated departure
            <input type="datetime-local" value={actualOut} onChange={(e) => setActualOut(e.target.value)} />
          </label>
        )}
        <label className="field-label">
          Scheduled arrival (optional, EU261)
          <input type="datetime-local" value={scheduledIn} onChange={(e) => setScheduledIn(e.target.value)} />
        </label>
        {status !== 'Cancelled' && (
          <label className="field-label">
            Actual arrival (optional, EU261)
            <input type="datetime-local" value={actualIn} onChange={(e) => setActualIn(e.target.value)} />
          </label>
        )}
      </div>
      <label className="field-label notice-field">
        Airline delay message or denial reason (optional — treated strictly as untrusted data)
        <textarea
          rows={3}
          value={airlineNotice}
          onChange={(e) => setAirlineNotice(e.target.value)}
          placeholder="Paste the airline SMS, email, or gate excuse here..."
          maxLength={2000}
        />
      </label>
      {error && (
        <p className="validation-error" role="alert">
          {error.error}: {error.message}
        </p>
      )}
      <button type="submit" className="search-button" disabled={loading}>
        {loading ? 'Auditing telemetry & signing...' : 'Audit & Sign Evidence Receipt'}
      </button>
    </form>
  );
}
