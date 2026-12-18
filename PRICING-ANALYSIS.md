# Provider Cost, Data Licensing & Ephemerality Audit (`D3`, `2026-12-18`)

No live paid requests were executed in this session. Verify provider entitlements and budget alerts directly before enabling `APP_PROFILE=prod`.

| Provider / Dataset | True History / Ephemerality (`2026-12-18`) | Commercial Reuse | Cost (2026 Ref) | Repo Role |
| :--- | :--- | :--- | :--- | :--- |
| **`FAA NAS Status` XML (`nasstatus.faa.gov/api/airport-status-information`)** | **0-day API history (genuinely ephemeral)** | US Gov Public Domain | `$0` | Archived hourly (`archive_airspace.py`). |
| **`FAA NAS Airport Events` JSON (`nasstatus.faa.gov/api/airport-events`)** | **0-day API history (genuinely ephemeral; UUIDs + `advisoryUrl`)** | US Gov Public Domain | `$0` | Archived hourly + top 5 linked advisories. |
| **`FAA ATCSCC` Advisories (`fly.faa.gov/adv/adv_list`)** | **Multi-year web history (`2020-07-01` verified live; NOT 15d cliff!)** | US Gov Public Domain | `$0` | Fixed ISO `date=YYYY-MM-DD` URL; notarized mirror. |
| **`NOAA SIGMET` JSON (`aviationweather.gov/api/data/sigmet`)** | **Live-only structured polygons** | US Gov Public Domain | `$0` (100 req/m) | Archived hourly as JSON array. |
| **`NOAA METAR` Bulk (`aviationweather.gov/data/cache/metars.cache.csv.gz`)** | **Already archived since 1996 on IEM** | US Gov Public Domain | `$0` (`259 KB`) | Contemporaneous mirror cross-check only. |
| **Iowa Environmental Mesonet (IEM ASOS/TAF)** | **Global METAR & TAF since 1996** | Permitted (free commercial/academic) | `$0` | Used in `evals/bts_backtest/` (`skyc1..4`). |
| **US DOT / BTS On-Time (`transtats.bts.gov/PREZIP/`)** | **Public domain since 1987 (`2026_7` verified `33 MB`)** | US Gov Public Domain | `$0` | Ground-truth causal calibration target. |
| **`adsb.lol` v2 API & `globe_history`** | **Daily global archives already on `github.com/adsblol`** | **ODbL 1.0** (attribution + Share-Alike) | `$0` (500 req/d) | Live low-alt proximity only (`<=10k ft`); **not** duplicated by archiver. |
| **OpenSky Network REST API** | Research archive | **Prohibited** for commercial/operational REST without written license | Custom | **Disabled by default** (`DISABLED_LICENSE_REQUIRED`). |
| **FlightAware AeroAPI** | Paid | Personal `$5/mo` (non-comm), Standard `$100/mo` (no B2B redist.), Premium `$1,000/mo` | Tiered | Optional (`prod` only); Direct Audit ignores AeroAPI. |
| **OpenAI API (`gpt-6-luna`)** | N/A | Commercial API ToS | `$0.10/1M` in, `$0.50/1M` out | Manual `live-eval.yml` + `prod` only. |
| **FreeTSA RFC 3161 (`freetsa.org/tsr`, `/files/{cacert.pem,tsa.crt}`)** | N/A | Public utility (**non-qualified under eIDAS Art. 41.1**) | `$0` | Per-slot + daily `.tsr` tokens; verified in CI. |
| **GitHub Actions (public repo)** | N/A | Free standard runners | `$0` | CI, hourly archive Releases, BTS backtest, manual live eval. |
