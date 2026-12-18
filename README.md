# Open Airspace Evidence Commons / FlightTruth (v4)

An honest, license-clean **multi-signal aviation disruption provenance, raw ephemeral airspace archiver, and airline-excuse auditing system** (usable with `$0` paid flight-API keys).

> **Honesty notice:** As of `2026-12-18`, **0 days of live archival data** have been collected yet, **0 real customer/traveler interviews** have been conducted, and the brand name `FlightTruth` already exists at `flighttruth.com`. See [docs/CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md) and [docs/NORTH-STAR.md](docs/NORTH-STAR.md) for strict separation of measured evidence vs. pending work.

## Core Architecture (D2)

1. **Raw Ephemeral Archive & RFC 3161 Notarization (`.github/workflows/airspace-archive.yml`):**
   - Hourly zero-dependency Python collector (`scripts/archive_airspace.py`) captures unmodified public-domain bytes before federal retention cliffs expire: **FAA NAS Status XML** (0-day API history), **FAA ATCSCC advisory listing** (15-day retention cliff), and **NOAA METAR/TAF/SIGMET** (30-day METAR / 0-day TAF cliffs).
   - Computes per-file SHA-256 digests + deterministic SHA-256 Merkle root, requests an optional **FreeTSA RFC 3161 `.tsr` timestamp token**, and publishes daily bundles as GitHub Releases (`archive-YYYY-MM-DD`) so `main` stays small. Verify offline with `python scripts/verify_archive_bundle.py <day-dir>`.
2. **License-Clean Telemetry & Honest Rules (`flightdata-service` `:8080`, `llm-summary-service` `:8082`):**
   - Default `PeerTrafficProvider`: **`adsb.lol` v2 API (`ODbL 1.0`, attribution required)** — returns `UNSCORED_NO_AIRPORT_BASELINE` until empirical airport-hour `p10` baselines load (never infers normalcy from fixed counts like `>= 5`).
   - **OpenSky Network disabled by default** (`OPENSKY_ENABLED=false`, returns `DISABLED_LICENSE_REQUIRED` without `OPENSKY_LICENSE_ATTESTED=true`) to respect OpenSky's Terms of Use prohibiting commercial and operational REST integrations without written license.
   - `AviationWeatherClient` refuses to project *live* TAF/SIGMET onto flights `>6h` in the past (`HISTORICAL_HAZARD_UNAVAILABLE`); `TelemetryArchiveService` records `0`-program heartbeats and marks unarchived past US flights `US_FAA_PAST_UNARCHIVED` → `INCONCLUSIVE_COVERAGE`.
   - `DisruptionRuleEngine` (`flighttruth-rules-3.1`) handles negated weather **and** negated upstream-rotation excuses, US DOT Automatic Refund Rule (`14 CFR Part 260`), and finalized Regulation (EU) `2026/2202` (OJ Oct 2, 2026; effective Oct 23, 2027 — preserves `€250/€400/€600` at 3h, adds 9-month filing, 30-day response, 7-day refund at 5h+, 2h tarmac rule).
3. **`flighttruth-v3` Cryptographic Receipts & Non-Transactional Grounding:**
   - `EvidenceSigner` binds **both** `evidence_hash` (canonical telemetry + rules) **and** `brief_hash` (canonical `GroundedBrief`) into the Ed25519 signature (blocks brief tampering & v2 downgrade), enforces unique `(fa_flight_id, sequence_no)`, and exposes `verifyChain`.
   - `SummaryService` runs OpenAI network I/O strictly **outside** `@Transactional` boundaries.
   - `POST /api/v1/corroborate` (single-flight B2B endpoint) **fails closed (`503`)** in `prod` if `B2B_API_KEY` is blank; `/actuator/prometheus` rejects external forwarded edge requests.
4. **Honest Evals & US DOT/BTS Ground-Truth Calibration:**
   - `DisruptionEvalBenchmarkTest`: `50` hand-authored corpus scenarios + `112` strictly unique combinatorial mutations (zero duplicate loops; tautological non-blank check explicitly labeled NOT an LLM baseline).
   - `LiveModelGroundingEvalTest`: 5 real-style/adversarial notices gated on `OPENAI_API_KEY` (unexecuted until key supplied).
   - `evals/bts_backtest/calibrate_bts.py` + `.github/workflows/bts-backtest.yml`: DST-aware strict temporal train/test split joining US DOT/BTS delay-cause labels with Iowa Environmental Mesonet historical METARs (commercial-free).

## Repository Layout

- `services/shared-contracts`: `AirportCatalog` (8,818 airports), telemetry/evidence contracts (`flighttruth-v3` envelope fields).
- `services/flightdata-service`: Edge HTTP API, Redis Lua rate limiting, FlightAware/NOAA/FAA/`adsb.lol`/gated-OpenSky clients, archive scheduler, `ProvenanceEdgeController`.
- `services/llm-summary-service`: Kafka consumer, `DisruptionRuleEngine` v3.1, `EvidenceSigner` v3, `OpenAIClient`, `ClaimGrounderVerifier` v3, `SummaryService`.
- `scripts/archive_airspace.py` & `scripts/verify_archive_bundle.py`: Zero-dependency raw FAA/NOAA archiver + RFC 3161 offline verifier.
- `evals/bts_backtest/`: US DOT/BTS + IEM temporal calibration pipeline.
- `frontend`: React 18 + Vite + TypeScript UI (Flight Lookup, Direct Audit, Receipt Verifier showing v3 `brief_hash_matches`).
- `docs/`: [NORTH-STAR.md](docs/NORTH-STAR.md), [CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md), [AIM-CASES.md](docs/AIM-CASES.md), [DECISIONS.md](docs/DECISIONS.md), [TRAVELER-RESEARCH.md](docs/TRAVELER-RESEARCH.md), [API-SPEC.yml](docs/API-SPEC.yml), [PITCH-AND-DEMO.md](docs/PITCH-AND-DEMO.md).

## Quick Local Demo (Fixture Mode, `$0` Keys)

```powershell
if (!(Test-Path .env)) { Copy-Item env.example .env } else { Write-Host ".env already exists; keeping it." }
.\scripts\deploy.ps1
pwsh -File scripts/validate-demo.ps1
```

Offline archive & BTS math unit tests (lightweight):

```powershell
python -m unittest discover -s scripts/tests -p 'test_*.py' -v
python -m unittest discover -s evals/bts_backtest/tests -p 'test_*.py' -v
```
