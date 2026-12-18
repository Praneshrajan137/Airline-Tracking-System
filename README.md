# FlightTruth v2 — Time-Aligned Open-Telemetry Archive, Excuse Auditing & Signed Provenance

FlightTruth transforms a generic airline status tracker into a **verifiable disruption provenance and airline-excuse auditing engine** that works with `$0` paid flight-API keys for direct disruption audits:

1. **Time-Aligned Open Telemetry & Archive (`flightdata-service`, `:8080`):** Joins flight candidate lookups (FlightAware AeroAPI in `prod`, or labeled `demo` fixtures `UAL123`, `DAL777`, `BA178`) or `$0` **Direct Open-Telemetry Audit** (`POST /api/v1/audit/direct`) with **NOAA AviationWeather METAR** historical time-window JSON (`hours=`, `15m` cache) and **FAA NAS Status** XML (`5m` cache, XXE-hardened). Resolves all **8,818 airports** via `AirportCatalog` (including AK/HI/PR/GU FAA LID mappings), classifies standing GA/VTOL NOTAMs as `NON_COMMERCIAL_NOTAM`, periodically archives ephemeral FAA NAS snapshots via `TelemetryArchiveService`, and enforces stateless Redis Lua rate limiting (`503` fail-closed).
2. **Deterministic Rules & Hash-Chained Ed25519 Ledger (`llm-summary-service`, `:8082`):** `DisruptionRuleEngine` (`flighttruth-rules-2.0`) evaluates time-aligned weather/NAS corroboration (emitting `CURRENT_ONLY_CAVEAT` when live METARs fall outside flight windows and `INCONCLUSIVE_COVERAGE` outside US FAA coverage), compares pasted airline excuses (`evaluateExcuseConsistency`), and emits informational EU261/UK261 plus **US DOT Automatic Refund / Rebooking-Forfeiture warnings** *before* any LLM runs. `SummaryService` persists immutable PostgreSQL `EvidenceSnapshot` chains (`previousEvidenceHash` + `CanonicalJsonHasher` SHA-256) signed with JDK `Ed25519` (`EvidenceSigner`), verifiable via `GET /api/v1/provenance/public-key` and `POST /api/v1/provenance/verify`.
3. **Structured Excuse Auditing & Fail-Closed Verifier v2 (`ClaimGrounderVerifier`):** Isolates untrusted airline notices in `<untrusted_airline_notice>` tags, requests strict `json_schema` output (`OpenAIClient`), rejects unstructured prose, hallucinated ICAO/IATA codes (`AirportCatalog`), foreign flight idents, numeric/weather/delay fabrications, forbidden legal payout guarantees, and prompt-injection/URL markers, increments Micrometer `llm_grounding_rejections`, and fails closed deterministically (`50/50` benchmark: `0%` false rejections, `0%` trap escape).
4. **Live SSE Evidence Stream, Dispute Packet & Verifier UI (`frontend`):** React 18 UI offers Flight Lookup + **Direct Open-Telemetry Excuse Audit** (`DirectAuditPanel.tsx`), **US DOT Rebooking-Forfeiture gate alert**, `.json` signed receipt export + `.md` printable Dispute & Trip-Delay Insurance Packet download (`SummaryPanel.tsx`), and interactive **Receipt Verifier** (`ReceiptVerifierPanel.tsx`).

## Repository Layout

- `services/shared-contracts`: Unified contracts (`AirportCatalog` 8,818 airports, `DisruptionTelemetryEvent`, `DirectAuditRequest`, `RuleEvaluation`, `GroundedBrief`, `EvidenceReceipt`, `ProvenanceVerificationResult`).
- `services/flightdata-service`: Consolidated edge HTTP API, security/rate-limiting, FlightAware/NOAA/FAA clients, scheduled `TelemetryArchiveService`, `ProvenanceEdgeController`, Kafka producer (`flight-data-events`), and SSE/summary proxy.
- `services/llm-summary-service`: Transactional Kafka consumer (`read_committed`, `.DLT` recovery), `DisruptionRuleEngine`, `NasArchiveService`, hash-chained `EvidenceSnapshot` ledger, `EvidenceSigner` (`Ed25519`), strict `OpenAIClient`, `ClaimGrounderVerifier`, and `ProvenanceController`.
- `frontend`: React + Vite + TypeScript UI (`EvidencePanel.tsx`, `SummaryPanel.tsx`, `DirectAuditPanel.tsx`, `ReceiptVerifierPanel.tsx`) + Vitest + Playwright checks.
- `integration-tests` & `performance-tests`: Compose E2E (`docker-compose.e2e.yml`) + Gatling load gate (`docker-compose.perf.yml`).
- `docs/`: [NORTH-STAR.md](docs/NORTH-STAR.md) (North Star, falsifiers, behavioral discovery kit), [FRONTIER.md](docs/FRONTIER.md), [TRAVELER-RESEARCH.md](docs/TRAVELER-RESEARCH.md), [DECISIONS.md](docs/DECISIONS.md), [CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md), [ARCHITECTURE.md](docs/ARCHITECTURE.md), [PITCH-AND-DEMO.md](docs/PITCH-AND-DEMO.md), [RUNBOOK.md](docs/RUNBOOK.md).

## Quick Local Run (Fixture-Backed Demo, Zero Paid Keys Needed)

```powershell
if (!(Test-Path .env)) { Copy-Item env.example .env } else { Write-Host ".env already exists; keeping it." }
.\scripts\deploy.ps1
pwsh -File scripts/validate-demo.ps1
```

Open [http://localhost](http://localhost) and test `DAL777` (210-min clear-sky US delay provenance + signed JSON / Markdown dispute packet download), `UAL123` (multi-instance selection), `BA178` (`INCONCLUSIVE_COVERAGE` non-US boundary), or use **Direct Excuse Audit** (`POST /api/v1/audit/direct`) and **Verify Receipt** (`POST /api/v1/provenance/verify`). See [DEPLOYMENT.md](DEPLOYMENT.md) and [SECURITY.md](SECURITY.md) before enabling `APP_PROFILE=prod` (`TELEMETRY_ARCHIVE_ENABLED=true`, `EVIDENCE_SIGNING_PRIVATE_KEY_B64`).

## Verification Status

See [docs/PROJECT_COMPLETION_REPORT.md](docs/PROJECT_COMPLETION_REPORT.md) and [docs/CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md) for the exact scope verified locally (`116` targeted Java unit/component tests, 50-scenario verifier eval benchmark `0%` false rejections / `0%` trap escape, integration/perf `test-compile`, Vitest `6/6`, Vite build, Playwright mocked E2E `3/3`, and Compose config checks) versus Docker/Gatling/JaCoCo checks offloaded to GitHub Actions (`.github/workflows/ci-cd.yml`).
