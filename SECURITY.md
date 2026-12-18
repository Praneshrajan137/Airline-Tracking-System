# Security boundary and known limits

## Intended use

This Compose stack is designed for local execution and CI verification. It binds frontend (`80`), edge `flightdata-service` (`8080`), Prometheus (`9090`), Grafana (`3000`), and Zipkin (`9411`) to `127.0.0.1`. Do not treat this file as a public internet deployment boundary without external TLS, ingress hardening, and threat modeling.

## Authentication, Edge Boundary, and Fail-Closed Controls

- Flight and evidence routes are stateless and public within the loopback edge (`EdgeSecurityConfig` inside `flightdata-service`), requiring no accounts; dead `auth` and local-storage user scaffolding has been deleted and `/api/v1/auth/**` + unlisted paths remain denied (`403`).
- `EdgeRateLimitFilter` enforces a Redis Lua token-bucket keyed on `X-Real-IP` (burst `100` on flight routes, `5` on summary/evidence routes, `1` token/sec) and **fails closed with `503`** if Redis is unreachable (`EdgeSecurityAndRateLimitTest`). Deployments behind external proxies must replace untrusted caller headers at the trusted reverse proxy.
- FaaNasStatusClient parses FAA XML with external entities/DTDs explicitly disabled (XXE-hardened `DocumentBuilderFactory`).
- `ClaimGrounderVerifier` sanitizes untrusted telemetry strings (`<untrusted_telemetry_field>`) before prompt interpolation and fails closed to deterministic claims on any injection leak, ungrounded airport ICAO, foreign flight ident, unsupported Euro payout guarantee, or clear-weather contradiction.

## Provider Keys and Quotas

- Demo mode exits before FlightAware, NOAA, FAA, or OpenAI network calls.
- Redis uses `--maxmemory-policy noeviction` so memory pressure cannot silently evict quota counters (`RateLimitConfig`, `OpenAIRateLimitConfig`). Quota counts protect request frequency, not monthly billing caps—monitor provider accounts directly.

## Gaps Before Public Production

TLS/mTLS across containers, WAF/trusted-proxy validation, secret-manager integration, database backups, authenticated Prometheus scraping, and legal/compliance review remain out of scope for this repository.
