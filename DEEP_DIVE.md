# Engineering Deep Dive & Failure Post-Mortem (`D3` — `2026-12-18`)

> This document records every **actual failure, debunked assumption, and subtle bug** uncovered by testing our own repository against live endpoints and primary sources — replacing marketing summaries with verifiable engineering truth.

## 1. The Soft-200 FAA Error-Page Poisoning Bug
- **Assumption in v4:** `https://www.fly.faa.gov/adv/adv_list.jsp` returned the daily ATCSCC advisory listing, and checking `http_status == 200 and raw_bytes` guaranteed valid archival.
- **Measured reality (`2026-12-18`):** Bare `adv_list.jsp` (and `adv_otherdis.jsp`, and guessed params) returned **HTTP `200`, `7,857` bytes, `<title>Error</title>`, `"Advisories Database - Invalid/Missing Input Data"`**.
- **Impact:** Without content validation, our active hourly GitHub Actions cron would have silently gzipped, Merkle-rooted, and RFC-3161-notarized an FAA error page every single hour and logged `"successful_captures": 5`.
- **Root fix:** Inspected `advAdvisoryForm.jsp` live → switched to `/adv/adv_list` with ISO `date=YYYY-MM-DD` and checkbox flags; added `validate_payload()` in `scripts/archive_airspace.py` and re-validation inside `scripts/verify_archive_bundle.py`; added `nasstatus.faa.gov/api/airport-events` (`200 OK`, `10,414 B` JSON w/ UUIDs + `advisoryUrl` links) and bounded fetching of individual linked advisories.

## 2. Debunking Our Own "15-Day / 30-Day Retention Cliff" Myths
- **Claimed in v4 docs:** "Save ATCSCC before its 14–15 day cliff and NOAA METAR/TAF before 30d/0d cliffs."
- **Measured reality (`2026-12-18`):**
  - `fly.faa.gov/adv/adv_list?date=2025-12-18` and **`2020-07-01`** both returned real historical advisory listings (`advn=81..` and `advn=53..`, 6.5+ years back!).
  - **Iowa Environmental Mesonet (IEM)** already archives global METARs and **TAFs back to Jan 1, 1996** for free commercial/academic reuse.
  - **`adsb.lol`** already publishes daily global **`globe_history_*` ODbL 1.0** dumps on GitHub Releases (and `NORTH-STAR.md:10` falsely claimed our script archived `adsb.lol`).
- **What actually vanishes:** Live **`nasstatus.faa.gov/api/airport-status-information`** XML, live **`nasstatus.faa.gov/api/airport-events`** JSON, live structured **`NOAA SIGMET`** polygons, and private airline SMS/email excuses. We re-labeled every feed's `ephemerality` honestly inside every manifest.

## 3. FreeTSA Verification Gaps & eIDAS Boundaries
- `https://freetsa.org/cacert.pem` returned **HTTP `404`**; real cert paths are `https://freetsa.org/files/cacert.pem` (`sha256=554bbee9...`) and `https://freetsa.org/files/tsa.crt` (`sha256=217d991b...`).
- Hourly `--clobber` overwrote prior `manifest.tsr` tokens — a `2317Z` stamp never proved slot `0117Z` existed at `0117Z`. Fixed with immutable **per-slot** `slot-manifest.json` hash chaining + `slot-manifest.tsr` + CI `openssl ts -verify` + skew assertion.
- Legal boundary: FreeTSA is **non-qualified** under EU eIDAS Art. 41.1 (admissible technical evidence, *no* statutory presumption; burden remains on proponent).

## 4. Five Methodological Flaws in `calibrate_bts.py` v1
1. Checked **destination** weather at **departure** time (`dep_ts`), misaligning transcon flights by 5–6 hours → fixed via `CRSElapsedTime` / dest-timezone `CRSArrTime`.
2. Checked only `skyc1`/`skyl1`, missing IFR ceilings in `skyc2..4` (e.g., `FEW005 OVC008`) → fixed in both `calibrate_bts.py` and IEM query in `bts-backtest.yml`.
3. Conflated `NASDelay` (ATC volume, equipment, construction) with `WeatherDelay` → split into 3 explicit matrices.
4. Stuffed `LateAircraftDelay`-only flights into "true negative clear-sky" → separated into `ambiguity_buckets`.
5. Computed `p10` excluding zero-departure hours (upward bias) and implied compatibility with `adsb.lol` 20 nm radius counts → included zero-departure UTC hours and flagged `compatible_with_adsblol_20nm_proximity: false`.

## 5. Cryptographic, Verifier & Rule-Engine Defects
- **Stripped-`brief` bypass (`EvidenceSigner.java`):** `computedBriefHash == null || ...` allowed a `v3` receipt with `brief` deleted to verify `valid=true, briefHashMatches=true`. Fixed to fail closed, added `signer_key_id` consistency verification, and added `require-configured-key=true` in `application-prod.yml`.
- **Internal archive auth (`ProvenanceController.java`):** Added `X-Archive-Internal-Token` (fail-closed `503` in `prod` if blank).
- **Rule-engine precedence (`DisruptionRuleEngine.java`):** `"FAA ground stop delayed our incoming aircraft"` previously discarded ATC; fixed via `COMPOUND_ATC_ROTATION` / `COMPOUND_WEATHER_ROTATION`. Fixed non-EU inbound EC 261/2004 from `INCONCLUSIVE_COVERAGE` to `NOT_TRIGGERED`.
- **Self-rejecting disclaimer (`ClaimGrounderVerifier.java`):** Verbatim `EU 2026/2202` boilerplate (`EUR 250/400/600`, `5h`, `2h`) previously triggered rejections on US flights. Tightened to whitelist only the exact statutory sentence while keeping payout-guarantee checks active on the unstripped text.
- **Cruise overflight noise (`AdsbLolTrafficClient.java`):** Excluded `alt_baro > 10,000 ft` so 20 nm proximity counts exclude 35,000 ft en-route traffic. Fixed stale `"OpenSky"` label in `ProvenanceEdgeController.java`.

## 6. Empirical Results (Updated After Live GitHub Actions Runs)
- *First live `airspace-archive.yml` run:* Pending push/dispatch in this session (results appended below once executed).
- *First live `bts-backtest.yml` (`2026_7` PREZIP) run:* Pending push/dispatch in this session (results appended below once executed).
- *First live `live-eval.yml` (`gpt-6-luna`) run:* Pending `OPENAI_API_KEY` secret supply by owner.
