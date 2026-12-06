---
name: verify-auction
description: Replay Second Bell's lesson and desk fixtures through the unit tests and confirm the auction invariants (every share conserved, nothing filled during the pause, receipts that agree with the trade ledger, one reopening at 8.0 s, and the three curated cards at their reviewed results). Use after any change under market/, news/, content/LessonSession.kt or tools/desks/, and before every release build. No emulator needed.
---

# Verify the auction

The market engine is deterministic, so the unit tests replay every lesson and desk exactly. This skill runs
them and then checks, test by test, that each invariant is still guarded and passing. A suite that went
green because a test was renamed or skipped does not pass.

## Prerequisites

- JDK 21 for Gradle and Python 3.10 or later. No emulator, network or secrets.

## Steps

From the repository root:

1. Desk generation is byte-identical.

   ```bash
   python3 tools/desks/generate.py --check
   ```

   Expect `Two clean generations match all 56 generated files byte for byte.` and exit 0. The check mode
   writes only to temporary folders.

2. Run the unit tests (`gradlew.bat` on Windows).

   ```bash
   ./gradlew testDebugUnitTest
   ```

   Expect `BUILD SUCCESSFUL`. For a quicker loop while working on the engine, filter:
   `./gradlew testDebugUnitTest --tests 'phd.nikhil.secondbell.market.*' --tests 'phd.nikhil.secondbell.news.core.*' --tests '*LessonSessionTest' --tests '*BookProjectionTest' --tests '*PairPanelsTest'`,
   and leave out `--min-tests` below.

3. Check the invariants against the results.

   ```bash
   python3 skills/verify-auction/scripts/check_auction_tests.py app/build/test-results/testDebugUnitTest --min-tests 195
   ```

   It lists each invariant with its guarding tests and ends with `PASS: <n> tests read`.

## What each invariant means here

| Invariant | Guarded by |
|---|---|
| Every share is conserved and a replay is identical | EngineTest replays 25 random order flows under both rules and rebuilds every order from the event ledger: filled plus cancelled plus resting equals its size. LessonGoldenTest: every seller sells all 200 shares. |
| Nothing fills during the pause | Orders arriving while trading is halted are queued, not traded: S6 to S8 and every returning buyer (LessonGoldenTest), an order at the deadline (EngineTest), every desk order (DeskOrdersTest). Queued shares stay out of the depth bars (BookProjectionTest). |
| One halt, one reopening at 8.0 s with all 600 queued shares | LessonGoldenTest (halt when S6 would trade below 97.00, reopening at 8000 ms) and RecordedDesksTest for each card. |
| Receipts agree with the trade ledger | Each receipt's filled shares, average price and finish time are rebuilt from the trades (EngineTest). S6 to S8 get the clearing price (LessonGoldenTest); the lesson session replays the golden market and shows the pinched ticket's receipt (LessonSessionTest); S6 reads 96 on Keep trading and 99 after the auction (PairPanelsTest). |
| The three curated cards replay to their reviewed results | RecordedDesksTest: three distinct cards with reviewed results; S6 at 96.00 without the pause and at the reopening price with it; between them a higher, an equal and a lower price; desk orders fill as reviewed. |

The tests are listed by name in `scripts/check_auction_tests.py`. When you rename or replace one of them, update
that list in the same change.

## Pass condition

- `generate.py --check` exits 0.
- Gradle prints `BUILD SUCCESSFUL`.
- `check_auction_tests.py` exits 0: every guarding test present and passed, no failed or skipped test
  anywhere, and at least 195 tests in a full run (the count at Milestone 3; raise it as tests are added).

## Reset

Nothing persists outside `build/`. If `generate.py` ran without `--check`, `git status` shows any rewritten
desk files; restore them with `git restore` unless the change was intended.

## Scripts

- `scripts/check_auction_tests.py`: reads Gradle's JUnit XML. Tests:
  `python3 -m unittest discover -s skills/verify-auction/scripts`.
