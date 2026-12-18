#!/usr/bin/env python3
"""
Offline verifier for Open Airspace Archive daily bundles (v2).
Validates:
  - Every artifact's stored & raw SHA-256 digests
  - Payload content validity (rejects soft-200 Error pages or corrupt XML/JSON/gzip)
  - Accounting consistency (total_feed_attempts == len(feeds) + len(failures))
  - Unbroken per-slot prev_slot_manifest_sha256 hash chain
  - Cumulative SHA-256 Merkle root
  - Optional RFC 3161 .tsr verification (day manifest AND every slot manifest)
    plus timestamp-window consistency via OpenSSL.
"""

from __future__ import annotations

import argparse
import gzip
import json
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import List, Optional, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))
from archive_airspace import GENESIS_HASH, compute_merkle_root, sha256_hex, validate_payload  # noqa: E402

TupleResult = Tuple[bool, List[str]]
TSA_TIME_RE = re.compile(r"Time stamp:\s+([A-Za-z]{3}\s+\d{1,2}\s+\d{2}:\d{2}:\d{2}\s+\d{4}\s+GMT)")


def _verify_tsr(
    data_path: Path,
    tsr_path: Path,
    claimed_iso: Optional[str],
    tsa_ca_file: Path,
    tsa_cert_file: Path,
    max_skew_minutes: int,
    label: str,
    errors: List[str],
) -> None:
    if not tsr_path.is_file():
        errors.append(f"{label}: missing .tsr token")
        return
    proc = subprocess.run(
        [
            "openssl", "ts", "-verify",
            "-data", str(data_path),
            "-in", str(tsr_path),
            "-CAfile", str(tsa_ca_file),
            "-untrusted", str(tsa_cert_file),
        ],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        errors.append(f"{label}: RFC 3161 verification failed: {proc.stderr.strip() or proc.stdout.strip()}")
        return
    reply = subprocess.run(
        ["openssl", "ts", "-reply", "-in", str(tsr_path), "-text"],
        capture_output=True,
        text=True,
    )
    if reply.returncode == 0 and claimed_iso:
        match = TSA_TIME_RE.search(reply.stdout)
        if match:
            try:
                tsa_dt = datetime.strptime(match.group(1), "%b %d %H:%M:%S %Y GMT").replace(tzinfo=timezone.utc)
                claimed_dt = datetime.fromisoformat(claimed_iso.replace("Z", "+00:00")).astimezone(timezone.utc)
                skew_min = abs((tsa_dt - claimed_dt).total_seconds()) / 60.0
                if skew_min > max_skew_minutes:
                    errors.append(f"{label}: TSA timestamp skew {skew_min:.1f}m exceeds {max_skew_minutes}m")
            except ValueError:
                pass


def verify_day_dir(
    day_dir: Path,
    tsa_ca_file: Optional[Path] = None,
    tsa_cert_file: Optional[Path] = None,
    max_skew_minutes: int = 60,
) -> TupleResult:
    manifest_path = day_dir / "manifest.json"
    if not manifest_path.is_file():
        return (False, ["manifest.json missing"])
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    feeds = manifest.get("feeds", [])
    failures = manifest.get("failures", [])
    errors: List[str] = []

    expected_total = len(feeds) + len(failures)
    if manifest.get("total_feed_attempts") != expected_total:
        errors.append(
            f"accounting mismatch: total_feed_attempts={manifest.get('total_feed_attempts')} != feeds+failures={expected_total}"
        )
    if manifest.get("successful_captures") != len(feeds):
        errors.append(
            f"accounting mismatch: successful_captures={manifest.get('successful_captures')} != len(feeds)={len(feeds)}"
        )

    for entry in feeds:
        rel = entry.get("path")
        feed_name = str(entry.get("feed") or "")
        if not rel:
            errors.append(f"entry missing path: {feed_name}")
            continue
        file_path = day_dir / rel
        if not file_path.is_file():
            errors.append(f"missing artifact: {rel}")
            continue
        stored_bytes = file_path.read_bytes()
        expected_stored = entry.get("sha256_stored") or entry.get("sha256_gzip")
        if sha256_hex(stored_bytes) != expected_stored:
            errors.append(f"stored sha256 mismatch: {rel}")
            continue
        if rel.endswith(".csv.gz"):
            raw_bytes = stored_bytes
            ext = "csv.gz"
        else:
            try:
                raw_bytes = gzip.decompress(stored_bytes)
            except Exception as exc:  # noqa: BLE001
                errors.append(f"gzip corrupt for {rel}: {exc}")
                continue
            ext = rel.rsplit(".", 2)[-2] if rel.count(".") >= 2 else "bin"
        if sha256_hex(raw_bytes) != entry.get("sha256_raw"):
            errors.append(f"raw sha256 mismatch: {rel}")
            continue
        content_err = validate_payload(feed_name, ext, raw_bytes)
        if content_err is not None:
            errors.append(f"invalid archived content for {rel}: {content_err}")

    recomputed_root = compute_merkle_root(feeds)
    if recomputed_root != manifest.get("merkle_root_sha256"):
        errors.append(f"merkle root mismatch: expected {manifest.get('merkle_root_sha256')}, got {recomputed_root}")

    # Verify per-slot manifests & hash chain (v2 bundles)
    slot_metas = sorted(day_dir.glob("*/slot-manifest.json"))
    if manifest.get("schema_version") == "open-airspace-archive-v2":
        if not slot_metas:
            errors.append("no slot-manifest.json files found in v2 bundle")
        prev_hash = GENESIS_HASH
        for meta_path in slot_metas:
            meta = json.loads(meta_path.read_text(encoding="utf-8"))
            if meta.get("prev_slot_manifest_sha256") != prev_hash:
                errors.append(
                    f"slot chain broken at {meta_path.parent.name}: expected prev {prev_hash}, got {meta.get('prev_slot_manifest_sha256')}"
                )
            if tsa_ca_file and tsa_cert_file:
                _verify_tsr(
                    meta_path,
                    meta_path.parent / "slot-manifest.tsr",
                    meta.get("captured_at_utc"),
                    tsa_ca_file,
                    tsa_cert_file,
                    max_skew_minutes,
                    f"slot:{meta_path.parent.name}",
                    errors,
                )
            prev_hash = sha256_hex(meta_path.read_bytes())
        if slot_metas and manifest.get("slot_chain_head_sha256") != prev_hash:
            errors.append(
                f"slot_chain_head_sha256 mismatch: expected {manifest.get('slot_chain_head_sha256')}, got {prev_hash}"
            )

    if tsa_ca_file and tsa_cert_file:
        _verify_tsr(
            manifest_path,
            day_dir / "manifest.tsr",
            manifest.get("updated_at_utc"),
            tsa_ca_file,
            tsa_cert_file,
            max_skew_minutes,
            "day_manifest",
            errors,
        )

    return (len(errors) == 0, errors)


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Verify an Open Airspace Archive daily bundle offline.")
    parser.add_argument("day_dir", type=Path, help="Path to YYYY-MM-DD archive folder")
    parser.add_argument("--ca-file", type=Path, default=None, help="FreeTSA root CA PEM (https://freetsa.org/files/cacert.pem)")
    parser.add_argument("--untrusted", type=Path, default=None, help="FreeTSA signing cert PEM (https://freetsa.org/files/tsa.crt)")
    parser.add_argument("--max-skew-minutes", type=int, default=60, help="Max allowed TSA vs claimed capture skew")
    args = parser.parse_args(argv)
    ok, errors = verify_day_dir(args.day_dir, args.ca_file, args.untrusted, args.max_skew_minutes)
    if ok:
        print(f"OK: verified {args.day_dir}")
        return 0
    for err in errors:
        print(f"FAIL: {err}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
