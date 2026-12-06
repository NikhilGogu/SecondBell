---
name: judge-cold-run
description: Rehearse a judge's first run of Second Bell - a clean install of the candidate APK on the PICO emulator with the network off, then the Varden Air lesson end to end through accessibility actions only, saving the commit, APK hash, step times, log and screenshots. Use on every release candidate and after any change to Home, the Stage, the receipt or the news desk.
---

# Judge cold run

Follow the judge instructions in the README as a judge would, without using knowledge of the code. This skill
adds only what a rehearsal needs to be repeatable: a clean device, no network, and saved evidence.

## Inputs

- The candidate APK, exactly the file the judges will get. An unsigned release APK fails to install with
  `INSTALL_PARSE_FAILED_NO_CERTIFICATES`: stop and report that instead of signing it yourself.
- The commit it was built from.

## Prerequisites

- The prepare-emulator skill, steps 1 and 2: emulator running and silent. Skip its install step; this skill
  installs the candidate.
- A build without a relay address (the default). Such a build never offers Live.

## Steps

From the repository root, in bash:

```bash
APK=<path to the candidate APK>
RUN=build/evidence/cold-run-$(date +%Y%m%d-%H%M%S) && mkdir -p "$RUN"
UI="python3 skills/prepare-emulator/scripts/pico_ui.py"
step() { echo "$(date -u +%T) $*" >> "$RUN/steps.log"; "$@" || { echo "$(date -u +%T) FAILED: $*" | tee -a "$RUN/steps.log"; return 1; }; }
shot() { pico-cli capture screenshot --device "$ANDROID_SERIAL" -o "$RUN/$1.png" --replace; }
```

1. Record what is under test.

   ```bash
   git rev-parse HEAD > "$RUN/commit.txt"
   sha256sum "$APK" | tee "$RUN/apk.sha256"
   ```

2. Clean device, network off, bedroom room.

   ```bash
   adb uninstall phd.nikhil.secondbell                # Success, or a failure when it was not installed
   adb shell cmd connectivity airplane-mode enable
   adb shell settings get global airplane_mode_on     # expect 1
   pico-cli emulator config set background bedroom_day
   ```

   Airplane mode had not yet been tried on PICO Emulator 6.3.0 when this was written. If it is refused, use
   `adb shell svc wifi disable` and `adb shell svc data disable`, and write down here which one worked.

3. Install with the command from the judge instructions, copied exactly. With `-g` the spatial data
   permission is granted; without it the Stage asks, and a denied permission leaves the lesson in front of the
   viewer with "Without access to spatial data, the lesson stands in front of you instead of on a table."

   ```bash
   step adb install -g "$APK"                         # expect Success
   ```

4. First launch to Home.

   ```bash
   adb logcat -c
   step adb shell monkey -p phd.nikhil.secondbell -c android.intent.category.LAUNCHER 1
   step $UI wait "Place on the table" --timeout 90
   sleep 15 && shot 01-home
   ```

   Expect both books and all ten tickets.

5. Choose the Varden Air card. Its desk is recorded, and no Live control exists.

   ```bash
   step $UI tap "Varden Air"
   $UI list > "$RUN/02-controls.txt" && shot 02-varden
   grep -iE "Ask Live|Live desk" "$RUN/02-controls.txt" || echo "no Live control"
   ```

   Expect the source label to read Recorded. If `list` shows no card headlines, a newer layout has put them
   behind a News control: tap it first (`step $UI tap "News"`) and note it in the results.

6. Place the lesson. In the bedroom no table is found.

   ```bash
   step $UI tap "Place on the table"
   sleep 8 && shot 03-stage
   adb logcat -d -s TablePlacement:I | grep -E "Table|Fallback" | tee "$RUN/placement.txt"
   ```

   Expect `Fallback (TIMEOUT)` about 5 s after the tap, the note "No free table was found, so the lesson
   stands in front of you.", and the books, tickets and control card in view. The table cue needs a table:
   check it with check-table-cue.

7. Predict Lower and run the wave.

   ```bash
   step $UI tap "Predict lower"
   step $UI tap "Start the sell wave"
   step $UI wait "Try again" --timeout 60
   shot 04-verdict
   ```

   Expect "With the pause, S6 sold for a lower price." and, on the pause book, "Auction at 8.0 s: 600 traded
   at 92.00".

8. Inspect S6 and open its receipt.

   ```bash
   step $UI tap "Inspect S6"
   step $UI tap "Show receipt"
   sleep 3 && shot 05-receipt
   ```

   Expect "Keep trading: $96.00 after 0.0 s" and "Pause and reopen: $92.00 after 5.0 s".

9. Try again, then save the log.

   ```bash
   step $UI tap "Try again"
   step $UI wait "Predict lower"
   shot 06-retry
   adb logcat -d > "$RUN/logcat.txt"
   ```

Read every screenshot at full size. Text that is legible only when zoomed counts as a finding.

## Pass condition

- `adb install` printed `Success`, and every `step` in `steps.log` has a time and no `FAILED` line.
- `01-home.png`: both books and ten tickets. `02-controls.txt`: no Live control. `02-varden.png`: Recorded.
- `placement.txt` and `03-stage.png`: the fallback and its note.
- `04-verdict.png`: "With the pause, S6 sold for a lower price."
- `05-receipt.png`: S6 at $96.00 after 0.0 s on Keep trading and $92.00 after 5.0 s on Pause and reopen.
- `06-retry.png`: the lesson back at its prediction.
- The bell is not checked here because the emulator stays silent. Report it separately as checked, waived
  or open.

## Reset

```bash
adb shell cmd connectivity airplane-mode disable      # or svc wifi enable / svc data enable
adb shell am force-stop phd.nikhil.secondbell
pico-cli emulator config reset background
```

Uninstall again (step 2) before the next cold run. Leave the emulator running and silent.
