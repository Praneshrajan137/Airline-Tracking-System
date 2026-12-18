# Product Requirements Document — FlightTruth v2 (Time-Aligned Provenance & Excuse Auditing)

## 1. Users Served Today & Next
- **Primary Today (Disrupted Travelers & Cardholders):** Travelers facing delays or cancellations who need (1) to know whether airport weather/ATC actually explains the airline's delay during their exact departure/arrival window, (2) a clear Gate Decision Alert before forfeiting US DOT automatic cash refunds by clicking rebook, and (3) a signed, human-usable Dispute & Credit-Card Trip-Delay Proof Packet (`.md` + `.json`).
- **Secondary Expansion (Venture Wedge):** ClaimTech adjudicators, parametric travel insurers, and corporate TMCs querying open-telemetry corroboration and airline-excuse verification without paying `$1,000/mo` for FlightAware B2B redistribution.

## 2. Core Functional Requirements
1. **Flight Search & Explicit Disambiguation (`GET /api/v1/flight/{ident}/candidates`):** Separates multi-date/leg instances before invoking downstream AI, with `60m` `CACHE_STALE_FALLBACK`.
2. **$0-Key Direct Open-Telemetry Audit (`POST /api/v1/audit/direct`):** Accepts route, schedule/actual window, and optional airline delay message (`airline_notice`) and immediately verifies against live/archived NOAA METAR + FAA NAS XML without requiring paid AeroAPI keys.
3. **Time-Aligned Telemetry & Commercial NOTAM Filtering:** NOAA METAR queries historical `hours=` windows (`15m` cache), selecting worst/closest flight-window observations and falling back to `INCONCLUSIVE_COVERAGE` (`CURRENT_ONLY_CAVEAT`) if current weather lies outside the flight window. FAA NAS (`5m` cache + scheduled PostgreSQL archive) resolves AK/HI/PR/GU FAA LIDs via `AirportCatalog` (8,818 airports) and isolates standing GA/VTOL/diversion NOTAMs (`NON_COMMERCIAL_NOTAM`) from passenger airline disruptions.
4. **Fail-Closed Airline Excuse Auditing & Append-Only `Ed25519` Ledger:** `OpenAIClient` uses strict `json_schema` Structured Outputs; `ClaimGrounderVerifier` v2 enforces numeric, global-airport, temporal, causal, legal, and injection invariants; `EvidenceSigner` signs an append-only hash-chained `EvidenceSnapshot` verifiable via `POST /api/v1/provenance/verify` and browser UI.
5. **Dispute Packet & Broker Recovery:** Frontend exports `<ident>-<faFlightId>-evidence.json` and `flighttruth-dispute-packet-<ident>-<faFlightId>.md`; permanent 4xx OpenAI errors route to `flight-data-events.DLT`.

## 3. Explicit Non-Goals / Boundaries
- Not a reservation system, legal representation, or automated claim filer.
- Never fakes coverage certainty outside US FAA feeds or outside historical METAR windows.
- No user accounts or stored personal PII.
