import { cleanup, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it, vi } from 'vitest';
import App from './App';
import { wallTimeToUtcIso } from './components/DirectAuditPanel';
import { FlightData } from './types';

const candidates: FlightData[] = [
  {
    fa_flight_id: 'fa-flight-old', ident: 'UAL123', status: 'Landed',
    scheduled_out: '2026-11-16T08:00:00-08:00', actual_out: '2026-11-16T08:05:00-08:00',
    scheduled_in: '2026-11-16T16:00:00-05:00', actual_in: '2026-11-16T16:10:00-05:00',
    origin: 'KSEA', destination: 'KEWR', origin_name: 'Seattle-Tacoma International',
    origin_city: 'Seattle', origin_timezone: 'America/Los_Angeles',
    destination_name: 'Newark Liberty International', destination_city: 'Newark',
    destination_timezone: 'America/New_York', aircraft_type: 'Boeing 737',
    latitude: null, longitude: null, altitude: null, groundspeed: null,
    last_position_at: null, checked_at: '2026-11-16T17:00:00Z', data_source: 'Demo fixture',
  },
  {
    fa_flight_id: 'fa-flight-current', ident: 'UAL123', status: 'En Route',
    scheduled_out: '2026-11-17T08:00:00-08:00', actual_out: '2026-11-17T08:05:00-08:00',
    scheduled_in: '2026-11-17T16:00:00-05:00', actual_in: null,
    origin: 'KSEA', destination: 'KEWR', origin_name: 'Seattle-Tacoma International',
    origin_city: 'Seattle', origin_timezone: 'America/Los_Angeles',
    destination_name: 'Newark Liberty International', destination_city: 'Newark',
    destination_timezone: 'America/New_York', aircraft_type: 'Boeing 737',
    latitude: 42, longitude: -76, altitude: 35000, groundspeed: 450,
    last_position_at: '2026-11-17T15:00:00Z', checked_at: '2026-11-17T15:02:00Z',
    data_source: 'Demo fixture',
  },
];

function jsonResponse(body: unknown, status = 200): Response {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
  } as Response;
}

