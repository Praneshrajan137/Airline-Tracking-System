# FlightTruth — North Star & Living Judgment Ledger

*(Maintained under Section 6: "Leave it wiser" — keep this file where the next engineer, founder, or hiring committee looks first.)*

---

## 1. One-Page North Star

- **Purpose (Why it exists):** When a flight is delayed, diverted, or canceled, travelers and travel operators hit an information asymmetry: airlines cite vague operational or weather excuses, lock-screen trackers merely mirror airline ETA feeds, and commodity AI chatbots invent plausible reasons or false compensation promises. FlightTruth exists to turn live, public aviation telemetry into **verifiable, tamper-evident disruption provenance** (`SHA-256` evidence receipts) paired with a **fail-closed AI claim verifier**.
- **Mission (What it does, and for whom):** For disrupted travelers (and downstream travel-ops / claim-verification teams), FlightTruth cross-checks flight status against free US federal aviation telemetry (**NOAA AviationWeather METAR** surface weather and **FAA NAS Status** Ground Stops / Ground Delay Programs), evaluates deterministic EU261/UK261 & US DOT informational eligibility signals (emitting `INCONCLUSIVE_COVERAGE` whenever telemetry falls outside US airspace), stores a canonical `SHA-256` evidence snapshot in PostgreSQL, and constrains every LLM summary claim to explicit evidence IDs—rejecting hallucinated airports, fabricated payouts, contradicted weather causes, or untrusted-telemetry prompt injections.
- **Vision (What changes if it succeeds):** A traveler staring at a departure board—or a claim analyst auditing disrupted PNRs—no longer relies on memory or plausible-sounding chatbot prose. They download a timestamped, canonically hashed, open-telemetry provenance artifact showing honestly what is established, what is contradicted by clear local skies and absent FAA ground programs, and what cannot be established from current feeds.
- **Values it will not trade away:**
  1. **Honesty over coverage theater:** Non-US/partial telemetry emits `INCONCLUSIVE_COVERAGE`; never fabricate certainty beyond sensor coverage.
  2. **Fail-closed safety:** If LLM grounding fails any deterministic invariant, `ClaimGrounderVerifier` increments `llm_grounding_rejections`, rejects the completion, and falls back deterministically—preventing ungrounded legal guarantees or hallucinated airports from reaching users.
  3. **Edge resilience over fake precision:** Client rate limiting fails closed (`503`) if Redis fails, stale-cache fallback (`CACHE_STALE_FALLBACK`) is explicitly labeled as stale rather than live, and demo fixtures always announce themselves.
  4. **Zero unearned claims:** Target SLOs, unit tests, mocked E2E gates, and live third-party provider runs are strictly separated.

---

## 2. Why This Destination Serves All Three Aims (and Beats Platform Commoditization)

- **Why OpenAI / Anthropic / OS Lock Screen Updates Cannot Simply Replace This:** Apple iOS 26 Wallet Live Activities and Android 16 Live Updates commoditize gate changes and ETA countdowns. Generic LLM wrappers summarize single-feed airline text and routinely hallucinate weather excuses or compensation entitlements. What endures as frontier models improve is the **unsexy depth**: canonical multi-source telemetry fusion, cryptographic timestamped snapshots collected *at disruption time* (before transient METAR/NAS context expires), explicit jurisdictional indeterminacy rules, and deterministic verification invariants wrapped around the model.
- **Aim A — Frontier AI / Staff Backend Signal:** Replaces tutorial microservices (redundant Eureka + separate Gateway JVM + dead auth scaffolding + copied DTOs) with a **two-service event architecture + `shared-contracts` library**, bounded `AviationWeatherClient` + `FaaNasStatusClient`, canonical key-sorted JSON `SHA-256` hashing, `DisruptionRuleEngine`, SSE streaming, and a **15-scenario adversarial grounding & prompt-injection eval harness** (`AdversarialGroundingEvalTest`: 1 valid grounded brief + 14 adversarial/wiremock trap assertions).
- **Aim B — Venture Wedge:** Starts with open US government telemetry (`$0` incremental weather/NAS feed cost) alongside optional flight position APIs, targets the wedge where consumers and boutique corporate TMCs/claimtech firms face `$900–$1,000/mo` B2B tracking APIs + manual METAR/FAA cross-checking, and establishes a provenance layer for parametric delay insurance and automated EU261/DOT dispute workflows.
- **Aim C — Human Impact:** Targeted directly at chronic disruption friction (~76.3–76.4% US DOT on-time performance, ~22.3% delayed 15+ min across ~188M boardings and ~243M lost terminal hours) and `€514` average disruption loss / `68%+` high stress reported in public AirHelp research—without harming travelers via false legal promises.

