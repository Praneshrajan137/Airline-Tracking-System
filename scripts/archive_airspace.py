#!/usr/bin/env python3
"""
Zero-dependency collector archiving public-domain US airspace feeds with content-level
validation, per-slot hash chaining, deterministic SHA-256 Merkle root, and per-slot
RFC 3161 timestamping (.tsr) via FreeTSA.

Honest ephemerality classification (verified live 2026-12-18):
  - GENUINELY EPHEMERAL (0-day public history API):
      * FAA NAS Status XML (nasstatus.faa.gov/api/airport-status-information)
      * FAA NAS Airport Events JSON (nasstatus.faa.gov/api/airport-events)
      * NOAA active SIGMET JSON polygons (aviationweather.gov/api/data/sigmet)
  - NOTARIZED CONTEMPORANEOUS MIRRORS (public historical archives also exist elsewhere):
      * FAA ATCSCC advisory list & Ops Plan (fly.faa.gov/adv/adv_list retained back to 2020+)
      * NOAA bulk METAR cache (aviationweather.gov/data/cache/metars.cache.csv.gz;
        Iowa Environmental Mesonet already archives METAR/TAF back to 1996)
"""

from __future__ import annotations

import argparse
import gzip
import hashlib
import json
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path
from typing import Callable, Dict, List, Optional, Tuple

USER_AGENT = "OpenAirspaceArchive/1.0 (+https://github.com/Praneshrajan137/Airline-Tracking-System)"
GENESIS_HASH = "0" * 64
MAX_LINKED_ADVISORIES = 5
ALLOWED_ADVISORY_HOST = "www.fly.faa.gov"

FEED_EPHEMERALITY: Dict[str, str] = {
    "faa_nas_status": "ephemeral_live_only",
    "faa_nas_events": "ephemeral_live_only",
    "faa_atcscc_list": "notarized_mirror_faa_retains_multiyear",
    "faa_atcscc_ops_plan": "notarized_mirror_ops_plan_snapshot",
    "noaa_sigmet_active": "ephemeral_live_json_polygons",
    "noaa_metar_bulk": "notarized_mirror_iem_archives_since_1996",
}


