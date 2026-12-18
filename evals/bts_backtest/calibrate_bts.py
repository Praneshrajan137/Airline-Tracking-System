#!/usr/bin/env python3
"""
Empirical US DOT/BTS On-Time Performance calibration & backtest pipeline.

Joins real historical BTS airline-reported delay-cause labels
  (CarrierDelay, WeatherDelay, NASDelay, SecurityDelay, LateAircraftDelay)
with Iowa Environmental Mesonet (IEM) historical ASOS/METAR observations
(both free for commercial reuse) using a STRICT temporal train/test split:
  - Train (< split_date): derives airport x UTC-hour p10/p50/p90 departure baselines.
  - Test (>= split_date): measures real precision, recall, F1, and false-accusation
    rate of terminal-weather corroboration WITHOUT tuning thresholds on test data.
"""

from __future__ import annotations

import argparse
import csv
import json
import math
import sys
from collections import Counter, defaultdict
from datetime import date, datetime, timedelta, timezone
from pathlib import Path
from typing import Dict, List, Optional, Tuple
from zoneinfo import ZoneInfo, ZoneInfoNotFoundError

SEVERITY_WX_CODES = ("TS", "FZ", "GR", "+SN", "SQ", "WS", "VA")

# BTS CRSDepTime is strictly local wall-clock time at Origin; never compare directly to UTC METARs.
US_HUB_TIMEZONES: Dict[str, str] = {
    "ATL": "America/New_York", "JFK": "America/New_York", "LGA": "America/New_York",
    "EWR": "America/New_York", "BOS": "America/New_York", "MIA": "America/New_York",
    "FLL": "America/New_York", "MCO": "America/New_York", "CLT": "America/New_York",
    "PHL": "America/New_York", "DCA": "America/New_York", "IAD": "America/New_York",
    "BWI": "America/New_York", "DTW": "America/New_York", "TPA": "America/New_York",
    "ORD": "America/Chicago", "MDW": "America/Chicago", "DFW": "America/Chicago",
    "DAL": "America/Chicago", "IAH": "America/Chicago", "HOU": "America/Chicago",
    "MSP": "America/Chicago", "AUS": "America/Chicago", "BNA": "America/Chicago",
    "STL": "America/Chicago", "MSY": "America/Chicago",
    "DEN": "America/Denver", "SLC": "America/Denver",
    "PHX": "America/Phoenix",
    "LAX": "America/Los_Angeles", "SFO": "America/Los_Angeles", "SAN": "America/Los_Angeles",
    "SEA": "America/Los_Angeles", "LAS": "America/Los_Angeles", "PDX": "America/Los_Angeles",
    "SJC": "America/Los_Angeles", "OAK": "America/Los_Angeles",
    "ANC": "America/Anchorage", "FAI": "America/Anchorage",
    "HNL": "Pacific/Honolulu", "OGG": "Pacific/Honolulu",
}


def _us_dst_active(local_date: date) -> bool:
    """US Energy Policy Act 2005 DST rule: 2nd Sunday in March to 1st Sunday in November."""
    mar1 = date(local_date.year, 3, 1)
    dst_start = mar1 + timedelta(days=((6 - mar1.weekday()) % 7) + 7)
    nov1 = date(local_date.year, 11, 1)
    dst_end = nov1 + timedelta(days=((6 - nov1.weekday()) % 7))
    return dst_start <= local_date < dst_end


def local_dep_to_utc(fdate: date, hour: int, minute: int, iata: str) -> Optional[datetime]:
    tz_name = US_HUB_TIMEZONES.get(iata.upper())
    if not tz_name:
        return None
    naive = datetime(fdate.year, fdate.month, fdate.day, hour, minute)
    try:
        return naive.replace(tzinfo=ZoneInfo(tz_name)).astimezone(timezone.utc)
    except ZoneInfoNotFoundError:
        std_offsets = {
            "America/New_York": -5,
            "America/Chicago": -6,
            "America/Denver": -7,
            "America/Phoenix": -7,
            "America/Los_Angeles": -8,
            "America/Anchorage": -9,
            "Pacific/Honolulu": -10,
        }
        offset_h = std_offsets[tz_name]
        if tz_name not in ("America/Phoenix", "Pacific/Honolulu") and _us_dst_active(fdate):
            offset_h += 1
        return naive.replace(tzinfo=timezone(timedelta(hours=offset_h))).astimezone(timezone.utc)


def _float_or_zero(value: Optional[str]) -> float:
    if value is None or value.strip() == "":
        return 0.0
    try:
        return float(value.strip())
    except ValueError:
        return 0.0


def _float_or_none(value: Optional[str]) -> Optional[float]:
    if value is None or value.strip() in ("", "M", "null"):
        return None
    try:
        return float(value.strip())
    except ValueError:
        return None


def _percentile(sorted_vals: List[int], pct: float) -> int:
    if not sorted_vals:
        return 0
    idx = min(len(sorted_vals) - 1, max(0, int(math.floor(pct * (len(sorted_vals) - 1)))))
    return sorted_vals[idx]


