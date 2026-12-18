# Product Requirements Document — FlightTruth (Provenance & Fail-Closed Briefing)

## 1. Users Served Today & Next
- **Primary Today (Consumer / Prosumer MVP):** Disrupted air travelers looking up a flight by ident (`UAL123`, `DAL777`, `BA178`), disambiguating multi-day flight instances (`fa_flight_id`), and downloading timestamped telemetry + corroborated disruption receipts instead of relying on vague airline explanations or generic AI summaries.
- **Secondary Expansion (Venture Wedge):** Travel Operations desks, ClaimTech adjudicators, and parametric delay operators evaluating independent weather/ATC corroboration bundles.

## 2. Core Functional Requirements
1. **Flight Search & Explicit Disambiguation:** `GET /api/v1/flight/{ident}/candidates` fuses AeroAPI (or clearly labeled demo fixtures) with live/cached NOAA METAR + FAA NAS ground delay state without triggering LLM calls until a user selects an instance.
2. **Stale-Cache Degradation:** On upstream provider/circuit failure, `flightdata-service` serves cached candidate snapshots (`flight-candidates-stale`, TTL 60 min) explicitly stamped `data_source: "CACHE_STALE_FALLBACK"` and stale/partial telemetry indicators.
3. **Asynchronous Provenance & Grounded Briefing:** `POST /api/v1/flight/{ident}/instance/{faFlightId}/summary/retry` emits `DisruptionTelemetryEvent` via Kafka (`flight-data-events`). `llm-summary-service` evaluates `DisruptionRuleEngine`, hashes the canonical payload (`SHA-256`), validates OpenAI output via `ClaimGrounderVerifier` (failing closed to `FALLBACK_DETERMINISTIC` on any invariant violation), persists `FlightSummary` + `EvidenceSnapshot`, and pushes SSE notifications.
4. **Evidence Retrieval & Receipt Export:** `GET /api/v1/flight/{ident}/evidence/{faFlightId}` and `/stream` return `EvidenceReceipt` JSON and real-time `evidence-ready` SSE events; the React UI lets users inspect claim citations, statutory signals (with non-legal disclaimer), and download `<ident>-<faFlightId>-evidence.json`.
5. **Broker Dead-Letter Recovery:** Permanent 4xx OpenAI errors bypass exponential retry and route the raw `DisruptionTelemetryEvent` cleanly to `flight-data-events.DLT`.

## 3. Explicit Non-Goals / Boundaries
- Not an authorized airline reservation, claim-filing agent, or provider of legal counsel.
- No fake coverage certainty: non-US origins/destinations without FAA/global ATC feeds explicitly surface `INCONCLUSIVE_COVERAGE` / partial telemetry flags.
- No user accounts or unauthenticated personal PII storage.
