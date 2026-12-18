# Local deployment guide

This guide describes the reproducible local Docker Compose stack (`demo` fixtures by default; `prod` live opt-in). It is not a public multi-tenant deployment recipe.

## Requirements

- Docker Desktop (Linux container engine) with Docker Compose v2
- Practical starting allocation: ~8 GB Docker memory limit (estimate, reduced vs. prior 4-JVM topology after removing Eureka and the separate gateway JVM)

## Start Demo Stack

```powershell
if (!(Test-Path .env)) { Copy-Item env.example .env } else { Write-Host ".env already exists; keeping it." }
.\scripts\deploy.ps1
docker compose ps
```

`scripts\deploy.ps1` forces `APP_PROFILE=demo`, validates Compose syntax, and starts the stack on loopback (`http://localhost`). Validate endpoints with `pwsh -File scripts/validate-demo.ps1`.

## Opt-In Live Telemetry Mode (`APP_PROFILE=prod`)

Set `APP_PROFILE=prod` alongside `FLIGHTAWARE_API_KEY`, `OPENAI_API_KEY`, and a strong `POSTGRES_PASSWORD` via a secure secret source (never commit `.env`). Note that NOAA METAR (`aviationweather.gov`) and FAA NAS (`nasstatus.faa.gov`) are public federal feeds subject to fair-use rate limits (`User-Agent` configured in `application.yml`). For persistent archival and receipt verification across restarts in `prod`, keep `TELEMETRY_ARCHIVE_ENABLED=true` (`TELEMETRY_ARCHIVE_INTERVAL_MS=300000`) and configure a persistent PKCS#8 Ed25519 private key via `EVIDENCE_SIGNING_PRIVATE_KEY_B64`. Verify FlightAware/OpenAI licensing, spending caps, TLS termination, trusted proxy headers, and secret storage before any non-local exposure.

## Stop

```powershell
docker compose down
```

Use `docker compose down -v` only if you want to wipe Postgres, Redis, Kafka, and monitoring volumes. See [docs/RUNBOOK.md](docs/RUNBOOK.md) for diagnostics.
