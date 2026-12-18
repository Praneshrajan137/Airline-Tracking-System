# FlightTruth v3 — Multi-Signal Disruption Provenance, Excuse Auditing & B2B Corroboration

FlightTruth transforms a generic airline status tracker into a **zero-trust, multi-signal aviation disruption provenance and airline-excuse auditing engine** usable with `$0` paid flight-API keys:

1. **Multi-Feed Open Telemetry & Honest Archive (`flightdata-service`, `:8080`):** Joins flight lookups (FlightAware AeroAPI in `prod`, or labeled `demo` fixtures `UAL123`, `DAL777`, `BA178`) or `$0` **Direct Audit / B2B Corroboration** (`POST /api/v1/audit/direct`, `POST /api/v1/corroborate`) with:
   - **NOAA AviationWeather** (`METAR` historical `hours=` windows, `TAF` Known-Hazard forecast timing, and route-corridor `SIGMET` advisories)
   - **FAA NAS Status** XML (`5m` cache, XXE-hardened, standing GA/VTOL NOTAM classification `NON_COMMERCIAL_NOTAM`, full 8,818-airport `AirportCatalog` FAA LID resolution)
   - **OpenSky Network ADS-B** peer airport departure/arrival cohorts (`NORMAL_TRAFFIC_OPERATING` vs `REDUCED_TRAFFIC_OBSERVED`)
   - **Scheduled Heartbeat Archive (`TelemetryArchiveService`):** Persists active programs AND `0`-program clear-sky heartbeats (`nas_archive_heartbeats`), emitting `US_FAA_PAST_UNARCHIVED` -> `INCONCLUSIVE_COVERAGE` instead of falsely blaming airlines when a past window was never archived.
2. **Deterministic Rules & Zero-Trust Ed25519 Ledger (`llm-summary-service`, `:8082`):** `DisruptionRuleEngine` (`flighttruth-rules-3.0`) handles negated excuses (`"not weather; maintenance"`), upstream hub rotation (`"inbound aircraft in DEN"`), EU261 (`2026/2202` context), and US DOT Automatic Refund vs voluntary care alerts. `EvidenceSigner` appends hash-chained `Ed25519` receipts (`previousEvidenceHash` + `CanonicalJsonHasher` SHA-256), rejects untrusted embedded keys (`trusted_signer=false` -> `valid=false`), and fails fast if PKCS#8 v1 keys lack an explicit public key.
3. **Hardened Excuse Auditing & Non-Theatrical Evals (`ClaimGrounderVerifier` v3):** Isolates untrusted airline text in `<untrusted_airline_notice>`, enforces strict `json_schema` (`650` completion tokens), closes hyphenated/hour/fraction/mph/post-word-USD/preposition-IATA/phrasal bypasses while allowing corroborated hub mentions, and validates against a 50-scenario measured-baseline corpus + 240-mutation property-fuzz suite (`target/eval-scorecard.json`) plus a gated live-LLM replay test (`LiveModelGroundingEvalTest`).
4. **Race-Safe UI, Card-Insurance Packet & Receipt Verifier (`frontend`):** React 18 UI fixes `afterSeq` excuse-audit SSE/poll races, adds boarding-pass airport timezone conversion & `Cancelled`/arrival inputs (`DirectAuditPanel.tsx`), exports `.json` receipts + `.md` Dispute & Card-Insurance Packets (with Chase/Amex Carrier Delay Verification Letter templates), and surfaces `Trusted Server Signer Key` checks in `ReceiptVerifierPanel.tsx`.

## Repository Layout

- `services/shared-contracts`: `AirportCatalog` (8,818 airports), `DisruptionTelemetryEvent`, `PeerTrafficCohort`, `EnrouteWeatherHazard`, `DirectAuditRequest`, `CorroborationRequest`, `CorroborationResponse`, `RuleEvaluation`, `GroundedBrief`, `EvidenceReceipt`, `ProvenanceVerificationResult`.
- `services/flightdata-service`: Edge HTTP API, Redis Lua rate limiting (`503` fail-closed), FlightAware/NOAA/FAA/OpenSky clients, scheduled NAS + heartbeat archival, `ProvenanceEdgeController` (`/audit/direct`, `/corroborate`, `/provenance/*`), Kafka producer, and `afterSeq`-aware SSE/summary proxy.
- `services/llm-summary-service`: Transactional Kafka consumer (`read_committed`, `.DLT` recovery), `DisruptionRuleEngine` v3, `NasArchiveService` + `NasArchiveHeartbeat`, zero-trust `EvidenceSigner`, strict `OpenAIClient`, `ClaimGrounderVerifier` v3, and `ProvenanceController`.
- `frontend`: React + Vite + TypeScript UI + Vitest + Playwright checks.
- `integration-tests` & `performance-tests`: Compose E2E (`docker-compose.e2e.yml`) + Gatling load gate (`docker-compose.perf.yml`).
- `docs/`: [NORTH-STAR.md](docs/NORTH-STAR.md), [TRAVELER-RESEARCH.md](docs/TRAVELER-RESEARCH.md), [DECISIONS.md](docs/DECISIONS.md), [CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md), [ARCHITECTURE.md](docs/ARCHITECTURE.md), [API-SPEC.yml](docs/API-SPEC.yml), [PITCH-AND-DEMO.md](docs/PITCH-AND-DEMO.md), [RUNBOOK.md](docs/RUNBOOK.md).

## Quick Local Run (Fixture-Backed Demo, Zero Paid Keys Needed)

```powershell
if (!(Test-Path .env)) { Copy-Item env.example .env } else { Write-Host ".env already exists; keeping it." }
.\scripts\deploy.ps1
pwsh -File scripts/validate-demo.ps1
```

Open [http://localhost](http://localhost) and test `DAL777` (clear-sky + peer-traffic proof + signed JSON / Card-Insurance `.md` packet), `UAL123` (multi-instance selection), `BA178` (`INCONCLUSIVE_COVERAGE`), **Direct Excuse Audit** (`POST /api/v1/audit/direct`), B2B `POST /api/v1/corroborate`, and **Verify Receipt** (`POST /api/v1/provenance/verify`).

## Verification Status

See [docs/PROJECT_COMPLETION_REPORT.md](docs/PROJECT_COMPLETION_REPORT.md) and [docs/CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md) for exact post-edit local test scopes versus remote GitHub Actions CI verification (`.github/workflows/ci-cd.yml` & `ci-simple.yml`).
