import gzip
import json
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from archive_airspace import FetchResult, collect_snapshot, compute_merkle_root  # noqa: E402
from verify_archive_bundle import verify_day_dir  # noqa: E402


class ArchiveAirspaceTests(unittest.TestCase):
    def test_collects_raw_bytes_builds_merkle_root_and_records_upstream_failures(self) -> None:
        def fake_fetcher(name: str, url: str, ext: str) -> FetchResult:
            if name == "faa_atcscc_list":
                return FetchResult(name=name, url=url, ext=ext, http_status=503, raw_bytes=b"", error="Service Unavailable")
            payload = f'{{"feed":"{name}"}}'.encode("utf-8") if ext == "json" else b"<AIRPORT_STATUS_INFORMATION/>"
            return FetchResult(name=name, url=url, ext=ext, http_status=200, raw_bytes=payload, error=None)

        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp)
            t1 = datetime(2026, 12, 18, 12, 17, tzinfo=timezone.utc)
            manifest_path = collect_snapshot(out_dir, now_utc=t1, fetcher=fake_fetcher, tsa_url=None)
            day_dir = manifest_path.parent
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

            self.assertEqual(manifest["successful_captures"], 4)
            self.assertEqual(len(manifest["failures"]), 1)
            self.assertEqual(manifest["failures"][0]["feed"], "faa_atcscc_list")
            self.assertEqual(manifest["failures"][0]["http_status"], 503)
            self.assertEqual(manifest["merkle_root_sha256"], compute_merkle_root(manifest["feeds"]))

            ok, errors = verify_day_dir(day_dir)
            self.assertTrue(ok, errors)

            # Append second hourly slot and confirm cumulative manifest stays verifiable
            t2 = datetime(2026, 12, 18, 13, 17, tzinfo=timezone.utc)
            collect_snapshot(out_dir, now_utc=t2, fetcher=fake_fetcher, tsa_url=None)
            manifest2 = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.assertEqual(manifest2["successful_captures"], 8)
            ok2, errors2 = verify_day_dir(day_dir)
            self.assertTrue(ok2, errors2)

            # Tamper with one gzipped artifact and confirm offline verifier fails
            sample = day_dir / manifest2["feeds"][0]["path"]
            sample.write_bytes(gzip.compress(b"TAMPERED"))
            ok_tampered, tamper_errors = verify_day_dir(day_dir)
            self.assertFalse(ok_tampered)
            self.assertTrue(any("mismatch" in e for e in tamper_errors))


if __name__ == "__main__":
    unittest.main()
