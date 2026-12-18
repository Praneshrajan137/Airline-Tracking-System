import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from calibrate_bts import run_calibration  # noqa: E402


class CalibrateBtsMathTests(unittest.TestCase):
    """Verifies temporal split, baseline p10 math, and confusion matrix on a micro synthetic CSV.
    NOT real BTS calibration evidence — run bts-backtest.yml on GitHub Actions for real DOT data."""

    def test_temporal_split_baseline_and_false_accusation_rate(self) -> None:
        bts_csv = "\n".join([
            "FlightDate,Reporting_Airline,Origin,Dest,CRSDepTime,DepDelayMinutes,ArrDelayMinutes,Cancelled,CarrierDelay,WeatherDelay,NASDelay,SecurityDelay,LateAircraftDelay",
            # Train rows (< 2026-07-01): ATL local 06:xx EDT == 10:xx UTC (2 on day 1, 4 on day 2)
            "2026-06-01,DL,ATL,JFK,0615,0,0,0,0,0,0,0,0",
            "2026-06-01,DL,ATL,ORD,0640,0,0,0,0,0,0,0,0",
            "2026-06-02,DL,ATL,JFK,0605,0,0,0,0,0,0,0,0",
            "2026-06-02,UA,ATL,ORD,0620,0,0,0,0,0,0,0,0",
            "2026-06-02,AA,ATL,DFW,0630,0,0,0,0,0,0,0,0",
            "2026-06-02,DL,ATL,BOS,0650,0,0,0,0,0,0,0,0",
            # Test rows (>= 2026-07-01): ATL local 06:00 EDT == 10:00 UTC
            "2026-07-01,DL,ATL,JFK,0600,60,65,0,0,65,0,0,0",   # TP: severe METAR at ATL, WeatherDelay=65
            "2026-07-02,UA,ATL,JFK,0600,90,95,0,0,0,95,0,0",   # FN: clear METAR at both, NASDelay=95 (false clear!)
            "2026-07-03,AA,ATL,JFK,0600,40,45,0,45,0,0,0,0",   # TN: clear METAR at both, CarrierDelay=45
            "2026-07-04,DL,ATL,JFK,0600,30,35,0,0,0,0,0,35",   # TN + late_aircraft_only
            "2026-07-05,DL,ATL,MIA,0600,50,55,0,55,0,0,0,0",   # Missing METAR at MIA -> excluded honestly
            "2026-07-06,DL,XYZ,MIA,0600,50,55,0,55,0,0,0,0",   # Unknown timezone -> skipped honestly
        ])
        metar_csv = "\n".join([
            "station,valid,vsby,gust,wxcodes,skyc1,skyl1",
            "ATL,2026-07-01 10:00,0.5,35,+TSRA,OVC,400",
            "JFK,2026-07-01 10:00,10.0,10,,FEW,25000",
            "ATL,2026-07-02 10:00,10.0,8,,FEW,25000",
            "JFK,2026-07-02 10:00,10.0,9,,FEW,25000",
            "ATL,2026-07-03 10:00,10.0,7,,CLR,",
            "JFK,2026-07-03 10:00,10.0,7,,CLR,",
            "ATL,2026-07-04 10:00,10.0,6,,CLR,",
            "JFK,2026-07-04 10:00,10.0,6,,CLR,",
        ])

        with tempfile.TemporaryDirectory() as tmp:
            t = Path(tmp)
            bp = t / "bts.csv"
            mp = t / "metar.csv"
            bp.write_text(bts_csv, encoding="utf-8")
            mp.write_text(metar_csv, encoding="utf-8")

            report, baselines = run_calibration(bp, mp, "2026-07-01")
            self.assertEqual(baselines["KATL|10"], 2)
            self.assertEqual(report["confusion_matrix"], {"tp": 1, "fp": 0, "fn": 1, "tn": 2})
            self.assertEqual(report["test_rows_missing_metar"], 1)
            self.assertEqual(report["skipped_unmapped_timezone_rows"], 1)
            self.assertEqual(report["precision_wx_or_nas"], 1.0)
            self.assertEqual(report["recall_wx_or_nas"], 0.5)
            self.assertAlmostEqual(report["false_accusation_rate_on_clear_pred"], 1 / 3, places=3)
            self.assertEqual(report["late_aircraft_only_among_true_negatives"], 1)


if __name__ == "__main__":
    unittest.main()
