<#
.SYNOPSIS
    Films the PICO emulator window from the Windows host, video only, and analyses the saved clip.

.DESCRIPTION
    Guest recording (adb screenrecord, pico-cli capture record) stalls the app's frame clock, so the lesson
    stops moving while it records. This script records on the host with ffmpeg and never touches the guest.

    Sources:
      window   Windows Graphics Capture of the emulator window (ffmpeg gfxcapture). Records that window
               only, even while another window covers it. The default.
      desktop  Desktop Duplication of the primary display (ffmpeg ddagrab), cropped to the emulator window.
               It records whatever is on screen there, so it will not start, and it stops, while another
               window covers the crop.

    No audio is recorded: neither source has an audio stream and the clip is written with -an.

    A minimised window gives no frames, so -Restore first shows a minimised emulator again behind every other
    window, without focusing it; the window source still records it there.

    Stop cleanly with -Seconds, by creating the stop file (default <Output>.stop) or by pressing Q in an
    interactive console. ffmpeg records fragmented MP4, so even a stop it cannot answer (no frames arrive
    while the window is minimised) leaves a playable file, which is then copied into a normal MP4 without
    re-encoding. The saved file is analysed afterwards: format,
    decoded frame count, SHA-256 and frame-to-frame motion runs. -Analyze repeats that for any clip
    and can add a contact sheet and full-size stills. Given -WaveTimings from Measure-Wave.ps1, it places each
    wave recorded during the clip on the clip's timeline and measures its ticket trip from the decoded frames.

.EXAMPLE
    .\Capture-Emulator.ps1 -List
.EXAMPLE
    .\Capture-Emulator.ps1 -Output C:\SpaceProgram\capture\take1.mp4 -Seconds 60
.EXAMPLE
    .\Capture-Emulator.ps1 -Analyze C:\SpaceProgram\capture\take1.mp4 -MotionRect 700,420,520,260 -SheetAt 21.3 -SheetSeconds 2.2
.EXAMPLE
    .\Capture-Emulator.ps1 -Analyze C:\SpaceProgram\capture\take1.mp4 -MotionRect 452,530,188,150 -WaveTimings C:\SpaceProgram\capture\wave-timings.jsonl
#>
[CmdletBinding(DefaultParameterSetName = 'Capture')]
param(
    [Parameter(ParameterSetName = 'List', Mandatory = $true)]
    [switch] $List,

    [Parameter(ParameterSetName = 'Capture')]
    [string] $Output = ('C:\SpaceProgram\capture\secondbell-{0:yyyyMMdd-HHmmss}.mp4' -f (Get-Date)),

    [Parameter(ParameterSetName = 'Capture')]
    [ValidateSet('window', 'desktop')]
    [string] $Source = 'window',

    # Regular expression for the emulator window title.
    [Parameter(ParameterSetName = 'Capture')]
    [Parameter(ParameterSetName = 'List')]
    [string] $WindowTitle = 'PICO',

    # Part of the emulator's client area to keep: x, y, width, height in physical pixels. Default: all of it.
    [Parameter(ParameterSetName = 'Capture')]
    [int[]] $Crop,

    [Parameter(ParameterSetName = 'Capture')]
    [ValidateRange(1, 60)]
    [int] $FrameRate = 30,

    # Stop by itself after this many seconds; 0 waits for the stop file or Q.
    [Parameter(ParameterSetName = 'Capture')]
    [double] $Seconds = 0,

    [Parameter(ParameterSetName = 'Capture')]
    [string] $StopFile,

    [Parameter(ParameterSetName = 'Capture')]
    [switch] $Restore,

    [Parameter(ParameterSetName = 'Capture')]
    [switch] $NoAnalysis,

    [Parameter(ParameterSetName = 'Analyze', Mandatory = $true)]
    [string] $Analyze,

    # Region whose frame-to-frame change is measured: x, y, width, height in clip pixels. Default: whole frame.
    [Parameter(ParameterSetName = 'Capture')]
    [Parameter(ParameterSetName = 'Analyze')]
    [int[]] $MotionRect,

    # Mean absolute luma change (0 to 255) above which a frame counts as moving. Encoder noise stays near 0.01.
    [Parameter(ParameterSetName = 'Capture')]
    [Parameter(ParameterSetName = 'Analyze')]
    [double] $MotionThreshold = 0.1,

    # Longest still gap inside one movement. The emulator window repaints only every 0.1 to 0.2 s under load,
    # so a 30 fps clip repeats frames between its moving ones.
    [Parameter(ParameterSetName = 'Capture')]
    [Parameter(ParameterSetName = 'Analyze')]
    [double] $MotionGap = 0.25,

    # Contact sheet of the clip from -SheetAt for -SheetSeconds, sampled at -SheetFps.
    [Parameter(ParameterSetName = 'Analyze')]
    [double] $SheetAt = -1,

    [Parameter(ParameterSetName = 'Analyze')]
    [double] $SheetSeconds = 2,

    [Parameter(ParameterSetName = 'Analyze')]
    [int] $SheetFps = 15,

    [Parameter(ParameterSetName = 'Analyze')]
    [int] $SheetColumns = 6,

    # Part of the frame the contact sheets show at full size: x, y, width, height. Default: whole frame.
    [Parameter(ParameterSetName = 'Analyze')]
    [int[]] $SheetRect,

    # Full-size stills at these clip times, for checking legibility.
    [Parameter(ParameterSetName = 'Analyze')]
    [double[]] $StillsAt = @(),

    # JSON lines from Measure-Wave.ps1; waves tapped while this clip recorded get their trips measured.
    [Parameter(ParameterSetName = 'Analyze')]
    [string] $WaveTimings
)

