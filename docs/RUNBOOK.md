# Operations Runbook

## 1. Local Demo vs. Live Telemetry Modes

The default `APP_PROFILE=demo` runs deterministic fixtures (`UAL123`, `DAL777`, `BA178`) without external provider keys.
Frontend (`:80`), Edge (`flightdata-service :8080`), Prometheus (`:9090`), Grafana (`:3000`), and Zipkin (`:9411`) bind strictly to `127.0.0.1` in `docker-compose.yml`. Default local Grafana login is `admin` / `admin`; override `GRAFANA_ADMIN_PASSWORD` in `.env` before shared use.

In `APP_PROFILE=prod`, `AviationWeatherClient` calls `aviationweather.gov/api/data/metar` and `FaaNasStatusClient` calls `nasstatus.faa.gov/api/airport-status-information` with custom `User-Agent`, strict timeouts, and `CACHE_STALE_FALLBACK` (`flight-candidates-stale`) when providers degrade. Never deploy this local Compose setup publicly as-is (no TLS, auth, or encrypted storage).

## 2. Common Troubleshooting Checks

```powershell
docker compose ps
docker compose logs --tail 200 flightdata-service llm-summary-service
```

- **`503 Service Unavailable` from Edge:** Either Redis token-bucket limiting is unreachable (`EdgeRateLimitFilter` fails closed) or FlightAware/circuit-breaker failed with no cached stale snapshot in `flight-candidates-stale`. Check Redis health first (`docker compose exec redis redis-cli ping`).
- **Missing `/evidence/{faFlightId}` (`404`) or stalled UI brief:** Verify Kafka broker + `llm-summary-service` consumer logs (`read_committed`) and inspect `flight-data-events.DLT` for permanent `4xx` OpenAI failures (`OpenAIProviderException`).
- **Rising `llm_grounding_rejections_total` in Prometheus/Grafana:** OpenAI returned ungrounded airports, foreign flight numbers, forbidden legal guarantees, contradicted clear-weather claims, or injected strings. `ClaimGrounderVerifier` intentionally rejected them and persisted `FALLBACK_DETERMINISTIC`.
