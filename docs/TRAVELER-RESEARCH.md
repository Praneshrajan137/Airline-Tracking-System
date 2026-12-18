# External Domain Research & Validation Ledger

*Updated: 2026-12-18 (verified against dated primary sources and live FAA/NOAA endpoints).*

| Signal / Comparator | Dated Primary Fact (2025–2026 Sources) | Strategic Implication for FlightTruth v2 |
| :--- | :--- | :--- |
| **Apple iOS 26 & Android 16** | Apple Wallet Live Activities and Google Wallet / Android 16 Live Updates surface gate/ETA status natively on lock screens. | Consumer status trackers have zero moat; value shifts to disruption proof & refund decision alerts. |
| **US DOT Automatic Refund vs. Delay Compensation** | Proposed DOT cash delay compensation ANPRM was **withdrawn** under 2025/2026 deregulatory orders (`federalregister.gov`). However, the **Automatic Refund Rule** remains law: cash refunds apply on cancellations or `>=3h` domestic / `>=6h` intl delays **only if the passenger declines rebooking/credits** (`transportation.gov`). | Surfacing a clear **Gate Decision Alert** before a passenger taps "Accept Rebooking" delivers immediate, tangible financial protection. |
| **EU261 Reform (2026)** | Regulation (EU) `2026/2202` preserved the **3-hour** delay threshold (`€250 / €400 / €600`, applying `Oct 23, 2027`) with 30-day carrier response deadlines (`europa.eu`). | Full 8,818-airport `AirportCatalog` unlocks accurate EU/UK/EEA/CH distance tiers across Europe instead of 18 hardcoded airports. |
| **FlightAware AeroAPI Licensing** | Personal (`$5/mo` non-commercial only), Standard (`$100/mo` B2C + internal only — **no B2B redistribution**), Premium (`$1,000/mo` required for B2B redistribution). | B2B ClaimTech/TMC wedge must **not** depend on reselling AeroAPI; `$0`-key Direct Open-Telemetry Audit (`POST /api/v1/audit/direct`) keeps telemetry margins near zero. |
| **NOAA AviationWeather & FAA NAS Live Empirical Findings (`2026-12-18`)** | Live `aviationweather.gov/api/data/metar` (`100 req/min` hard limit, `30-day` retention, global ICAO coverage including `EGLL`) supports `hours=` windows. Live `nasstatus.faa.gov/api/airport-status-information` (`09:18:19 GMT 2026-12-18`) emits standing GA/VTOL/diversion NOTAMs for `LAX`, `HNL`, `SAN`, `FLL`, `LAS` inside `<Airport_Closure_List>`. | Requires `15m`/`5m` caching, historical `hours=` window matching, standing GA/VTOL NOTAM filtering, and continuous NAS archival before transient advisories vanish. |
| **AirHelp & Blink Parametric** | Flighty (`$59.99/yr`) owns pre-departure inbound tracking; Blink Parametric handles automated parametric triggers; AirHelp relies on post-hoc weather/ATC verification against extraordinary-circumstances claims. | FlightTruth v2 targets contemporaneous signed weather/ATC corroboration + airline-excuse auditing. |

## Field Validation Protocol (Next Human Step)

Code and secondary research **never prove demand**. See [NORTH-STAR.md](NORTH-STAR.md) Section 3 for the non-opinion behavioral interview scripts (Track 1: Disrupted Travelers; Track 2: B2B ClaimTech / Travel Ops).
