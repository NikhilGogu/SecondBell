---
name: judge-cold-run
description: Rehearse a judge's first run of Second Bell. Install the candidate APK on a clean PICO emulator with the network off, then play the Varden Air lesson end to end through accessibility actions only, saving the commit, APK hash, step times, log and screenshots. Use on every release candidate and after any change to Home, the Stage, the receipt, the news desk or the judge instructions.
---

# Judge cold run

Follow the judge instructions in `docs/submission/judge-testing.md`, linked from the README, as a judge
would, without using knowledge of the code. This skill adds only what a rehearsal needs to be repeatable: a
clean device, no network, and saved evidence. Steps 4 to 9 follow the seven lesson steps of the judge
instructions in order, with the same control names.

## Inputs

- The candidate APK, exactly the file the judges will get. An unsigned release APK fails to install with
  `INSTALL_PARSE_FAILED_NO_CERTIFICATES`: stop and report it, and do not sign it yourself.
- The commit it was built from.

## Prerequisites

- The prepare-emulator skill: in WSL its shell functions, then steps 1 and 2, so that the emulator runs
  silent and `ANDROID_SERIAL` names it. Skip its install step; this skill installs the candidate.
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

   Airplane mode works on PICO Emulator 6.3.0: in the cold run of 6 December 2026 `airplane_mode_on` read 1
   and `adb shell dumpsys connectivity` reported `Active default network: none`. If a later emulator refuses
   it, use `adb shell svc wifi disable` and `adb shell svc data disable`, and write down here which one worked.

3. Install with the command from the judge instructions, copied exactly. With `-g` the spatial data
   permission is granted; without it the Stage asks, and a denied permission leaves the lesson in front of the
   viewer with "Without access to spatial data, the lesson stands in front of you instead of on a table."

   ```bash
   step adb install -g "$APK"                         # expect Success
   ```

4. First launch to Home (judge step 1).

   ```bash
   adb logcat -c
   step adb shell monkey -p phd.nikhil.secondbell -c android.intent.category.LAUNCHER 1
   step $UI wait "Place on the table" --timeout 90
   sleep 15 && shot 01-home
   ```

   Expect both books, Keep trading and Pause and reopen, all ten tickets (S1 to S8, Bid6, Bid8) and the
   question "Does pausing trading protect the next seller?"

5. Open the news cards and choose Varden Air (judge steps 2 and 3). The News control's accessible name is
   `Show the news cards`, and `Hide the news cards` while the list is open. Each card's name is its full
   headline, and the cards exist only while the list is open. `pico_ui.py` matches names from their start,
   so `tap "News"` finds nothing.

   ```bash
   step $UI tap "Show the news cards"
   step $UI wait "Varden Air" --timeout 30
   $UI list > "$RUN/02-cards.txt" && shot 02-cards
   step $UI tap "Varden Air"
   step $UI wait "Show the news cards"                # choosing a card closes the list
   $UI list > "$RUN/02-controls.txt" && shot 02-varden
   grep -iE "Ask Live|Live desk" "$RUN/02-controls.txt" || echo "no Live control"
   ```

   Expect `02-cards.txt` to list the three headlines: "Ostrel Power says its main plant is running again",
   "Quillon Foods meets its sales goal but warns that costs are rising" and "Varden Air grounds its newest
   jets for safety checks". `02-varden.png` shows the Varden Air headline with the Recorded label (accessible
   name `Recorded desk`), and no Live control exists.

6. Place the lesson (judge step 4). In the bedroom no free table is found.

   ```bash
   step $UI tap "Place on the table"
   sleep 8 && shot 03-stage
   adb logcat -d -s StageHost:I TablePlacement:I | grep -E "Table|Fallback" | tee "$RUN/placement.txt"
   ```

   Expect `Fallback (TIMEOUT)` about 5 s after StageHost's `Table search` line. Under load the tap command
   alone can take 15 s, so time the search from the log. On the Stage the books, tickets and control card
   stand in front of the viewer with the note "No free table was found, so the lesson stands in front of
   you.", and the Home window reads "The lesson is in your room". The table cue needs a table: check it with
   check-table-cue.

7. Predict Lower and run the wave (judge step 5).

   ```bash
   step $UI tap "Predict lower"
   step $UI tap "Start the sell wave"
   step $UI wait "Try again" --timeout 60
   shot 04-verdict
   ```

   Expect "Auction at 8.0 s: 600 traded at 92.00" on the pause book, and on the card "With the pause, S6 sold
   for a lower price." and "You predicted lower, and you were right."

8. Inspect S6 and open its receipt (judge step 6).

   ```bash
   step $UI tap "Inspect S6"
   step $UI tap "Show receipt"
   sleep 10 && shot 05-receipt
   ```

   Expect a window "Receipt for S6" with Filled 200 of 200 shares, Average price $96.00 and Wait 0.0 s under
   Keep trading, and Filled 200 of 200 shares, Average price $92.00 and Wait 5.0 s under Pause and reopen. The
   card reads "Keep trading: $96.00 after 0.0 s" and "Pause and reopen: $92.00 after 5.0 s". The window can
   take several seconds to open the first time.

9. Try again, then save the log (judge step 7).

   ```bash
   step $UI tap "Try again"
   step $UI wait "Predict lower"
   shot 06-retry
   adb logcat -d > "$RUN/logcat.txt"
   ```

   Expect both books to read "No trades yet", S6 "not sent yet", the prediction choices back and the Receipts
   window back at its prompt.

Read every screenshot at full size. Text that is legible only when zoomed counts as a finding.

## Pass condition

- `adb install` printed `Success`, and every `step` in `steps.log` has a time and no `FAILED` line.
- `01-home.png`: both books and ten tickets.
- `02-cards.txt`: the three headlines. `02-controls.txt`: `Show the news cards` and no Live control.
  `02-varden.png`: the Varden Air headline with the Recorded label.
- `placement.txt` and `03-stage.png`: the fallback and its note.
- `04-verdict.png`: "With the pause, S6 sold for a lower price." and "You predicted lower, and you were right."
- `05-receipt.png`: "Receipt for S6", with $96.00 and 0.0 s under Keep trading and $92.00 and 5.0 s under
  Pause and reopen.
- `06-retry.png`: the lesson back at its prediction.
- The bell is not checked here because the emulator stays silent. Report it separately as checked, waived
  or open. StageBell's `Bell rang from the pause stand` in `logcat.txt` shows that it fired.

## Reset

```bash
adb shell cmd connectivity airplane-mode disable      # or svc wifi enable / svc data enable
adb shell am force-stop phd.nikhil.secondbell
pico-cli emulator config reset background
```

Uninstall again (step 2) before the next cold run. Leave the emulator running and silent.
