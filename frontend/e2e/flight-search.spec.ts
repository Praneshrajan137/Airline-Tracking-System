import { expect, test } from '@playwright/test';

const candidates = [
  {
    fa_flight_id: 'fa-flight-old', ident: 'UAL123', status: 'Landed',
    scheduled_out: '2026-11-16T08:00:00-06:00', actual_out: '2026-11-16T08:05:00-06:00',
    scheduled_in: '2026-11-16T12:00:00-08:00', actual_in: '2026-11-16T12:10:00-08:00',
    origin: 'KORD', destination: 'KLAX', origin_name: "Chicago O'Hare", origin_city: 'Chicago',
    origin_timezone: 'America/Chicago', destination_name: 'Los Angeles International',
    destination_city: 'Los Angeles', destination_timezone: 'America/Los_Angeles',
    aircraft_type: 'B738', latitude: null, longitude: null, altitude: null, groundspeed: null,
    last_position_at: null, checked_at: '2026-11-16T20:10:00Z', data_source: 'Demo fixture',
  },
  {
    fa_flight_id: 'fa-flight-current', ident: 'UAL123', status: 'En-Route / In Flight',
    scheduled_out: '2026-11-17T08:00:00-06:00', actual_out: '2026-11-17T08:05:00-06:00',
    scheduled_in: '2026-11-17T12:00:00-08:00', actual_in: null,
    origin: 'KORD', destination: 'KLAX', origin_name: "Chicago O'Hare", origin_city: 'Chicago',
    origin_timezone: 'America/Chicago', destination_name: 'Los Angeles International',
    destination_city: 'Los Angeles', destination_timezone: 'America/Los_Angeles',
    aircraft_type: 'B738', latitude: 39.8283, longitude: -98.5795, altitude: 35000, groundspeed: 452,
    last_position_at: '2026-11-17T15:00:00Z', checked_at: '2026-11-17T15:02:00Z', data_source: 'Demo fixture',
  },
];

test('guest selects a dated instance before its summary is requested', async ({ page }) => {
  const requestedSummaries: string[] = [];

  await page.route('**/api/v1/flight/UAL123/candidates', (route) => route.fulfill({ json: candidates }));
  await page.route('**/api/v1/flight/UAL123/summary/**', async (route) => {
    requestedSummaries.push(route.request().url());
    await route.fulfill({
      json: {
        ident: 'UAL123',
        fa_flight_id: 'fa-flight-current',
        summary_text: 'Demo summary for the selected flight instance.',
        generated_at: '2026-11-17T15:02:00Z',
      },
    });
  });

  await page.goto('/');
  await expect(page.getByText('No account required')).toBeVisible();
  await page.getByRole('button', { name: 'UAL123' }).click();

  const choices = page.getByRole('group', { name: 'Matching flight instances' }).getByRole('button');
  await expect(choices).toHaveCount(2);
  await expect(page.getByText('Demo fixture · sample data')).toHaveCount(2);
  expect(requestedSummaries).toHaveLength(0);

  await choices.nth(1).click();
  await expect(choices.nth(1)).toHaveAttribute('aria-pressed', 'true');
  await expect(page.getByText('Demo summary for the selected flight instance.')).toBeVisible();
  await expect(page.getByText(/flight instance fa-flight-current/)).toBeVisible();
  expect(requestedSummaries).toHaveLength(1);
  expect(requestedSummaries[0]).toContain('/summary/fa-flight-current');
});

test('renders verified disruption evidence, statutory signals, and SHA-256 receipt download', async ({ page }) => {
  await page.route('**/api/v1/flight/DAL777/candidates', (route) => route.fulfill({
    json: [{
      ...candidates[1],
      ident: 'DAL777',
      fa_flight_id: 'DAL777-DEMO-1',
      status: 'Delayed',
      origin: 'KATL',
      destination: 'KJFK',
    }],
  }));
  await page.route('**/api/v1/flight/DAL777/summary/DAL777-DEMO-1', (route) => route.fulfill({
    json: {
      ident: 'DAL777',
      fa_flight_id: 'DAL777-DEMO-1',
      summary_text: 'Demo summary: DAL777 is Delayed from Chicago to Los Angeles.',
      generated_at: '2026-12-18T10:05:00Z',
      evidence_hash: 'b'.repeat(64),
      verification_status: 'DEMO_DETERMINISTIC',
    },
  }));
  await page.route('**/api/v1/flight/DAL777/evidence/DAL777-DEMO-1', (route) => route.fulfill({
    json: {
      ident: 'DAL777',
      fa_flight_id: 'DAL777-DEMO-1',
      evidence_hash: 'b'.repeat(64),
      hash_algorithm: 'SHA-256',
      source_checked_at: '2026-12-18T10:04:00Z',
      generated_at: '2026-12-18T10:05:00Z',
      telemetry: {
        flight: candidates[1],
        origin_weather: { airport_code: 'KATL', flight_category: 'VFR', visibility_statute_mi: 10, wind_dir_degrees: 250, wind_speed_kt: 8, wind_gust_kt: null, ceiling_ft: null, wx_string: null, raw_metar: null, observed_at: null, source: 'Demo fixture', coverage_status: 'DEMO_FIXTURE' },
        destination_weather: { airport_code: 'KJFK', flight_category: 'VFR', visibility_statute_mi: 10, wind_dir_degrees: 260, wind_speed_kt: 9, wind_gust_kt: null, ceiling_ft: null, wx_string: null, raw_metar: null, observed_at: null, source: 'Demo fixture', coverage_status: 'DEMO_FIXTURE' },
        nas_programs: [],
        coverage_flags: { faa_nas_coverage: 'DEMO_FIXTURE', weather_coverage: 'DEMO_FIXTURE', notes: 'Demo fixture' },
        event_created_at: '2026-12-18T10:04:00Z',
      },
      rule_evaluation: {
        departure_delay_minutes: 210,
        arrival_delay_minutes: 210,
        corroboration_status: 'LOCAL_WX_CLEAR_NO_NAS',
        eu261_signal: 'NOT_TRIGGERED',
        us_dot_signal: 'REFUND_RIGHT_IF_CANCELLED_OR_SIGNIFICANT_DELAY',
        coverage_caveat: 'Terminal feeds only.',
        jurisdiction_note: 'Informational signal only, not legal advice.',
        rule_version: 'flighttruth-rules-1.0',
      },
      brief: {
        headline: 'DAL777 · Delayed',
        claims: [{ statement: 'Terminal weather is VFR at KATL and KJFK.', category: 'WEATHER', citations: ['EV-WX-ORIG', 'EV-WX-DEST'] }],
        plain_summary: 'Demo summary: DAL777 is Delayed.',
        verification_status: 'DEMO_DETERMINISTIC',
        verified_claim_count: 1,
        total_claim_count: 1,
        rejected_violations: [],
        model_used: 'demo-deterministic',
        generated_at: '2026-12-18T10:05:00Z',
      },
      canonical_payload_json: '{}',
    },
  }));

  await page.goto('/');
  await page.getByRole('button', { name: 'DAL777' }).click();
  await expect(page.getByText('Cross-Source Evidence & Rights Signals')).toBeVisible();
  await expect(page.getByText('1/1 claims grounded · DEMO_DETERMINISTIC')).toBeVisible();
  await expect(page.getByText('b'.repeat(64))).toBeVisible();
  await expect(page.getByRole('button', { name: 'Download SHA-256 Receipt (.json)' })).toBeVisible();
});