---

## 3. Six-Judge Challenge & Falsifiers

| Judge | Toughest Objection | Current Defense & What Would Prove Us Wrong (Falsifier) |
| :--- | :--- | :--- |
| **Frontier Hiring Committee** | "Just another Spring Boot + OpenAI toy?" | Live multi-source ingestion + fail-closed verifier + adversarial prompt-injection eval + repaired Compose/Kafka DLT topology + honest telemetry limits. **Falsifier:** Any Staff reviewer finds hidden mocks passed off as live results or unverified LLM outputs bypassing `ClaimGrounderVerifier`. |
| **Disrupted Traveler** | "Flighty/Google already gives me push alerts—why open another site at midnight in Terminal B?" | Travelers don't need another ETA push—they lack contemporaneous proof of clear skies / no FAA ground programs when an airline blames weather. **Falsifier:** Interviews show <2 of 10 recently disrupted travelers ever tried or cared to dispute/claim/understand airline blame after the flight landed. |
| **Venture Investor / Acquirer** | "What's the business model if FlightAware AeroAPI charges $100–$1,000/mo commercial and travel margins are thin?" | Provenance-as-a-service for B2B claimtech / TMCs / parametric insurers whose analysts already cross-check METAR + ATC delays, where `$0` federal feeds cover the corroboration layer. **Falsifier:** 0 of 5 B2B travel-ops / claimtech operators confirm manual weather/ATC corroboration costs meaningful analyst time or care about signed provenance receipts. |
| **Rival (Flighty / AirHelp)** | "Flighty already monitors FAA delays; AirHelp already files claims." | Flighty is a `$59.99/yr` iOS consumer app without open tamper-evident `SHA-256` evidence bundles; AirHelp works post-hoc on contingency rather than emitting verifiable receipts at disruption time. **Falsifier:** AirHelp opens an instant free verification API or Flighty ships cryptographic METAR/NAS dispute exports. |
| **Who Could Be Harmed** | "User relies on an EU261 signal, spends money/time on a doomed claim, or mistakes AI text for legal counsel." | Every UI panel and `RuleEvaluation` labels signals informational-only, non-EU origins without EU/UK coverage boundaries emit conservative signals, partial US coverage emits `INCONCLUSIVE_COVERAGE`, and `ClaimGrounderVerifier` blocks `"guaranteed payout"` phrasing. **Falsifier:** Any tested output implies binding legal entitlement. |
| **Pranesh in 5 Years** | "Did this deepen your taste in verifiable AI systems, or trap you maintaining airline scraping?" | Focusing on provenance, determinism, and bounded AI verification builds durable systems craftsmanship across *any* high-stakes domain (finance, healthcare, ops). **Falsifier:** Spending months chasing FlightAware licensing quirks instead of shipping verifiable provenance benchmarks or user discovery. |

---

## 4. Behavioral Validation Kit (Questions Only You Can Ask Real People)

*Never ask opinion/hypothetical questions ("Would you use this?" / "How much would you pay?"). Ask strictly about concrete **past behavior**:*

### Track 1 — Disrupted Travelers (Target: 8–10 people delayed >=2h or canceled in last 6 months)
1. *"Walk me through the exact 24 hours after your last >=2-hour flight delay or cancellation—what apps did you open, and what did the airline tell you caused it?"*
2. *"Did you screenshot or save anything at the gate (board photo, weather, app screen)? If yes, show me where it sits now and what you actually did with it."*
3. *"Have you ever filed for an EU261/UK261 payout, DOT refund, or credit-card trip delay claim? Where did that process stall, get rejected, or require paperwork you no longer had?"*
4. *"How much time or money did that disruption cost you out of pocket, and what did you try first to recover it?"*

**Stop / Pivot Trigger:** If >=7 of 10 took zero action even on delays >3h and had zero interest in knowing whether airline weather blame matched FAA/METAR records, pivot away from standalone D2C consumer UI directly to B2B claimtech/TMC workflows (`Track 2`).

### Track 2 — B2B Travel Ops / ClaimTech / Parametric Insurers (Target: 5 operators/engineers)
1. *"Show me the last disputed flight delay claim your team reviewed—which data sources did an analyst or pipeline open to verify whether airport weather or ATC ground delays actually existed at departure time?"*
2. *"How many minutes or API dollars per claim does corroborating extraordinary-circumstances vs. airline fault cost today?"*
3. *"When airlines reject a batch of claims citing air traffic control or weather, how do you currently challenge or audit that assertion after transient METAR/NAS windows age out?"*
4. *"Show me a case where an automated LLM/triage tool hallucinated an airport, delay cause, or eligibility tier in production—what broke and what guardrails do you rely on now?"*
