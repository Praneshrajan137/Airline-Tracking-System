# System Architecture — FlightTruth (Option T1 Event Architecture)

## Overview

FlightTruth uses a lean **two-service event-driven topology** backed by a shared domain contract library (`services/shared-contracts`), removing the redundant Eureka registry and separate Spring Cloud Gateway JVM:

```text
Browser / React (Nginx :80 -> /api proxy)
          │
          ▼
┌──────────────────────────────────────────────────────────┐
│ flightdata-service (:8080) — Edge Security, Rate Limits, │
│ Telemetry Fusion, Stale-Cache Fallback, SSE/Summary Proxy│
│                                                          │
│ • EdgeSecurityConfig + Redis Lua EdgeRateLimitFilter     │
│ • FlightAwareClient (AeroAPI / DemoFlightFixtures)       │
│ • AviationWeatherClient (NOAA METAR JSON, 15m cache)     │
│ • FaaNasStatusClient (FAA XML GS/GDP, 5m cache, no-XXE)  │
│ • Redis Cache (flight-candidates 5m / stale 60m)         │
│ • Kafka Producer ──► topic: flight-data-events           │
└──────────────────────────┬───────────────────────────────┘
                           │ DisruptionTelemetryEvent
                           ▼ (Kafka + .DLT on permanent 4xx)
┌──────────────────────────────────────────────────────────┐
│ llm-summary-service (:8082) — Provenance & Grounding     │
│                                                          │
│ • DisruptionRuleEngine (EU261/UK261 & US DOT signals)    │
│ • CanonicalJsonHasher (sorted keys -> SHA-256 hex)       │
│ • OpenAIClient -> ClaimGrounderVerifier (fail-closed)    │
│ • PostgreSQL (flight_summaries + evidence_snapshots)     │
│ • EvidenceStreamRegistry (SSE /evidence/{id}/stream)     │
│ • Micrometer metric: llm_grounding_rejections_total      │
└──────────────────────────────────────────────────────────┘
```

## Module Structure

- `services/shared-contracts`: Canonical `FlightData`, `WeatherObservation`, `NasDelayProgram`, `TelemetryCoverageFlags`, `DisruptionTelemetryEvent`, `RuleEvaluation`, `ClaimItem`, `GroundedBrief`, `EvidenceReceipt`, `FlightSummaryResponse`.
- `services/flightdata-service`: Edge HTTP entrypoint (`:8080`), Redis token-bucket rate limiter (burst `100` flight lookups / `5` summary & evidence routes, fail-closed `503`), open telemetry enrichment, Kafka event publisher, and `/summary/**` + `/evidence/**` (+ SSE `/stream`) proxy.
- `services/llm-summary-service`: Kafka consumer (`read_committed`, transactional isolation, `.DLT` dead-letter routing), deterministic rule engine, SHA-256 ledger (`EvidenceSnapshot`), fail-closed LLM claim verifier, and SSE stream endpoint (`:8082`).
- `frontend`: React 18 + Vite + TypeScript UI rendering flight status, stale/demo badges, METAR/NAS corroboration cards, informational statutory signals, claim citation badges, SSE auto-refresh, and `.json` `EvidenceReceipt` export.
- `integration-tests` & `performance-tests`: Compose full-stack E2E/recovery/DLT tests + Gatling synthetic load tests.
