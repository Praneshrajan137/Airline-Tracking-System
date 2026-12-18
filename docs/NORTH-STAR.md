# Open Airspace Evidence Commons / FlightTruth (v4 — D2 North Star)

*(Maintained under Section 6: "Leave it wiser" — keep this file where the next engineer, founder, or hiring committee looks first. Note: brand name `FlightTruth` already exists at `flighttruth.com`; rename decision deferred to owner.)*

---

## 1. One-Page North Star (D2)

- **Purpose (Why it exists):** End silent evidentiary asymmetry in air travel by preserving **uneditable, independently timestamped public airspace truth** before federal feeds expire — and stating plainly what sensors *cannot* prove.
- **Mission (What it does, and for whom):** Continuously archive raw, license-clean airspace records (`FAA NAS XML`, `FAA ATCSCC` advisory listings, `NOAA METAR/TAF/SIGMET`, and `adsb.lol` **ODbL 1.0** traces) with **FreeTSA RFC 3161 `.tsr` notarization** (`.github/workflows/airspace-archive.yml`); empirically calibrate corroboration and airport-hour baselines against **US DOT/BTS On-Time Performance** delay-cause ground truth (`.github/workflows/bts-backtest.yml`); and serve a tamper-evident **`flighttruth-v3` Ed25519** API + dispute-packet UI whose LLM excuse parsing is audited honestly.
- **Vision (What changes if it succeeds):** Months after a disruption, any traveler, journalist, regulator, or ClaimTech adjudicator can verify offline — without trusting our server — what FAA advisories and NOAA weather actually showed, alongside empirically measured false-accusation rates.
- **Values It Will Not Trade Away:**
  1. **Zero license shortcuts:** OpenSky REST API disabled by default (`DISABLED_LICENSE_REQUIRED` without written attestation); default peer traffic uses **`adsb.lol` (ODbL 1.0)**; zero AeroAPI B2B redistribution.
  2. **Zero fake metrics:** No dummy baselines labeled as LLM baselines, no duplicated fuzz loops, strict temporal train/test split on BTS backtests, live-LLM evals reported only when actually executed.
  3. **Zero false blame:** No fixed-count normalcy accusations (`>= 5` removed → `UNSCORED_NO_AIRPORT_BASELINE` until BTS/empirical `p10` loaded); past flights `>6h` emit `HISTORICAL_HAZARD_UNAVAILABLE` rather than live TAFs; unarchived FAA windows emit `US_FAA_PAST_UNARCHIVED` → `INCONCLUSIVE_COVERAGE`.
  4. **End-to-end cryptographic integrity:** `flighttruth-v3` binds `brief_hash` into the Ed25519 signature (downgrade-safe), enforces DB unique `(fa_flight_id, sequence_no)`, keeps LLM HTTP calls outside `@Transactional`, and pairs daily raw archives with RFC 3161 `.tsr` tokens.

---

## 2. Six-Judge Challenge & Falsifiers

| Judge | Toughest Objection | Current Defense & Falsifier |
| :--- | :--- | :--- |
| **Frontier Hiring Committee** | "AI-generated wrapper + synthetic eval theater?" | Deleted `4×` loops + dummy baseline label, fixed OpenSky ToS blind spot, bound `brief_hash` in v3, built RFC 3161 raw archive + BTS backtest pipeline. **Falsifier:** Zero live archive days, unexecuted BTS backtest, or unexecuted live-LLM eval after 30 days. |
| **Disrupted Traveler** | "I'm stressed at the gate — I don't care about SHA-256." | Simple Gate Decision Alert (`14 CFR 260` rebooking forfeiture) + Carrier Delay Letter Checklist; crypto runs silently in `.json`/`.md`. **Falsifier:** `<2/10` interviewed travelers wanted proof/letter help. |
| **Venture Investor / Acquirer** | "Cirium/OAG already exist; who pays?" | License-clean, RFC-3161-notarized raw ATCSCC/TAF/NAS archives priced below Cirium for smaller ClaimTech/parametric ops. **Falsifier:** `0/5` operators report friction or interest. |
| **Rival (Flighty / AirHelp)** | "4M+ users / €100M+ revenue + legal ops." | Does not compete on lock-screen tracking or contingency litigation; acts as open neutral evidentiary substrate (with D6 Excuse Integrity Index as stretch). **Falsifier:** FAA/AirHelp ships free RFC-3161-stamped open historical ATCSCC+METAR+ADS-B bundles. |
| **Who Could Be Harmed** | "False airline accusations or tampered briefs." | Airport-normalized `p10` baselines (unscored until loaded), `HISTORICAL_HAZARD_UNAVAILABLE`, `US_FAA_PAST_UNARCHIVED`, `brief_hash` binding, fixed Reg (EU) `2026/2202` text. **Falsifier:** `>5%` false clear-sky rate on BTS test split without explicit caveat. |
| **Pranesh in 5 Years** | "Am I maintaining scrapers with zero users?" | Automated GitHub Actions archive costs `$0` on public repos and <2h/mo maintenance; archival provenance, crypto, and empirical evals transfer directly to frontier infra/AI roles. **Falsifier:** >2h/wk manual ops without traction at Day 60. |

---

## 3. Behavioral Validation Kit (Questions Only You Can Ask Real People)

### Track 1 — Disrupted Travelers (Target: 8–10 people delayed >=3h or canceled in last 6 months)
1. *"Walk me through the last flight where you waited >=3 hours or got cancelled — what message did the airline show, and what did you tap/accept in the first hour?"*
2. *"Did you try for a DOT refund, EU261 payout, or credit-card trip-delay claim? Show me (redacted) where it stalled or got denied."*
3. *"What evidence did you actually save that day, and what did you wish you had kept?"*

### Track 2 — ClaimTech / Parametric Insurers / Card-Benefit Ops (Target: 5 operators/engineers)
1. *"Show me your last 'extraordinary circumstances' or 'known hazard' dispute — which exact feed settled it, and what did you pay/wait for it?"*
2. *"How do you prove today that a weather/ATC advisory existed — or did NOT exist — at hour X six months ago?"*
3. *"If you stopped using Cirium/OAG for 10% of cases, what would make an independent archived feed admissible in your workflow?"*

**Stop / Pivot Trigger:** If `>=7/10` travelers took zero claim/refund action *and* `0/5` operators care about notarized open archives, drop all product/UI expansion and keep this strictly as a lean open-source systems + BTS benchmark portfolio repository.
