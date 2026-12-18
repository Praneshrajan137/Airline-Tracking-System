# System Architecture — Open Airspace Evidence Commons / FlightTruth (v4)

## Overview

D2 architecture pairs a **zero-dependency raw ephemeral archiver + RFC 3161 notarizer** and a **US DOT/BTS ground-truth calibration pipeline** (both executed on GitHub Actions) with the **two-service Java 25 / React verification stack**:

```text
GitHub Actions (free public-repo runners; $0 API keys)
  ├── airspace-archive.yml (hourly cron -> daily GitHub Release archive-YYYY-MM-DD)
  │     └── scripts/archive_airspace.py -> raw FAA NAS XML + ATCSCC HTML + NOAA METAR/TAF/SIGMET
  │         + SHA-256 Merkle root + FreeTSA RFC 3161 manifest.tsr (verify offline via verify_archive_bundle.py)
  └── bts-backtest.yml (workflow_dispatch -> strict temporal train/test calibration)
        └── evals/bts_backtest/calibrate_bts.py (DST-aware BTS + IEM ASOS) -> airport-baselines.json + report

Browser / React (Nginx :80 -> /api proxy)  &  Single-flight B2B (/api/v1/corroborate)
  ├── Flight Lookup + Airline Excuse Audit (afterSeq race-safe SSE/poll)
  ├── Direct Route Audit ($0 Open Telemetry, airport-timezone & Cancelled aware)
  └── Verify Signed Receipt (flighttruth-v3 Ed25519 + brief_hash verification)
          │
          ▼
┌────────────────────────────────────────────────────────────────────┐
│ flightdata-service (:8080) — Edge, Telemetry & License-Clean Fusion│
│                                                                    │
│ • EdgeSecurityConfig (internal-only /actuator/prometheus)          │
│ • Redis Lua EdgeRateLimitFilter (503 fail-closed)                  │
│ • FlightAwareClient (optional prod) + AviationWeatherClient (>6h   │
│   live TAF/SIGMET refusal) + FaaNasStatusClient (XXE-safe, 5m)     │
│ • PeerTrafficProvider: AdsbLolTrafficClient (default, ODbL-1.0)    │
│   or OpenSkyTrafficClient (disabled unless license-attested=true)  │
│ • TelemetryArchiveService (NAS + 0-program heartbeats)             │
│ • ProvenanceEdgeController (B2B fails closed 503 if blank in prod) │
└──────────────────────────┬─────────────────────────────────────────┘
                           │ DisruptionTelemetryEvent
                           ▼ (Kafka + .DLT)
┌────────────────────────────────────────────────────────────────────┐
│ llm-summary-service (:8082) — Provenance, Rules & v3 Verifier      │
│                                                                    │
│ • DisruptionRuleEngine v3.1 (8,818 airports, EU 2026/2202 fixed,   │
│   negated-rotation guard, HISTORICAL_HAZARD_UNAVAILABLE)           │
│ • OpenAIClient (strict json_schema; called OUTSIDE @Transactional) │
│ • ClaimGrounderVerifier v3 (112 unique mutations + 50 corpus)      │
│ • EvidenceSigner v3 (Ed25519 binding evidence_hash + brief_hash,   │
│   downgrade protection, verifyChain)                               │
│ • PostgreSQL (unique (fa_flight_id, sequence_no) on snapshots)     │
└────────────────────────────────────────────────────────────────────┘
```
