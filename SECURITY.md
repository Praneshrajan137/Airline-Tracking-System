# Security boundary and known limits

## Intended use

This Compose stack is designed for local execution and CI verification. It binds frontend (`80`), edge `flightdata-service` (`8080`), Prometheus (`9090`), Grafana (`3000`), and Zipkin (`9411`) to `127.0.0.1`. Do not treat this file as a public internet deployment boundary without external TLS, ingress hardening, and threat modeling.

## Authentication, Edge Boundary, and Fail-Closed Controls

- Flight and evidence routes (`GET /api/v1/flight/**`, `POST /api/v1/audit/direct`, `GET /api/v1/provenance/public-key`, `POST /api/v1/provenance/verify`) are stateless and public within the loopback edge (`EdgeSecurityConfig` inside `flightdata-service`), requiring no accounts; dead `auth` and local-storage user scaffolding has been deleted and `/api/v1/auth/**` + unlisted paths remain denied (`403`).
- `EdgeRateLimitFilter` enforces a Redis Lua token-bucket keyed on `X-Real-IP` (burst `100` on flight routes, `5` on summary/evidence/audit routes, `1` token/sec) and **fails closed with `503`** if Redis is unreachable (`EdgeSecurityAndRateLimitTest`). Deployments behind external proxies must replace untrusted caller headers at the trusted reverse proxy.
- `FaaNasStatusClient` parses FAA XML with external entities/DTDs explicitly disabled (XXE-hardened `DocumentBuilderFactory`).
- `ClaimGrounderVerifier` sanitizes untrusted telemetry strings and user/airline notice text inside `<untrusted_telemetry_field>` and `<untrusted_airline_notice>` boundaries before prompt interpolation, and fails closed to deterministic claims on any injection leak, URL/phishing marker, ungrounded airport code (`AirportCatalog`), foreign flight ident, unsupported payout guarantee, numeric invariant mismatch, or clear-weather contradiction.
- `EvidenceSigner` signs canonical sorted-key SHA-256 hash-chained `EvidenceReceipt` envelopes using JDK `Ed25519` (`EVIDENCE_SIGNING_PRIVATE_KEY_B64`; ephemeral per-process keypair generated if unset). Verify receipts offline or via `POST /api/v1/provenance/verify`, and configure `EVIDENCE_SIGNING_PRIVATE_KEY_B64` via a secret manager before relying on cross-restart verification.

## Provider Keys and Quotas

- Demo mode exits before FlightAware, NOAA, FAA, or OpenAI network calls.
- Redis uses `--maxmemory-policy noeviction` so memory pressure cannot silently evict quota counters (`RateLimitConfig`, `OpenAIRateLimitConfig`). Quota counts protect request frequency, not monthly billing caps—monitor provider accounts directly.

## Gaps Before Public Production

TLS/mTLS across containers, WAF/trusted-proxy validation, secret-manager integration, database backups, authenticated Prometheus scraping, and legal/compliance review remain out of scope for this repository.
