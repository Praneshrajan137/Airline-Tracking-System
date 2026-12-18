# Provider Cost, Data Licensing & Scope Status (v4)

*Updated: 2026-12-18 (replacing legacy academic-only note with exact dated 2026 licensing constraints).*

No live paid requests were executed during this session. Before enabling live mode (`APP_PROFILE=prod`), verify the account's current terms, entitlements, and budget alerts directly.

| Provider / Dataset | Commercial / Operational Reuse | Cost (2026 Reference) | Repo Default & Compliance Note |
| :--- | :--- | :--- | :--- |
| **FAA NAS Status XML (`nasstatus.faa.gov`)** | US Gov Public Domain | `$0` | Enabled; raw XML archival built in `scripts/archive_airspace.py`. |
| **FAA ATCSCC Advisories (`fly.faa.gov`)** | US Gov Public Domain (14–15d rolling web retention) | `$0` | Archival built in `scripts/archive_airspace.py`. |
| **NOAA AviationWeather (`METAR`/`TAF`/`SIGMET`)** | US Gov Public Domain (30d METAR, 0d TAF/SIGMET history) | `$0` (100 req/min limit) | Enabled (`15m` cache; refuses live TAF/SIGMET on `>6h` past flights). |
| **Iowa Environmental Mesonet (IEM ASOS/METAR)** | Permitted (free commercial/academic) | `$0` | Used by `evals/bts_backtest/` (`.github/workflows/bts-backtest.yml`). |
| **US DOT / BTS On-Time Performance** | US Gov Public Domain (1–3 mo reporting lag) | `$0` | Ground-truth calibration target for `evals/bts_backtest/calibrate_bts.py`. |
| **`adsb.lol` v2 API & Globe History** | **ODbL 1.0** (commercial & derivative reuse permitted with attribution + Share-Alike) | `$0` (500 req/day keyless; higher for feeders/sponsors) | **Default `PeerTrafficProvider`** (`adsb.provider=adsblol`, capped at 400 req/day). |
| **OpenSky Network REST API** | **PROHIBITED** for commercial/for-profit or operational REST use without written license (`opensky-network.org`) | Custom written agreement | **Disabled by default** (`OPENSKY_ENABLED=false`, `OPENSKY_LICENSE_ATTESTED=false`). |
| **FlightAware AeroAPI** | Personal (`$5/mo` free): academic/hobbyist only. Standard (`$100/mo` min): internal + B2C, **no B2B redistribution**. Premium (`$1,000/mo` min): commercial redistribution. | Tiered consumption | Optional (`APP_PROFILE=prod` only); `/api/v1/audit/direct` & `/api/v1/corroborate` do not depend on AeroAPI. |
| **OpenAI API (`gpt-6-luna`)** | Commercial per API ToS | `$0.10 / 1M` input, `$0.50 / 1M` output (short context, 2026 pricing) | Only used when `APP_PROFILE=prod` and `OPENAI_API_KEY` supplied. |
| **FreeTSA RFC 3161 (`freetsa.org/tsr`)** | Public timestamping service | `$0` | Optional `--tsa-url` in `scripts/archive_airspace.py`. |
| **GitHub Actions (public repository)** | Standard runners free (0 billed minutes) | `$0` | Used for CI, hourly archive Releases, and BTS backtests. |

Redis client token-bucket and provider request counters limit accidental volume; they do **not** guarantee billing ceilings or replace provider budget alerts.
