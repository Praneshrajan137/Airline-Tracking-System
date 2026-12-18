#!/usr/bin/env python3
"""
Offline verifier for Open Airspace Archive daily bundles.
Checks every gzipped artifact's compressed and decompressed SHA-256 digests,
recomputes the deterministic Merkle root, and optionally verifies the RFC 3161
timestamp token (.tsr) via OpenSSL without contacting FlightTruth servers.
"""

from __future__ import annotations

import argparse
import gzip
import json
import subprocess
import sys
from pathlib import Path
from typing import List, Optional

sys.path.insert(0, str(Path(__file__).resolve().parent))
from archive_airspace import compute_merkle_root, sha256_hex  # noqa: E402


def verify_day_dir(
    day_dir: Path,
    tsa_ca_file: Optional[Path] = None,
    tsa_cert_file: Optional[Path] = None,
) -> TupleResult:
    manifest_path = day_dir / "manifest.json"
    if not manifest_path.is_file():
        return (False, ["manifest.json missing"])
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    feeds = manifest.get("feeds", [])
    errors: List[str] = []

    for entry in feeds:
        rel = entry.get("path")
        if not rel:
            errors.append(f"entry missing path: {entry.get('feed')}")
            continue
        file_path = day_dir / rel
        if not file_path.is_file():
            errors.append(f"missing artifact: {rel}")
            continue
        gz_bytes = file_path.read_bytes()
        if sha256_hex(gz_bytes) != entry.get("sha256_gzip"):
            errors.append(f"gzip sha256 mismatch: {rel}")
            continue
        try:
            raw_bytes = gzip.decompress(gz_bytes)
        except Exception as exc:  # noqa: BLE001
            errors.append(f"gzip corrupt for {rel}: {exc}")
            continue
        if sha256_hex(raw_bytes) != entry.get("sha256_raw"):
            errors.append(f"raw sha256 mismatch: {rel}")

    recomputed_root = compute_merkle_root(feeds)
    if recomputed_root != manifest.get("merkle_root_sha256"):
        errors.append(f"merkle root mismatch: expected {manifest.get('merkle_root_sha256')}, got {recomputed_root}")

    tsr_path = day_dir / "manifest.tsr"
    if tsa_ca_file and tsa_cert_file:
        if not tsr_path.is_file():
            errors.append("manifest.tsr missing for requested RFC 3161 verification")
        else:
            proc = subprocess.run(
                [
                    "openssl", "ts", "-verify",
                    "-data", str(manifest_path),
                    "-in", str(tsr_path),
                    "-CAfile", str(tsa_ca_file),
                    "-untrusted", str(tsa_cert_file),
                ],
                capture_output=True,
                text=True,
            )
            if proc.returncode != 0:
                errors.append(f"RFC 3161 verification failed: {proc.stderr.strip() or proc.stdout.strip()}")

    return (len(errors) == 0, errors)


TupleResult = tuple[bool, List[str]]


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Verify an Open Airspace Archive daily bundle offline.")
    parser.add_argument("day_dir", type=Path, help="Path to YYYY-MM-DD archive folder")
    parser.add_argument("--ca-file", type=Path, default=None, help="Optional TSA root CA PEM (e.g., FreeTSA cacert.pem)")
    parser.add_argument("--untrusted", type=Path, default=None, help="Optional TSA signing cert PEM (e.g., FreeTSA tsa.crt)")
    args = parser.parse_args(argv)
    ok, errors = verify_day_dir(args.day_dir, args.ca_file, args.untrusted)
    if ok:
        print(f"OK: verified {args.day_dir}")
        return 0
    for err in errors:
        print(f"FAIL: {err}", file=sys.stderr)
    return 1


if __name__ == "__main__":
    sys.exit(main())
