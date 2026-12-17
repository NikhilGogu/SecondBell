# Second Bell: judge testing instructions

No account, key or network is needed. The app works offline: it has no Live control and makes no network
calls, so you can test with airplane mode on.

## What you need

- The official PICO Emulator with one PICO AVD, running. I tested with PICO Emulator 6.3.0 and 6.3.1. With the PICO
  CLI: `pico-cli emulator start --avd <your AVD>`.
- `adb` from the Android SDK platform-tools (`pico-cli doctor --fix` installs them).
- The APK: https://github.com/NikhilGogu/SecondBell/releases/tag/v1.0. File `SecondBell-f7-1ca3fe5-debug.apk`, the `app-debug.apk` built
  from commit `1b8bc44`: 35,338,499 bytes, SHA-256 `418d4c79718c856fb24ee2b7126e48c2febb2ab7b7967cd53d9be834d6541974`. To check it, run
  `sha256sum SecondBell-f7-1ca3fe5-debug.apk` (on macOS `shasum -a 256 <file>`, in PowerShell
  `Get-FileHash .\SecondBell-f7-1ca3fe5-debug.apk -Algorithm SHA256`).

## Install and launch

1. Start the emulator and wait until `adb devices` lists it as `device`.
2. Optional: choose the room before launching. `pico-cli emulator config set background bedroom_day` has no
   free table, so the lesson stands in front of you. `livingroom_day` has a coffee table, so the lesson goes
   onto it.
3. Install: `adb install -g SecondBell-f7-1ca3fe5-debug.apk`. Expect `Success`. The `-g` grants access
   to spatial data, which the table search needs. Without it the app asks; if you refuse, the lesson stands in
   front of you.
4. Open SecondBell from the app library, or run
   `adb shell monkey -p phd.nikhil.secondbell -c android.intent.category.LAUNCHER 1`.

With two emulators running, give every `adb` command the serial that `adb devices` lists: `adb -s <serial> ...`.

## The Varden Air lesson: steps and expected results

Labels are as shown on screen; the accessible name follows in brackets where it differs.

| Step | Do | Expect |
|---|---|---|
| 1. Home | Wait about 15 s after launch. | Two books, "Keep trading" and "Pause and reopen", ten tickets (S1 to S8, Bid6, Bid8) and the question "Does pausing trading protect the next seller?" |
| 2. News | Select "News" ["Show the news cards"]. | Three cards: "Ostrel Power says its main plant is running again", "Quillon Foods meets its sales goal but warns that costs are rising", "Varden Air grounds its newest jets for safety checks". While they show, the News control's accessible name is "Hide the news cards". |
| 3. Choose Varden Air | Select the Varden Air card. | The list closes to the chosen title with a "Recorded" label ["Recorded desk"]. There is no Live control anywhere. |
| 4. Place | Select "Place on the table". | Bedroom: after about 5 s the books, tickets and control card stand in front of you, with the note "No free table was found, so the lesson stands in front of you.", and the Home window reads "The lesson is in your room". Living room: the lesson lies on the coffee table and the cue "Table found. Look down to see the lesson on it." shows ahead; look down at the lesson and the cue clears for good. |
| 5. Predict | Select "Lower" ["Predict lower"], then "Start the sell wave". | The sellers go out at the times printed on their tickets (S1 at 1.0 s to S8 at 3.8 s), and at 8.0 s the pause book reopens: "Auction at 8.0 s: 600 traded at 92.00". The card says "With the pause, S6 sold for a lower price." and "You predicted lower, and you were right." |
| 6. Inspect S6 | Pinch (in the emulator, click) the S6 ticket ["Inspect S6"], then "Show receipt". | A window "Receipt for S6": under Keep trading, Filled 200 of 200 shares, Average price $96.00, Wait 0.0 s; under Pause and reopen, Filled 200 of 200 shares, Average price $92.00, Wait 5.0 s. The card line reads "Keep trading: $96.00 after 0.0 s" and "Pause and reopen: $92.00 after 5.0 s". |
| 7. Try again | Select "Try again". | Both books show "No trades yet", S6 is "not sent yet", the prediction choices return and the Receipts window goes back to its prompt. |

The bell rings from the pause stand when the auction reopens (step 5). I kept the emulator muted in my runs,
so I confirmed the bell from the app's log, not by ear.

Notes on the steps:

- Step 4: the 5 s search starts once the Stage is open. "Look for a table again" starts a new search, and
  "Back to the window" closes the Stage and returns to Home.
- Step 4 in the living room: to look down in the emulator, run
  `pico-cli camera move --text "look down 65 degrees"`, then `pico-cli camera reset`. The cue stays gone until
  the lesson is placed again. To switch rooms, close the app (`adb shell am force-stop phd.nikhil.secondbell`),
  set the room and launch again.
- Step 6: the first time the Receipts window opens, it can take several seconds to appear (8.5 s in one of my
  runs); meanwhile the card says "Opening the receipt window...". Every ticket can be inspected the same way,
  from "Inspect S1" to "Inspect Bid8".

## More to try (optional)

"Buyers come back" and "Nobody comes back" choose the two lessons, on Home and on the Stage's control card;
choosing one ends a news run. The other two news cards are on Home ("Back to the window" returns there).
After choosing, select a prediction and "Start the sell wave", as in step 5.

| Run | Pause book at 8.0 s | S6, Keep trading | S6, Pause and reopen | Verdict |
|---|---|---|---|---|
| Buyers come back | 600 traded at 99.00 | $96.00 after 0.0 s | $99.00 after 5.0 s | Higher |
| Nobody comes back | 600 traded at 92.00 | $96.00 after 0.0 s | $92.00 after 5.0 s | Lower |
| News: Ostrel Power | 600 traded at 99.50 | $96.00 after 0.0 s | $99.50 after 5.0 s | Higher |
| News: Quillon Foods | 600 traded at 96.00 | $96.00 after 0.0 s | $96.00 after 5.0 s | The same |
| News: Varden Air | 600 traded at 92.00 | $96.00 after 0.0 s | $92.00 after 5.0 s | Lower |

To remove the app: `adb uninstall phd.nikhil.secondbell`.

## Build from source (optional)

```
git clone https://github.com/NikhilGogu/SecondBell.git SecondBell && cd SecondBell && git checkout 1b8bc44
gradlew.bat assembleDebug        # ./gradlew assembleDebug on macOS or Linux
```

It needs JDK 21 and the Android SDK (`ANDROID_HOME`, or `sdk.dir` in `local.properties`). The APK is
`app/build/outputs/apk/debug/app-debug.apk`. Do not pass `-PsecondBellRelayUrl`: without it the build has no
Live control and makes no network calls. Unit tests: `gradlew.bat testDebugUnitTest` (222 tests). A build on
another machine is signed with that machine's debug key, so its SHA-256 differs from the release APK's; the
rest of the file is the same.
