# Frontier Differentiation & Anti-Commoditization Analysis

## The Core Test
> *If OpenAI, Anthropic, Apple, or Google ships generic flight status lookup + a smart LLM wrapper for free tomorrow, what still requires this codebase to exist?*

## What Gets Commoditized Immediately
1. Translating AeroAPI JSON into a 2-sentence status paragraph (`"UAL123 from ORD to SFO is delayed 45 minutes"`).
2. Lock-screen gate/ETA countdowns (Apple Wallet Live Activities in iOS 26; Android 16 Live Updates).
3. Generic Spring Cloud Gateway + Eureka boilerplate around two microservices.

## What Endures (and Gets Stronger as Frontier Models Improve)
1. **Multi-Source Open Telemetry Corroboration:** Cross-checking airline-reported delay minutes against **independent US federal sensors** (`NOAA AviationWeather` METAR surface flight categories + `FAA NAS Status` ground stops/programs) at the moment the disruption occurs.
2. **Deterministic Statutory-Signal Classification with Explicit Ignorance:** Modeling *when the system cannot know* (`INCONCLUSIVE_COVERAGE` when non-US airspace lacks FAA NAS coverage or when METAR failed) alongside deterministic EU261/UK261 & US DOT informational heuristics. Stronger models still require explicit jurisdictional bounds to prevent overclaiming.
3. **Cryptographic Provenance (`SHA-256` `EvidenceSnapshot`):** Key-sorted canonical serialization producing deterministic 64-char hex digests stored in PostgreSQL and exported as downloadable JSON receipts (`EvidenceReceipt`).
4. **Fail-Closed Verification Harness (`ClaimGrounderVerifier` + `AdversarialGroundingEvalTest`):** Better models act as drop-in candidate generators inside a deterministic verifier checking every claim's citations (`EV-FLT`, `EV-WX-ORIG`, `EV-WX-DEST`, `EV-NAS`, `EV-RULE`), airports, flight IDs, legal disclaimers, weather consistency, and untrusted-telemetry injection resistance.
