#!/usr/bin/env python3
"""
Zero-dependency collector archiving ephemeral public-domain airspace feeds
before federal retention cliffs expire:
  - FAA NAS Status XML (0-day public historical API)
  - FAA ATCSCC Advisory Listing HTML/text (14-15 day public retention cliff)
  - NOAA AviationWeather METAR / TAF / SIGMET JSON (30-day METAR, 0-day TAF/SIGMET)

Computes per-file SHA-256 digests, a deterministic SHA-256 Merkle root, and
optionally requests an RFC 3161 timestamp response token (.tsr) via FreeTSA
so capture times can be verified offline without trusting our server.
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import subprocess
import sys
import urllib.error
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable, Dict, List, Optional, Tuple

USER_AGENT = "FlightTruth-OpenAirspaceArchive/1.0 (+https://github.com/Praneshrajan137/Airline-Tracking-System)"

TOP_HUB_ICAOS = (
    "KATL", "KLAX", "KORD", "KDFW", "KDEN", "KJFK", "KSFO", "KSEA", "KLAS", "KMCO",
    "KEWR", "KCLT", "KPHX", "KIAH", "KMIA", "KBOS", "KMSP", "KDTW", "KPHL", "KLGA",
    "EGLL", "LFPG", "EHAM", "EDDF", "LEMD", "LIRF", "LSZH", "EDDM", "EIDW", "KSLC",
)

FEED_SPECS: List[Tuple[str, str, str]] = [
    ("faa_nas_status", "https://nasstatus.faa.gov/api/airport-status-information", "xml"),
    ("faa_atcscc_list", "https://www.fly.faa.gov/adv/adv_list.jsp", "html"),
    (
        "noaa_metar_hubs",
        f"https://aviationweather.gov/api/data/metar?ids={','.join(TOP_HUB_ICAOS)}&hours=2&format=json",
        "json",
    ),
    (
        "noaa_taf_hubs",
        f"https://aviationweather.gov/api/data/taf?ids={','.join(TOP_HUB_ICAOS)}&format=json",
        "json",
    ),
    ("noaa_sigmet_active", "https://aviationweather.gov/api/data/sigmet?format=json", "json"),
]


@dataclass
class FetchResult:
    name: str
    url: str
    ext: str
    http_status: Optional[int]
    raw_bytes: bytes
    error: Optional[str]


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def compute_merkle_root(entries: List[Dict[str, object]]) -> str:
    """Deterministic SHA-256 binary Merkle root over sorted (path:sha256) leaves."""
    leaves = sorted(
        f"{e['path']}:{e['sha256_raw']}".encode("utf-8")
        for e in entries
        if e.get("path") and e.get("sha256_raw")
    )
    if not leaves:
        return sha256_hex(b"EMPTY_AIRSPACE_ARCHIVE_MANIFEST")
    level = [hashlib.sha256(b"\x00" + leaf).digest() for leaf in leaves]
    while len(level) > 1:
        if len(level) % 2 == 1:
            level.append(level[-1])
        next_level = []
        for i in range(0, len(level), 2):
            next_level.append(hashlib.sha256(b"\x01" + level[i] + level[i + 1]).digest())
        level = next_level
    return level[0].hex()


def default_fetcher(name: str, url: str, ext: str, timeout: int = 20) -> FetchResult:
    req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return FetchResult(
                name=name,
                url=url,
                ext=ext,
                http_status=int(getattr(resp, "status", 200)),
                raw_bytes=resp.read(),
                error=None,
            )
    except urllib.error.HTTPError as exc:
        return FetchResult(name=name, url=url, ext=ext, http_status=exc.code, raw_bytes=b"", error=str(exc))
    except Exception as exc:  # noqa: BLE001 - capture honest network error without fabricating payload
        return FetchResult(name=name, url=url, ext=ext, http_status=None, raw_bytes=b"", error=type(exc).__name__ + ": " + str(exc))


def request_rfc3161_timestamp(manifest_path: Path, tsr_path: Path, tsa_url: str, timeout: int = 20) -> Tuple[bool, str]:
    tsq_path = manifest_path.with_suffix(".tsq")
    try:
        subprocess.run(
            ["openssl", "ts", "-query", "-data", str(manifest_path), "-sha256", "-cert", "-out", str(tsq_path)],
            check=True,
            capture_output=True,
            text=True,
        )
        req = urllib.request.Request(
            tsa_url,
            data=tsq_path.read_bytes(),
            headers={
                "Content-Type": "application/timestamp-query",
                "User-Agent": USER_AGENT,
            },
            method="POST",
        )
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            token = resp.read()
        if not token:
            return False, "empty_tsa_response"
        tsr_path.write_bytes(token)
        return True, f"stamped:{len(token)}_bytes"
    except Exception as exc:  # noqa: BLE001
        return False, f"tsa_failed:{type(exc).__name__}:{exc}"
    finally:
        if tsq_path.exists():
            tsq_path.unlink()


def collect_snapshot(
    out_dir: Path,
    now_utc: Optional[datetime] = None,
    fetcher: Callable[[str, str, str], FetchResult] = default_fetcher,
    tsa_url: Optional[str] = None,
) -> Path:
    now = (now_utc or datetime.now(timezone.utc)).astimezone(timezone.utc)
    day_dir = out_dir / now.strftime("%Y-%m-%d")
    slot_name = now.strftime("%H%MZ")
    slot_dir = day_dir / slot_name
    slot_dir.mkdir(parents=True, exist_ok=True)

    records: List[Dict[str, object]] = []
    for name, url, ext in FEED_SPECS:
        res = fetcher(name, url, ext)
        if res.http_status == 200 and res.raw_bytes:
            filename = f"{name}.{ext}.gz"
            out_path = slot_dir / filename
            gz_bytes = gzip.compress(res.raw_bytes, mtime=0)
            out_path.write_bytes(gz_bytes)
            rel_path = f"{slot_name}/{filename}"
            records.append({
                "feed": name,
                "url": url,
                "path": rel_path,
                "http_status": res.http_status,
                "raw_bytes": len(res.raw_bytes),
                "gzip_bytes": len(gz_bytes),
                "sha256_raw": sha256_hex(res.raw_bytes),
                "sha256_gzip": sha256_hex(gz_bytes),
                "error": None,
            })
        else:
            records.append({
                "feed": name,
                "url": url,
                "path": None,
                "http_status": res.http_status,
                "raw_bytes": 0,
                "gzip_bytes": 0,
                "sha256_raw": None,
                "sha256_gzip": None,
                "error": res.error or f"http_{res.http_status}_empty",
            })

    # Rebuild day-level manifest combining all slots captured today
    all_entries: List[Dict[str, object]] = []
    for existing_meta in sorted(day_dir.glob("*/slot-manifest.json")):
        if existing_meta.parent == slot_dir:
            continue
        all_entries.extend(json.loads(existing_meta.read_text(encoding="utf-8")).get("feeds", []))
    (slot_dir / "slot-manifest.json").write_text(
        json.dumps({"captured_at_utc": now.isoformat().replace("+00:00", "Z"), "feeds": records}, indent=2, sort_keys=True),
        encoding="utf-8",
    )
    all_entries.extend(records)

    ok_entries = [e for e in all_entries if e.get("path") and e.get("sha256_raw")]
    merkle_root = compute_merkle_root(ok_entries)
    manifest = {
        "schema_version": "open-airspace-archive-v1",
        "date_utc": now.strftime("%Y-%m-%d"),
        "updated_at_utc": now.isoformat().replace("+00:00", "Z"),
        "total_feed_attempts": len(all_entries),
        "successful_captures": len(ok_entries),
        "merkle_root_sha256": merkle_root,
        "feeds": ok_entries,
        "failures": [e for e in all_entries if not e.get("path")],
        "licenses": {
            "faa_nas_status": "US-Government-Public-Domain",
            "faa_atcscc_list": "US-Government-Public-Domain",
            "noaa_aviationweather": "US-Government-Public-Domain",
        },
    }
    manifest_path = day_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2, sort_keys=True), encoding="utf-8")

    if tsa_url:
        tsr_path = day_dir / "manifest.tsr"
        ok, status = request_rfc3161_timestamp(manifest_path, tsr_path, tsa_url)
        (day_dir / "tsa-status.json").write_text(
            json.dumps({"tsa_url": tsa_url, "stamped": ok, "status": status, "checked_at_utc": now.isoformat()}, indent=2),
            encoding="utf-8",
        )
    return manifest_path


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Archive raw ephemeral FAA/NOAA airspace telemetry with SHA-256 Merkle root.")
    parser.add_argument("--out-dir", type=Path, default=Path("archive-out"), help="Output root directory")
    parser.add_argument("--tsa-url", type=str, default="", help="Optional RFC 3161 TSA URL (e.g. https://freetsa.org/tsr)")
    args = parser.parse_args(argv)
    manifest_path = collect_snapshot(args.out_dir, tsa_url=args.tsa_url.strip() or None)
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    print(f"Wrote {manifest_path} (ok={manifest['successful_captures']}, failed={len(manifest['failures'])}, merkle={manifest['merkle_root_sha256']})")
    return 0 if manifest["successful_captures"] > 0 else 1


if __name__ == "__main__":
    sys.exit(main())
