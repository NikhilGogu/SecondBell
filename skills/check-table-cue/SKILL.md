---
name: check-table-cue
description: Check Second Bell's table cue against the tracked head pose. In the living room the lesson locks onto the coffee table, the cue "Table found. Look down to see the lesson on it." shows straight ahead, and it clears for good once the head has looked down at the lesson. Use after any change to table placement, the cue or head tracking (content/stage/StageHost.kt, content/placement/).
---

# Check the table cue with the tracked head

## Pose control is not video capture

- **Pose control moves the head.** `pico-cli camera move` and `pico-cli camera reset` drive the emulator's
  tracked head, which the app reads exactly as it would read a real headset. They are input to the app.
  Never use `camera move --screenshot`: its frame leaves out the app's layers, so the table looks empty.
  After each move, take a default `pico-cli capture screenshot`, which shows the app.
- **Host video capture only watches.** The Windows host films the emulator window with ffmpeg
  (`tools/demo-capture/Capture-Emulator.ps1`, see the capture-linked-fill skill) and changes nothing in the
  guest. Never record inside the guest (`pico-cli capture record`, `adb shell screenrecord`): it stalls the
  app's frame clock, so the lesson stops moving while it records.

## Prerequisites

- The prepare-emulator skill: in WSL its shell functions, then steps 1, 2 and 4, so that the emulator runs
  silent, `ANDROID_SERIAL` names it and the debug APK is installed with `-g`.
  Without the spatial data permission there is no table search and no cue.
- For clips as evidence, the capture-linked-fill prerequisites (Windows PowerShell and ffmpeg 8.x).

## Steps

```bash
UI="python3 skills/prepare-emulator/scripts/pico_ui.py"
RUN=build/evidence/table-cue && mkdir -p "$RUN"
```

1. Living room before launch, then a fresh start of the app.

   ```bash
   pico-cli emulator config set background livingroom_day
   adb shell am force-stop phd.nikhil.secondbell
   adb logcat -c
   adb shell monkey -p phd.nikhil.secondbell -c android.intent.category.LAUNCHER 1
   $UI wait "Place on the table" --timeout 90
   ```

   Wait about 15 s more, until all ten tickets show.

2. Enter the Stage and confirm the table lock.

   ```bash
   $UI tap "Place on the table"
   adb logcat -d -s TablePlacement:I | grep -E "Table|Fallback"
   ```

   Within about 5 s expect a line `Table <id>: 0.79... x 0.48... m at ...`: the coffee table, centred near
   (0.12, 0.54, -0.41). A `Fallback (TIMEOUT)` line instead means the room was not the living room when
   the app started: redo step 1.

3. Straight ahead, the cue shows.

   ```bash
   pico-cli capture screenshot --device "$ANDROID_SERIAL" -o "$RUN/1-ahead.png" --replace
   ```

   Expect the cue "Table found. Look down to see the lesson on it." ahead of the viewer.

4. Look down at the lesson, then come back.

   ```bash
   pico-cli camera move --device "$ANDROID_SERIAL" --text "look down 65 degrees"
   pico-cli capture screenshot --device "$ANDROID_SERIAL" -o "$RUN/2-down65.png" --replace
   pico-cli camera reset --device "$ANDROID_SERIAL"
   pico-cli capture screenshot --device "$ANDROID_SERIAL" -o "$RUN/3-ahead-again.png" --replace
   ```

   Expect the lesson on the table in `2-down65.png`, and no cue in `3-ahead-again.png`. The cue stays gone
   until the lesson is placed again.

5. Optional, to film it: in PowerShell, record a few seconds of each pose from the host while repeating
   steps 3 and 4, for example
   `.\Capture-Emulator.ps1 -Output "$HOME\Videos\SecondBell\cue-ahead.mp4" -Crop 0,40,864,864 -Restore -Seconds 8`
   from `tools\demo-capture`. The clips are the evidence the review accepted.

## Expected numbers and the boundary case

The cue clears once the lesson's centre comes within 30 degrees of the gaze (`IN_VIEW_RADIANS` in
`StageHost.kt`), and it names a direction only beyond 20 degrees (`CUE_DIRECTION_RADIANS`). Looking down 38
degrees and resetting leaves the cue on: the lesson then sits about 31 degrees off the gaze, just outside the
cone, although it shows at the bottom of the view. That is the rule working, not a failure.

Measured on 6 December 2026 (PICO Emulator 6.3.0): table 0.79 x 0.48 m at (0.12, 0.54, -0.41); cue kept at
38 degrees, cleared at 65 degrees.

## Pass condition

- logcat shows the `Table` line, with no `Fallback` line, within about 5 s of "Place on the table".
- `1-ahead.png` shows "Table found. Look down to see the lesson on it."
- `2-down65.png`, a default capture after looking down 65 degrees, shows the lesson on the coffee table.
- `3-ahead-again.png`, taken after looking down 65 degrees and resetting, shows no cue.

## Reset

```bash
pico-cli camera reset --device "$ANDROID_SERIAL"
adb shell am force-stop phd.nikhil.secondbell
pico-cli emulator config set background bedroom_day   # the room for capture-linked-fill and judge-cold-run
```

A pose left by `camera move` also resets by itself after 600 s idle (its `--ttl` default).
