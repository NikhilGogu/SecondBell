#!/usr/bin/env python3
"""Reads Gradle's JUnit XML results and confirms that every test guarding an auction invariant ran and passed.

    check_auction_tests.py app/build/test-results/testDebugUnitTest [--min-tests 195]

Exits 1 when a guarding test is missing, failed or skipped, when any other test failed or was skipped, or
when fewer than --min-tests tests ran. A renamed guarding test reads as missing: update INVARIANTS with it.
"""
from __future__ import annotations

import argparse
import sys
import xml.etree.ElementTree as ElementTree
from pathlib import Path

PASSED, FAILED, SKIPPED, MISSING = "passed", "failed", "skipped", "missing"

# Each invariant and the tests (class, test name) that check it. EngineTest's random flow test rebuilds every
# order's outcome from the event ledger alone, so it guards conservation and the receipts.
INVARIANTS: dict[str, list[tuple[str, str]]] = {
    "Every share is conserved and a replay is identical": [
        ("EngineTest", "random order flow conserves every share and replays identically"),
        ("LessonGoldenTest", "every seller sells all 200 shares under both rules in both lessons"),
    ],
    "Nothing fills during the pause: orders that arrive queue for the reopening": [
        ("EngineTest", "a sweep pauses at the first print outside the band and queues the rest"),
        ("EngineTest", "an order arriving at the deadline trades after the reopening"),
        ("LessonGoldenTest", "the halt queues S6 to S8 and every returning buyer"),
        ("BookProjectionTest", "during the halt queued shares stay out of depth"),
        ("DeskOrdersTest", "every desk order waits for the reopening auction when trading pauses"),
    ],
    "Trading halts once and reopens once, at 8.0 s, with all 600 queued shares": [
        ("LessonGoldenTest", "pausing halts once when S6 would trade below 9700"),
        ("LessonGoldenTest", "trading reopens once at 8000 ms with 600 shares"),
        ("RecordedDesksTest", "each card reopens once at its reviewed price with all 600 queued shares"),
    ],
    "Receipts agree with the trade ledger": [
        ("EngineTest", "random order flow conserves every share and replays identically"),
        ("LessonGoldenTest", "S6 to S8 get the clearing price after waiting for the reopening"),
        ("LessonSessionTest", "each lesson replays the market the golden tests check"),
        ("LessonSessionTest", "pinching another ticket after the wave shows the receipt of that order"),
        ("PairPanelsTest", "S6 sells at once for 96 on keep trading and for 99 after waiting for the auction"),
    ],
    "The three curated cards replay to their reviewed results": [
        ("RecordedDesksTest", "at least three distinct curated cards all have reviewed results"),
        ("RecordedDesksTest", "S6 sells at 9600 without the pause and at the reopening price with it"),
        ("RecordedDesksTest", "between them the cards give S6 a higher, an equal and a lower price with the pause"),
        ("RecordedDesksTest", "desk orders fill as reviewed on each exchange"),
    ],
}


def outcome_of(case: ElementTree.Element) -> str:
    if case.find("failure") is not None or case.find("error") is not None:
        return FAILED
    if case.find("skipped") is not None:
        return SKIPPED
    return PASSED


def read_outcomes(results: Path) -> dict[tuple[str, str], str]:
    """Outcomes keyed by (simple class name, test name) from every TEST-*.xml file Gradle wrote."""
    outcomes = {}
    for path in sorted(results.glob("TEST-*.xml")):
        for case in ElementTree.parse(path).getroot().iter("testcase"):
            outcomes[(case.get("classname", "").rsplit(".", 1)[-1], case.get("name", ""))] = outcome_of(case)
    return outcomes


def check(outcomes: dict[tuple[str, str], str], min_tests: int) -> tuple[list[str], bool]:
    lines, passed = [], True
    for invariant, tests in INVARIANTS.items():
        lines.append(invariant)
        for test in tests:
            outcome = outcomes.get(test, MISSING)
            passed &= outcome == PASSED
            lines.append(f"  {outcome.upper():8} {test[0]}: {test[1]}")
    others = sorted(test for test, outcome in outcomes.items() if outcome != PASSED)
    for test in others:
        lines.append(f"{outcomes[test].upper()}: {test[0]}: {test[1]}")
    if len(outcomes) < min_tests:
        lines.append(f"Only {len(outcomes)} tests ran, expected at least {min_tests}")
    passed = passed and not others and len(outcomes) >= min_tests
    lines.append(f"{'PASS' if passed else 'FAIL'}: {len(outcomes)} tests read")
    return lines, passed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Confirm the auction invariants' tests ran and passed.")
    parser.add_argument("results", type=Path, help="Gradle's test-results folder for testDebugUnitTest")
    parser.add_argument("--min-tests", type=int, default=0, help="fail when fewer tests ran")
    args = parser.parse_args(argv)
    lines, passed = check(read_outcomes(args.results), args.min_tests)
    print("\n".join(lines))
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