describe('guest flight journey', () => {
  afterEach(() => {
    cleanup();
    vi.unstubAllGlobals();
  });

  it('keeps the selected flight ID through summary failure and retry', async () => {
    let summaryReads = 0;
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/candidates')) return jsonResponse(candidates);
      if (url.endsWith('/instance/fa-flight-current/summary/retry') && init?.method === 'POST') {
        return jsonResponse({ accepted: true }, 202);
      }
      if (url.endsWith('/summary/fa-flight-current')) {
        summaryReads += 1;
        return summaryReads === 1
          ? jsonResponse({ error: 'Summary unavailable', message: 'Please retry.' }, 503)
          : jsonResponse({
              ident: 'UAL123',
              fa_flight_id: 'fa-flight-current',
              summary_text: 'Demo summary for the selected flight.',
              generated_at: '2026-11-17T15:02:00Z',
            });
      }
      return jsonResponse({ error: 'Unexpected request', message: url }, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(<App />);
    expect(screen.getByText('No account required')).toBeTruthy();
    await user.click(screen.getByRole('button', { name: 'UAL123' }));

    const matchingCandidates = await screen.findAllByRole('button', { name: /Seattle.*Newark/ });
    expect(screen.getAllByText('Demo fixture · sample data')).toHaveLength(2);
    const selectedCandidate = matchingCandidates[1];
    await user.click(selectedCandidate);
    expect(selectedCandidate.getAttribute('aria-pressed')).toBe('true');

    await user.click(await screen.findByRole('button', { name: 'Retry' }));

    await screen.findByText('Demo summary for the selected flight.');
    expect(screen.getByText(/flight instance fa-flight-current/)).toBeTruthy();
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/flight/UAL123/instance/fa-flight-current/summary/retry',
      { method: 'POST', signal: expect.any(AbortSignal) },
    );
    await waitFor(() => expect(summaryReads).toBe(2));
    expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/flight/UAL123/summary/fa-flight-current',
      { signal: expect.any(AbortSignal) },
    );
  });

  it('requests a summary only after a candidate is selected', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url.endsWith('/candidates')) return jsonResponse(candidates);
      if (url.endsWith('/summary/fa-flight-current')) {
        return jsonResponse({ error: 'Summary not ready' }, 404);
      }
      if (url.endsWith('/instance/fa-flight-current/summary/retry') && init?.method === 'POST') {
        return jsonResponse({ status: 'queued' }, 202);
      }
      return jsonResponse({ error: 'Unexpected request', message: url }, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await user.click(screen.getByRole('button', { name: 'UAL123' }));
    const matchingCandidates = await screen.findAllByRole('button', { name: /Seattle.*Newark/ });
    expect(screen.getAllByText('Demo fixture · sample data')).toHaveLength(2);
    expect(fetchMock.mock.calls.some(([url]) => String(url).endsWith('/summary/retry'))).toBe(false);

    await user.click(matchingCandidates[1]);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledWith(
      '/api/v1/flight/UAL123/instance/fa-flight-current/summary/retry',
      { method: 'POST', signal: expect.any(AbortSignal) },
    ));
    expect(fetchMock.mock.calls.filter(([url]) => String(url).endsWith('/summary/retry'))).toHaveLength(1);
  });

  it('renders cross-source evidence, grounded claims, and SHA-256 digest when available', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith('/candidates')) {
        return jsonResponse([{
          ...candidates[1],
          ident: 'DAL777',
          fa_flight_id: 'DAL777-1',
          status: 'Delayed',
          origin: 'KATL',
          destination: 'KJFK',
          cache_status: 'CACHE_STALE_FALLBACK',
        }]);
      }
      if (url.endsWith('/summary/DAL777-1')) {
        return jsonResponse({
          ident: 'DAL777',
          fa_flight_id: 'DAL777-1',
          summary_text: 'DAL777 is delayed with clear terminal weather.',
          generated_at: '2026-12-18T10:05:00Z',
          evidence_hash: 'a'.repeat(64),
          verification_status: 'VERIFIED_ALL_CLAIMS',
        });
      }
      if (url.endsWith('/evidence/DAL777-1')) {
        return jsonResponse({
          ident: 'DAL777',
          fa_flight_id: 'DAL777-1',
          evidence_hash: 'a'.repeat(64),
          hash_algorithm: 'SHA-256',
          source_checked_at: '2026-12-18T10:04:00Z',
          generated_at: '2026-12-18T10:05:00Z',
          telemetry: {
            flight: candidates[1],
            origin_weather: { airport_code: 'KATL', flight_category: 'VFR', visibility_statute_mi: 10, wind_dir_degrees: 250, wind_speed_kt: 8, wind_gust_kt: null, ceiling_ft: null, wx_string: null, raw_metar: null, observed_at: null, source: 'NOAA', coverage_status: 'METAR_AVAILABLE' },
            destination_weather: { airport_code: 'KJFK', flight_category: 'VFR', visibility_statute_mi: 10, wind_dir_degrees: 260, wind_speed_kt: 9, wind_gust_kt: null, ceiling_ft: null, wx_string: null, raw_metar: null, observed_at: null, source: 'NOAA', coverage_status: 'METAR_AVAILABLE' },
            nas_programs: [],
            coverage_flags: { faa_nas_coverage: 'US_FAA_COVERED', weather_coverage: 'METAR_AVAILABLE', notes: 'Captured' },
            event_created_at: '2026-12-18T10:04:00Z',
          },
          rule_evaluation: {
            departure_delay_minutes: 210,
            arrival_delay_minutes: 210,
            corroboration_status: 'LOCAL_WX_CLEAR_NO_NAS',
            eu261_signal: 'NOT_TRIGGERED',
            us_dot_signal: 'REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY',
            coverage_caveat: 'En-route ATC cannot be ruled out from terminal feeds alone.',
            jurisdiction_note: 'Informational signal only, not legal advice.',
            rule_version: 'flighttruth-rules-1.0',
          },
          brief: {
            headline: 'DAL777 · Delayed',
            claims: [{ statement: 'Both airports show VFR weather.', category: 'WEATHER', citations: ['EV-WX-ORIG', 'EV-WX-DEST'] }],
            plain_summary: 'DAL777 is delayed with clear terminal weather.',
            verification_status: 'VERIFIED_ALL_CLAIMS',
            verified_claim_count: 1,
            total_claim_count: 1,
            rejected_violations: [],
            model_used: 'gpt-6-luna',
            generated_at: '2026-12-18T10:05:00Z',
          },
          canonical_payload_json: '{}',
        });
      }
      return jsonResponse({ error: 'Not found', message: url }, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await user.click(screen.getByRole('button', { name: 'DAL777' }));

    await screen.findByText('Cross-Source Evidence & Rights Signals');
    expect(screen.getByText(/Stale cached fallback/)).toBeTruthy();
    expect(screen.getByText(/1\/1 claims grounded/)).toBeTruthy();
    expect(screen.getByText(/REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY/)).toBeTruthy();
    expect(screen.getByText('a'.repeat(64))).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Download SHA-256 Receipt (.json)' })).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Download Dispute Packet (.md)' })).toBeTruthy();
  });

  it('audits direct open telemetry and verifies signed receipts via tabs', async () => {
    const fetchMock = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (url === '/api/v1/audit/direct' && init?.method === 'POST') {
        return jsonResponse({
          ident: 'DAL777',
          fa_flight_id: 'DAL777-DIRECT-1',
          evidence_hash: 'c'.repeat(64),
          hash_algorithm: 'SHA-256',
          sequence_no: 1,
          ed25519_signature: 'sig-ed25519-mock',
          signer_key_id: 'ed25519-test',
          source_checked_at: '2026-12-18T10:00:00Z',
          generated_at: '2026-12-18T10:01:00Z',
          telemetry: {
            flight: { ...candidates[1], ident: 'DAL777', fa_flight_id: 'DAL777-DIRECT-1', origin: 'KLAX', destination: 'KJFK', data_source: 'Direct Open-Telemetry Audit (NOAA + FAA)' },
            origin_weather: { airport_code: 'KLAX', flight_category: 'VFR', visibility_statute_mi: 10, wind_dir_degrees: 250, wind_speed_kt: 8, wind_gust_kt: null, ceiling_ft: null, wx_string: null, raw_metar: 'METAR KLAX', observed_at: null, source: 'NOAA', coverage_status: 'METAR_AVAILABLE', window_aligned: true },
            destination_weather: { airport_code: 'KJFK', flight_category: 'VFR', visibility_statute_mi: 10, wind_dir_degrees: 260, wind_speed_kt: 9, wind_gust_kt: null, ceiling_ft: null, wx_string: null, raw_metar: 'METAR KJFK', observed_at: null, source: 'NOAA', coverage_status: 'METAR_AVAILABLE', window_aligned: true },
            nas_programs: [],
            coverage_flags: { faa_nas_coverage: 'US_FAA_COVERED', weather_coverage: 'METAR_AVAILABLE', temporal_alignment: 'FLIGHT_WINDOW_MATCHED', notes: 'Captured' },
            event_created_at: '2026-12-18T10:00:00Z',
            airline_notice_text: 'Delayed due to severe NYC weather.',
          },
          rule_evaluation: {
            departure_delay_minutes: 210,
            arrival_delay_minutes: 210,
            corroboration_status: 'LOCAL_WX_CLEAR_NO_NAS',
            eu261_signal: 'NOT_TRIGGERED',
            us_dot_signal: 'REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY',
            rebooking_forfeiture_warning: 'Decline alternative rebooking to preserve automatic cash refund.',
            excuse_consistency_signal: 'EXCUSE_UNCORROBORATED_LOCAL_CLEAR',
            coverage_caveat: 'En-route ATC cannot be ruled out.',
            jurisdiction_note: 'Informational signal only, not legal advice.',
            rule_version: 'flighttruth-rules-2.0',
          },
          brief: {
            headline: 'DAL777 Excuse Audit',
            claims: [{ statement: 'Airline weather excuse is uncorroborated.', category: 'EXCUSE', citations: ['EV-RULE'] }],
            plain_summary: 'DAL777 delayed 210 min; weather excuse uncorroborated.',
            verification_status: 'VERIFIED_ALL_CLAIMS',
            verified_claim_count: 1,
            total_claim_count: 1,
            rejected_violations: [],
            model_used: 'gpt-6-luna',
            generated_at: '2026-12-18T10:01:00Z',
          },
          canonical_payload_json: '{}',
        });
      }
      if (url === '/api/v1/provenance/verify' && init?.method === 'POST') {
        return jsonResponse({
          valid: true,
          sha256_matches: true,
          signature_valid: true,
          expected_sha256: 'c'.repeat(64),
          computed_sha256: 'c'.repeat(64),
          signer_key_id: 'ed25519-test',
          sequence_no: 1,
          previous_evidence_hash: '0'.repeat(64),
          diagnostic: 'SHA-256 canonical hash and active server Ed25519 signature verified.',
        });
      }
      return jsonResponse({ error: 'Unexpected', message: url }, 404);
    });
    vi.stubGlobal('fetch', fetchMock);

    const user = userEvent.setup();
    render(<App />);
    await user.click(screen.getByRole('button', { name: /Direct Excuse Audit/i }));
    await user.click(screen.getByRole('button', { name: /Audit & Sign Evidence Receipt/i }));

    await screen.findByText(/Airline weather\/ATC claim NOT corroborated/);
    expect(screen.getByText(/Gate Decision Alert:/)).toBeTruthy();
    expect(screen.getByText(/sig-ed25519-mock/)).toBeTruthy();

    await user.click(screen.getByRole('button', { name: /Verify Receipt/i }));
    const textarea = screen.getByPlaceholderText(/paste exported EvidenceReceipt JSON/i);
    await user.click(textarea);
    await user.paste('{"ident":"DAL777","evidence_hash":"ccc","canonical_payload_json":"{}"}');
    await user.click(screen.getByRole('button', { name: /Verify Cryptographic Integrity/i }));

    await screen.findByText('VALID SIGNED RECEIPT');
  });

  it('converts airport wall-clock departure times deterministically regardless of host timezone', () => {
    expect(wallTimeToUtcIso('2026-12-18T14:30', 'America/New_York')).toBe('2026-12-18T19:30:00.000Z');
    expect(wallTimeToUtcIso('2026-07-15T14:30', 'America/New_York')).toBe('2026-07-15T18:30:00.000Z');
    expect(wallTimeToUtcIso('2026-12-18T14:30', 'UTC')).toBe('2026-12-18T14:30:00.000Z');
  });
});
