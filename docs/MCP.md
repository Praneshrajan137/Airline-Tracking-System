# Local Service Inventory & Operations Reference

*Synchronized with Option T1 consolidation (`shared-contracts` + two runtime services).*

## Active Runtime & Infrastructure Topology

- **Edge & Telemetry Service (`flightdata-service`, Port `8080`):** Stateless HTTP API, Redis Lua rate limiting (`100` flight / `5` summary & evidence burst, fail-closed `503`), `EdgeSecurityConfig`, FlightAware AeroAPI / demo fixtures, `AviationWeatherClient` (NOAA METAR JSON), `FaaNasStatusClient` (FAA NAS XML), Redis caching (`flight-candidates` 5m, `flight-candidates-stale` 60m), Kafka producer (`flight-data-events`), and HTTP/SSE proxy to `llm-summary-service`.
- **Provenance & Verification Worker (`llm-summary-service`, Port `8082`):** Kafka consumer (`read_committed`, `.DLT` dead-letter recovery), `DisruptionRuleEngine`, `CanonicalJsonHasher` (`SHA-256`), `OpenAIClient` + fail-closed `ClaimGrounderVerifier` (`llm_grounding_rejections` metric), PostgreSQL (`flight_summaries`, `evidence_snapshots`), and SSE `EvidenceStreamRegistry`.
- **Shared Domain Library (`services/shared-contracts`):** Canonical Jackson-annotated DTOs shared identically across backend services and integration tests.
- **Data & Observability Backing Services:** Frontend Nginx (`80`), PostgreSQL (`5432` internal), Redis (`6379` internal, `noeviction`), Kafka + Zookeeper (`9092` internal, `29092` loopback on E2E), Prometheus (`9090`), Grafana (`3000`), Zipkin (`9411`).

Removed legacy bloat: `service-registry` (`8761` Eureka), `api-gateway` (`8080` proxy JVM), duplicate DTO packages, and inactive `Auth*` / `User*` / `useAuth.ts` scaffolding.
