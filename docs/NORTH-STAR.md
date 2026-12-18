# FlightTruth v3 — North Star & Living Judgment Ledger

*(Maintained under Section 6: "Leave it wiser" — keep this file where the next engineer, founder, or hiring committee looks first.)*

---

## 1. One-Page North Star

- **Purpose (Why it exists):** End the evidentiary asymmetry where airlines dismiss delayed/cancelled passengers with vague `"weather/ATC"` excuses while transient federal airspace records expire (`30 days` for NOAA METAR/TAF; `0 days` historical API for FAA NAS Status), native OS wallets only show gates, and generic AI chatbots hallucinate causes or payouts.
- **Mission (What it does, and for whom):** For disrupted travelers (protecting US DOT cash refunds and credit-card/EU261 claims) and B2B ClaimTech / InsurTech adjudicators (`POST /api/v1/corroborate`, `$0` FlightAware API redistribution), FlightTruth continuously archives FAA NAS advisories **plus `0`-program clear-sky heartbeats**, aligns NOAA `METAR`/`TAF`/`SIGMET` and OpenSky ADS-B peer airport traffic cohorts to the flight window, audits airline notices (including negated and upstream-hub excuses) inside a fail-closed verifier, and exports zero-trust `Ed25519`-signed proof packets + Carrier Delay Verification Letter templates.
- **Vision (What changes if it succeeds):** A traveler at the gate avoids accidentally forfeiting a cash refund by tapping rebook and leaves with court/adjuster-ready proof (peer flights operating, Known-Hazard forecast timing, signed evidence), while ClaimTech and card-benefit teams adjudicate disputes on archived ground truth at near-zero marginal cost.
- **Values It Will Not Trade Away:**
  1. **Zero false blame:** Unarchived past FAA windows MUST emit `US_FAA_PAST_UNARCHIVED` -> `INCONCLUSIVE_COVERAGE` (never false clear-ATC accusations); standing LAX/HNL GA/VTOL NOTAMs remain `NON_COMMERCIAL_NOTAM`.
  2. **Zero-trust cryptography:** Never mark a receipt signed by an untrusted embedded key `valid: true` (`trusted_signer=false`), and fail fast rather than silently rotating a missing public keypair.
  3. **Fail-closed AI verification:** Reject unstructured prose, fabricated airports (while allowing explicitly corroborated hub mentions), hyphenated/hour delay fabrications, `1/2 SM` / `mph` metric fabrications, post-word USD payouts, and prompt injections (`llm_grounding_rejections`).
  4. **Honest measurements:** Measure real unverified baseline escape rates (`DisruptionEvalBenchmarkTest` 50-scenario corpus + 240-mutation property fuzzing) and strictly separate local targeted verification from GitHub Actions container/JaCoCo/Gatling CI gates.

---

## 2. Six-Judge Challenge & Falsifiers

| Judge | Toughest Objection | Current Defense & Falsifier |
| :--- | :--- | :--- |
| **Frontier Hiring Committee** | "Synthetic eval theater over an LLM wrapper?" | Zero-trust Ed25519 verification, negation/hub-aware deterministic rules, measured baseline + 240-mutation property fuzzing (`0` escapes) + gated live-LLM replay test (`LiveModelGroundingEvalTest`). **Falsifier:** Any verified bypass of numeric/airport/injection traps or live-model eval drift. |
| **Disrupted Traveler** | "Two METARs don't defeat a Chase/Amex or airline weather denial." | Adds OpenSky peer airport departure/arrival cohorts, NOAA `TAF` Known-Hazard lead-time + en-route `SIGMET`, DOT rebooking-forfeiture gate alert, and a pre-filled Carrier Delay Verification Letter template in `.md` Dispute Packets. **Falsifier:** `<2/10` interviewed travelers had or cared to check/dispute a delay excuse. |
| **Venture Investor / Acquirer** | "Standalone D2C travel apps face brutal CAC." | `POST /api/v1/corroborate` provides a zero-AeroAPI-redistribution B2B ClaimTech/card-benefit wedge backed by archived FAA NAS heartbeats + OpenSky cohorts + signed receipts. **Falsifier:** `0/5` ClaimTech/insurer/TMC operators care about archived weather/ATC/peer-traffic provenance. |
| **Rival (Flighty / AirHelp / Blink)** | "Flighty tracks inbound planes; AirHelp files EU261." | Flighty targets pre-departure awareness without dispute provenance; AirHelp takes `35–50%` EU261 contingency without US DOT gate alerts or card-insurance `Known Hazard` checks. **Falsifier:** AirHelp/Flighty ships free open `Ed25519` peer-traffic dispute packets. |
| **Who Could Be Harmed** | "Unarchived past window falsely blames an airline, or self-signed receipts get forged." | Stage 2 `NasArchiveHeartbeat` + `US_FAA_PAST_UNARCHIVED` blocks unarchived false accusations; Stage 1 `EvidenceSigner` rejects untrusted embedded keys (`valid=false`). **Falsifier:** Any verified false clear-ATC verdict on an unarchived window or untrusted key returning `valid=true`. |
| **Pranesh in 5 Years** | "Did this deepen craft or trap you in airline scraping?" | Archival provenance, zero-trust cryptography, multi-feed statistical corroboration, and adversarial AI verification transfer directly to frontier systems & AI infra. **Falsifier:** Endless scraper maintenance without live users or eval rigor. |

---

## 3. Behavioral Validation Kit (Questions Only You Can Ask Real People)

### Track 1 — Disrupted Travelers (Target: 8–10 people delayed >=2h or canceled in last 6 months)
1. *"Walk me through the exact 24 hours after your last >=2-hour flight delay or cancellation—did you accept rebooking or a voucher at the gate, and what did the airline tell you caused it?"*
2. *"Did you save any proof at the airport (board photo, email, SMS, weather)? Where is it now, and what happened when you tried using it?"*
3. *"Have you ever filed for an EU261 payout, US DOT cash refund, or credit-card trip-delay insurance (Chase/Amex)? Where did it stall or get denied for lack of an airline delay-reason statement or 'Known Hazard' exclusion?"*

**Stop / Pivot Trigger:** If `>=7/10` took zero action even on delays >3h and never needed cause corroboration or card-insurance proof, drop standalone consumer UX and double down on B2B ClaimTech/InsurTech API (`Track 2`).

### Track 2 — B2B ClaimTech / Parametric Insurers / Card-Benefit Ops (Target: 5 operators/engineers)
1. *"Show me the last disputed airline delay claim your team reviewed—which weather, peer-traffic, and ATC sources did you pull to challenge 'extraordinary circumstances'?"*
2. *"When an airline denies a batch citing ATC ground delays weeks after the flight, how do you reconstruct FAA NAS status and peer airport operations after live feeds clear?"*
3. *"What broke the last time an automated LLM/triage system fabricated an airport, weather metric, or legal guarantee?"*
