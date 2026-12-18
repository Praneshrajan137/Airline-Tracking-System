# Open Airspace Archive (`D3` — Verified Ephemeral Airspace Commons & Empirical Excuse Benchmark)

An honest, license-clean **ephemeral US airspace archiver, causal US DOT/BTS calibration benchmark, and `flighttruth-v3` Ed25519 verification engine** (renamed from `FlightTruth` to clear the live `flighttruth.com` brand conflict).

> **Honesty notice (`2026-12-18`):** Live consumer UI and B2B ClaimTech feature expansion are **frozen** until external interviews prove pull. As of `2026-12-18`, this repo holds green CI/CodeQL on the Java 25 / React verification core, **0** days of historical archive accumulation yet (first live `airspace-archive.yml` dispatch pending push), **0** real-world user interviews, and **0** live `OPENAI_API_KEY` eval executions. See [docs/CLAIMS-LEDGER.md](docs/CLAIMS-LEDGER.md), [docs/NORTH-STAR.md](docs/NORTH-STAR.md), and [DEEP_DIVE.md](DEEP_DIVE.md).

## What Is Actually Ephemeral vs. Already Archived Elsewhere (Verified Live `2026-12-18`)

Earlier docs wrongly claimed NOAA METAR/TAF and FAA ATCSCC faced 15–30 day cliffs. Direct probes on `2026-12-18` corrected that:

| Feed | True Public History Status | How This Repo Handles It |
| :--- | :--- | :--- |
| **`FAA NAS Status` XML** (`nasstatus.faa.gov/api/airport-status-information`) | **Genuinely ephemeral (0-day API history)** | Captured hourly with content validation (`<AIRPORT_STATUS_INFORMATION>`). |
| **`FAA NAS Airport Events` JSON** (`nasstatus.faa.gov/api/airport-events`) | **Genuinely ephemeral (0-day API history; UUIDs + `advisoryUrl`)** | Captured hourly; top 5 linked ATCSCC advisory bodies fetched from `www.fly.faa.gov` only. |
| **`NOAA SIGMET` JSON** (`aviationweather.gov/api/data/sigmet`) | **Live-only structured polygons** | Captured hourly; validated as JSON array. |
| **`FAA ATCSCC` advisories** (`fly.faa.gov/adv/adv_list`) | **Retained 6.5+ years** (`2020-07-01` verified live) | Fixed URL with ISO `date=YYYY-MM-DD` (old `adv_list.jsp` returned soft-200 `<title>Error</title>`). Notarized as contemporaneous mirror. |
| **`NOAA METAR / TAF`** | **Already archived since 1996** on Iowa Environmental Mesonet (IEM) | Bulk `metars.cache.csv.gz` (`259 KB`) captured as contemporaneous cross-check mirror only. |
| **`adsb.lol` (`ODbL 1.0`)** | **Already archived daily** at `github.com/adsblol` (`globe_history_*`) | Linked, **not** duplicated. Java runtime queries live 20 nm low-altitude proximity (`<=10,000 ft` / `ground`) as unscored count. |
| **`US DOT / BTS On-Time`** | **Public domain since 1987** (`transtats.bts.gov/PREZIP/`) | Used strictly by `evals/bts_backtest/calibrate_bts.py` for causal arrival-aligned evaluation. |

## Core Components

1. **Validated Hourly Archive & Per-Slot RFC 3161 Notarization (`.github/workflows/airspace-archive.yml`):**
   - `scripts/archive_airspace.py` validates every payload (rejecting soft-200 error HTML, DOCTYPE XML, invalid JSON, corrupt gzip), chains per-slot `slot-manifest.json` hashes, computes a daily SHA-256 Merkle root, requests **both per-slot and daily FreeTSA RFC 3161 `.tsr`** tokens (non-qualified under EU eIDAS Art. 41.1 — no automatic statutory presumption), and publishes `archive-YYYY-MM-DD` GitHub Releases with zero bloat on `main`.
   - `scripts/verify_archive_bundle.py` verifies artifact hashes, payload validity, accounting consistency, unbroken slot chain, Merkle root, and `openssl ts -verify` + timestamp skew against `https://freetsa.org/files/{cacert.pem,tsa.crt}`.
2. **Causal US DOT/BTS + IEM Calibration (`evals/bts_backtest/calibrate_bts.py` & `.github/workflows/bts-backtest.yml`):**
   - Arrival-aligned destination weather (`CRSElapsedTime` / dest-timezone `CRSArrTime`), all 4 cloud layers (`skyc1..4` / `skyl1..4`), separated `WeatherDelay` / `NASDelay` / `LateAircraftDelay` matrices, and zero-hour-inclusive `p10` departure baselines (marked explicitly incompatible with `adsb.lol` 20 nm proximity counts).
3. **Hardened `flighttruth-v3` Java Verification Stack (`services/` — UI/B2B expansion frozen):**
   - `EvidenceSigner` (`v3` envelope binding `evidence_hash` + `brief_hash`, stripped-`brief` rejection, `signer_key_id` binding, `require-configured-key=true` in `prod`).
   - `ProvenanceController` guards `POST /api/v1/archive/nas` with `X-Archive-Internal-Token` (fail-closed `503` in `prod` if blank).
   - `DisruptionRuleEngine` (`flighttruth-rules-3.2`): compound `ATC`/`WEATHER` + rotation preservation, non-EU inbound EC 261/2004 `NOT_TRIGGERED`, EU `2026/2202` text verified (30m A/C/water, 2h tarmac gate return, 5h+ refund, 7d payout, 96h instructions, 30d response, 9m filing).
   - `ClaimGrounderVerifier`: verbatim statutory disclaimer whitelist (no self-rejection on `EUR 250/400/600` / `5h` / `2h` boilerplate while blocking payout guarantees).
   - `AdsbLolTrafficClient` (`ODbL-1.0`, excludes `alt_baro > 10,000 ft` overflights); `OpenSkyTrafficClient` disabled by default (`DISABLED_LICENSE_REQUIRED`).
4. **Live LLM Grounding Eval (`.github/workflows/live-eval.yml`):**
   - Manual `workflow_dispatch` gated on a capped `OPENAI_API_KEY` secret (`gpt-6-luna`), unexecuted until secret is configured.

## Lightweight Local Verification (Hardware-Friendly)

```powershell
python -m unittest discover -s scripts/tests -p 'test_*.py' -v
python -m unittest discover -s evals/bts_backtest/tests -p 'test_*.py' -v
```

Full Maven builds, Docker Compose E2E, CodeQL, archive collection, BTS calibration, and live LLM evals run on **GitHub Actions**.
