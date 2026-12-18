import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from calibrate_bts import is_iem_severe, run_calibration  # noqa: E402


class CalibrateBtsCausalTests(unittest.TestCase):
    """Unit tests verifying arrival-time alignment, skyc1..4 IFR detection,
    zero-hour p10 inclusion, and separated Weather/NAS/LateAircraft matrices.
    NOT real BTS calibration evidence — run bts-backtest.yml on GitHub Actions for DOT data."""

    def test_skyc2_ifr_ceiling_is_detected_as_severe(self) -> None:
        self.assertTrue(is_iem_severe({
            "vsby": "10.0",
            "gust": "M",
            "wxcodes": "",
            "skyc1": "FEW",
            "skyl1": "500",
            "skyc2": "OVC",
            "skyl2": "800",
        }))
        self.assertFalse(is_iem_severe({
            "vsby": "10.0",
            "gust": "12",
            "wxcodes": "",
            "skyc1": "FEW",
            "skyl1": "500",
            "skyc2": "SCT",
            "skyl2": "5000",
        }))

    def test_arrival_aligned_dest_metar_zero_hours_and_disaggregated_matrices(self) -> None:
        bts_csv = "\n".join([
            "FlightDate,Reporting_Airline,Origin,Dest,CRSDepTime,CRSArrTime,CRSElapsedTime,DepDelayMinutes,ArrDelayMinutes,Cancelled,CarrierDelay,WeatherDelay,NASDelay,SecurityDelay,LateAircraftDelay",
            # Train (< 2026-07-01): 2 days -> ATL UTC 10h has 2 on day1 and 4 on day2; hour 00h has 0 on both days
            "2026-06-01,DL,ATL,JFK,0615,0830,135,0,0,0,0,0,0,0,0",
            "2026-06-01,DL,ATL,ORD,0640,0755,135,0,0,0,0,0,0,0,0",
            "2026-06-02,DL,ATL,JFK,0605,0820,135,0,0,0,0,0,0,0,0",
            "2026-06-02,UA,ATL,ORD,0620,0735,135,0,0,0,0,0,0,0,0",
            "2026-06-02,AA,ATL,DFW,0630,0745,135,0,0,0,0,0,0,0,0",
            "2026-06-02,DL,ATL,BOS,0650,0915,145,0,0,0,0,0,0,0,0",
            # Test 1: JFK -> LAX transcon: dep 06:00 EDT = 10:00Z (clear at JFK & LAX at 10:00Z),
            # arr 16:00Z (CRSElapsedTime=360m) where LAX has FEW005 OVC008 in skyc2! Must be TP!
            "2026-07-01,DL,JFK,LAX,0600,0900,360,65,65,0,0,65,0,0,0",
            # Test 2: pure NASDelay under clear weather (FN in wx_or_nas, NOT counted against extreme_weather_only)
            "2026-07-02,UA,ATL,JFK,0600,0815,135,90,95,0,0,0,95,0,0",
            # Test 3: pure CarrierDelay under clear weather (TN everywhere)
            "2026-07-03,AA,ATL,JFK,0600,0815,135,40,45,0,45,0,0,0,0",
            # Test 4: pure LateAircraftDelay under clear weather (tracked in ambiguity bucket!)
            "2026-07-04,DL,ATL,JFK,0600,0815,135,30,35,0,0,0,0,0,35",
            # Test 5: missing dest METAR -> excluded honestly
            "2026-07-05,DL,ATL,MIA,0600,0800,120,50,55,0,55,0,0,0,0",
            # Test 6: unmapped origin timezone -> skipped honestly
            "2026-07-06,DL,XYZ,MIA,0600,0800,120,50,55,0,55,0,0,0,0",
        ])
        metar_csv = "\n".join([
            "station,valid,vsby,gust,wxcodes,skyc1,skyl1,skyc2,skyl2",
            "JFK,2026-07-01 10:00,10.0,8,,CLR,,M,M",
            "LAX,2026-07-01 10:00,10.0,8,,CLR,,M,M",
            "LAX,2026-07-01 16:00,10.0,8,,FEW,500,OVC,800",
            "ATL,2026-07-02 10:00,10.0,8,,CLR,,M,M",
            "JFK,2026-07-02 12:15,10.0,8,,CLR,,M,M",
            "ATL,2026-07-03 10:00,10.0,7,,CLR,,M,M",
            "JFK,2026-07-03 12:15,10.0,7,,CLR,,M,M",
            "ATL,2026-07-04 10:00,10.0,6,,CLR,,M,M",
            "JFK,2026-07-04 12:15,10.0,6,,CLR,,M,M",
        ])

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            bp = t / "bts.csv"
            mp = t / "metar.csv"
            bp.write_text(bts_csv, encoding="utf-8")
            mp.write_text(metar_csv, encoding="utf-8")

            report, baselines = run_calibration(bp, mp, "2026-07-01")
            p10 = baselines["p10_by_icao_utc_hour"]
            self.assertFalse(baselines["compatible_with_adsblol_20nm_proximity"])
            self.assertEqual(p10["KATL|10"], 2)
            self.assertEqual(p10["KATL|0"], 0)
            self.assertEqual(report["train_airport_hour_buckets_incl_zero_hours"], 24)
            self.assertEqual(report["test_rows_missing_metar"], 1)
            self.assertEqual(report["skipped_unmapped_timezone_rows"], 1)

            self.assertEqual(report["terminal_metar_vs_weather_or_nas"]["confusion_matrix"], {"tp": 1, "fp": 0, "fn": 1, "tn": 2})
            self.assertEqual(report["terminal_metar_vs_extreme_weather_only"]["confusion_matrix"], {"tp": 1, "fp": 0, "fn": 0, "tn": 3})
            self.assertEqual(report["terminal_metar_vs_clean_weather_vs_carrier_only"]["confusion_matrix"], {"tp": 1, "fp": 0, "fn": 0, "tn": 1})
            self.assertEqual(report["ambiguity_buckets"]["late_aircraft_only_with_clear_terminal_metar"], 1)
            self.assertEqual(report["ambiguity_buckets"]["nas_only_with_clear_terminal_metar"], 1)


if __name__ == "__main__":
    unittest.main()
