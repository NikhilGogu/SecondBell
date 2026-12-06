# Demo capture: filming the lesson from the Windows host

Guest recording (`adb shell screenrecord`, `pico-cli capture record`) stalls the app's frame clock, so the lesson
never moves while it records and the bell comes 16 to 17 s after recording starts. The scripts here film the
emulator window from Windows instead and never touch the guest. They record video only.

## Tools

- `tools/demo-capture/Capture-Emulator.ps1`: lists emulator windows, records one, stops cleanly and analyses the
  saved file.
- `tools/demo-capture/Measure-Wave.ps1`: plays sell waves on the Stage and times each bell from its wave start on
  the emulator's log clock.

Requirements: Windows PowerShell 5.1 or PowerShell 7, and Windows ffmpeg 8.x with `gfxcapture`
(`winget install --id Gyan.FFmpeg -e`; 8.1 is installed). OBS is not needed.

### Sources

| Source | ffmpeg input | Records | When covered by other windows |
|---|---|---|---|
| `window` (default) | `gfxcapture` (Windows Graphics Capture, the API behind OBS window capture) | the emulator window only | still records only the emulator |
| `desktop` | `ddagrab` (Desktop Duplication), cropped to the emulator | whatever is on screen there | refuses to start, and stops |

A minimised window gives no frames. `-Restore` shows a minimised emulator again behind every other window,
without focusing it. ffmpeg writes fragmented MP4 and the script then copies it into a normal MP4 without
re-encoding, so even a stop ffmpeg cannot answer leaves a playable file. Neither source has audio and the
output is written with `-an`.

## Commands

Run from `tools\demo-capture` in PowerShell.

```powershell
# 1. Find the window. PICO Emulator 6.3.0 draws its own 40 px title bar inside the client area.
.\Capture-Emulator.ps1 -List

# 2. Record. Stop with Q in this console, by creating <Output>.stop, or with -Seconds.
.\Capture-Emulator.ps1 -Output C:\SpaceProgram\capture\take.mp4 -Crop 0,40,864,864 -Restore -NoAnalysis

# 3. In a second console, play and time three waves (the lesson must stand on the Stage with ten tickets).
.\Measure-Wave.ps1 -Label captured

# 4. Analyse the saved file: format, frames, SHA-256, motion runs, and each recorded wave's trip.
.\Capture-Emulator.ps1 -Analyze C:\SpaceProgram\capture\take.mp4 -MotionRect 452,530,188,150 `
    -SheetRect 260,420,400,320 -WaveTimings C:\SpaceProgram\capture\wave-timings.jsonl -StillsAt 61,224
