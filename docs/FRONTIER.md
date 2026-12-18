# Frontier Differentiation & Anti-Commoditization Analysis — FlightTruth v2

## The Core Test
> *If OpenAI, Anthropic, Apple, or Google ships generic flight status lookup + a smart LLM wrapper for free tomorrow, what still requires this codebase to exist?*

## What Gets Commoditized Immediately
1. Translating AeroAPI JSON into a 2-sentence status update (`"UAL123 is delayed 45 minutes"`).
2. Lock-screen gate/ETA countdowns (Apple Wallet Live Activities in iOS 26; Google Wallet / Android 16 Live Updates).
3. Generic microservice/gateway boilerplate around an LLM API call.

## What Endures (and Gets Stronger as Frontier Models Improve)
1. **Ephemeral Airspace Archival ("Data Only You Collect"):** FAA NAS Status (`nasstatus.faa.gov`) has no public historical API, and NOAA METAR drops after 30 days. Scheduled 5-minute archival of commercial FAA ground programs + time-aligned NOAA METAR windows creates historical disruption evidence that web-search LLMs cannot retrieve after the fact.
2. **Real-World Aviation Signal Hygiene:** Filtering out standing GA/military NOTAMs (e.g., `LAX` transient GA, `HNL` V-22 VTOL, `FLL` diversions) and mapping all 8,818 `AirportCatalog` IATA/ICAO/FAA LID codes solves noisy operational failures that naive trackers and prompts miss.
3. **Cryptographic `Ed25519` Hash-Chained Provenance:** Append-only snapshots signed with JDK 25 `Ed25519` + verifiable via `/api/v1/provenance/verify` and browser WebCrypto.
4. **Hard-Invariant Verifier Around Excuse Auditing (`ClaimGrounderVerifier` v2):** Better frontier models plug directly into strict `json_schema` excuse extraction inside a deterministic numeric, airport-entity, temporal-window, and US DOT/EU261 safety harness measured by a 50-scenario eval benchmark.
