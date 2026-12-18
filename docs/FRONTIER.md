# Frontier Differentiation & Anti-Commoditization Analysis — Open Airspace Archive (`D3`, `2026-12-18`)

## The Core Test
> *If OpenAI, Anthropic, Apple, or Google ships generic flight status lookup + a smart LLM wrapper for free tomorrow, what still requires this codebase to exist?*

## What Gets Commoditized Immediately (Frozen in D3)
1. Translating flight status JSON into a 2-sentence summary.
2. Lock-screen gate/ETA countdowns (Apple iOS 26 / Android 16 Wallet).
3. Consumer claim-letter UIs (already shipped free by `flighttruth.com` and easily matched by ChatGPT/Claude web search).
4. Re-archiving data already retained free elsewhere (NOAA METAR/TAF since 1996 on IEM; `adsb.lol globe_history` daily ODbL 1.0 releases; `ATCSCC` web DB retained back to `2020-07-01+`; `BTS` since 1987).

## What Actually Endures (and Grows Stronger as AI Improves)
1. **Genuinely Ephemeral Operational Snapshots:** Raw `FAA NAS Status` XML, structured `FAA NAS Airport Events` JSON (UUIDs + `advisoryUrl`s), live `NOAA SIGMET` JSON polygons, and disruption-time airline excuses — notarized per-slot with FreeTSA RFC 3161 `.tsr` proofs (non-qualified under eIDAS Art. 41.1).
2. **Causal, Un-Gamed Empirical Ground-Truth Benchmark:** Arrival-aligned, `skyc1..4`, disaggregated `Weather` / `NAS` / `LateAircraft` evaluation against US DOT/BTS delay causes, paired with transparent failure post-mortems (`DEEP_DIVE.md`).
3. **Deterministic Fail-Closed Verification Primitives:** `flighttruth-v3` Ed25519 envelope binding `evidence_hash` + `brief_hash` (rejecting stripped `brief` and mismatched `signer_key_id`), strict `json_schema` excuse extraction, and manual `gpt-6-luna` live-LLM eval (`live-eval.yml`).