def _parse_hhmm_local(crs_dep_time: str) -> Optional[Tuple[int, int]]:
    digits = "".join(ch for ch in (crs_dep_time or "") if ch.isdigit())
    if not digits:
        return None
    padded = digits.zfill(4)
    hour = int(padded[:2])
    minute = int(padded[2:4])
    if hour == 24:
        hour = 0
    if not (0 <= hour <= 23 and 0 <= minute <= 59):
        return None
    return (hour, minute)


def is_iem_severe(row: Dict[str, str]) -> bool:
    """Matches DisruptionRuleEngine v3.1 terminal severity rules against IEM ASOS columns."""
    vis = _float_or_none(row.get("vsby"))
    gust = _float_or_none(row.get("gust"))
    wx = (row.get("wxcodes") or "").upper()
    skyc1 = (row.get("skyc1") or "").upper()
    skyl1 = _float_or_none(row.get("skyl1"))

    if vis is not None and vis < 3.0:
        return True
    if skyc1 in ("BKN", "OVC", "VV") and skyl1 is not None and skyl1 < 1000.0:
        return True
    if gust is not None and gust >= 30.0:
        return True
    return any(code in wx for code in SEVERITY_WX_CODES)


def load_iem_metar_index(metar_csv: Path) -> Dict[Tuple[str, str], List[Tuple[datetime, bool]]]:
    """Indexes IEM observations by (IATA/station_upper, YYYY-MM-DD) -> [(timestamp, is_severe)]."""
    idx: Dict[Tuple[str, str], List[Tuple[datetime, bool]]] = defaultdict(list)
    with metar_csv.open("r", encoding="utf-8", newline="") as fh:
        reader = csv.DictReader(fh)
        for row in reader:
            station = (row.get("station") or "").strip().upper()
            valid = (row.get("valid") or "").strip()
            if not station or not valid:
                continue
            try:
                ts = datetime.strptime(valid[:16], "%Y-%m-%d %H:%M").replace(tzinfo=timezone.utc)
            except ValueError:
                continue
            idx[(station, ts.strftime("%Y-%m-%d"))].append((ts, is_iem_severe(row)))
    return idx


def _window_weather_state(
    idx: Dict[Tuple[str, str], List[Tuple[datetime, bool]]],
    airport: str,
    dep_ts: datetime,
) -> Optional[bool]:
    """Returns True (severe), False (clear/non-severe), or None (no observation within [-2h,+1h])."""
    start = dep_ts - timedelta(hours=2)
    end = dep_ts + timedelta(hours=1)
    candidates: List[Tuple[datetime, bool]] = []
    for day_delta in (-1, 0, 1):
        day_key = (dep_ts + timedelta(days=day_delta)).strftime("%Y-%m-%d")
        candidates.extend(idx.get((airport, day_key), ()))
        # Handle K-prefixed US ICAO vs 3-letter IEM station IDs
        if len(airport) == 3:
            candidates.extend(idx.get(("K" + airport, day_key), ()))
    matched = [sev for ts, sev in candidates if start <= ts <= end]
    if not matched:
        return None
    return any(matched)


