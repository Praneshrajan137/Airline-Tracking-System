# System Architecture — FlightTruth v3

## Overview

FlightTruth v3 uses a **two-service event-driven architecture** backed by `services/shared-contracts` (including an 8,818-airport public-domain `AirportCatalog`):

```text
Browser / React (Nginx :80 -> /api proxy)  &  B2B ClaimTech (/api/v1/corroborate)
  ├── Flight Lookup + Airline Excuse Audit (afterSeq race-safe SSE/poll)
  ├── Direct Route Audit ($0 Open Telemetry, airport-timezone & Cancelled aware)
  └── Verify Signed Receipt (zero-trust Ed25519 + Card-Insurance Dispute Packet .md)
          │
          ▼
┌────────────────────────────────────────────────────────────────────┐
│ flightdata-service (:8080) — Edge, Multi-Feed Fusion & Archive     │
│                                                                    │
│ • EdgeSecurityConfig + Redis Lua EdgeRateLimitFilter (503)         │
│ • FlightAwareClient (AeroAPI / DemoFlightFixtures)                 │
│ • AviationWeatherClient (NOAA METAR hours=, TAF, corridor SIGMET)  │
│ • FaaNasStatusClient (FAA XML, 5m cache, GA-NOTAM filter)          │
│ • OpenSkyTrafficClient (peer departures/arrivals ADS-B cohort)     │
│ • TelemetryArchiveService (5m NAS snapshots + 0-program heartbeats)│
│ • ProvenanceEdgeController (/audit/direct, /corroborate, /verify)  │
│ • Kafka Producer ──► topic: flight-data-events                     │
└──────────────────────────┬─────────────────────────────────────────┘
                           │ DisruptionTelemetryEvent
                           ▼ (Kafka + .DLT on permanent 4xx)
┌────────────────────────────────────────────────────────────────────┐
│ llm-summary-service (:8082) — Provenance, Rules & Verifier         │
│                                                                    │
│ • DisruptionRuleEngine v3 (8,818 airports, unarchived-window guard,│
│   negation & hub parsing, DOT vs care, Known-Hazard TAF check)     │
│ • OpenAIClient (Strict json_schema, 650-token floor, temperature)  │
│ • ClaimGrounderVerifier v3 (hyphen/hr/fraction/mph/USD/hub closure)│
│ • CanonicalJsonHasher (SHA-256) + EvidenceSigner (zero-trust Ed25519│
│ • PostgreSQL (flight_summaries, append-only evidence_snapshots,    │
│               nas_archive_snapshots, nas_archive_heartbeats)       │
│ • EvidenceStreamRegistry (SSE event: "evidence", afterSeq-aware)   │
└────────────────────────────────────────────────────────────────────┘
```

## Module Structure

- `services/shared-contracts`: `AirportCatalog` (8,818 airports from OurAirports), `FlightData`, `WeatherObservation`, `NasDelayProgram`, `PeerTrafficCohort`, `EnrouteWeatherHazard`, `TelemetryCoverageFlags`, `DisruptionTelemetryEvent`, `RuleEvaluation`, `ClaimItem`, `GroundedBrief`, `EvidenceReceipt`, `DirectAuditRequest`, `CorroborationRequest`, `CorroborationResponse`, `ProvenanceVerificationResult`.
- `services/flightdata-service`: Edge HTTP entrypoint (`:8080`), Redis Lua rate limiting, FlightAware client + stale fallback, time-windowed NOAA `METAR`/`TAF`/`SIGMET`, commercial-filtered FAA NAS XML, OpenSky ADS-B peer cohort client, scheduled NAS + heartbeat collector, Kafka producer, and direct-audit/B2B-corroboration/verification edge controllers.
- `services/llm-summary-service`: Transactional Kafka consumer (`read_committed`, `.DLT` routing), `DisruptionRuleEngine` v3, strict JSON Schema `OpenAIClient` excuse auditor, `ClaimGrounderVerifier` v3, zero-trust `Ed25519` ledger (`EvidenceSigner`), `NasArchiveService` + `NasArchiveHeartbeat`, and SSE registry.
- `frontend`: React 18 + Vite + TypeScript UI with Flight Lookup, `afterSeq`-safe Excuse Audit, Direct Excuse Audit (`$0` open telemetry with boarding-pass timezone & Cancelled support), Gate Decision Alerts, `.json` + Card-Insurance `.md` Dispute Packet exports, and zero-trust Receipt Verifier.
