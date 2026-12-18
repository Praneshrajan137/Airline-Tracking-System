import gzip
import json
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from archive_airspace import (  # noqa: E402
    GENESIS_HASH,
    FetchResult,
    collect_snapshot,
    compute_merkle_root,
    extract_event_advisory_urls,
)
from verify_archive_bundle import verify_day_dir  # noqa: E402


def _valid_payload(name: str) -> bytes:
    if name == "faa_nas_status":
        return b"<AIRPORT_STATUS_INFORMATION><Update_Time>Fri Dec 18 16:30:00 2026 GMT</Update_Time></AIRPORT_STATUS_INFORMATION>"
    if name == "faa_nas_events":
        return json.dumps([{
            "airportId": "ASE",
            "groundDelay": {
                "advisoryUrl": "https://www.fly.faa.gov/adv/adv_otherdis.jsp?advn=63&adv_date=12182026&facId=ASE"
            },
        }]).encode("utf-8")
    if name == "faa_atcscc_list":
        return b"<html><head><title>Database Results</title></head><body>ATCSCC ADVISORIES FOR 2026-12-18</body></html>"
    if name == "faa_atcscc_ops_plan":
        return b"<html><head><title>Current Operations Plan Advisory</title></head><body>OPERATIONS PLAN</body></html>"
    if name.startswith("faa_atcscc_adv_"):
        return b"<html><head><title>ATCSCC Advisory</title></head><body>ATCSCC ADVZY 063 ASE/ZDV</body></html>"
    if name == "noaa_sigmet_active":
        return b'[{"hazard":"TURB"}]'
    if name == "noaa_metar_bulk":
        return gzip.compress(b"raw_text,station_id\nKJFK 181630Z 27010KT 10SM CLR,KJFK\n", mtime=0)
    return b"{}"


class ArchiveAirspaceTests(unittest.TestCase):
    def test_collects_valid_feeds_chains_slots_and_rejects_soft_200_errors(self) -> None:
        def fake_fetcher(name: str, url: str, ext: str) -> FetchResult:
            if name == "faa_atcscc_list":
                # Simulate the real 2026-12-18 FAA bug: HTTP 200 containing <title>Error</title>
                return FetchResult(
                    name=name,
                    url=url,
                    ext=ext,
                    http_status=200,
                    raw_bytes=b"<html><head><title>Error</title></head><body>Invalid/Missing Input Data</body></html>",
                    error=None,
                )
            return FetchResult(name=name, url=url, ext=ext, http_status=200, raw_bytes=_valid_payload(name), error=None)

        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp)
            t1 = datetime(2026, 12, 18, 12, 17, tzinfo=timezone.utc)
            manifest_path = collect_snapshot(out_dir, now_utc=t1, fetcher=fake_fetcher, tsa_url=None)
            day_dir = manifest_path.parent
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

            # 6 base feeds + 1 linked advisory from faa_nas_events = 7 attempts; faa_atcscc_list rejected
            self.assertEqual(manifest["total_feed_attempts"], 7)
            self.assertEqual(manifest["successful_captures"], 6)
            self.assertEqual(len(manifest["failures"]), 1)
            self.assertEqual(manifest["failures"][0]["feed"], "faa_atcscc_list")
            self.assertIn("faa_atcscc_soft_error_page", manifest["failures"][0]["error"])
            self.assertEqual(manifest["merkle_root_sha256"], compute_merkle_root(manifest["feeds"]))

            slot1 = json.loads((day_dir / "1217Z" / "slot-manifest.json").read_text(encoding="utf-8"))
            self.assertEqual(slot1["prev_slot_manifest_sha256"], GENESIS_HASH)

            ok, errors = verify_day_dir(day_dir)
            self.assertTrue(ok, errors)

            # Append second slot -> verify unbroken hash chain across slots
            t2 = datetime(2026, 12, 18, 13, 17, tzinfo=timezone.utc)
            collect_snapshot(out_dir, now_utc=t2, fetcher=fake_fetcher, tsa_url=None)
            manifest2 = json.loads(manifest_path.read_text(encoding="utf-8"))
            self.assertEqual(manifest2["slot_count"], 2)
            self.assertEqual(manifest2["successful_captures"], 12)
            ok2, errors2 = verify_day_dir(day_dir)
            self.assertTrue(ok2, errors2)

            # Tamper with accounting -> verifier rejects
            manifest2["total_feed_attempts"] = 999
            manifest_path.write_text(json.dumps(manifest2), encoding="utf-8")
            ok_acct, acct_errors = verify_day_dir(day_dir)
            self.assertFalse(ok_acct)
            self.assertTrue(any("accounting mismatch" in e for e in acct_errors))

    def test_extract_event_advisory_urls_rejects_untrusted_hosts(self) -> None:
        raw = json.dumps([
            {"groundStop": {"advisoryUrl": "https://evil.example/adv/bad"}},
            {"groundDelay": {"advisoryUrl": "https://www.fly.faa.gov/adv/adv_otherdis.jsp?advn=63&adv_date=12182026&title=ATCSCC ADVZY 063 ASE/ZDV"}},
            {"groundDelay": {"advisoryUrl": "http://www.fly.faa.gov/adv/adv_otherdis.jsp?advn=64&adv_date=12182026"}},
        ]).encode("utf-8")
        urls = extract_event_advisory_urls(raw)
        self.assertEqual(len(urls), 1)
        self.assertEqual(urls[0][0], "faa_atcscc_adv_63")
        self.assertNotIn(" ", urls[0][1])
        self.assertIn("ATCSCC+ADVZY+063", urls[0][1])

    def test_verifier_rejects_tampered_artifact_and_broken_slot_chain(self) -> None:
        def ok_fetcher(name: str, url: str, ext: str) -> FetchResult:
            return FetchResult(name=name, url=url, ext=ext, http_status=200, raw_bytes=_valid_payload(name), error=None)

        with tempfile.TemporaryDirectory() as tmp:
            out_dir = Path(tmp)
            t1 = datetime(2026, 12, 18, 12, 17, tzinfo=timezone.utc)
            t2 = datetime(2026, 12, 18, 13, 17, tzinfo=timezone.utc)
            manifest_path = collect_snapshot(out_dir, now_utc=t1, fetcher=ok_fetcher, tsa_url=None)
            collect_snapshot(out_dir, now_utc=t2, fetcher=ok_fetcher, tsa_url=None)
            day_dir = manifest_path.parent

            # Break slot 1 manifest to test slot chain check
            s1_path = day_dir / "1217Z" / "slot-manifest.json"
            s1 = json.loads(s1_path.read_text(encoding="utf-8"))
            s1["slot"] = "1217Z-TAMPERED"
            s1_path.write_text(json.dumps(s1), encoding="utf-8")
            ok_chain, chain_errors = verify_day_dir(day_dir)
            self.assertFalse(ok_chain)
            self.assertTrue(any("slot chain broken" in e for e in chain_errors))


if __name__ == "__main__":
    unittest.main()
