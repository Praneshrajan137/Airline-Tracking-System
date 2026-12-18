# FlightTruth — Open-Telemetry Aviation Disruption Provenance & Fail-Closed AI Grounding

FlightTruth transforms a generic airline status tracker into a **verifiable disruption provenance engine**:

1. **Multi-Source Open Telemetry Fusion (`flightdata-service`, `:8080`):** Joins flight candidate lookups (FlightAware AeroAPI in live mode, or labeled `demo` fixtures `UAL123`, `DAL777`, `BA178`) with **NOAA AviationWeather METAR** JSON (`15m` cache) and **FAA NAS Status** XML Ground Stop / Ground Delay Program alerts (`5m` cache, XXE-hardened). Degrades cleanly to `CACHE_STALE_FALLBACK` (`60m` stale bucket) on upstream failure and enforces stateless Redis Lua rate limiting (`503` fail-closed).
2. **Deterministic Rule Engine & SHA-256 Evidence Ledger (`llm-summary-service`, `:8082`):** `DisruptionRuleEngine` evaluates weather/NAS corroboration (`LOCAL_WX_CLEAR_NO_NAS`, `NAS_OR_SEVERE_WX_PRESENT`, `NOT_DELAYED`, and honest `INCONCLUSIVE_COVERAGE` outside US FAA coverage) plus informational EU261/UK261 and US DOT signals *before* any LLM executes, hashing canonical sorted-key JSON (`CanonicalJsonHasher`) into immutable PostgreSQL `EvidenceSnapshot` records.
3. **Fail-Closed Grounded AI Verifier (`ClaimGrounderVerifier`):** Treats untrusted airline fields inside `<untrusted_telemetry_field>` tags strictly as data, requires explicit evidence citations (`EV-FLT`, `EV-WX-ORIG`, `EV-WX-DEST`, `EV-NAS`, `EV-RULE`), rejects fabricated airports, foreign flight idents, forbidden `"guaranteed compensation"` legal claims, contradictory clear-weather causes, or prompt-injection leaks, increments Micrometer `llm_grounding_rejections`, and falls back deterministically (`FALLBACK_DETERMINISTIC`) on any violation.
4. **Live SSE Evidence Stream & Tamper-Evident Export (`frontend`):** React 18 UI streams real-time `/api/v1/flight/{ident}/evidence/{faFlightId}/stream` notifications, surfaces citation badges alongside explicit non-legal disclaimers, and exports verifiable `<ident>-<faFlightId>-evidence.json` receipts.

## Repository Layout

- `services/shared-contracts`: Unified contracts (`FlightData`, `DisruptionTelemetryEvent`, `RuleEvaluation`, `GroundedBrief`, `EvidenceReceipt`).
- `services/flightdata-service`: Consolidated edge HTTP API, security/rate-limiting, FlightAware/NOAA/FAA clients, Kafka producer (`flight-data-events`), and SSE/summary proxy.
- `services/llm-summary-service`: Transactional Kafka consumer (`read_committed`, `.DLT` dead-letter recovery), rule engine, SHA-256 snapshots, fail-closed claim verifier, and SSE registry.
- `frontend`: React + Vite + TypeScript UI (`src/components/EvidencePanel.tsx`) + Vitest + Playwright checks.
- `integration-tests` & `performance-tests`: Compose E2E (`docker-compose.e2e.yml`) + Gatling load gate (`docker-compose.perf.yml`).
- `docs/`: [NORTH-STAR.md](docs/NORTH-STAR.md) (North Star, falsifiers, behavioral discovery kit), [TRAVELER-RESEARCH.md](docs/TRAVELER-RESEARCH.md), [DECISIONS.md](docs/DECISIONS.md), [CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md), [ARCHITECTURE.md](docs/ARCHITECTURE.md), [RUNBOOK.md](docs/RUNBOOK.md).

## Quick Local Run (Fixture-Backed Demo, Zero Paid Keys Needed)

```powershell
if (!(Test-Path .env)) { Copy-Item env.example .env } else { Write-Host ".env already exists; keeping it." }
.\scripts\deploy.ps1
pwsh -File scripts/validate-demo.ps1
```

Open [http://localhost](http://localhost) and test `DAL777` (210-min clear-sky US delay provenance + JSON receipt download), `UAL123` (multi-instance selection), and `BA178` (`INCONCLUSIVE_COVERAGE` non-US boundary). See [DEPLOYMENT.md](DEPLOYMENT.md) and [SECURITY.md](SECURITY.md) before enabling `APP_PROFILE=prod`.

## Verification Status

See [docs/PROJECT_COMPLETION_REPORT.md](docs/PROJECT_COMPLETION_REPORT.md) and [docs/CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md) for the exact scope verified locally (104 targeted Java unit/component tests, integration/perf `test-compile`, Vitest `5/5`, Vite build, Playwright mocked E2E `2/2`, and Compose config checks) versus CI/container checks deferred to GitHub Actions (`.github/workflows/ci-cd.yml`).
