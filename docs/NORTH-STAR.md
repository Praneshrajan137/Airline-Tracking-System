# Open Airspace Archive — North Star (`D3`, `2026-12-18`)

*(Maintained under Section 6: "Leave it wiser." Renamed from `FlightTruth` to clear the live `flighttruth.com` brand conflict.)*

---

## 1. One-Page North Star (Sharpened D3)

- **Purpose (Why it exists):** End silent evidentiary asymmetry in air travel by preserving **genuinely ephemeral, independently timestamped public airspace records** — and stating honestly when public telemetry cannot settle blame.
- **Mission (What it does, and for whom):** Hourly-archive raw `FAA NAS Status` XML, `FAA NAS Airport Events` JSON (+ linked `ATCSCC` advisory bodies), and active `NOAA SIGMET` polygons (plus notarized `ATCSCC` list / bulk `METAR` cross-check mirrors, without pretending IEM lacks METAR/TAF or duplicating `adsb.lol globe_history`) using per-slot hash chains and **FreeTSA RFC 3161 `.tsr`** proofs (`.github/workflows/airspace-archive.yml`); run an arrival-aligned, `skyc1..4`, disaggregated **US DOT/BTS + IEM** causal calibration benchmark (`.github/workflows/bts-backtest.yml`); and maintain a hardened `v3` cryptographic & live-eval verification core while **freezing consumer UI and B2B feature sprawl** until interviews prove demand.
- **Vision (What changes if it succeeds):** Any passenger-rights clinic, journalist, regulator, or ClaimTech adjudicator can verify offline — without trusting our server — what FAA advisories and airspace hazards actually existed at disruption hour, alongside empirically measured false-clear rates.
- **Values It Will Not Trade Away:**
  1. **Zero license shortcuts:** OpenSky REST disabled by default (`DISABLED_LICENSE_REQUIRED`); default live ADS-B uses `adsb.lol` (`ODbL 1.0`); zero AeroAPI B2B redistribution.
  2. **Zero fake or redundant claims:** Debunked the "15–30d ATCSCC/METAR cliff" myths directly (`2020-07-01` ATCSCC & `1996` IEM verified); FreeTSA explicitly flagged non-qualified under EU eIDAS Art. 41.1; live-LLM metrics reported only when executed.
  3. **Zero false blame:** Disaggregated `Weather` / `NAS` / `LateAircraft` matrices, arrival-time destination METARs, `skyc1..4` ceilings, `HISTORICAL_HAZARD_UNAVAILABLE`, `US_FAA_PAST_UNARCHIVED`, and `UNSCORED_NO_AIRPORT_BASELINE`.
  4. **End-to-end cryptographic integrity:** `flighttruth-v3` binds `brief_hash` (rejecting stripped `brief`), validates `signer_key_id`, requires configured signing key & internal archive token in `prod`, and pairs every archive slot with an immutable RFC 3161 `.tsr`.

---

## 2. Six-Judge Challenge & Falsifiers

| Judge | Toughest Objection | Defense & Falsifier |
| :--- | :--- | :--- |
| **Frontier Hiring Committee** | "Architecture theater with zero real data?" | Caught soft-200 FAA `<title>Error</title>`, fixed 404 FreeTSA URL, debunked ATCSCC/METAR cliff myths, fixed `skyc2..4`/arrival BTS bugs, closed stripped-`brief` bypass (`DEEP_DIVE.md`). **Falsifier:** Still 0 archive days / unexecuted BTS / unexecuted live eval after Day 30. |
| **Disrupted Traveler** | "A real competitor (`flighttruth.com`) already writes claim letters." | We do not duplicate `flighttruth.com` or Flighty; UI/B2B sprawl is frozen until field evidence warrants it. **Falsifier:** `<2/10` delayed travelers took any claim/refund action or wanted proof. |
| **Venture Investor / Acquirer** | "Cirium/OAG + Blink exist; FreeTSA has no eIDAS presumption." | Option value only — live notarized `nasstatus` + `airport-events` historical series and empirical error rates precede any B2B API. **Falsifier:** `0/5` ClaimTech/journalist operators care about notarized raw feeds. |
| **Rival (Flighty / AirHelp)** | "4M+ users / ~$150M rev." | Complementary open evidentiary substrate, not a competing consumer tracker or contingency firm. **Falsifier:** FAA ships free historical `nasstatus` + `airport-events` APIs. |
| **Who Could Be Harmed** | "False airline blame or tampered receipts." | Stripped-`brief` closed, `skyc1..4` + arrival alignment fixed, non-EU inbound `NOT_TRIGGERED`, explicit eIDAS non-QTSP disclaimer. **Falsifier TRIGGERED (partially) `2026-12-18`:** Real July 2026 BTS run (`n=21,364`) measured **`49.4%`** false-clear on `Weather+NAS` and **`13.9%`** on `Clean Weather vs Carrier-only` (`2.3%` on `Extreme Weather only`) — proving terminal METAR alone must NEVER be framed as definitive blame without ATCSCC/SIGMET/tail history. |
| **Pranesh in 5 Years** | "Am I maintaining dead scrapers?" | Public-repo GitHub Actions cost `$0`, `<=2h/mo` maintenance target. **Falsifier:** `>2h/wk` manual ops with zero external pull at Day 60. |

---

## 3. Behavioral Validation Kit (Questions Only You Can Ask Real People)

### Track 1 — Disrupted Travelers (Target: 8–10 delayed >=3h or cancelled in last 6 months)
1. *"Walk me through the last flight where you waited >=3 hours or got cancelled — what message did the airline show, and what did you tap/accept in the first hour?"*
2. *"Did you try for a DOT refund, EU261 payout, or credit-card trip-delay claim? Show me (redacted) where it stalled or got denied."*
3. *"What evidence did you actually save that day, and what did you wish you had kept?"*

### Track 2 — ClaimTech / Journalists / Parametric Insurers (Target: 5 operators/engineers)
1. *"Show me your last 'extraordinary circumstances' dispute — which exact feed settled it, and what did you pay/wait for it?"*
2. *"How do you prove today that an FAA ground stop or airport event existed — or did NOT exist — at hour X six months ago?"*
3. *"If you stopped using Cirium/OAG for 10% of cases, what would make an independent archived feed admissible in your workflow?"*

**Stop / Pivot Trigger:** If `>=7/10` travelers took zero claim/refund action *and* `0/5` operators care about notarized raw NAS/event archives, keep this strictly as an Aim A open-data + systems benchmark repository.