$ErrorActionPreference = 'Stop'

function Resolve-Tool([string] $name) {
    $command = Get-Command $name -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    $winget = Join-Path $env:LOCALAPPDATA "Microsoft\WinGet\Links\$name"
    if (Test-Path -LiteralPath $winget) { return $winget }
    throw "$name not found. Install it with: winget install --id Gyan.FFmpeg -e"
}

$Ffmpeg = Resolve-Tool 'ffmpeg.exe'
$Ffprobe = Resolve-Tool 'ffprobe.exe'

function Initialize-Win32 {
    if ('EmulatorWindow' -as [type]) { return }
    Add-Type -TypeDefinition @'
using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Text;

public static class EmulatorWindow
{
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left, Top, Right, Bottom; }
    [StructLayout(LayoutKind.Sequential)] public struct Point { public int X, Y; }
    private delegate bool EnumProc(IntPtr window, IntPtr data);

    [DllImport("user32.dll")] private static extern bool EnumWindows(EnumProc callback, IntPtr data);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr window, StringBuilder text, int max);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetClassName(IntPtr window, StringBuilder text, int max);
    [DllImport("user32.dll")] private static extern IntPtr WindowFromPoint(Point point);
    [DllImport("user32.dll")] private static extern IntPtr GetAncestor(IntPtr window, uint flags);
    [DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr window);
    [DllImport("user32.dll")] public static extern bool IsIconic(IntPtr window);
    [DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr window, out Rect rect);
    [DllImport("user32.dll")] public static extern bool ClientToScreen(IntPtr window, ref Point point);
    [DllImport("user32.dll")] public static extern uint GetWindowThreadProcessId(IntPtr window, out uint processId);
    [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr context);
    [DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr window, int command);
    [DllImport("user32.dll")] private static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int width, int height, uint flags);

    // Shows a minimised window again at the bottom of the z-order, without activating it.
    public static void RestoreBehind(IntPtr window)
    {
        const int ShowNoActivate = 4;
        const uint NoSize = 0x1, NoMove = 0x2, NoActivate = 0x10;
        ShowWindow(window, ShowNoActivate);
        SetWindowPos(window, new IntPtr(1), 0, 0, 0, 0, NoSize | NoMove | NoActivate);
    }

    public static List<IntPtr> TopLevel()
    {
        var found = new List<IntPtr>();
        EnumWindows(delegate (IntPtr window, IntPtr data) { found.Add(window); return true; }, IntPtr.Zero);
        return found;
    }

    public static string Describe(IntPtr window)
    {
        var title = new StringBuilder(512);
        var type = new StringBuilder(256);
        GetWindowText(window, title, title.Capacity);
        GetClassName(window, type, type.Capacity);
        return title.ToString() + " [" + type.ToString() + "]";
    }

    public static string Title(IntPtr window)
    {
        var title = new StringBuilder(512);
        GetWindowText(window, title, title.Capacity);
        return title.ToString();
    }

    // The top-level window that shows the screen pixel at (x, y).
    public static IntPtr TopLevelAt(int x, int y)
    {
        var point = new Point();
        point.X = x;
        point.Y = y;
        return GetAncestor(WindowFromPoint(point), 2);
    }
}
'@
    # Physical pixels, the unit both capture sources use, even on a scaled display.
    [void][EmulatorWindow]::SetProcessDpiAwarenessContext([IntPtr](-4))
}