```

`-MotionRect` covers the pause stand from its waiting shelf to the fills, below the countdown line, and
`-SheetRect` the lesson; both fit the 864 x 864 bedroom framing. The analysis writes `<clip>.analysis\` with
`analysis.json`, `motion.csv`, one contact sheet per trip (`trip-N.png`, 15 fps) and the stills.

### How the timings are taken

- `pico-cli interact act` takes 6 to 12 s under load, so the tap command cannot date a wave. The wave start is
  the lesson card's first redraw after the tap (PICO's `PXR-HWUI ... Resize ... phd.nikhil.secondbell` line from
  the app process). It fell inside the tap command's window in every wave. The bell is StageBell's
  `Bell rang from the pause stand`. Both come from the guest logcat clock, so recorder start-up plays no part.
- The analysis puts each bell on the clip's timeline (guest time, less the guest clock offset that
  Measure-Wave measures, about -1 s here, and the capture's start) and takes the motion run nearest it as the trip. A steady trip-minus-bell offset across
  waves shows the recording kept pace with the guest clock.

## Shot list (bedroom fallback)

1. Bedroom background (`pico-cli emulator config set background bedroom_day`). Launch, wait until Home shows all
   ten tickets (about 15 s), then "Place on the table". No table is found ahead, so after about 5 s the lesson
   stands at the fallback: both books, the ten tickets and the control card, all in frame.
2. Hold the question card for 2 s, then choose "Higher".
3. "Start the sell wave": the card reads "Sell wave playing", the sells arrive, Keep trading fills on arrival,
   Pause and reopen turns red ("Paused"), counts down and queues orders on its waiting shelf.
4. At 8.0 s: "Reopened", "Auction at 8.0 s: 600 traded at 99.00". The amber S6 ticket leaves the shelf and
   glides to its fill in about 1.5 s. The bell is not in the footage (video only, emulator muted).
5. Verdict: "With the pause, S6 sold for a higher price." Hold for 4 s.

## Measurements (6 December 2026, PICO Emulator 6.3.0, SpaceProgram_Smoke, merged Milestone 2 build)

Capture settings: `window` source, ffmpeg 8.1 `gfxcapture` (cursor off, max 30 fps, crop 0,40,864,864),
`hwdownload,format=bgra,fps=30,format=yuv420p`, libx264 veryfast CRF 18, 1 s GOP, fragmented then remuxed MP4.
Result: H.264 864 x 864, 30 fps constant, no audio stream. The laptop was busy with other builds throughout.

Bell after wave start (guest log clock):

| Run | Wave 1 | Wave 2 | Wave 3 | Mean |
|---|---|---|---|---|
| Baseline, no capture, window shown | 8.172 s | 8.662 s | 8.163 s | 8.332 s |
| Host capture running (`take-window-2`) | 8.058 s | 8.056 s | 8.032 s | 8.049 s |
| No capture, window minimised (void take) | 8.139 s | 8.178 s | 8.199 s | 8.172 s |

Every captured bell is within 0.63 s of every baseline bell; captured bells fall between 8.03 and 8.06 s. Raw rows:
`C:\SpaceProgram\capture\wave-timings.jsonl`; full logcat per run beside it.

Ticket trip in the saved file (`-MotionRect 452,530,188,150`, threshold 0.1, still gaps up to 0.25 s):

| Wave | Bell on clip | Departure | Arrival | Departure to arrival | Moving frames | Trip minus bell |
|---|---|---|---|---|---|---|
| 1 | 66.982 s | 67.000 s | 69.000 s | 2.000 s | 22 | 0.018 s |
| 2 | 158.403 s | 158.567 s | 160.100 s | 1.533 s | 18 | 0.164 s |
| 3 | 212.642 s | 212.700 s | 214.333 s | 1.633 s | 17 | 0.058 s |

Wave 1's run also takes in the shelf's update one repaint before the auction and one late repaint; its main
movement runs from 67.13 to 68.80 s (1.67 s). The emulator window repaints every 0.1 to 0.2 s under this load,
so the 30 fps clip repeats frames; the 17 to 22 changed frames per trip are distinct ticket positions. The
contact sheets show S6 on the shelf, lifting, gliding down through the pause book and settling at its fill.

Review of the saved file, not the preview: book titles, status lines ("Auction at 8.0 s: 600 traded at
99.00"), depth rows and fill lines ("sold 200 of 200 at 99.00") are legible at full size. The verdict headline
is readable at full size but small; the card's smaller lines are not legible at 864 px.

### Reviewed clip

- Path: `C:\SpaceProgram\capture\take-window-2.mp4` (outside Git), 224.867 s, 6,746 decoded frames.
- SHA-256: `8c618ef512d5198ddd272fcce5850a7386e2cfb7ec7b277aa06b485a9c7fdea4`
- Waves start at 58.9, 150.3 and 204.6 s; the last verdict stays on screen from about 213 s to the end.
- Analysis: `C:\SpaceProgram\capture\take-window-2.analysis\`.

### Failed and rejected methods

- Guest recording: stalls the frame clock (gate finding); not used.
- `desktop` source: not filmed. Other windows covered the emulator for the whole session, so the coverage
  check refused it, as it should; it would have recorded them.
- First window take (`void-take-window-1-killed.mp4`): the emulator window was minimised 85 s in, ffmpeg got no
  frames, could not answer the stop and was killed, leaving no `moov` atom. That led to the fragmented
  recording, the minimise log and `-Restore`. Its three waves were not filmed and are labelled
  `void-capture-stopped`.

## Living-room tracked-head cue check

Living room background, "Place on the table": the coffee table locks (0.79 x 0.48 m at (0.12, 0.54, -0.41)) and
the cue "Table found. Look down to see the lesson on it." shows straight ahead. `pico-cli camera move` does
change the tracked head pose the app reads:

- Look down 38 degrees (the gate's move), then `pico-cli camera reset`: the cue stays. The table rig is then
  about 31 degrees off the gaze, just outside the app's 30 degree in-view cone, although the lesson shows at the
  bottom of the view.
- Look down 65 degrees, then reset: the cue is gone when looking straight ahead again (host clips
  `cue-6-ahead.mp4`, `cue-7-down65.mp4`, `cue-8-ahead-again.mp4` in `C:\SpaceProgram\capture\`).

## Not verified

- An audible or localised bell: the emulator stays muted by design.
- A filmed `desktop` source take.
- Legibility at a larger emulator window, or with a closer camera framing.
- The wave start relies on a PICO system log line that a later emulator could change.
