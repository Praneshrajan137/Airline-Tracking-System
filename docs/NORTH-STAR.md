# FlightTruth v2 — North Star & Living Judgment Ledger

*(Maintained under Section 6: "Leave it wiser" — keep this file where the next engineer, founder, or hiring committee looks first.)*

---

## 1. One-Page North Star

- **Purpose (Why it exists):** End the asymmetry where airlines cite vague weather or ATC excuses while transient federal airspace records expire (`30 days` for NOAA METAR; `0 days` archive for FAA NAS Status) and commodity AI chatbots hallucinate causes or false payouts.
- **Mission (What it does, and for whom):** For disrupted travelers (and downstream ClaimTech / travel-ops teams), FlightTruth continuously archives ephemeral US FAA NAS disruptions, aligns NOAA METARs to the **exact flight departure/arrival window**, filters non-commercial GA/VTOL NOTAMs across an 8,818-airport catalog, audits pasted airline delay notices with strict `json_schema` + deterministic `ClaimGrounderVerifier` v2, and exports **append-only `Ed25519`-signed proof packets** plus US DOT rebooking-forfeiture alerts.
- **Vision (What changes if it succeeds):** A traveler at the gate avoids accidentally forfeiting a cash refund by clicking rebook, leaves with a verifiable signed proof packet instead of screenshots, and ClaimTech analysts corroborate extraordinary-circumstances assertions on archived ground truth at `$0` marginal telemetry cost.
- **Values It Will Not Trade Away:**
  1. **Temporal & physical honesty over false certainty:** Never apply afternoon sunshine to a morning delay (`CURRENT_ONLY_CAVEAT`); never label standing LAX/HNL GA/VTOL NOTAMs as commercial airport closures; emit `INCONCLUSIVE_COVERAGE` outside sensor coverage.
  2. **Fail-closed safety:** Reject unstructured LLM prose, fabricated airports (ICAO & IATA), fabricated weather/delay metrics, legal entitlement overclaims, and prompt injections (`llm_grounding_rejections`).
  3. **Cryptographic verifiability:** Append-only hash-chained `Ed25519`-signed snapshots verifiable independently via `POST /api/v1/provenance/verify` and browser WebCrypto.
  4. **Zero unearned claims:** Strictly separate unit/WireMock tests, 50-scenario corpus benchmarks, mocked Playwright E2E, live NOAA/FAA parsing, and Compose CI gates.

---

## 2. Six-Judge Challenge & Falsifiers

| Judge | Toughest Objection | Current Defense & Falsifier |
| :--- | :--- | :--- |
| **Frontier Hiring Committee** | "Just an LLM paraphrasing 4 JSON fields behind regexes?" | LLM repurposed to unstructured airline-excuse & policy auditing (`json_schema` strict), guarded by global `AirportCatalog` closure, numeric/temporal checks, `Ed25519` hash-chaining, and a 50-scenario benchmark (`0%` false rejections, `0%` trap escape). **Falsifier:** Any verified bypass of numeric/airport/injection traps or live-model eval failure. |
| **Disrupted Traveler** | "Why open a web app at the gate?" | Prevents forfeiting DOT cash refunds before clicking rebook, works `$0` via Direct Excuse Audit without FlightAware keys, and outputs a printable `.md` Dispute & Trip-Delay Insurance Packet. **Falsifier:** `<2/10` interviewed travelers had or cared to check/dispute a delay excuse. |
| **Venture Investor / Acquirer** | "AeroAPI Premium costs `$1,000/mo` for B2B resale." | Direct Open-Telemetry Audit (`POST /api/v1/audit/direct`) + scheduled FAA NAS archival builds proprietary historical data on `$0` federal feeds without redistributing AeroAPI. **Falsifier:** `0/5` ClaimTech/TMC operators care about archived weather/ATC provenance. |
| **Rival (Flighty / AirHelp)** | "Flighty tracks inbound planes; AirHelp files EU261." | Flighty targets pre-departure awareness without signed dispute archives; AirHelp charges contingency post-hoc without protecting DOT gate decisions or US card trip-delay claims. **Falsifier:** AirHelp/Flighty ships free open `Ed25519` dispute packets. |
| **Who Could Be Harmed** | "False clear-weather signal or bad legal advice harms claims." | Temporal alignment blocks clear-after-storm errors; GA/VTOL NOTAM filter stops false closures; explicit DOT rebooking warning + non-legal disclaimer. **Falsifier:** Any verified output promises guaranteed payouts or suppresses true storm overlap. |
| **Pranesh in 5 Years** | "Did this deepen craft or trap you in airline scraping?" | Archival provenance, cryptographic integrity, and verifiable AI evals transfer directly to high-stakes systems & frontier AI engineering. **Falsifier:** Endless CRUD/scraping maintenance without live users or eval rigor. |

---

## 3. Behavioral Validation Kit (Questions Only You Can Ask Real People)

### Track 1 — Disrupted Travelers (Target: 8–10 people delayed >=2h or canceled in last 6 months)
1. *"Walk me through the exact 24 hours after your last >=2-hour flight delay or cancellation—did you accept rebooking or a voucher at the gate, and what did the airline tell you caused it?"*
2. *"Did you save any proof at the airport (board photo, email, SMS, weather)? Where is it now, and what happened when you tried using it?"*
3. *"Have you ever filed for an EU261 payout, US DOT cash refund, or credit-card trip-delay insurance (Chase/Amex)? Where did it stall or get denied for lack of an airline delay-reason statement?"*

**Stop / Pivot Trigger:** If `>=7/10` took zero action even on delays >3h and never needed cause corroboration or card-insurance proof, drop standalone consumer UX and double down on B2B ClaimTech/TMC batch API (`Track 2`).

### Track 2 — B2B ClaimTech / Parametric Insurers / TMCs (Target: 5 operators/engineers)
1. *"Show me the last disputed airline delay claim your team reviewed—which weather and ATC sources did you pull to challenge 'extraordinary circumstances'?"*
2. *"When an airline denies a batch citing ATC ground delays weeks after the flight, how do you reconstruct FAA NAS status after live feeds clear?"*
3. *"What broke the last time an automated LLM/triage system fabricated an airport, weather metric, or legal guarantee?"*