function Get-EmulatorWindows([string] $titlePattern) {
    foreach ($handle in [EmulatorWindow]::TopLevel()) {
        if (-not [EmulatorWindow]::IsWindowVisible($handle)) { continue }
        $title = [EmulatorWindow]::Title($handle)
        if ($title -notmatch $titlePattern) { continue }
        $client = New-Object EmulatorWindow+Rect
        $origin = New-Object EmulatorWindow+Point
        $processId = [uint32] 0
        [void][EmulatorWindow]::GetClientRect($handle, [ref] $client)
        [void][EmulatorWindow]::ClientToScreen($handle, [ref] $origin)
        [void][EmulatorWindow]::GetWindowThreadProcessId($handle, [ref] $processId)
        $process = Get-Process -Id $processId -ErrorAction SilentlyContinue
        [pscustomobject] @{
            Handle    = $handle.ToInt64()
            Title     = $title
            Process   = $(if ($process) { $process.ProcessName } else { '?' })
            X         = $origin.X
            Y         = $origin.Y
            Width     = $client.Right
            Height    = $client.Bottom
            Minimized = [EmulatorWindow]::IsIconic($handle)
        }
    }
}

# The emulator's own window: from an emulator process first, then the largest.
function Select-EmulatorWindow([string] $titlePattern) {
    $byProcess = @{ Expression = { $_.Process -match 'qemu|emulator' }; Descending = $true }
    $byArea = @{ Expression = { $_.Width * $_.Height }; Descending = $true }
    $window = @(Get-EmulatorWindows $titlePattern | Sort-Object -Property $byProcess, $byArea)[0]
    if (-not $window) { throw "No visible window has a title matching '$titlePattern'. Start the emulator or see -List." }
    $window
}

function Resolve-Region($window, [int[]] $requested) {
    if (-not $requested) { $requested = 0, 0, $window.Width, $window.Height }
    if ($requested.Count -ne 4) { throw '-Crop takes four numbers: x, y, width, height' }
    $x, $y, $width, $height = $requested
    if ($x -lt 0 -or $y -lt 0 -or $x + $width -gt $window.Width -or $y + $height -gt $window.Height) {
        throw "Crop $($requested -join ',') is outside the $($window.Width)x$($window.Height) emulator client area"
    }
    # H.264 with 4:2:0 chroma needs even dimensions.
    [pscustomobject] @{ X = $x; Y = $y; Width = $width - $width % 2; Height = $height - $height % 2 }
}

