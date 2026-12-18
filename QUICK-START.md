# Quick start

This default local configuration uses deterministic flight and telemetry fixtures and does not call paid FlightAware or OpenAI APIs.

1. Install Docker Desktop with Compose (Linux containers).
2. From the repository root (`airline-tracker-system`):

   ```powershell
   if (!(Test-Path .env)) { Copy-Item env.example .env } else { Write-Host ".env already exists; keeping it." }
   .\scripts\deploy.ps1
   ```

3. Wait for Compose health checks, then run `pwsh -File scripts/validate-demo.ps1`.
4. Open [http://localhost](http://localhost).
5. Try these fixture paths:
   - `UAL123`: multi-instance flight selection before queuing evidence generation.
   - `DAL777`: 210-minute clear-sky US domestic delay (`LOCAL_WX_CLEAR_NO_NAS`), informational DOT signal, and `.json` `SHA-256` Evidence Receipt export.
   - `BA178`: international non-US origin showing explicit `INCONCLUSIVE_COVERAGE` boundaries.

Frontend (`:80`), edge API (`flightdata-service :8080`), Prometheus (`:9090`), Grafana (`:3000`), and Zipkin (`:9411`) bind to loopback only. Live third-party provider behavior and traveler demand outside mocked tests require explicit live configuration and human validation.
