# FlightTruth / Open Airspace Evidence Commons — Verification Report (v4)

This report separates **checks executed locally in this session** (hardware-compliant targeted checks) from **prior remote GitHub Actions CI runs** and **unproven/pending work**.

## 1. Local Targeted Verification Executed (v4 — `2026-12-18`)

Per workstation policy (14 GB RAM / RTX 3050 GPU), heavy Docker builds, full JaCoCo instrumentation, Playwright browser runs, Gatling load sweeps, and real BTS backtests run in GitHub Actions. Local Maven ran with OpenJDK 26 (`--release 25`, `-Djacoco.skip=true`).

1. **`shared-contracts` compile & install:** `mvn -B -ntp -Dmaven.repo.local=.maven-local-repository -Djacoco.skip=true -pl services/shared-contracts test-compile install -DskipTests` — **BUILD SUCCESS** (18 main, 2 test sources compiled).
2. **`llm-summary-service` targeted tests (`22 passed, 0 failed, 0 errors, 0 skipped`):**
   - `DisruptionEvalBenchmarkTest` (`2/2` — `50` corpus cases + `112` strictly unique combinatorial mutations; `dummy_nonblank_check_escape_rate: 1.0`, `post_verifier_escape_rate: 0.0`, `false_rejection_rate: 0.0`; explicitly NOT a live LLM baseline)
   - `DisruptionRuleEngineTest` (`6/6` — EU `2026/2202` fixed text, negated rotation, positive rotation, `HISTORICAL_HAZARD_UNAVAILABLE`)
   - `EvidenceSignerTest` (`3/3` — `flighttruth-v3` `brief_hash` binding, brief-tamper rejection, v2-downgrade rejection, broken-chain detection)
   - `SummaryServiceTest` (`11/11` — non-transactional LLM orchestration, v3 envelope + `TIMESTAMP(6)` readback)
3. **`flightdata-service` targeted tests (`28 passed, 0 failed, 0 errors, 0 skipped`):**
   - `AdsbLolTrafficClientTest` (`2/2` — `ODbL-1.0` attribution, `UNSCORED_NO_AIRPORT_BASELINE` without `p10`, scored with `p10`, `OUT_OF_RANGE` >30m past, `429` soft fail)
   - `OpenSkyTrafficClientTest` (`3/3` — blocks live calls without `licenseAttested=true`, returning `DISABLED_LICENSE_REQUIRED`)
   - `AviationWeatherClientTest` (`7/7` — refuses live TAF/SIGMET on `>6h` past flights)
   - `EdgeSecurityAndRateLimitTest` (`4/4` — rejects `/actuator/prometheus` with `X-Forwarded-For`)
   - `ProvenanceEdgeControllerTest` (`2/2` — constant-time B2B key + fail-closed `503` when `requireB2bApiKey=true` and key blank)
   - `FlightDataServiceTest` (`10/10` — skips negated rotation hub extraction)
4. **Python zero-dependency unit suites (`2/2 passed`):**
   - `scripts/tests/test_archive_airspace.py` (`1/1`, `0.325s` — raw gzip, Merkle root, partial 503 logging, tamper rejection)
   - `evals/bts_backtest/tests/test_calibrate_bts.py` (`1/1`, `0.179s` — DST local→UTC conversion, strict temporal split, `p10` math, unmapped-tz accounting on synthetic micro CSV)
5. **Frontend targeted checks:**
   - `npm test` (Vitest v4.1.12): `2 test files, 7 passed`
   - `npm run build` (`tsc -b && vite build`): exited `0`, `dist/assets/index-CofJfKND.js 187.78 kB`
6. **Manifest syntax:** `docker compose config --quiet` exited `0`.

## 2. Prior Remote GitHub Actions CI (Commit `7da560f` — PRE-v4)

Full reactor, JaCoCo >=80%, Testcontainers, Playwright, Gatling, Docker builds, and CodeQL were green on `7da560f` (`50321161916`, `50321162024`, `50321162085`, `50321162122`). **Those checks have NOT yet re-run on the v4 changes** — re-run via push to GitHub Actions.

## 3. Unfinished, Unproven, or Pending

- `airspace-archive.yml` live hourly cron: **`0` days archived yet** (awaits push to GitHub + first FreeTSA RFC 3161 `.tsr` verification with `openssl ts -verify`).
- `bts-backtest.yml` real US DOT/BTS calibration: **no real BTS/IEM precision, recall, or false-accusation metrics exist yet** (only micro synthetic math test passed).
- `LiveModelGroundingEvalTest`: **unexecuted** (`OPENAI_API_KEY` not supplied).
- Human behavioral validation: **`0/10` traveler interviews, `0/5` ClaimTech/card-ops interviews**.
- Brand rename decision (`flighttruth.com` already taken) & remaining un-edited legacy tests (`EndToEndIntegrationTest` / full `flightdata-service` / `llm-summary-service` suites await GitHub Actions CI run).