# Windows other than the emulator that show through a 5 x 5 grid of points in the region.
function Get-CoveringWindows($window, $region) {
    $left = $window.X + $region.X
    $top = $window.Y + $region.Y
    $owners = foreach ($fx in 0.02, 0.26, 0.5, 0.74, 0.98) {
        foreach ($fy in 0.02, 0.26, 0.5, 0.74, 0.98) {
            $owner = [EmulatorWindow]::TopLevelAt([int]($left + $fx * ($region.Width - 1)), [int]($top + $fy * ($region.Height - 1)))
            if ($owner.ToInt64() -ne $window.Handle) { [EmulatorWindow]::Describe($owner) }
        }
    }
    @($owners | Select-Object -Unique)
}

function Get-SourceFilter($window, $region) {
    if ($Source -eq 'window') {
        $right = $window.Width - $region.X - $region.Width
        $bottom = $window.Height - $region.Y - $region.Height
        return 'gfxcapture=hwnd={0}:capture_cursor=0:max_framerate={1}:crop_left={2}:crop_top={3}:crop_right={4}:crop_bottom={5}' -f `
            $window.Handle, $FrameRate, $region.X, $region.Y, $right, $bottom
    }
    'ddagrab=framerate={0}:draw_mouse=0:offset_x={1}:offset_y={2}:video_size={3}x{4}' -f `
        $FrameRate, ($window.X + $region.X), ($window.Y + $region.Y), $region.Width, $region.Height
}

function Get-FfmpegArguments([string] $sourceFilter, [string] $recording) {
    $arguments = @(
        '-hide_banner', '-nostats', '-loglevel', 'warning',
        '-f', 'lavfi', '-i', $sourceFilter,
        '-vf', ('hwdownload,format=bgra,fps={0},format=yuv420p' -f $FrameRate),
        '-an', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '18', '-g', $FrameRate,
        '-movflags', '+frag_keyframe+empty_moov+default_base_moof'
    )
    if ($Seconds -gt 0) { $arguments += '-t', $Seconds }
    $arguments + '-y', $recording
}

function ConvertTo-CommandLine([object[]] $arguments) {
    $quoted = foreach ($argument in $arguments) {
        $text = [string] $argument
        if ($text -match '[\s"]') { '"' + $text.Replace('"', '\"') + '"' } else { $text }
    }
    $quoted -join ' '
}

# ffmpeg reads Q from a redirected stdin, which is how a capture stops cleanly.
function Start-Ffmpeg([object[]] $arguments, [string] $logPath) {
    $info = New-Object System.Diagnostics.ProcessStartInfo
    $info.FileName = $Ffmpeg
    $info.Arguments = ConvertTo-CommandLine $arguments
    $info.UseShellExecute = $false
    $info.RedirectStandardInput = $true
    $info.CreateNoWindow = $true
    $info.EnvironmentVariables['FFREPORT'] = 'file={0}:level=32' -f $logPath.Replace('\', '/').Replace(':', '\:')
    [System.Diagnostics.Process]::Start($info)
}

# Waits for a stop request, noting each time the window is minimised (the recording gets no frames then).
function Wait-ForStop($process, $window, $region, [string] $stopPath, $events) {
    $interactive = -not [Console]::IsInputRedirected
    $wasMinimised = $false
    while (-not $process.WaitForExit(200)) {
        if (Test-Path -LiteralPath $stopPath) { return 'stop file' }
        if ($interactive -and [Console]::KeyAvailable -and [Console]::ReadKey($true).Key -eq 'Q') { return 'Q pressed' }
        $minimised = [EmulatorWindow]::IsIconic([IntPtr] $window.Handle)
        if ($minimised -ne $wasMinimised) {
            $events.Add(('{0:o} {1}' -f [DateTime]::UtcNow, $(if ($minimised) { 'window minimised: no frames' } else { 'window restored' })))
            $wasMinimised = $minimised
        }
        if ($Source -eq 'desktop' -and (Get-CoveringWindows $window $region).Count) { return 'emulator window covered' }
    }
    if ($process.ExitCode -eq 0) { 'duration reached' } else { 'ffmpeg failed' }
}

function Stop-Ffmpeg($process) {
    if (-not $process.HasExited) {
        $process.StandardInput.Write('q')
        $process.StandardInput.Flush()
        if (-not $process.WaitForExit(5000)) {
            $process.Kill()
            return $false
        }
    }
    $process.WaitForExit()
    $true
}

function Invoke-Capture {
    $window = Select-EmulatorWindow $WindowTitle
    if ($window.Minimized -and $Restore) {
        [EmulatorWindow]::RestoreBehind([IntPtr] $window.Handle)
        $window = Select-EmulatorWindow $WindowTitle
    }
    if ($window.Minimized) { throw 'The emulator window is minimised. Restore it, or use -Restore to show it behind other windows.' }
    $region = Resolve-Region $window $Crop
    $covering = Get-CoveringWindows $window $region
    if ($covering.Count) {
        $message = 'The emulator window is covered by: ' + ($covering -join '; ')
        if ($Source -eq 'desktop') { throw "$message. The desktop source would record that content." }
        Write-Warning "$message. The window source still records only the emulator."
    }
    $stopPath = $(if ($StopFile) { $StopFile } else { "$Output.stop" })
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Output) | Out-Null
    Remove-Item -LiteralPath $stopPath -ErrorAction SilentlyContinue

    $recording = [IO.Path]::ChangeExtension($Output, '.recording.mp4')
    $events = New-Object System.Collections.Generic.List[string]
    $arguments = Get-FfmpegArguments (Get-SourceFilter $window $region) $recording
    $started = [DateTime]::UtcNow
    $process = Start-Ffmpeg $arguments "$Output.ffmpeg.log"
    Write-Host ('Recording {0}x{1} at {2} fps from "{3}" ({4} source) to {5}. To stop, create {6}' -f `
        $region.Width, $region.Height, $FrameRate, $window.Title, $Source, $Output, $stopPath)
    $stopReason = Wait-ForStop $process $window $region $stopPath $events
    $clean = Stop-Ffmpeg $process
    $stopped = [DateTime]::UtcNow
    Remove-Item -LiteralPath $stopPath -ErrorAction SilentlyContinue
    Invoke-Ffmpeg -i $recording -c copy -movflags +faststart -y $Output
    Remove-Item -LiteralPath $recording

    [ordered] @{
        output        = $Output
        source        = $Source
        window        = $window
        coveredAtStart = $covering
        crop          = $region
        frameRate     = $FrameRate
        ffmpeg        = $Ffmpeg
        arguments     = ConvertTo-CommandLine $arguments
        startedUtc    = $started.ToString('o')
        startedUnixSeconds = ([DateTimeOffset] $started).ToUnixTimeMilliseconds() / 1000.0
        stoppedUtc    = $stopped.ToString('o')
        stopReason    = $stopReason
        ffmpegAnsweredStop = $clean
        exitCode      = $process.ExitCode
        windowEvents  = $events
    } | ConvertTo-Json -Depth 4 | Set-Content -Encoding UTF8 -LiteralPath "$Output.capture.json"

    Write-Host "Stopped: $stopReason. ffmpeg exit $($process.ExitCode); $($events.Count) window events."
    foreach ($event in $events) { Write-Warning $event }
    if (-not $NoAnalysis) { Invoke-Analysis $Output }
}

function Invoke-Ffmpeg {
    & $Ffmpeg -hide_banner -loglevel error @args
    if ($LASTEXITCODE) { throw "ffmpeg failed: $args" }
}

# Mean absolute luma change from the previous frame, per frame, inside -MotionRect.
function Measure-Motion([string] $clip) {
    $crop = $(if ($MotionRect) { 'crop={2}:{3}:{0}:{1},' -f ([object[]] $MotionRect) } else { '' })
    Invoke-Ffmpeg -i $clip -an -vf "${crop}format=gray,tblend=all_mode=difference,signalstats,metadata=mode=print:key=lavfi.signalstats.YAVG:file=motion.txt" -f null -
    $time = 0.0
    $samples = foreach ($line in Get-Content -LiteralPath 'motion.txt') {
        if ($line -match 'pts_time:([\d.]+)') { $time = [double] $Matches[1] }
        elseif ($line -match 'YAVG=([\d.]+)') { [pscustomobject] @{ Time = $time; Change = [double] $Matches[1] } }
    }
    $samples | Export-Csv -NoTypeInformation -LiteralPath 'motion.csv'
    $samples
}

# Spans of moving frames, joining still gaps up to -MotionGap (repeated frames inside one movement).
function Find-MotionRuns($samples) {
    $runs = New-Object System.Collections.Generic.List[object]
    $run = $null
    foreach ($sample in $samples) {
        if ($sample.Change -lt $MotionThreshold) { continue }
        if ($run -and $sample.Time - $run.End -le $MotionGap) {
            $run.End = $sample.Time
            $run.MovingFrames++
            continue
        }
        $run = [pscustomobject] @{ Start = $sample.Time; End = $sample.Time; MovingFrames = 1 }
        $runs.Add($run)
    }
    foreach ($run in $runs) { $run | Add-Member -NotePropertyName Seconds -NotePropertyValue ([math]::Round($run.End - $run.Start, 3)) }
    $runs
}

function Export-ContactSheet([string] $clip, [double] $at, [double] $seconds, [string] $name) {
    $count = [int] [math]::Ceiling($seconds * $SheetFps)
    $rows = [int] [math]::Ceiling($count / $SheetColumns)
    $crop = $(if ($SheetRect) { 'crop={2}:{3}:{0}:{1},' -f ([object[]] $SheetRect) } else { 'scale=400:-2,' })
    Invoke-Ffmpeg -ss $at -i $clip -t $seconds -an '-frames:v' 1 -y `
        -vf ('fps={0},{1}tile={2}x{3}:padding=6:margin=6:color=white' -f $SheetFps, $crop, $SheetColumns, $rows) $name
    [ordered] @{
        file      = Join-Path (Get-Location) $name
        order     = 'left to right, then top to bottom'
        tileTimes = @(0..($count - 1) | ForEach-Object { [math]::Round($at + $_ / $SheetFps, 3) })
    }
}

function Get-UnixSeconds($moment) {
    $utc = $(if ($moment -is [DateTime]) { [DateTimeOffset] $moment.ToUniversalTime() } else { [DateTimeOffset]::Parse([string] $moment, [Globalization.CultureInfo]::InvariantCulture) })
    $utc.ToUnixTimeMilliseconds() / 1000.0
}

# Places each wave tapped during the clip on its timeline (guest log time, less the guest clock's offset and
# the capture's start; ffmpeg's start-up delay is left in) and takes the motion run nearest the bell as the
# trip. A steady trip-minus-bell offset across waves shows the recording kept pace with the guest clock.
function Measure-Trips([string] $clip, $runs) {
    $capture = Get-Content -Raw -LiteralPath "$clip.capture.json" | ConvertFrom-Json
    $started = Get-UnixSeconds $capture.startedUtc
    $stopped = Get-UnixSeconds $capture.stoppedUtc
    $waves = Get-Content -LiteralPath $WaveTimings | Where-Object { $_.Trim() } | ForEach-Object { $_ | ConvertFrom-Json } |
        Where-Object { $tapped = Get-UnixSeconds $_.hostTapSentUtc; $tapped -gt $started -and $tapped -lt $stopped }
    foreach ($wave in $waves) {
        $toClip = -$wave.guestMinusHostSeconds - $started
        $bell = $wave.bellGuest + $toClip
        $trip = @($runs | Sort-Object { [math]::Abs($_.Start - $bell) })[0]
        [ordered] @{
            wave                    = $wave.id
            waveStartClip           = [math]::Round($wave.waveStartGuest + $toClip, 3)
            bellClip                = [math]::Round($bell, 3)
            bellAfterStartLog       = $wave.bellAfterStartSeconds
            departureClip           = $trip.Start
            arrivalClip             = $trip.End
            departureToArrival      = $trip.Seconds
            movingFrames            = $trip.MovingFrames
            departureMinusBell      = [math]::Round($trip.Start - $bell, 3)
            sheet                   = Export-ContactSheet $clip ($trip.Start - 0.3) ($trip.Seconds + 0.9) ('trip-{0}.png' -f $wave.wave)
        }
    }
}

function Invoke-Analysis([string] $clip) {
    $clip = (Resolve-Path -LiteralPath $clip).Path
    $folder = [IO.Path]::ChangeExtension($clip, '.analysis')
    New-Item -ItemType Directory -Force -Path $folder | Out-Null
    Push-Location -LiteralPath $folder
    try {
        $probe = & $Ffprobe -v error -count_frames -of json `
            -show_entries 'stream=codec_type,codec_name,width,height,pix_fmt,avg_frame_rate,nb_read_frames:format=duration,size' $clip |
            Out-String | ConvertFrom-Json
        $video = @($probe.streams | Where-Object { $_.codec_type -eq 'video' })[0]
        $duration = [double] $probe.format.duration
        $runs = Find-MotionRuns (Measure-Motion $clip)
        $report = [ordered] @{
            clip            = $clip
            sha256          = (Get-FileHash -Algorithm SHA256 -LiteralPath $clip).Hash.ToLowerInvariant()
            bytes           = [int64] $probe.format.size
            codec           = $video.codec_name
            width           = [int] $video.width
            height          = [int] $video.height
            pixelFormat     = $video.pix_fmt
            frameRate       = $video.avg_frame_rate
            decodedFrames   = [int] $video.nb_read_frames
            durationSeconds = $duration
            audioStreams    = @($probe.streams | Where-Object { $_.codec_type -eq 'audio' }).Count
            motionRect      = $(if ($MotionRect) { $MotionRect -join ',' } else { 'whole frame' })
            motionThreshold = $MotionThreshold
            motionGap       = $MotionGap
            motionRuns      = @($runs)
            contactSheet    = $(if ($SheetAt -ge 0) { Export-ContactSheet $clip $SheetAt $SheetSeconds 'sheet.png' } else { $null })
            trips           = @(if ($WaveTimings) { Measure-Trips $clip $runs })
            stills          = @(foreach ($at in $StillsAt) {
                $name = 'still-{0:0.000}.png' -f $at
                Invoke-Ffmpeg -ss $at -i $clip '-frames:v' 1 -y $name
                Join-Path (Get-Location) $name
            })
        }
        $report | ConvertTo-Json -Depth 5 | Set-Content -Encoding UTF8 -LiteralPath 'analysis.json'
        Write-Host ('{0}: {1} {2}x{3} at {4}, {5} frames over {6:0.000} s, {7} audio streams, sha256 {8}' -f `
            $clip, $report.codec, $report.width, $report.height, $report.frameRate, $report.decodedFrames,
            $duration, $report.audioStreams, $report.sha256)
        foreach ($run in $runs) {
            Write-Host ('  motion {0,8:0.000} to {1,8:0.000} s ({2:0.000} s, {3} moving frames)' -f $run.Start, $run.End, $run.Seconds, $run.MovingFrames)
        }
        foreach ($trip in $report.trips) {
            Write-Host ('  {0}: bell at {1:0.000} s, trip {2:0.000} to {3:0.000} s ({4:0.000} s, {5} moving frames), trip minus bell {6:0.000} s' -f `
                $trip.wave, $trip.bellClip, $trip.departureClip, $trip.arrivalClip, $trip.departureToArrival, $trip.movingFrames, $trip.departureMinusBell)
        }
        Write-Host "  report: $folder\analysis.json"
    }
    finally {
        Pop-Location
    }
}

Initialize-Win32
switch ($PSCmdlet.ParameterSetName) {
    'List' { Get-EmulatorWindows $WindowTitle | Format-Table -AutoSize | Out-String -Width 200 | Write-Host }
    'Capture' { Invoke-Capture }
    'Analyze' { Invoke-Analysis $Analyze }
}