def run_calibration(bts_csv: Path, metar_csv: Path, split_date: str) -> Tuple[Dict[str, object], Dict[str, int]]:
    metar_idx = load_iem_metar_index(metar_csv)
    split_dt = datetime.strptime(split_date, "%Y-%m-%d").date()

    # Train: count departures per (ICAO-like origin, date, hour)
    train_bucket_counts: Dict[Tuple[str, str, int], int] = Counter()

    # Test confusion matrix for delayed flights (>=15m arrival delay) with terminal METAR coverage
    tp = fp = fn = tn = 0
    unmatched_weather = 0
    unmapped_timezone = 0
    total_test_delayed = 0
    late_aircraft_only_clear = 0
    by_carrier_false_clear: Dict[str, List[int]] = defaultdict(lambda: [0, 0])  # [false_clear, total_clear_pred]

    with bts_csv.open("r", encoding="utf-8", newline="") as fh:
        reader = csv.DictReader(fh)
        for row in reader:
            date_str = (row.get("FlightDate") or "").strip()
            origin = (row.get("Origin") or "").strip().upper()
            dest = (row.get("Dest") or "").strip().upper()
            hm = _parse_hhmm_local(row.get("CRSDepTime") or "")
            if not date_str or not origin or not dest or hm is None:
                continue
            try:
                fdate = datetime.strptime(date_str[:10], "%Y-%m-%d").date()
            except ValueError:
                continue
            dep_ts = local_dep_to_utc(fdate, hm[0], hm[1], origin)
            if dep_ts is None:
                unmapped_timezone += 1
                continue
            cancelled = _float_or_zero(row.get("Cancelled")) >= 1.0

            if fdate < split_dt:
                if not cancelled:
                    train_bucket_counts[(origin, dep_ts.strftime("%Y-%m-%d"), dep_ts.hour)] += 1
                continue

            arr_delay = _float_or_zero(row.get("ArrDelayMinutes"))
            if arr_delay < 15.0 and not cancelled:
                continue

            carrier_d = _float_or_zero(row.get("CarrierDelay"))
            weather_d = _float_or_zero(row.get("WeatherDelay"))
            nas_d = _float_or_zero(row.get("NASDelay"))
            late_ac_d = _float_or_zero(row.get("LateAircraftDelay"))
            if not any((carrier_d, weather_d, nas_d, late_ac_d)):
                continue

            total_test_delayed += 1
            orig_sev = _window_weather_state(metar_idx, origin, dep_ts)
            dest_sev = _window_weather_state(metar_idx, dest, dep_ts)
            if orig_sev is None or dest_sev is None:
                unmatched_weather += 1
                continue

            pred_wx_or_nas = orig_sev or dest_sev
            actual_wx_or_nas = (weather_d > 0.0) or (nas_d > 0.0)
            carrier = (row.get("Reporting_Airline") or "UNK").strip().upper()

            if pred_wx_or_nas and actual_wx_or_nas:
                tp += 1
            elif pred_wx_or_nas and not actual_wx_or_nas:
                fp += 1
            elif not pred_wx_or_nas and actual_wx_or_nas:
                fn += 1
                by_carrier_false_clear[carrier][0] += 1
                by_carrier_false_clear[carrier][1] += 1
            else:
                tn += 1
                by_carrier_false_clear[carrier][1] += 1
                if late_ac_d > 0.0 and carrier_d == 0.0:
                    late_aircraft_only_clear += 1

    # Aggregate p10 baselines per (origin|hour) from train split
    grouped: Dict[Tuple[str, int], List[int]] = defaultdict(list)
    for (origin, _day, hour), count in train_bucket_counts.items():
        grouped[(origin, hour)].append(count)

    baselines_p10: Dict[str, int] = {}
    for (origin, hour), counts in sorted(grouped.items()):
        counts_sorted = sorted(counts)
        icao_key = ("K" + origin if len(origin) == 3 else origin) + f"|{hour}"
        baselines_p10[icao_key] = _percentile(counts_sorted, 0.10)

    precision = tp / (tp + fp) if (tp + fp) else 0.0
    recall = tp / (tp + fn) if (tp + fn) else 0.0
    f1 = (2 * precision * recall / (precision + recall)) if (precision + recall) else 0.0
    clear_preds = fn + tn
    false_accusation_rate = fn / clear_preds if clear_preds else 0.0

    report: Dict[str, object] = {
        "schema_version": "bts-calibration-v1",
        "split_date": split_date,
        "train_airport_hour_buckets": len(baselines_p10),
        "test_delayed_rows_with_causes": total_test_delayed,
        "test_rows_missing_metar": unmatched_weather,
        "skipped_unmapped_timezone_rows": unmapped_timezone,
        "test_rows_evaluated": tp + fp + fn + tn,
        "confusion_matrix": {"tp": tp, "fp": fp, "fn": fn, "tn": tn},
        "precision_wx_or_nas": round(precision, 4),
        "recall_wx_or_nas": round(recall, 4),
        "f1_wx_or_nas": round(f1, 4),
        "false_accusation_rate_on_clear_pred": round(false_accusation_rate, 4),
        "late_aircraft_only_among_true_negatives": late_aircraft_only_clear,
        "note": "Terminal METAR alone cannot see en-route weather, ATCSCC flow programs, or upstream tail rotations; fn reflects true misses that motivate FAA NAS/ATCSCC archival.",
        "carrier_clear_prediction_audit": {
            k: {"false_clear": v[0], "total_clear_pred": v[1]} for k, v in sorted(by_carrier_false_clear.items())
        },
    }
    return report, baselines_p10


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Calibrate airport-hour baselines and terminal-weather accuracy against US DOT/BTS data.")
    parser.add_argument("--bts-csv", type=Path, required=True, help="Path to BTS On-Time Performance CSV")
    parser.add_argument("--metar-csv", type=Path, required=True, help="Path to IEM ASOS/METAR CSV")
    parser.add_argument("--split-date", type=str, required=True, help="Strict temporal train/test split YYYY-MM-DD")
    parser.add_argument("--out-dir", type=Path, default=Path("bts-out"), help="Output directory")
    args = parser.parse_args(argv)

    report, baselines = run_calibration(args.bts_csv, args.metar_csv, args.split_date)
    args.out_dir.mkdir(parents=True, exist_ok=True)
    (args.out_dir / "calibration-report.json").write_text(json.dumps(report, indent=2), encoding="utf-8")
    (args.out_dir / "airport-baselines.json").write_text(json.dumps(baselines, indent=2, sort_keys=True), encoding="utf-8")
    print(json.dumps(report, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
