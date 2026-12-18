# Local Service Inventory & Operations Reference

*Synchronized with FlightTruth v2 (Option T1 + Scheduled Archive + Ed25519 Provenance).*

## Active Runtime & Infrastructure Topology

- **Edge, Fusion & Direct Audit Service (`flightdata-service`, Port `8080`):** Stateless HTTP API, Redis Lua rate limiting (`100` flight/provenance, `5` summary/direct-audit burst, fail-closed `503`), `EdgeSecurityConfig`, FlightAware AeroAPI / demo fixtures, time-windowed `AviationWeatherClient` (NOAA METAR JSON, `15m` cache), commercial-filtered `FaaNasStatusClient` (FAA NAS XML, `5m` cache), `TelemetryArchiveService` (5m scheduled NAS archival in prod), `ProvenanceEdgeController` (`/audit/direct`, `/provenance/*`), Kafka producer (`flight-data-events`), and HTTP/SSE proxy.
- **Provenance, Archive & Verification Worker (`llm-summary-service`, Port `8082`):** Transactional Kafka consumer (`read_committed`, `.DLT` recovery), `DisruptionRuleEngine` v2 (`AirportCatalog`), strict `json_schema` `OpenAIClient`, `ClaimGrounderVerifier` v2, `CanonicalJsonHasher` (`SHA-256`), `EvidenceSigner` (`Ed25519`), `NasArchiveService`, PostgreSQL (`flight_summaries`, append-only `evidence_snapshots`, `nas_archive_snapshots`), and SSE `EvidenceStreamRegistry`.
- **Shared Domain Library (`services/shared-contracts`):** `AirportCatalog` (8,818 airports) + canonical Jackson DTOs.
- **Data & Observability Backing Services:** Frontend Nginx (`80`), PostgreSQL (`5432`), Redis (`6379`, `noeviction`), Kafka + Zookeeper (`9092`/`29092`), Prometheus (`9090`), Grafana (`3000`), Zipkin (`9411`).
