# Demo Walkthrough & Pitch Notes — FlightTruth

## 1. Local Demo Walkthrough (Zero Paid Keys Needed)

1. Start the fixture-backed stack: `.\scripts\deploy.ps1` (forces `APP_PROFILE=demo`) and verify with `pwsh -File scripts/validate-demo.ps1`.
2. Open [http://localhost](http://localhost).
3. **Scenario A — Disambiguation (`UAL123`):** Search `UAL123`. Two dated instances appear; no AI brief is requested until you explicitly select one instance.
4. **Scenario B — Clear-Sky Dispute Provenance (`DAL777`):** Search `DAL777` (`DAL777-2026`, `KJFK -> KLAX`, 210 min delayed). Observe NOAA METAR (`VFR` clear conditions), zero FAA ground stops/delays, deterministic `LOCAL_WX_CLEAR_NO_NAS` + US DOT informational signal, and click **Download Evidence JSON Receipt** to save `<ident>-<faFlightId>-evidence.json` containing the `SHA-256` canonical hash.
5. **Scenario C — International Non-US Origin Boundary (`BA178`):** Observe explicit `INCONCLUSIVE_COVERAGE` honesty where non-US ATC/weather feeds lie outside FAA NAS coverage.

## 2. Core Elevator Pitch (Grounded in Built Code Only)

- Flight lock screens commoditize `"Gate B12 -> C4"`. Generic LLM wrappers invent causes and payout promises.
- FlightTruth captures contemporaneous flight status alongside independent US federal telemetry (`NOAA` METAR + `FAA` NAS Status), computes deterministic statutory informational signals with explicit `INCONCLUSIVE_COVERAGE` bounds, seals the canonical JSON snapshot under `SHA-256`, and enforces deterministic fail-closed verification (`ClaimGrounderVerifier`) around every LLM claim.
