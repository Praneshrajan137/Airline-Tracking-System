export interface FlightData {
  fa_flight_id: string;
  ident: string;
  status: string;
  scheduled_out: string | null;
  actual_out: string | null;
  scheduled_in: string | null;
  actual_in: string | null;
  origin: string | null;
  destination: string | null;
  origin_name: string | null;
  origin_city: string | null;
  origin_timezone: string | null;
  destination_name: string | null;
  destination_city: string | null;
  destination_timezone: string | null;
  aircraft_type: string | null;
  latitude: number | null;
  longitude: number | null;
  altitude: number | null;
  groundspeed: number | null;
  last_position_at: string | null;
  checked_at: string | null;
  data_source: string | null;
  cache_status?: string | null;
}

export interface FlightSummary {
  ident: string;
  fa_flight_id: string;
  summary_text: string;
  generated_at: string;
  evidence_hash?: string | null;
  verification_status?: string | null;
}

export interface WeatherObservation {
  airport_code: string | null;
  flight_category: string | null;
  visibility_statute_mi: number | null;
  wind_dir_degrees: number | null;
  wind_speed_kt: number | null;
  wind_gust_kt: number | null;
  ceiling_ft: number | null;
  wx_string: string | null;
  raw_metar: string | null;
  observed_at: string | null;
  source: string | null;
  coverage_status: string | null;
  window_aligned?: boolean | null;
  selection_reason?: string | null;
  window_observation_count?: number | null;
}

export interface NasDelayProgram {
  airport_code: string | null;
  program_type: string | null;
  reason: string | null;
  avg_delay_minutes: number | null;
  max_delay_minutes: number | null;
  effective_window: string | null;
  source: string | null;
  checked_at: string | null;
  commercial_impact?: boolean | null;
  classification?: string | null;
}

export interface TelemetryCoverageFlags {
  faa_nas_coverage: string | null;
  weather_coverage: string | null;
  notes: string | null;
  temporal_alignment?: string | null;
  raw_telemetry_source_hash?: string | null;
}

export interface PeerTrafficCohort {
  origin_airport: string | null;
  destination_airport: string | null;
  origin_departures_observed: number | null;
  destination_arrivals_observed: number | null;
  sample_callsigns?: string[];
  window_begin?: string | null;
  window_end?: string | null;
  cohort_signal: string | null;
  source: string | null;
  data_license?: string | null;
  baseline_p10_movements?: number | null;
}

export interface EnrouteWeatherHazard {
  hazard_type: string | null;
  area_or_airport: string | null;
  phenomenon: string | null;
  issued_at?: string | null;
  valid_from?: string | null;
  valid_to?: string | null;
  summary: string | null;
}

export interface DisruptionTelemetryEvent {
  flight: FlightData;
  origin_weather: WeatherObservation | null;
  destination_weather: WeatherObservation | null;
  nas_programs: NasDelayProgram[] | null;
  coverage_flags: TelemetryCoverageFlags | null;
  event_created_at: string | null;
  airline_notice_text?: string | null;
  peer_traffic?: PeerTrafficCohort | null;
  enroute_hazards?: EnrouteWeatherHazard[] | null;
  mentioned_hub_airports?: string[] | null;
  hub_weather?: WeatherObservation[] | null;
}

export interface RuleEvaluation {
  departure_delay_minutes: number | null;
  arrival_delay_minutes: number | null;
  corroboration_status: string | null;
  eu261_signal: string | null;
  us_dot_signal: string | null;
  coverage_caveat: string | null;
  jurisdiction_note: string | null;
  rule_version: string | null;
  rebooking_forfeiture_warning?: string | null;
  excuse_consistency_signal?: string | null;
  parsed_excuse_category?: string | null;
  peer_traffic_signal?: string | null;
  known_hazard_signal?: string | null;
}

export interface ClaimItem {
  statement: string;
  category: string;
  citations: string[];
}

export interface GroundedBrief {
  headline: string | null;
  claims: ClaimItem[];
  plain_summary: string;
  verification_status: string;
  verified_claim_count: number;
  total_claim_count: number;
  rejected_violations: string[];
  model_used: string | null;
  generated_at: string | null;
  airline_claimed_cause?: string | null;
  contradiction_verdict?: string | null;
  traveler_decision_guidance?: string | null;
}

export interface EvidenceReceipt {
  ident: string;
  fa_flight_id: string;
  evidence_hash: string;
  hash_algorithm: string;
  source_checked_at: string | null;
  generated_at: string | null;
  telemetry: DisruptionTelemetryEvent | null;
  rule_evaluation: RuleEvaluation | null;
  brief: GroundedBrief | null;
  canonical_payload_json: string | null;
  snapshot_id?: string | null;
  sequence_no?: number | null;
  previous_evidence_hash?: string | null;
  ed25519_signature?: string | null;
  signer_key_id?: string | null;
  public_key_pem?: string | null;
  envelope_version?: string | null;
  brief_hash?: string | null;
}

export interface ProvenanceVerificationResult {
  valid: boolean;
  sha256_matches: boolean;
  signature_valid: boolean;
  trusted_signer?: boolean;
  verification_mode?: string | null;
  expected_sha256: string | null;
  computed_sha256: string | null;
  signer_key_id: string | null;
  sequence_no: number | null;
  previous_evidence_hash: string | null;
  envelope_version?: string | null;
  brief_hash_matches?: boolean | null;
  diagnostic: string;
}

export interface ApiError {
  error: string;
  message: string;
}
