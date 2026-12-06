import io
import tempfile
import unittest
from collections import defaultdict
from contextlib import redirect_stdout
from pathlib import Path
from xml.sax.saxutils import quoteattr

import check_auction_tests
from check_auction_tests import INVARIANTS

GUARDS = sorted({test for tests in INVARIANTS.values() for test in tests})
OTHER = ("EngineTest", "the band includes its edges exactly")


def write_results(folder: Path, outcomes: dict[tuple[str, str], str]) -> None:
    """Writes one Gradle-style TEST-<class>.xml per class; an outcome is passed, failure, error or skipped."""
    by_class = defaultdict(list)
    for (suite, name), outcome in outcomes.items():
        by_class[suite].append((name, outcome))
    for suite, cases in by_class.items():
        classname = f"phd.nikhil.secondbell.{suite}"
        body = "".join(
            f"  <testcase name={quoteattr(name)} classname={quoteattr(classname)} time=\"0.001\">"
            + ("" if outcome == "passed" else f"<{outcome} message=\"x\"/>") + "</testcase>\n"
            for name, outcome in cases)
        (folder / f"TEST-{classname}.xml").write_text(
            f'<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name="{classname}" tests="{len(cases)}">\n'
            f"{body}</testsuite>\n", encoding="utf-8")


class CheckTest(unittest.TestCase):
    def check(self, outcomes: dict, min_tests: int = 0) -> tuple[list[str], bool]:
        with tempfile.TemporaryDirectory() as folder:
            write_results(Path(folder), outcomes)
            return check_auction_tests.check(check_auction_tests.read_outcomes(Path(folder)), min_tests)

    def all_passing(self) -> dict:
        return {test: "passed" for test in [*GUARDS, OTHER]}

    def test_passes_when_every_guarding_test_passed(self):
        lines, passed = self.check(self.all_passing(), min_tests=len(GUARDS) + 1)

        self.assertTrue(passed)
        self.assertEqual(f"PASS: {len(GUARDS) + 1} tests read", lines[-1])

    def test_a_renamed_guarding_test_reads_as_missing(self):
        outcomes = self.all_passing()
        del outcomes[("LessonGoldenTest", "trading reopens once at 8000 ms with 600 shares")]

        lines, passed = self.check(outcomes)

        self.assertFalse(passed)
        self.assertIn("  MISSING  LessonGoldenTest: trading reopens once at 8000 ms with 600 shares", lines)

    def test_a_skipped_guarding_test_fails(self):
        outcomes = self.all_passing()
        outcomes[("BookProjectionTest", "during the halt queued shares stay out of depth")] = "skipped"

        _, passed = self.check(outcomes)

        self.assertFalse(passed)

    def test_a_failure_anywhere_fails(self):
        outcomes = self.all_passing()
        outcomes[OTHER] = "failure"

        lines, passed = self.check(outcomes)

        self.assertFalse(passed)
        self.assertIn("FAILED: EngineTest: the band includes its edges exactly", lines)

    def test_an_error_counts_as_a_failure(self):
        outcomes = self.all_passing()
        outcomes[("EngineTest", "an order arriving at the deadline trades after the reopening")] = "error"

        lines, passed = self.check(outcomes)

        self.assertFalse(passed)
        self.assertIn("  FAILED   EngineTest: an order arriving at the deadline trades after the reopening", lines)

    def test_too_few_tests_fails(self):
        lines, passed = self.check(self.all_passing(), min_tests=195)

        self.assertFalse(passed)
        self.assertIn(f"Only {len(GUARDS) + 1} tests ran, expected at least 195", lines)


class MainTest(unittest.TestCase):
    def test_exit_status_follows_the_check(self):
        with tempfile.TemporaryDirectory() as folder:
            write_results(Path(folder), {test: "passed" for test in GUARDS})
            with redirect_stdout(io.StringIO()):
                self.assertEqual(0, check_auction_tests.main([folder]))
                self.assertEqual(1, check_auction_tests.main([folder, "--min-tests", "195"]))


if __name__ == "__main__":
    unittest.main()
