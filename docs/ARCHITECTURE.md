# System Architecture — FlightTruth v2

## Overview

FlightTruth v2 uses a **two-service event-driven architecture** backed by `services/shared-contracts` (including an 8,818-airport public-domain `AirportCatalog`):

```text
Browser / React (Nginx :80 -> /api proxy)
  ├── Flight Lookup + Airline Excuse Audit
  ├── Direct Route Audit ($0 Open Telemetry)
  └── Verify Signed Receipt (.json + Dispute Packet .md)
          │
          ▼
┌─────────────────────────────────────────────────────────────┐
│ flightdata-service (:8080) — Edge, Fusion & Scheduled Archive│
│                                                             │
│ • EdgeSecurityConfig + Redis Lua EdgeRateLimitFilter (503)  │
│ • FlightAwareClient (AeroAPI / DemoFlightFixtures)          │
│ • AviationWeatherClient (NOAA METAR hours=window, 15m cache)│
│ • FaaNasStatusClient (FAA XML, 5m cache, GA-NOTAM filter)   │
│ • TelemetryArchiveService (5m scheduled NAS archival)       │
│ • ProvenanceEdgeController (/audit/direct, /provenance/*)   │
│ • Kafka Producer ──► topic: flight-data-events              │
└──────────────────────────┬──────────────────────────────────┘
                           │ DisruptionTelemetryEvent
                           ▼ (Kafka + .DLT on permanent 4xx)
┌─────────────────────────────────────────────────────────────┐
│ llm-summary-service (:8082) — Provenance, Rules & Verifier  │
│                                                             │
│ • DisruptionRuleEngine (8,818 airports, DOT rebooking alert)│
│ • OpenAIClient (Strict json_schema excuse & notice auditor) │
│ • ClaimGrounderVerifier v2 (numeric, AirportCatalog, causal)│
│ • CanonicalJsonHasher (SHA-256) + EvidenceSigner (Ed25519)  │
│ • PostgreSQL (flight_summaries, append-only evidence_snapshots,│
│               nas_archive_snapshots)                        │
│ • EvidenceStreamRegistry (SSE event: "evidence")            │
└─────────────────────────────────────────────────────────────┘
```

## Module Structure

- `services/shared-contracts`: `AirportCatalog` (8,818 airports from OurAirports), `FlightData`, `WeatherObservation`, `NasDelayProgram`, `TelemetryCoverageFlags`, `DisruptionTelemetryEvent`, `RuleEvaluation`, `ClaimItem`, `GroundedBrief`, `EvidenceReceipt`, `DirectAuditRequest`, `ProvenanceVerificationResult`.
- `services/flightdata-service`: Edge HTTP entrypoint (`:8080`), Redis Lua rate limiting, FlightAware client + stale fallback, time-windowed NOAA METAR (`15m` cache), commercial-filtered FAA NAS XML (`5m` cache), scheduled NAS collector, Kafka producer, and direct-audit/verification edge controllers.
- `services/llm-summary-service`: Transactional Kafka consumer (`read_committed`, `.DLT` routing), `DisruptionRuleEngine` v2, strict JSON Schema `OpenAIClient` excuse auditor, `ClaimGrounderVerifier` v2, append-only hash-chained `Ed25519` ledger (`EvidenceSigner`), `NasArchiveService`, and SSE registry.
- `frontend`: React 18 + Vite + TypeScript UI with Flight Lookup, Direct Excuse Audit (`$0` open telemetry), Airline Notice Audit form, Gate Decision Alerts, `.json` + `.md` Dispute Packet exports, and interactive Receipt Verifier.
