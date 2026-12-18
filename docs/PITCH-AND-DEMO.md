# Demo Walkthrough & Pitch Notes — FlightTruth v2

## 1. Local Demo Walkthrough (Zero Paid Keys Needed)

1. Start the fixture-backed stack: `.\scripts\deploy.ps1` (`APP_PROFILE=demo`) and verify with `pwsh -File scripts/validate-demo.ps1`.
2. Open [http://localhost](http://localhost).
3. **Scenario A — Disambiguation (`UAL123`):** Search `UAL123`. Two dated legs appear; no AI brief runs until an instance is selected.
4. **Scenario B — Clear-Sky Dispute + Airline Excuse Audit (`DAL777`):** Select `DAL777`, inspect the **Gate Decision Alert** (US DOT 3h+ domestic cash refund vs. rebooking catch), paste *"Delayed due to severe NYC weather"* into **Audit Excuse** to append sequence #2 on the `Ed25519`-signed chain, and export **Download Dispute Packet (.md)** + **Download SHA-256 Receipt (.json)**.
5. **Scenario C — Non-US Boundary (`BA178`):** Observe explicit `INCONCLUSIVE_COVERAGE` honesty where non-US ATC falls outside FAA NAS coverage.
6. **Scenario D — Direct Excuse Audit (`$0` Open Telemetry) & Verify Receipt Tabs:** Switch to **Direct Excuse Audit** to run `POST /api/v1/audit/direct`, then paste any `.json` receipt into **Verify Receipt (.json)** to validate `SHA-256` + `Ed25519` integrity.

## 2. Core Elevator Pitch (Grounded in Built Code Only)

- Lock-screen widgets commoditize `"Gate B12 -> C4"`. Generic AI chatbots paraphrase status and hallucinate causes or payouts.
- FlightTruth v2 continuously archives ephemeral FAA NAS advisories and time-aligned NOAA METAR windows, filters noisy GA/VTOL NOTAMs, audits airline delay notices via strict `json_schema` + hard deterministic invariants (`0%` escape / `0%` false rejections across a 50-scenario corpus), and exports `Ed25519`-signed proof packets usable at the gate or in ClaimTech/credit-card reviews.


### Scenario E — B2B Batch Claim Corroboration & Open Telemetry Audit (`v3`)
1. Send a stateless B2B corroboration batch (e.g., to `POST /api/v1/corroborate` with optional `X-FlightTruth-B2B-Key`):
   - Include a past delayed flight (e.g., `UAL419`, `ORD -> LAX`, `195` min delay, `"ATC ground delay program"`), an older unarchived US flight (`>20m` past without FAA archive heartbeat), or a negation/mixed excuse (`"Not weather — upstream inbound aircraft crew timeout after storm at ORD"`).
2. Inspect the signed response:
   - Recent covered or demo flights return FAA NAS + NOAA `METAR`/`TAF`/`SIGMET` + OpenSky `PeerTrafficCohort` ratios + `CorroborationResult` + canonical SHA-256 + Ed25519 signature + downloadable Markdown Card-Insurance / Carrier Verification Letter packet (`EvidencePanel.tsx` / API JSON).
   - Unarchived past US flights without FAA heartbeat coverage emit `US_FAA_PAST_UNARCHIVED` and `INCONCLUSIVE_COVERAGE` instead of false `LOCAL_WX_CLEAR_NO_NAS`.
   - Note explicitly during any demo: live `OPENAI_API_KEY` grounding and real ClaimTech buyer contracts remain outside the offline demo perimeter.
