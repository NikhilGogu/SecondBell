import copy
import io
import json
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path

import check_trips
from check_trips import Limits


def trip(wave: int, bell_after_start: float, seconds: float, frames: int, departure_minus_bell: float) -> dict:
    return {"wave": f"captured-{wave}", "bellAfterStartLog": bell_after_start, "departureToArrival": seconds,
            "movingFrames": frames, "departureMinusBell": departure_minus_bell,
            "sheet": {"file": f"trip-{wave}.png"}}


# The reviewed take of 6 December 2026 (docs/demo-capture/README.md).
REVIEWED = {
    "clip": "take-window-2.mp4", "codec": "h264", "width": 864, "height": 864, "frameRate": "30/1",
    "audioStreams": 0, "sha256": "8c618ef5",
    "trips": [trip(1, 8.058, 2.000, 22, 0.018), trip(2, 8.056, 1.533, 18, 0.164), trip(3, 8.032, 1.633, 17, 0.058)],
}


def with_changes(**changes) -> dict:
    report = copy.deepcopy(REVIEWED)
    report.update(changes)
    return report


class ProblemsTest(unittest.TestCase):
    def test_the_reviewed_take_passes(self):
        self.assertEqual([], check_trips.problems_in(REVIEWED, Limits()))

    def test_a_slow_trip_fails_on_that_wave(self):
        report = with_changes(trips=[trip(1, 8.058, 3.1, 30, 0.018)])

        problems = check_trips.problems_in(report, Limits(waves=1))

        self.assertEqual(1, len(problems))
        self.assertIn("captured-1: trip took 3.1 s", problems[0])

    def test_a_late_bell_fails(self):
        report = with_changes(trips=[trip(1, 16.4, 1.6, 18, 0.05)])

        self.assertIn("bell 16.4 s", check_trips.problems_in(report, Limits(waves=1))[0])

    def test_an_audio_stream_and_another_size_fail(self):
        problems = check_trips.problems_in(with_changes(audioStreams=1, width=1280), Limits())

        self.assertEqual(["clip: 1 audio streams, expected none", "clip: frame size is 1280x864, expected 864x864"],
                         problems)

    def test_a_missing_wave_fails(self):
        report = with_changes(trips=REVIEWED["trips"][:2])

        self.assertIn("clip: 2 trips, expected 3", check_trips.problems_in(report, Limits())[0])

    def test_departures_that_drift_from_the_bell_fail_even_inside_the_limits(self):
        report = with_changes(trips=[trip(1, 8.05, 1.6, 18, -0.2), trip(2, 8.05, 1.6, 18, 0.45)])

        problems = check_trips.problems_in(report, Limits(waves=2))

        self.assertEqual(1, len(problems))
        self.assertIn("did not keep pace", problems[0])

    def test_reads_trips_that_windows_powershell_wrapped_in_value(self):
        report = with_changes(trips={"value": REVIEWED["trips"], "Count": 3})

        self.assertEqual([], check_trips.problems_in(report, Limits()))


class MainTest(unittest.TestCase):
    def run_main(self, report: dict, *options: str) -> tuple[int, str]:
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "analysis.json"
            path.write_text(json.dumps(report), encoding="utf-8-sig")
            stdout = io.StringIO()
            with redirect_stdout(stdout):
                status = check_trips.main([str(path), *options])
        return status, stdout.getvalue()

    def test_a_file_written_with_a_byte_order_mark_passes(self):
        status, output = self.run_main(REVIEWED)

        self.assertEqual(0, status)
        self.assertIn("PASS", output)
        self.assertIn("sheet trip-2.png", output)

    def test_options_set_the_waves_and_the_frame_size(self):
        report = with_changes(width=1280, height=1240, trips=REVIEWED["trips"][:1])

        status, _ = self.run_main(report, "--waves", "1", "--size", "1280x1240")

        self.assertEqual(0, status)


if __name__ == "__main__":
    unittest.main()
