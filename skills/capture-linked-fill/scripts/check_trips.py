#!/usr/bin/env python3
"""Checks a Capture-Emulator.ps1 analysis of the linked fill: the clip's format, then each wave's bell and trip.

    check_trips.py <clip>.analysis/analysis.json [--waves 3] [--size 864x864]

Exits 0 when every check passes. The limits are set around the measurements of 6 December 2026 in
docs/demo-capture/README.md: bells 8.03 to 8.66 s after the wave start, trips of 1.53 to 2.00 s with 17 to
22 moving frames, departures 0.02 to 0.16 s after the bell.
"""
from __future__ import annotations

import argparse
import json
import sys
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class Limits:
    waves: int = 3
    size: str = "864x864"
    frame_rate: str = "30/1"
    bell_after_start_s: tuple[float, float] = (7.9, 9.0)
    trip_s: tuple[float, float] = (1.3, 2.5)
    min_moving_frames: int = 10
    departure_minus_bell_s: tuple[float, float] = (-0.25, 0.5)
    max_departure_spread_s: float = 0.3


def as_list(value: object) -> list:
    """Windows PowerShell 5.1 can write an array as {"value": [...], "Count": n}; PowerShell 7 writes a list."""
    if value is None:
        return []
    if isinstance(value, dict):
        return list(value["value"]) if "value" in value else [value]
    return list(value)


def within(value: float | None, bounds: tuple[float, float]) -> bool:
    return value is not None and bounds[0] <= value <= bounds[1]


def clip_problems(report: dict, limits: Limits) -> list[str]:
    problems = []
    if report.get("codec") != "h264":
        problems.append(f"codec is {report.get('codec')}, expected h264")
    if report.get("audioStreams") != 0:
        problems.append(f"{report.get('audioStreams')} audio streams, expected none")
    if report.get("frameRate") != limits.frame_rate:
        problems.append(f"frame rate is {report.get('frameRate')}, expected {limits.frame_rate}")
    size = f"{report.get('width')}x{report.get('height')}"
    if size != limits.size:
        problems.append(f"frame size is {size}, expected {limits.size}")
    return problems


def trip_problems(trip: dict, limits: Limits) -> list[str]:
    problems = []
    if not within(trip.get("bellAfterStartLog"), limits.bell_after_start_s):
        problems.append(f"bell {trip.get('bellAfterStartLog')} s after the wave start, outside {limits.bell_after_start_s}")
    if not within(trip.get("departureToArrival"), limits.trip_s):
        problems.append(f"trip took {trip.get('departureToArrival')} s, outside {limits.trip_s}")
    if (trip.get("movingFrames") or 0) < limits.min_moving_frames:
        problems.append(f"{trip.get('movingFrames')} moving frames, fewer than {limits.min_moving_frames}")
    if not within(trip.get("departureMinusBell"), limits.departure_minus_bell_s):
        problems.append(f"departure {trip.get('departureMinusBell')} s from the bell, outside {limits.departure_minus_bell_s}")
    return problems


def spread_problems(trips: list[dict], limits: Limits) -> list[str]:
    """A steady departure-minus-bell offset across waves shows the recording kept pace with the guest clock."""
    offsets = [trip["departureMinusBell"] for trip in trips if trip.get("departureMinusBell") is not None]
    if len(offsets) < 2 or max(offsets) - min(offsets) <= limits.max_departure_spread_s:
        return []
    return [f"departure minus bell spreads {max(offsets) - min(offsets):.3f} s across waves, "
            f"more than {limits.max_departure_spread_s} s: the recording did not keep pace"]


def problems_in(report: dict, limits: Limits) -> list[str]:
    trips = as_list(report.get("trips"))
    problems = [f"clip: {problem}" for problem in clip_problems(report, limits)]
    if len(trips) != limits.waves:
        problems.append(f"clip: {len(trips)} trips, expected {limits.waves}; was -WaveTimings given?")
    for trip in trips:
        problems += [f"{trip.get('wave')}: {problem}" for problem in trip_problems(trip, limits)]
    return problems + spread_problems(trips, limits)


def describe(report: dict) -> list[str]:
    lines = [f"{report.get('clip')}: {report.get('codec')} {report.get('width')}x{report.get('height')} at "
             f"{report.get('frameRate')}, {report.get('audioStreams')} audio streams, sha256 {report.get('sha256')}"]
    for trip in as_list(report.get("trips")):
        lines.append(f"  {trip.get('wave')}: bell {trip.get('bellAfterStartLog')} s after the start, trip "
                     f"{trip.get('departureToArrival')} s over {trip.get('movingFrames')} frames, departure "
                     f"{trip.get('departureMinusBell')} s from the bell, sheet {(trip.get('sheet') or {}).get('file')}")
    return lines


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Check the linked fill in a Capture-Emulator.ps1 analysis.")
    parser.add_argument("analysis", type=Path, help="the analysis.json beside the clip")
    parser.add_argument("--waves", type=int, default=Limits.waves, help="waves played during the clip")
    parser.add_argument("--size", default=Limits.size, help="frame size the crop gives, WIDTHxHEIGHT")
    args = parser.parse_args(argv)
    report = json.loads(args.analysis.read_text(encoding="utf-8-sig"))
    problems = problems_in(report, Limits(waves=args.waves, size=args.size))
    print("\n".join(describe(report)))
    if problems:
        print("FAIL\n  " + "\n  ".join(problems))
        return 1
    print("PASS: format, bells and trips are within limits. Now look at every trip sheet.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
