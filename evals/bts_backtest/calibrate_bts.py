#!/usr/bin/env python3
"""
Empirical US DOT/BTS On-Time Performance causal calibration & backtest pipeline (v2).

Fixes v1 methodological flaws:
  1. Checks DESTINATION terminal METAR at scheduled ARRIVAL time (CRSElapsedTime
     or Dest-timezone CRSArrTime), never at Origin departure time.
  2. Evaluates ALL 4 IEM cloud layers (skyc1..4 / skyl1..4) so broken/overcast IFR
     ceilings above FEW/SCT layers (e.g., FEW005 OVC008) are not misclassified clear.
  3. Separates WeatherDelay vs NASDelay vs LateAircraftDelay instead of conflating
     non-weather NAS congestion with WeatherDelay or calling late inbound aircraft
     a "true negative carrier fault".
  4. Includes zero-departure hours across all train calendar days when deriving
     airport x UTC-hour p10 departure baselines (eliminating upward bias), and
     marks explicitly that BTS departures != adsb.lol 20nm proximity counts.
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

US_HUB_TIMEZONES: Dict[str, str] = {
    "ATL": "America/New_York", "JFK": "America/New_York", "LGA": "America/New_York",
    "EWR": "America/New_York", "BOS": "America/New_York", "MIA": "America/New_York",
    "FLL": "America/New_York", "MCO": "America/New_York", "CLT": "America/New_York",
    "PHL": "America/New_York", "DCA": "America/New_York", "IAD": "America/New_York",
    "BWI": "America/New_York", "DTW": "America/New_York", "TPA": "America/New_York",
    "RDU": "America/New_York", "PIT": "America/New_York", "CMH": "America/New_York",
    "CLE": "America/New_York", "RSW": "America/New_York", "PBI": "America/New_York",
    "IND": "America/Indiana/Indianapolis", "CVG": "America/New_York", "JAX": "America/New_York",
    "BDL": "America/New_York", "BUF": "America/New_York",
    "ORD": "America/Chicago", "MDW": "America/Chicago", "DFW": "America/Chicago",
    "DAL": "America/Chicago", "IAH": "America/Chicago", "HOU": "America/Chicago",
    "MSP": "America/Chicago", "AUS": "America/Chicago", "BNA": "America/Chicago",
    "STL": "America/Chicago", "MSY": "America/Chicago", "SAT": "America/Chicago",
    "MCI": "America/Chicago", "MKE": "America/Chicago", "MEM": "America/Chicago",
    "OKC": "America/Chicago", "OMA": "America/Chicago",
    "DEN": "America/Denver", "SLC": "America/Denver", "ABQ": "America/Denver",
    "BOI": "America/Boise",
    "PHX": "America/Phoenix",
    "LAX": "America/Los_Angeles", "SFO": "America/Los_Angeles", "SAN": "America/Los_Angeles",
    "SEA": "America/Los_Angeles", "LAS": "America/Los_Angeles", "PDX": "America/Los_Angeles",
    "SJC": "America/Los_Angeles", "OAK": "America/Los_Angeles", "SMF": "America/Los_Angeles",
    "SNA": "America/Los_Angeles", "ONT": "America/Los_Angeles", "BUR": "America/Los_Angeles",
    "ANC": "America/Anchorage", "FAI": "America/Anchorage",
    "HNL": "Pacific/Honolulu", "OGG": "Pacific/Honolulu", "KOA": "Pacific/Honolulu",
    "LIH": "Pacific/Honolulu", "SJU": "America/Puerto_Rico",
}

_STD_OFFSETS: Dict[str, int] = {
    "America/New_York": -5,
    "America/Indiana/Indianapolis": -5,
    "America/Chicago": -6,
    "America/Denver": -7,
    "America/Boise": -7,
    "America/Phoenix": -7,
    "America/Los_Angeles": -8,
    "America/Anchorage": -9,
    "Pacific/Honolulu": -10,
    "America/Puerto_Rico": -4,
}


def _us_dst_active(local_date: date) -> bool:
    """US Energy Policy Act 2005 DST rule: 2nd Sunday in March to 1st Sunday in November."""
    mar1 = date(local_date.year, 3, 1)
    dst_start = mar1 + timedelta(days=((6 - mar1.weekday()) % 7) + 7)
    nov1 = date(local_date.year, 11, 1)
    dst_end = nov1 + timedelta(days=((6 - nov1.weekday()) % 7))
    return dst_start <= local_date < dst_end


def local_time_to_utc(fdate: date, hour: int, minute: int, iata: str) -> Optional[datetime]:
    tz_name = US_HUB_TIMEZONES.get(iata.upper())
    if not tz_name:
        return None
    naive = datetime(fdate.year, fdate.month, fdate.day, hour, minute)
    try:
        return naive.replace(tzinfo=ZoneInfo(tz_name)).astimezone(timezone.utc)
    except ZoneInfoNotFoundError:
        offset_h = _STD_OFFSETS[tz_name]
        if tz_name not in ("America/Phoenix", "Pacific/Honolulu", "America/Puerto_Rico") and _us_dst_active(fdate):
            offset_h += 1
        return naive.replace(tzinfo=timezone(timedelta(hours=offset_h))).astimezone(timezone.utc)


def local_dep_to_utc(fdate: date, hour: int, minute: int, iata: str) -> Optional[datetime]:
    """Backwards-compatible alias for departure local-to-UTC conversion."""
    return local_time_to_utc(fdate, hour, minute, iata)


def scheduled_arr_to_utc(
    dep_ts: datetime,
    fdate: date,
    dest_iata: str,
    crs_elapsed_min: Optional[float],
    crs_arr_time: Optional[str],
) -> Optional[datetime]:
    """Align destination METAR to actual arrival schedule using CRSElapsedTime first,
    falling back to Dest-timezone CRSArrTime with overnight rollover handling."""
    if crs_elapsed_min is not None and crs_elapsed_min > 0:
        return dep_ts + timedelta(minutes=crs_elapsed_min)
    arr_hm = _parse_hhmm_local(crs_arr_time or "")
    if arr_hm is None:
        return None
    arr_ts = local_time_to_utc(fdate, arr_hm[0], arr_hm[1], dest_iata)
    if arr_ts is None:
        return None
    if arr_ts < dep_ts:
        next_day_ts = local_time_to_utc(fdate + timedelta(days=1), arr_hm[0], arr_hm[1], dest_iata)
        if next_day_ts is not None:
            return next_day_ts
    return arr_ts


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


def _parse_hhmm_local(time_str: str) -> Optional[Tuple[int, int]]:
    digits = "".join(ch for ch in (time_str or "") if ch.isdigit())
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
    """Matches DisruptionRuleEngine v3.1 terminal severity rules across ALL 4 cloud layers."""
    vis = _float_or_none(row.get("vsby"))
    gust = _float_or_none(row.get("gust"))
    wx = (row.get("wxcodes") or "").upper()

    if vis is not None and vis < 3.0:
        return True
    for layer in ("1", "2", "3", "4"):
        skyc = (row.get(f"skyc{layer}") or "").upper()
        skyl = _float_or_none(row.get(f"skyl{layer}"))
        if skyc in ("BKN", "OVC", "VV") and skyl is not None and skyl < 1000.0:
            return True
    if gust is not None and gust >= 30.0:
        return True
    return any(code in wx for code in SEVERITY_WX_CODES)


def load_iem_metar_index(metar_csv: Path) -> Dict[Tuple[str, str], List[Tuple[datetime, bool]]]:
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
    anchor_ts: datetime,
) -> Optional[bool]:
    start = anchor_ts - timedelta(hours=2)
    end = anchor_ts + timedelta(hours=1)
    candidates: List[Tuple[datetime, bool]] = []
    for day_delta in (-1, 0, 1):
        day_key = (anchor_ts + timedelta(days=day_delta)).strftime("%Y-%m-%d")
        candidates.extend(idx.get((airport, day_key), ()))
        if len(airport) == 3:
            candidates.extend(idx.get(("K" + airport, day_key), ()))
    matched = [sev for ts, sev in candidates if start <= ts <= end]
    if not matched:
        return None
    return any(matched)


def _metrics(tp: int, fp: int, fn: int, tn: int) -> Dict[str, object]:
    precision = tp / (tp + fp) if (tp + fp) else 0.0
    recall = tp / (tp + fn) if (tp + fn) else 0.0
    f1 = (2 * precision * recall / (precision + recall)) if (precision + recall) else 0.0
    clear_preds = fn + tn
    false_clear_rate = fn / clear_preds if clear_preds else 0.0
    return {
        "confusion_matrix": {"tp": tp, "fp": fp, "fn": fn, "tn": tn},
        "precision": round(precision, 4),
        "recall": round(recall, 4),
        "f1": round(f1, 4),
        "false_clear_rate_on_clear_pred": round(false_clear_rate, 4),
    }


def run_calibration(bts_csv: Path, metar_csv: Path, split_date: str) -> Tuple[Dict[str, object], Dict[str, object]]:
    metar_idx = load_iem_metar_index(metar_csv)
    split_dt = datetime.strptime(split_date, "%Y-%m-%d").date()

    # Train: record departures per (origin, utc_date_str, utc_hour) AND track all train UTC days/origins
    train_bucket_counts: Dict[Tuple[str, str, int], int] = Counter()
    train_days: set[str] = set()
    train_origins: set[str] = set()

    # Disaggregated test matrices
    wx_nas_tp = wx_nas_fp = wx_nas_fn = wx_nas_tn = 0
    wx_only_tp = wx_only_fp = wx_only_fn = wx_only_tn = 0
    wx_vs_carrier_tp = wx_vs_carrier_fp = wx_vs_carrier_fn = wx_vs_carrier_tn = 0
    late_ac_only_severe = 0
    late_ac_only_clear = 0
    nas_only_severe = 0
    nas_only_clear = 0

    unmatched_weather = 0
    unmapped_timezone = 0
    unmapped_arr_time = 0
    total_test_delayed = 0
    by_carrier_false_clear_wx_nas: Dict[str, List[int]] = defaultdict(lambda: [0, 0])
    by_carrier_false_clear_wx_only: Dict[str, List[int]] = defaultdict(lambda: [0, 0])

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
            dep_ts = local_time_to_utc(fdate, hm[0], hm[1], origin)
            if dep_ts is None:
                unmapped_timezone += 1
                continue
            cancelled = _float_or_zero(row.get("Cancelled")) >= 1.0

            if fdate < split_dt:
                if not cancelled:
                    utc_day = dep_ts.strftime("%Y-%m-%d")
                    train_days.add(utc_day)
                    train_origins.add(origin)
                    train_bucket_counts[(origin, utc_day, dep_ts.hour)] += 1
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
            arr_ts = scheduled_arr_to_utc(
                dep_ts, fdate, dest, _float_or_none(row.get("CRSElapsedTime")), row.get("CRSArrTime")
            )
            if arr_ts is None:
                # Fallback to dep_ts only if neither CRSElapsedTime nor CRSArrTime is present (counted transparently)
                unmapped_arr_time += 1
                arr_ts = dep_ts

            orig_sev = _window_weather_state(metar_idx, origin, dep_ts)
            dest_sev = _window_weather_state(metar_idx, dest, arr_ts)
            if orig_sev is None or dest_sev is None:
                unmatched_weather += 1
                continue

            pred_wx = orig_sev or dest_sev
            is_weather = weather_d > 0.0
            is_nas = nas_d > 0.0
            is_wx_or_nas = is_weather or is_nas
            is_carrier_only = carrier_d > 0.0 and not is_wx_or_nas and late_ac_d == 0.0
            is_late_ac_only = late_ac_d > 0.0 and carrier_d == 0.0 and not is_wx_or_nas
            is_nas_only = is_nas and not is_weather and carrier_d == 0.0 and late_ac_d == 0.0
            carrier = (row.get("Reporting_Airline") or "UNK").strip().upper()

            # View 1: Weather OR NAS (comparable to v1)
            if pred_wx and is_wx_or_nas:
                wx_nas_tp += 1
            elif pred_wx and not is_wx_or_nas:
                wx_nas_fp += 1
            elif not pred_wx and is_wx_or_nas:
                wx_nas_fn += 1
                by_carrier_false_clear_wx_nas[carrier][0] += 1
                by_carrier_false_clear_wx_nas[carrier][1] += 1
            else:
                wx_nas_tn += 1
                by_carrier_false_clear_wx_nas[carrier][1] += 1

            # View 2: Extreme WeatherDelay only vs all non-WeatherDelay rows
            if pred_wx and is_weather:
                wx_only_tp += 1
            elif pred_wx and not is_weather:
                wx_only_fp += 1
            elif not pred_wx and is_weather:
                wx_only_fn += 1
                by_carrier_false_clear_wx_only[carrier][0] += 1
                by_carrier_false_clear_wx_only[carrier][1] += 1
            else:
                wx_only_tn += 1
                by_carrier_false_clear_wx_only[carrier][1] += 1

            # View 3: Clean WeatherDelay vs pure CarrierDelay (excluding NAS/LateAircraft ambiguities)
            if is_weather or is_carrier_only:
                if pred_wx and is_weather:
                    wx_vs_carrier_tp += 1
                elif pred_wx and is_carrier_only:
                    wx_vs_carrier_fp += 1
                elif not pred_wx and is_weather:
                    wx_vs_carrier_fn += 1
                else:
                    wx_vs_carrier_tn += 1

            # Ambiguity buckets tracked explicitly (never quietly stuffed into "carrier fault")
            if is_late_ac_only:
                if pred_wx:
                    late_ac_only_severe += 1
                else:
                    late_ac_only_clear += 1
            if is_nas_only:
                if pred_wx:
                    nas_only_severe += 1
                else:
                    nas_only_clear += 1

    # Unbiased p10 departure baselines INCLUDING zero-departure UTC hours
    baselines_p10: Dict[str, int] = {}
    sorted_days = sorted(train_days)
    for origin in sorted(train_origins):
        icao = "K" + origin if len(origin) == 3 else origin
        for hour in range(24):
            counts = sorted(train_bucket_counts.get((origin, day, hour), 0) for day in sorted_days)
            baselines_p10[f"{icao}|{hour}"] = _percentile(counts, 0.10)

    wx_nas_stats = _metrics(wx_nas_tp, wx_nas_fp, wx_nas_fn, wx_nas_tn)
    wx_only_stats = _metrics(wx_only_tp, wx_only_fp, wx_only_fn, wx_only_tn)
    wx_vs_carrier_stats = _metrics(wx_vs_carrier_tp, wx_vs_carrier_fp, wx_vs_carrier_fn, wx_vs_carrier_tn)

    report: Dict[str, object] = {
        "schema_version": "bts-calibration-v2",
        "split_date": split_date,
        "alignment": "origin METAR at CRSDepTime [-2h,+1h] UTC; destination METAR at CRSElapsedTime/CRSArrTime [-2h,+1h] UTC; skyc1..4/skyl1..4",
        "train_calendar_utc_days": len(sorted_days),
        "train_airport_hour_buckets_incl_zero_hours": len(baselines_p10),
        "test_delayed_rows_with_causes": total_test_delayed,
        "test_rows_missing_metar": unmatched_weather,
        "test_rows_fallback_dep_time_for_dest": unmapped_arr_time,
        "skipped_unmapped_timezone_rows": unmapped_timezone,
        "test_rows_evaluated": wx_nas_tp + wx_nas_fp + wx_nas_fn + wx_nas_tn,
        "terminal_metar_vs_weather_or_nas": wx_nas_stats,
        "terminal_metar_vs_extreme_weather_only": wx_only_stats,
        "terminal_metar_vs_clean_weather_vs_carrier_only": wx_vs_carrier_stats,
        "ambiguity_buckets": {
            "late_aircraft_only_with_clear_terminal_metar": late_ac_only_clear,
            "late_aircraft_only_with_severe_terminal_metar": late_ac_only_severe,
            "nas_only_with_clear_terminal_metar": nas_only_clear,
            "nas_only_with_severe_terminal_metar": nas_only_severe,
        },
        "carrier_clear_prediction_audit_wx_or_nas": {
            k: {"false_clear": v[0], "total_clear_pred": v[1]} for k, v in sorted(by_carrier_false_clear_wx_nas.items())
        },
        "carrier_clear_prediction_audit_wx_only": {
            k: {"false_clear": v[0], "total_clear_pred": v[1]} for k, v in sorted(by_carrier_false_clear_wx_only.items())
        },
        "note": (
            "Terminal METAR alone cannot observe en-route convection, ATCSCC flow programs, or upstream tail rotations. "
            "Do NOT load BTS departure p10 baselines into adsb.lol 20nm radius proximity counters (incompatible units)."
        ),
    }

    baselines_out: Dict[str, object] = {
        "schema_version": "bts-departure-baselines-v2",
        "unit": "scheduled_operated_departures_per_utc_hour_including_zero_hours",
        "compatible_with_adsblol_20nm_proximity": False,
        "p10_by_icao_utc_hour": baselines_p10,
    }
    return report, baselines_out


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Causal US DOT/BTS + IEM METAR calibration pipeline (v2).")
    parser.add_argument("--bts-csv", type=Path, required=True, help="Path to BTS On-Time Performance CSV")
    parser.add_argument("--metar-csv", type=Path, required=True, help="Path to IEM ASOS/METAR CSV (skyc1..4, skyl1..4)")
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
