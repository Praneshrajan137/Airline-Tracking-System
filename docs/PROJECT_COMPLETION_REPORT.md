# FlightTruth Verification & Completion Report (v3)

This report records only checks directly executed after the final code/documentation edits on this workstation, plus remote GitHub Actions CI status once pushed.

## 1. Local Targeted Verification (Hardware-Compliant)

Per workstation policy (14 GB RAM / RTX 3050 GPU), heavy Docker builds, full JaCoCo instrumentation, Gatling load sweeps, and multi-container Testcontainers suites are offloaded to GitHub Actions (`.github/workflows/ci-cd.yml`). Local runs used OpenJDK 26 (`--release 25`) with `-Djacoco.skip=true`.

1. **Java Targeted Unit & Component Tests (`128 passed, 0 failed, 0 errors, 0 skipped`):**
   - Command: `mvn -B -ntp "-Dmaven.repo.local=.maven-local-repository" "-Djacoco.skip=true" -pl services/shared-contracts,services/flightdata-service,services/llm-summary-service test -Dtest="!*IntegrationTest*,!LiveModelGroundingEvalTest"`
   - `shared-contracts`: `2/2` (`AirportCatalogTest` 1, `SharedContractsRoundTripTest` 1)
   - `flightdata-service`: `55/55` (`AviationWeatherClientTest` 6, `DemoFlightFixturesTest` 1, `FaaNasStatusClientTest` 4, `FlightAwareClientTest` 5, `OpenSkyTrafficClientTest` 2, `EdgeSecurityAndRateLimitTest` 4, `RateLimitConfigTest` 6, `FlightControllerTest` 4, `ProvenanceEdgeControllerTest` 2, `SummaryEdgeProxyControllerTest` 5, `AirportCodeDeserializerTest` 6, `FlightDataServiceTest` 10)
   - `llm-summary-service`: `71/71` (`OpenAIClientTest` 10, `KafkaConsumerConfigTest` 11, `OpenAIRateLimitConfigTest` 5, `ProvenanceControllerTest` 1, `SummaryControllerTest` 12, `FlightSummaryRepositoryTest` 8, `AdversarialGroundingEvalTest` 2, `CanonicalJsonHasherTest` 1, `DisruptionEvalBenchmarkTest` 2, `DisruptionRuleEngineTest` 6, `EvidenceSignerTest` 2, `NasArchiveServiceTest` 1, `SummaryServiceTest` 10)
   - Excluded: `*IntegrationTest*` (Docker/Compose E2E), `LiveModelGroundingEvalTest` (requires live `OPENAI_API_KEY`).

2. **Adversarial Grounding & Benchmark Scorecard (`services/llm-summary-service/target/eval-scorecard.json`):**
   - `total_scenarios`: `50` (`valid_scenarios`: `10`, `valid_accepted`: `10`, `false_rejection_rate`: `0.0`)
   - `adversarial_traps`: `40`, `traps_caught`: `40`
   - `unverified_baseline_escape_rate`: `1.0` -> `post_verifier_escape_rate`: `0.0`
   - Plus `240` deterministic property-fuzz permutations + corroborated hub allowlist assertions in `DisruptionEvalBenchmarkTest`.

3. **Integration & Performance Compile Check:**
   - Command: `mvn -B -ntp "-Dmaven.repo.local=.maven-local-repository" "-Djacoco.skip=true" -pl integration-tests,performance-tests test-compile` -> exited `0`.

4. **Frontend Unit, Typecheck, Build, & Mocked Playwright E2E:**
   - `npm test` (Vitest v4.1.12): `2 test files, 7 passed`
   - `npm run build` (`tsc -b && vite build`): exited `0` (`45 modules transformed`, `dist/assets/index-CVVtVnMu.js 187.27 kB`)
   - `npm run e2e` (`playwright test` against mocked API routes): `3 passed` (`e2e/flight-search.spec.ts`)

5. **Docker Compose Manifest Validation:**
   - `docker compose config --quiet` passed on `docker-compose.yml`, `integration-tests/docker-compose.e2e.yml`, and `docker-compose.e2e.yml + docker-compose.perf.yml`.

## 2. Remote GitHub Actions CI/CD Verification

- Status: **Pending push to `origin/main`**. Will be updated immediately once the pushed commit finishes GitHub Actions (`Airline Tracker Frontier CI`, `Simple Java and frontend CI`, `Compose Image CI`, `CodeQL`).

## 3. Known Remaining Gaps

- Live OpenAI grounding (`LiveModelGroundingEvalTest`) and live upstream keys (`APP_PROFILE=prod`, FlightAware AeroAPI, OpenSky OAuth2 credentials) were not exercised against external live APIs without credentials.
- Buyer willingness-to-pay (`POST /api/v1/corroborate`) and traveler appeal recovery rates remain unvalidated hypotheses outside this codebase.