def build_feed_specs(now_utc: datetime) -> List[Tuple[str, str, str]]:
    date_iso = now_utc.strftime("%Y-%m-%d")
    atcscc_query = urllib.parse.urlencode({
        "whichAdvisories": "ATCSCC",
        "advisoryCategory": "All",
        "date": date_iso,
        "airflow": "true",
        "ctop": "true",
        "gStop": "true",
        "gDelay": "true",
        "route": "true",
        "other": "true",
    })
    return [
        ("faa_nas_status", "https://nasstatus.faa.gov/api/airport-status-information", "xml"),
        ("faa_nas_events", "https://nasstatus.faa.gov/api/airport-events", "json"),
        ("faa_atcscc_list", f"https://www.fly.faa.gov/adv/adv_list?{atcscc_query}", "html"),
        ("faa_atcscc_ops_plan", "https://www.fly.faa.gov/adv/adv_spt.jsp", "html"),
        ("noaa_sigmet_active", "https://aviationweather.gov/api/data/sigmet?format=json", "json"),
        ("noaa_metar_bulk", "https://aviationweather.gov/data/cache/metars.cache.csv.gz", "csv.gz"),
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


def validate_payload(feed_name: str, ext: str, raw_bytes: bytes) -> Optional[str]:
    """Reject soft-200 error pages, empty bodies, invalid XML/JSON, or corrupt gzip CSV."""
    if not raw_bytes:
        return "empty_body"
    if feed_name == "faa_nas_status":
        text = raw_bytes.decode("utf-8", errors="replace")
        if "<!DOCTYPE" in text.upper() or "<!ENTITY" in text.upper():
            return "unsafe_xml_doctype"
        if "<AIRPORT_STATUS_INFORMATION>" not in text or "<Update_Time>" not in text:
            return "invalid_faa_nas_xml"
        return None
    if feed_name == "faa_nas_events":
        try:
            data = json.loads(raw_bytes.decode("utf-8"))
        except Exception as exc:  # noqa: BLE001
            return f"invalid_json:{type(exc).__name__}"
        if not isinstance(data, list):
            return "faa_nas_events_not_list"
        return None
    if feed_name == "faa_atcscc_list":
        text = raw_bytes.decode("utf-8", errors="replace")
        if re.search(r"<title>\s*Error(?:\s+Page)?\s*</title>", text, re.IGNORECASE):
            return "faa_atcscc_soft_error_page"
        if "Invalid/Missing Input Data" in text:
            return "faa_atcscc_invalid_input_page"
        if "Database Results" not in text and "ATCSCC ADVISORIES" not in text.upper():
            return "faa_atcscc_unexpected_html"
        return None
    if feed_name == "faa_atcscc_ops_plan":
        text = raw_bytes.decode("utf-8", errors="replace")
        if re.search(r"<title>\s*Error(?:\s+Page)?\s*</title>", text, re.IGNORECASE):
            return "faa_ops_plan_soft_error_page"
        if "Operations Plan" not in text and "OPERATIONS PLAN" not in text:
            return "faa_ops_plan_unexpected_html"
        return None
    if feed_name.startswith("faa_atcscc_adv_"):
        text = raw_bytes.decode("utf-8", errors="replace")
        if re.search(r"<title>\s*Error(?:\s+Page)?\s*</title>", text, re.IGNORECASE):
            return "faa_advisory_soft_error_page"
        if "Invalid/Missing Input Data" in text:
            return "faa_advisory_invalid_input_page"
        if "ATCSCC" not in text.upper():
            return "faa_advisory_unexpected_html"
        return None
    if feed_name == "noaa_sigmet_active":
        try:
            data = json.loads(raw_bytes.decode("utf-8"))
        except Exception as exc:  # noqa: BLE001
            return f"invalid_json:{type(exc).__name__}"
        if not isinstance(data, list):
            return "sigmet_not_list"
        return None
    if feed_name == "noaa_metar_bulk" or ext == "csv.gz":
        try:
            decompressed = gzip.decompress(raw_bytes)
        except Exception as exc:  # noqa: BLE001
            return f"corrupt_gzip:{type(exc).__name__}"
        head = decompressed[:512].decode("utf-8", errors="replace")
        if "raw_text" not in head and "," not in head:
            return "invalid_metar_csv"
        return None
    return None


def extract_event_advisory_urls(events_json_bytes: bytes, cap: int = MAX_LINKED_ADVISORIES) -> List[Tuple[str, str]]:
    """Extracts unique, allowlisted FAA ATCSCC advisory URLs referenced by active NAS events."""
    urls: List[Tuple[str, str]] = []
    seen: set[str] = set()
    try:
        events = json.loads(events_json_bytes.decode("utf-8"))
    except Exception:  # noqa: BLE001
        return urls
    if not isinstance(events, list):
        return urls
    for ev in events:
        if not isinstance(ev, dict):
            continue
        for key in ("groundStop", "groundDelay", "airportClosure", "arrivalDelay", "departureDelay"):
            item = ev.get(key)
            if not isinstance(item, dict):
                continue
            raw_url = item.get("advisoryUrl")
            if not isinstance(raw_url, str) or not raw_url.strip():
                continue
            parsed = urllib.parse.urlparse(raw_url.strip())
            if parsed.scheme != "https" or parsed.netloc.lower() != ALLOWED_ADVISORY_HOST:
                continue
            if not parsed.path.startswith("/adv/"):
                continue
            # FAA's airport-events JSON emits unencoded spaces inside query parameters (e.g. title=ATCSCC ADVZY 063...).
            encoded_query = urllib.parse.urlencode(urllib.parse.parse_qsl(parsed.query, keep_blank_values=True))
            clean = urllib.parse.urlunparse((parsed.scheme, parsed.netloc, parsed.path, "", encoded_query, ""))
            if clean in seen:
                continue
            seen.add(clean)
            qs = urllib.parse.parse_qs(parsed.query)
            advn = (qs.get("advn") or [str(len(urls) + 1)])[0]
            advn_safe = re.sub(r"[^0-9A-Za-z_-]", "", advn) or str(len(urls) + 1)
            urls.append((f"faa_atcscc_adv_{advn_safe}", clean))
            if len(urls) >= cap:
                return urls
    return urls


def compute_merkle_root(entries: List[Dict[str, object]]) -> str:
    """Deterministic SHA-256 binary Merkle root over sorted (path:sha256_raw) leaves."""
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
    except Exception as exc:  # noqa: BLE001
        return FetchResult(
            name=name, url=url, ext=ext, http_status=None, raw_bytes=b"", error=f"{type(exc).__name__}: {exc}"
        )


def request_rfc3161_timestamp(target_path: Path, tsr_path: Path, tsa_url: str, timeout: int = 20) -> Tuple[bool, str]:
    tsq_path = target_path.with_suffix(".tsq")
    try:
        subprocess.run(
            ["openssl", "ts", "-query", "-data", str(target_path), "-sha256", "-cert", "-out", str(tsq_path)],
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


def _record_fetch(
    res: FetchResult,
    slot_dir: Path,
    slot_name: str,
) -> Dict[str, object]:
    if res.http_status != 200:
        return {
            "feed": res.name,
            "url": res.url,
            "path": None,
            "http_status": res.http_status,
            "raw_bytes": 0,
            "stored_bytes": 0,
            "sha256_raw": None,
            "sha256_stored": None,
            "ephemerality": FEED_EPHEMERALITY.get(res.name, "linked_advisory_snapshot"),
            "error": res.error or f"http_{res.http_status}",
        }
    validation_err = validate_payload(res.name, res.ext, res.raw_bytes)
    if validation_err is not None:
        return {
            "feed": res.name,
            "url": res.url,
            "path": None,
            "http_status": res.http_status,
            "raw_bytes": len(res.raw_bytes),
            "stored_bytes": 0,
            "sha256_raw": None,
            "sha256_stored": None,
            "ephemerality": FEED_EPHEMERALITY.get(res.name, "linked_advisory_snapshot"),
            "error": f"validation_failed:{validation_err}",
        }
    # Do not double-gzip payloads that already arrive gzipped (e.g. metars.cache.csv.gz)
    if res.ext.endswith(".gz"):
        filename = f"{res.name}.{res.ext}"
        stored_bytes = res.raw_bytes
    else:
        filename = f"{res.name}.{res.ext}.gz"
        stored_bytes = gzip.compress(res.raw_bytes, mtime=0)
    out_path = slot_dir / filename
    out_path.write_bytes(stored_bytes)
    rel_path = f"{slot_name}/{filename}"
    return {
        "feed": res.name,
        "url": res.url,
        "path": rel_path,
        "http_status": res.http_status,
        "raw_bytes": len(res.raw_bytes),
        "stored_bytes": len(stored_bytes),
        "sha256_raw": sha256_hex(res.raw_bytes),
        "sha256_stored": sha256_hex(stored_bytes),
        "ephemerality": FEED_EPHEMERALITY.get(res.name, "linked_advisory_snapshot"),
        "error": None,
    }


def collect_snapshot(
    out_dir: Path,
    now_utc: Optional[datetime] = None,
    fetcher: Callable[[str, str, str], FetchResult] = default_fetcher,
    tsa_url: Optional[str] = None,
    max_linked_advisories: int = MAX_LINKED_ADVISORIES,
) -> Path:
    now = (now_utc or datetime.now(timezone.utc)).astimezone(timezone.utc)
    day_dir = out_dir / now.strftime("%Y-%m-%d")
    slot_name = now.strftime("%H%MZ")
    slot_dir = day_dir / slot_name
    slot_dir.mkdir(parents=True, exist_ok=True)

    # Identify prior slots on the same UTC day for unbroken per-slot hash chaining
    prior_slots = sorted(
        p for p in day_dir.glob("*/slot-manifest.json") if p.parent.name < slot_name
    )
    prev_slot_hash = sha256_hex(prior_slots[-1].read_bytes()) if prior_slots else GENESIS_HASH

    records: List[Dict[str, object]] = []
    linked_targets: List[Tuple[str, str]] = []
    for name, url, ext in build_feed_specs(now):
        res = fetcher(name, url, ext)
        rec = _record_fetch(res, slot_dir, slot_name)
        records.append(rec)
        if name == "faa_nas_events" and rec.get("path") and max_linked_advisories > 0:
            linked_targets = extract_event_advisory_urls(res.raw_bytes, cap=max_linked_advisories)

    for adv_name, adv_url in linked_targets:
        res = fetcher(adv_name, adv_url, "html")
        records.append(_record_fetch(res, slot_dir, slot_name))

    slot_manifest = {
        "schema_version": "open-airspace-slot-v2",
        "slot": slot_name,
        "captured_at_utc": now.isoformat().replace("+00:00", "Z"),
        "prev_slot_manifest_sha256": prev_slot_hash,
        "feeds": records,
    }
    slot_manifest_path = slot_dir / "slot-manifest.json"
    slot_manifest_bytes = json.dumps(slot_manifest, indent=2, sort_keys=True).encode("utf-8")
    slot_manifest_path.write_bytes(slot_manifest_bytes)

    slot_tsa_status: Optional[Dict[str, object]] = None
    if tsa_url:
        slot_tsr_path = slot_dir / "slot-manifest.tsr"
        ok, status = request_rfc3161_timestamp(slot_manifest_path, slot_tsr_path, tsa_url)
        slot_tsa_status = {
            "tsa_url": tsa_url,
            "stamped": ok,
            "status": status,
            "checked_at_utc": now.isoformat().replace("+00:00", "Z"),
        }
        (slot_dir / "slot-tsa-status.json").write_text(json.dumps(slot_tsa_status, indent=2), encoding="utf-8")

    # Rebuild cumulative day-level manifest combining all slots captured today
    all_entries: List[Dict[str, object]] = []
    all_slot_metas = sorted(day_dir.glob("*/slot-manifest.json"))
    for meta_path in all_slot_metas:
        meta = json.loads(meta_path.read_text(encoding="utf-8"))
        all_entries.extend(meta.get("feeds", []))

    slot_chain_head_hash = sha256_hex(all_slot_metas[-1].read_bytes()) if all_slot_metas else GENESIS_HASH
    ok_entries = [e for e in all_entries if e.get("path") and e.get("sha256_raw")]
    failures = [e for e in all_entries if not e.get("path")]
    merkle_root = compute_merkle_root(ok_entries)

    manifest = {
        "schema_version": "open-airspace-archive-v2",
        "date_utc": now.strftime("%Y-%m-%d"),
        "updated_at_utc": now.isoformat().replace("+00:00", "Z"),
        "slot_count": len(all_slot_metas),
        "slot_chain_head_sha256": slot_chain_head_hash,
        "total_feed_attempts": len(all_entries),
        "successful_captures": len(ok_entries),
        "merkle_root_sha256": merkle_root,
        "feeds": ok_entries,
        "failures": failures,
        "external_open_archives_not_duplicated": {
            "adsb_lol_globe_history": "https://github.com/adsblol (ODbL-1.0 daily releases)",
            "iem_metar_taf_archive": "https://mesonet.agron.iastate.edu/request/taf.php (free commercial/academic since 1996)",
            "us_dot_bts_ontime": "https://transtats.bts.gov/PREZIP/ (public domain since 1987)",
        },
        "licenses": {
            "faa_nas_status": "US-Government-Public-Domain",
            "faa_nas_events": "US-Government-Public-Domain",
            "faa_atcscc": "US-Government-Public-Domain",
            "noaa_aviationweather": "US-Government-Public-Domain",
        },
        "timestamp_legal_note": "FreeTSA RFC 3161 tokens are non-qualified under EU eIDAS Art. 41.1 (admissible technical proof, no automatic statutory presumption).",
    }
    manifest_path = day_dir / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2, sort_keys=True), encoding="utf-8")

    if tsa_url:
        tsr_path = day_dir / "manifest.tsr"
        ok, status = request_rfc3161_timestamp(manifest_path, tsr_path, tsa_url)
        (day_dir / "tsa-status.json").write_text(
            json.dumps({
                "tsa_url": tsa_url,
                "stamped": ok,
                "status": status,
                "slot_stamped": slot_tsa_status["stamped"] if slot_tsa_status else False,
                "checked_at_utc": now.isoformat().replace("+00:00", "Z"),
            }, indent=2),
            encoding="utf-8",
        )
    return manifest_path


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Archive US FAA/NOAA airspace telemetry with content validation & per-slot RFC 3161 stamps.")
    parser.add_argument("--out-dir", type=Path, default=Path("archive-out"), help="Output root directory")
    parser.add_argument("--tsa-url", type=str, default="", help="Optional RFC 3161 TSA URL (e.g. https://freetsa.org/tsr)")
    args = parser.parse_args(argv)
    manifest_path = collect_snapshot(args.out_dir, tsa_url=args.tsa_url.strip() or None)
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    print(
        f"Wrote {manifest_path} (slots={manifest['slot_count']}, ok={manifest['successful_captures']}, "
        f"failed={len(manifest['failures'])}, merkle={manifest['merkle_root_sha256']})"
    )
    return 0 if manifest["successful_captures"] > 0 else 1


if __name__ == "__main__":
    sys.exit(main())
