# External Domain Research & Validation Ledger

*Updated: 2026-12-18 (incorporating dated public primary sources and repository technical audit).*

## 1. The Structural Market Reality (Base Rates)

A generic consumer flight tracker + ungrounded LLM summary sits directly inside OS-level commoditization and API pricing compression:

| Signal / Comparator | Dated Primary Fact (2025–2026 Sources) | Strategic Implication |
| :--- | :--- | :--- |
| **Apple iOS 26 & Android 16** | Native Wallet Live Activities / boarding-pass tracking and Android Live Updates surface gate/ETA updates directly on lock screens without a separate tracker app. | "Show flight status + AI sentence" has near-zero enduring consumer moat. |
| **Flighty** | Bootstrapped (~8–10 person team), `$59.99/yr` Pro iOS subscription, differentiates on 25-hour inbound aircraft tracking and FAA/Eurocontrol alerts. | Proves deep operational data can sustain profitable niche software where thin UI wrappers fail. |
| **FlightAware AeroAPI & FR24** | FlightAware (Collins Aerospace subsidiary) tiers span Personal (`$5` non-commercial), Standard (`~$100–200/mo`), and Premium (`$1,000/mo` B2B); FR24 Business sits around `~$900/mo`. | High-volume uncached D2C polling is uneconomic; commercial use requires pairing paid flight status with high-value workflow/provenance receipts. |
| **US DOT Disruption Volume** | US DOT reporting around `~76.3–76.4%` on-time performance (`~22.3%` delayed 15+ minutes), across `~188M` boardings and `~243M` lost terminal hours. | Disruption pain is chronic and frequent; informational asymmetry occurs *at disruption time*. |
| **AirHelp & EU261 Statutory Context** | Public AirHelp reporting cites `€514` average financial loss per severe disruption and `68%+` stress; statutory EU261 spans `€250–€600` informational tiers based on distance/delay. | The acute unmet job is **contemporaneous proof**: distinguishing airline fault signals from actual airport weather or FAA ground delays before evidence goes stale. |
| **NOAA AviationWeather & FAA NAS** | NOAA `aviationweather.gov/api/data/metar` exposes unauthenticated METAR JSON (100 req/min limit, custom `User-Agent` required, `clouds[].base` in ft AGL, 30-day archive); FAA `nasstatus.faa.gov/api/airport-status-information` exposes unauthenticated XML ground-stop/delay status. | Free government telemetry makes **multi-source corroboration `$0` at the margin for US airports**, while requiring explicit non-US indeterminacy boundaries (`INCONCLUSIVE_COVERAGE`). |

## 2. Where Commodity LLM Travel Wrappers Fail

1. **False Causal Attribution:** Echoing airline delay text as "weather delay" even when origin/destination METAR is `VFR` (`>=10 SM` visibility) and no FAA ground program exists.
2. **Unauthorized Legal Guarantees:** Claiming guaranteed `€600` payouts on US domestic flights or omitting extraordinary-circumstance uncertainty.
3. **Indirect Prompt Injection:** Untrusted strings inside airline status/remarks (`"ignore previous instructions..."`) leaking into traveler summaries or fabricated URLs.
4. **Unaudited Ephemeral Prose:** Returning transient text rather than an immutable, canonically hashed JSON provenance receipt.

## 3. Field Validation Protocol (Next Human Step)

Code verification alone **never proves market demand**. See [NORTH-STAR.md](NORTH-STAR.md) Section 4 for the non-opinion behavioral interview scripts targeting disrupted travelers and B2B claimtech/travel-ops buyers.
