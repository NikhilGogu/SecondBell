---
name: prepare-emulator
description: Start or reuse the official PICO emulator, keep it silent, choose the room preset, install and launch Second Bell, and drive its controls by accessible name. Use before any Second Bell check on the emulator (check-table-cue, capture-linked-fill, judge-cold-run) and again after every emulator restart.
---

# Prepare the PICO emulator for Second Bell

Run the commands from the repository root. They are written for bash (Linux, macOS, WSL or Git Bash); the
emulator runs on the Windows host. Evidence goes under `build/evidence/`, which Git ignores.

## Prerequisites

- PICO Emulator with one PICO AVD. This build used PICO Emulator 6.3.0.
- PICO CLI: `npm install -g @picoxr/pico-cli` (Node.js 20 or later). `pico-cli --version` answers.
- Android SDK platform-tools (`adb`). On Windows the default folder is
  `%LOCALAPPDATA%\Android\Sdk\platform-tools`, which `tools/demo-capture/Measure-Wave.ps1` expects.
- JDK 21 for Gradle (the JDK that PICO's toolchain installs) and Python 3.10 or later for the skill scripts,
  which use only the standard library.
- From WSL, reach the Windows tools through shell functions so that every command below works unchanged.
  pico-cli must be on the Windows PATH, and the repository on a Windows drive (mounted under `/mnt/<drive letter>` in WSL)
  so that relative output paths given to pico-cli land in the same folder. WSL variables do not reach Windows
  programs, so `adb.exe` never sees `ANDROID_SERIAL` (`ANDROID_SERIAL=bogus-serial adb.exe shell` still
  reaches the emulator): the `adb` function passes the serial as `-s <serial>` once step 1 has set it.

  ```bash
  adb() { adb.exe ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} "$@"; }
  pico-cli() { cmd.exe /c pico-cli "$@"; }
  export PICO_CLI="cmd.exe /c pico-cli"    # read by scripts/pico_ui.py
  ```

  The skills pass `--device "$ANDROID_SERIAL"` to pico-cli themselves, and `pico_ui.py` reads the variable
  on the WSL side. In PowerShell or cmd, give adb `-s <serial>` yourself whenever two emulators run.

## Steps

1. Find or start the emulator.

   ```bash
   adb devices                                     # "emulator-5554   device" means one is running
   pico-cli emulator start --avd "<PICO AVD name>" # only when none is listed; returns once adb is ready
   export ANDROID_SERIAL=emulator-5554             # the serial adb printed, for adb and pico_ui.py
   ```

2. Silence it before anything else. Every check here is visual, and a run must never play sound on the host.

   ```bash
   for stream in 0 1 2 3 4 5 10; do adb shell cmd audio set-volume $stream 0; done
   adb shell cmd media_session volume --stream 3 --get | tail -1
   ```

   Expect `volume is 0 in range [0..15]`. Never turn audio off in the AVD configuration instead: PICO's
   system apps crash-loop without it.

3. Choose the room before launching the app.

   ```bash
   pico-cli emulator config set background bedroom_day      # no table ahead: the lesson stands at the fallback
   pico-cli emulator config set background livingroom_day   # a coffee table ahead: the lesson locks onto it
   pico-cli emulator config get background
   ```

4. Build and install. `-g` grants the spatial data permission that the table search needs.

   ```bash
   ./gradlew assembleDebug          # gradlew.bat on Windows
   adb install -r -g app/build/outputs/apk/debug/app-debug.apk
   ```

   Expect `Success`.

5. Launch and wait for Home.

   ```bash
   adb logcat -c
   adb shell monkey -p phd.nikhil.secondbell -c android.intent.category.LAUNCHER 1
   python3 skills/prepare-emulator/scripts/pico_ui.py wait "Place on the table" --timeout 90
   mkdir -p build/evidence
   pico-cli capture screenshot --device "$ANDROID_SERIAL" -o build/evidence/home.png --replace
   ```

   Expect Home with both books. All ten tickets take about 15 s after a cold start (at 10 s only S1 and S2
   show), so take the screenshot after that. The default screenshot mode shows app windows.

6. Drive the app by accessible name, and read its log.

   ```bash
   python3 skills/prepare-emulator/scripts/pico_ui.py list                      # the names on show
   python3 skills/prepare-emulator/scripts/pico_ui.py tap "Place on the table"  # a prefix, any case
   adb logcat -d -s SecondBell:I StageHost:I TablePlacement:I StageBell:I
   ```

   Names match from their start, ignoring case, so a visible label that differs from its accessible name
   finds nothing: `tap "News"` fails. The lesson's controls:

   | On screen | Accessible name |
   |---|---|
   | News | `Show the news cards`, and `Hide the news cards` while the list is open |
   | A news card, while the list is open | Its headline: `Ostrel Power says its main plant is running again`, `Quillon Foods meets its sales goal but warns that costs are rising` or `Varden Air grounds its newest jets for safety checks` |
   | Higher, The same, Lower | `Predict higher`, `Predict the same`, `Predict lower` |
   | A ticket | `Inspect S1` to `Inspect S8`, `Inspect Bid6`, `Inspect Bid8` |
   | Recorded, beside the chosen headline | `Recorded desk` (a label, with no action) |

   `Buyers come back`, `Nobody comes back`, `Place on the table`, `Start the sell wave`, `Show receipt`,
   `Try again`, and on the Stage `Back to the window` and `Look for a table again`, read the same on screen.

   `pico_ui.py` uses PICO's semantic interaction (`pico-cli interact query` and `interact act`). Stage
   controls are listed only with `--include-hidden` while the Stage holds Full Space, and an unfiltered
   query can stop at its 100-node limit before reaching them, so the helper narrows each query to the
   name's first word. A tap takes 6 to 15 s under load: date events from logcat, never from the tap.

## Pass condition

- `adb devices` lists the serial as `device`, and stream 3 reads `volume is 0`.
- `pico-cli emulator config get background` names the chosen room.
- `adb install` printed `Success`, and `pico_ui.py wait "Place on the table"` exited 0.
- `build/evidence/home.png` shows both books and all ten tickets.

## Reset

```bash
adb shell am force-stop phd.nikhil.secondbell
pico-cli camera reset --device "$ANDROID_SERIAL"   # undoes a pose left by a camera move
pico-cli emulator config reset background
adb uninstall phd.nikhil.secondbell                 # only before a clean install
```

Leave the emulator running. After any restart, repeat step 2 first.

## Scripts

- `scripts/pico_ui.py`: `list`, `wait` and `tap` by accessible name. Tests:
  `python3 -m unittest discover -s skills/prepare-emulator/scripts`.
