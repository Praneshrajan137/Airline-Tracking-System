# Cases Addressed to Each Aim's Judge (`D3` — `2026-12-18`)

Every claim separates **measured live**, **measured unit**, **built/pending**, and **unproven**.

---

## 1. To a Frontier AI / Systems Hiring Committee (Aim A)

- **Empirical Bug Hunting Over Narrative Polishing:** Instead of trusting prior docs, live probes on `2026-12-18` caught (1) a **soft-200 `<title>Error</title>`** bug in `fly.faa.gov/adv/adv_list.jsp` that would have silently poisoned every hourly archive bundle, (2) a **404** FreeTSA cert URL (moved to `/files/`), (3) **false retention-cliff claims** (ATCSCC retains `2020-07-01+`, IEM retains METAR/TAF since `1996`, `adsb.lol` publishes `globe_history`), and (4) **`nasstatus.faa.gov/api/airport-events`** (structured JSON w/ UUIDs + `advisoryUrl`). Full post-mortem in [DEEP_DIVE.md](../DEEP_DIVE.md).
- **Methodological Rigor in Evaluation:** Caught and fixed 5 real causal flaws in `calibrate_bts.py` (destination arrival-time alignment, `skyc2..4` IFR ceilings, `WeatherDelay` vs `NASDelay` conflation, `LateAircraftDelay` labeling, zero-hour `p10` bias) and prevented apples-to-apples misuse of BTS departures in `AdsbLolTrafficClient`.
- **Cryptographic & Legal Discipline:** Closed stripped-`brief` `v3` verification bypass, bound `signer_key_id`, required explicit signing key & internal archive token in `prod`, gated OpenSky REST (`DISABLED_LICENSE_REQUIRED`), and explicitly documented FreeTSA's non-QTSP status under EU eIDAS Art. 41.1.
- **Honest Remaining Gaps:** Multi-week archive accumulation, live `gpt-6-luna` eval execution (`live-eval.yml` secret), and real-notice corpus expansion.

## 2. To a Venture Investor / ClaimTech Buyer (Aim B)

- **Unflattering Reality:** Consumer trackers/claim-letter tools (`flighttruth.com`, Flighty `4M+` users, AirHelp `~$100–200M` est. rev / `~$360M` secondary val, Apple/Google Wallet) and B2B incumbents (Cirium/OAG, Blink Parametric `~£3M` ARR) leave zero room for a solo LLM wrapper.
- **Only Defensible Option Value:** Accumulating, license-clean, per-slot notarized `FAA NAS XML` + `airport-events` JSON + active `NOAA SIGMET` polygons paired with empirically calibrated false-clear rates — zero AeroAPI redistribution dependency and zero OpenSky ToS risk.
- **Status:** UI/B2B expansion **frozen** pending `>=2/5` operator interviews showing concrete friction.

## 3. To Disrupted Travelers & Public-Interest Observers (Aim C)

- **Immediate Anti-Harm Improvements:** Fixed `skyc2..4` IFR ceiling misses, fixed non-EU inbound EC 261/2004 misclassification, fixed compound `ATC`/`WEATHER` + rotation excuses, excluded `>10,000 ft` cruise overflights from `adsb.lol` counts, and closed stripped-`brief` tampering on `v3` receipts.
- **Status:** Public archive workflow ready for continuous GitHub Releases; `0/10` traveler interviews completed.
