---
name: capture-linked-fill
description: Film the linked fill (ticket S6 leaving the pause stand's waiting shelf for its fill at the reopening) from the Windows host with ffmpeg, time each bell on the emulator's log clock, and check the trip's timing and positions in the saved file. Use for demo footage, and after any change to the Stage animation, the bell or the pause timing.
---

# Capture the linked fill from the Windows host

Guest recording (`adb shell screenrecord`, `pico-cli capture record`) stalls the app's frame clock: the
lesson never moves while it records and the bell comes 16 to 17 s late. This skill films the emulator window
from Windows instead and never touches the guest. It records video only and moves nothing; to move the head,
use check-table-cue.

## Prerequisites

- The prepare-emulator skill, steps 1, 2 and 4, with the room set to `bedroom_day` before launch.
- Windows PowerShell 5.1 or PowerShell 7. If scripts are blocked, start it with
  `powershell -ExecutionPolicy Bypass`.
- ffmpeg 8.x with `gfxcapture`, and ffprobe, on PATH: `winget install --id Gyan.FFmpeg -e` (8.1 was used).
- `adb.exe` in `%LOCALAPPDATA%\Android\Sdk\platform-tools`, where `Measure-Wave.ps1` looks for it.
- pico-cli on the Windows PATH. `Measure-Wave.ps1` runs `cmd.exe /c "<PicoCmd> pico-cli ..."`, so pass
  `-PicoCmd call`. A wrapper `.cmd` that sets PATH and then runs `%*` works too.
- The emulator window not minimised: a minimised window gives no frames. `-Restore` shows it again behind
  the other windows without focusing it.
- Python 3.10 or later for `scripts/check_trips.py`.

## The known seed

The lesson is deterministic: fixed orders (`market/Lessons.kt`), so every wave replays the same market. The
lesson on show after launch has the buyers come back: predicting Higher, the pause halts S6 at 3.0 s, the
auction reopens at 8.0 s with 600 shares at 99.00, and S6 glides from the shelf to its fill in about 1.5 s.

## Steps

In PowerShell, from the repository root. Keep the clips outside the repository and pass full paths: the
scripts' default paths belong to the machine they were written on.

```powershell
$Capture = Join-Path $HOME 'Videos\SecondBell'
New-Item -ItemType Directory -Force -Path $Capture | Out-Null
Set-Location tools\demo-capture
```

1. Stage the lesson: launch Second Bell, wait until Home shows all ten tickets (about 15 s), and tap "Place on
   the table" (`pico_ui.py tap "Place on the table"`). About 5 s later the note reads "No free table was
   found, so the lesson stands in front of you." Both books, the ten tickets and the control card are in view.

2. Find the window.

   ```powershell
   .\Capture-Emulator.ps1 -List
   ```

   Expect one PICO window. PICO Emulator 6.3.0 draws a 40 px title bar inside the client area, so at the
   default window size the view is the 864 x 864 square below it. For another size, use
   `-Crop 0,40,<width>,<height - 40>` and scale every rectangle in step 5 by the same factor.

3. Console 1: record.

   ```powershell
   .\Capture-Emulator.ps1 -Output "$Capture\take.mp4" -Crop 0,40,864,864 -Restore -NoAnalysis
   ```

   Expect `Recording 864x864 at 30 fps from "..." (window source) to ...take.mp4. To stop, create ...take.mp4.stop`.

4. Console 2 (same folder and `$Capture`): play and time three waves.

   ```powershell
   .\Measure-Wave.ps1 -Label captured -Results "$Capture\wave-timings.jsonl" -PicoCmd call
   ```

   Measure-Wave drives `emulator-5554` unless you add `-Device <serial>`. Expect three lines
   `captured-...: bell 8.0.. s after the wave start ...`. The wave start is the lesson
   card's first redraw after the tap (PICO's `PXR-HWUI ... Resize` line) and the bell is StageBell's
   `Bell rang from the pause stand`, both on the guest's log clock, because a tap takes 6 to 15 s.

5. Stop the recording, then analyse the saved file.

   ```powershell
   New-Item -ItemType File "$Capture\take.mp4.stop" | Out-Null      # or press Q in console 1
   .\Capture-Emulator.ps1 -Analyze "$Capture\take.mp4" -MotionRect 452,530,188,150 `
       -SheetRect 260,420,400,320 -WaveTimings "$Capture\wave-timings.jsonl"
   ```

   Console 1 prints a `Stopped:` line with ffmpeg exit 0. The analysis writes `take.analysis\` with
   `analysis.json`, `motion.csv` and one contact sheet per trip (`trip-N.png`, 15 fps). `-MotionRect` covers
   the pause stand from its shelf to the fills; `-SheetRect` the lesson.

6. Check the numbers, from the repository root.

   ```powershell
   python skills\capture-linked-fill\scripts\check_trips.py "$Capture\take.analysis\analysis.json" --waves 3
   ```

7. Look at every `trip-N.png` and at a frame after the reopening, at full size, not a preview.

## Pass condition

`check_trips.py` prints PASS, which means:

- H.264, 30 fps, no audio stream, 864 x 864 (or the `--size` of your crop);
- one trip per wave played during the clip;
- each bell 7.9 to 9.0 s after its wave start (the reopening is at 8.0 s);
- each trip 1.3 to 2.5 s from departure to arrival, over at least 10 moving frames;
- each departure -0.25 to 0.5 s from its bell, spread over at most 0.3 s across waves, so the recording kept
  pace with the guest clock.

These limits sit around the 6 December 2026 measurements in `docs/demo-capture/README.md`: bells 8.03 to
8.66 s after the wave start with or without capture, trips 1.53 to 2.00 s over 17 to 22 frames, departures
0.02 to 0.16 s after the bell.

And by eye: each sheet shows S6 on the shelf, lifting, gliding down through the pause book and settling at its
fill; the full-size frame reads "Auction at 8.0 s: 600 traded at 99.00" and "sold 200 of 200 at 99.00".

## The ffmpeg method the script runs

`window` source, Windows Graphics Capture of the emulator window only, even while other windows cover it:

```text
ffmpeg -f lavfi -i gfxcapture=hwnd=<window>:capture_cursor=0:max_framerate=30:crop_left=0:crop_top=40:crop_right=<r>:crop_bottom=<b>
       -vf hwdownload,format=bgra,fps=30,format=yuv420p -an -c:v libx264 -preset veryfast -crf 18 -g 30
       -movflags +frag_keyframe+empty_moov+default_base_moof <take>
```

The fragmented MP4 stays playable even when ffmpeg is killed, and the script then copies it into a normal
MP4 without re-encoding. The `desktop` source (`ddagrab`) films whatever is on screen there, so it refuses to
start, and stops, while another window covers the emulator.

## Reset

- Delete `take.mp4.stop` before the next take; pick a new `-Output` name for each take.
- Measure-Wave leaves the last verdict on screen; "Try again" returns the lesson to its prediction.
- Leave the emulator running and silent.

## Failure signatures

- No frames, or a stop ffmpeg cannot answer: the window was minimised. Use `-Restore`.
- Bells later than 9 s, or trips seconds after their bells: something recorded inside the guest.
- No trips in the analysis: `-WaveTimings` was missing, or no wave was tapped while the clip recorded.
