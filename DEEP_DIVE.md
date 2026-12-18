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

## 6. Empirical Results (Measured Live on GitHub Actions, `2026-12-18`)

### A. First Live Archive Bundle — Release `archive-2026-12-18` (Run `50341657578`)
- **Result:** `completed / success` — `6 / 7` captures succeeded, verified offline with `scripts/verify_archive_bundle.py --ca-file ... --untrusted ...` (**FreeTSA RFC 3161 `.tsr` = `4,662` bytes, `slot_stamped: true`, `stamped: true`, skew <= 60m**).
- **Merkle root:** `4ad87a660a5f3dcbc88cfec54722aee1cbd62f59216572ead47503137c194a0d`
- **Slot chain head (`1646Z`):** `d2bfab62ba446f0a8b7d61fc5bf031ffce3a7586206c00bc700496da2165d046`
- **Captured sizes:** `faa_nas_status` (`3,038 B` XML / `997 B` gz), `faa_nas_events` (`10,636 B` JSON / `2,846 B` gz), `faa_atcscc_list` (`35,072 B` real `Database Results` HTML / `5,351 B` gz), `faa_atcscc_ops_plan` (`5,337 B` HTML / `2,132 B` gz), `noaa_sigmet_active` (`106,012 B` JSON / `20,665 B` gz), `noaa_metar_bulk` (`260,362 B` csv.gz).
- **Real production bug caught immediately:** `faa_atcscc_adv_63` failed with `InvalidURL: URL can't contain control characters` because FAA's `airport-events` JSON embeds unencoded spaces in `advisoryUrl` (`title=ATCSCC ADVZY 063...`). Fixed via `urlencode(parse_qsl(...))` in `extract_event_advisory_urls()`.

### B. First Real US DOT/BTS + IEM `skyc1..4` Causal Calibration (`2026-07`, Split `2026-07-16`, Run `50341706125`)
- **Dataset scope:** `21,364` delayed test flights cleanly evaluated (`0` dep-time fallbacks for dest arrival!). `79,558` delayed test rows had causes across mapped hubs (`106,064` skipped unmapped non-top-67 airports; `58,194` missing METAR because only 20 IEM stations were pulled). Train split: `16` UTC days, `1,608` zero-hour-inclusive `p10` buckets.

| View | TP | FP | FN | TN | Precision | Recall | F1 | False-Clear Rate |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **Weather OR NAS** | `4,202` | `1,934` | `7,520` | `7,708` | `0.6848` | `0.3585` | `0.4706` | **`0.4938` (49.4%!)** |
| **Extreme Weather only** | `667` | `5,469` | `353` | `14,875` | `0.1087` | `0.6539` | `0.1864` | **`0.0232` (2.3%)** |
| **Clean Weather vs Carrier-only** | `667` | `544` | `353` | `2,194` | `0.5508` | `0.6539` | `0.5979` | **`0.1386` (13.9%)** |

- **Ambiguity buckets:** `LateAircraftDelay`-only under clear terminal METAR = `1,810` (severe = `484`); `NASDelay`-only under clear terminal METAR = `2,640` (severe = `1,501`).
- **What this proves empirically (anti-harm result!):**
  - Terminal METARs alone **cannot** safely accuse an airline of fabricating an ATC/weather delay: clear terminal METARs were wrong **`49.4%`** of the time on `Weather + NAS` and **`13.9%`** of the time even restricting strictly to pure `WeatherDelay` vs pure `CarrierDelay` (though only `2.3%` on `Extreme Weather` vs *all* other delays).
  - Exact next scientific hypothesis: join historical **`FAA ATCSCC` advisories** (`2020-07-01+`) + `noaa_sigmet_active` archive to quantify how much of that `49.4%` false-clear gap closes!

### C. Pending External Input
- *Live `live-eval.yml` (`gpt-6-luna`):* Pending capped `OPENAI_API_KEY` repository secret supplied by owner.
- *Field interviews (`0/10` travelers, `0/5` operators):* UI/B2B expansion remains frozen until completed.
