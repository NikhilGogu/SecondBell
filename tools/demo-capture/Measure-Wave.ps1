<#
.SYNOPSIS
    Plays Second Bell sell waves on the Stage and times each bell from its wave tap on the emulator's log clock.

.DESCRIPTION
    For each wave it chooses a prediction, taps "Start the sell wave" between two log markers, then waits for
    the Stage's "Bell rang from the pause stand" line. The wave start is the lesson card's first redraw after
    the tap (PICO's "PXR-HWUI ... Resize" line for the app), because the tap command itself takes several
    seconds. Markers, wave start and bell share the guest's logcat clock, so the timing does not depend on
    when any recorder started. Run it without and then with a host capture to compare. Between waves it taps
    "Try again"; the last verdict stays on screen.

    The lesson must already stand on the Stage with all ten tickets showing. Each wave is appended to
    -Results as one JSON line, and the run's log lines are saved beside it.

.EXAMPLE
    .\Measure-Wave.ps1 -Label baseline
#>
param(
    [Parameter(Mandatory = $true)]
    [string] $Label,

    [ValidateRange(1, 20)]
    [int] $Waves = 3,

    [string] $Results = 'C:\SpaceProgram\capture\wave-timings.jsonl',

    [ValidateSet('higher', 'the same', 'lower')]
    [string] $Prediction = 'higher',

    [double] $BellTimeoutSeconds = 30,

    # Time left for the trip and the verdict before the next wave.
    [double] $VerdictSeconds = 4,

    [string] $Device = 'emulator-5554',
    [string] $Package = 'phd.nikhil.secondbell',
    [string] $PicoCmd = 'C:\SpaceProgram\pico.cmd'
)

$ErrorActionPreference = 'Stop'
$MarkerTag = 'SecondBellCapture'
$Adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'

function Invoke-Pico([string] $arguments) {
    $output = & cmd.exe /c "$PicoCmd pico-cli $arguments" | Out-String
    $json = $output.IndexOf('{')
    if ($json -lt 0) { throw "pico-cli $arguments gave no JSON: $output" }
    $output.Substring($json) | ConvertFrom-Json
}

# Stage controls are only listed with --include-hidden while the Stage holds Full Space, and an unfiltered
# query stops at its limit before reaching them, so the query is narrowed to the name's first word.
function Find-Control([string] $namePrefix, [switch] $Optional) {
    $firstWord = $namePrefix.Split(' ')[0]
    $query = Invoke-Pico "interact query --device $Device --package $Package --compact --format json --include-hidden --limit 100 --text $firstWord"
    $control = @($query.data.controls | Where-Object { $_.name -and $_.name.StartsWith($namePrefix, 'OrdinalIgnoreCase') })[0]
    if (-not ($control -or $Optional)) { throw "No control named '$namePrefix'. Is the lesson on the Stage?" }
    $control
}

function Invoke-Tap($control) {
    $click = @($control.actions | Where-Object { $_.key -eq 'click' })[0]
    $result = Invoke-Pico "interact act --device $Device --package $Package --node $($control.node) --action-id $($click.id) --refresh never --compact --format json"
    if ($result.tool_status -match 'FAIL|ERROR') { throw "Tap on '$($control.name)' failed: $($result.summary)" }
}

function Write-Marker([string] $text) {
    & $Adb -s $Device shell log -t $MarkerTag $text | Out-Null
}

function Get-TimedLog {
    foreach ($line in & $Adb -s $Device logcat -d -v epoch -s "${MarkerTag}:I" 'StageBell:*' 'PXR-HWUI:I') {
        if ($line -match '^\s*(\d+\.\d+)\s+\d+\s+\d+\s+[VDIWEF]\s+([^:]+?)\s*:\s(.*)$') {
            [pscustomobject] @{ Time = [double] $Matches[1]; Tag = $Matches[2]; Text = $Matches[3] }
        }
    }
}

function Wait-Bell([string] $waveId) {
    $deadline = [DateTime]::UtcNow.AddSeconds($BellTimeoutSeconds)
    do {
        Start-Sleep -Milliseconds 250
        $log = @(Get-TimedLog)
        $sent = @($log | Where-Object { $_.Text -eq "$waveId tap sent" })[0]
        $done = @($log | Where-Object { $_.Text -eq "$waveId tap done" })[0]
        if (-not ($sent -and $done)) { continue }
        $redraw = @($log | Where-Object { $_.Tag -eq 'PXR-HWUI' -and $_.Time -gt $sent.Time -and $_.Text -match "Resize .*$Package" })[0]
        $bell = @($log | Where-Object { $_.Tag -eq 'StageBell' -and $_.Time -gt $sent.Time })[0]
        if ($redraw -and $bell) {
            return [pscustomobject] @{ Sent = $sent.Time; Done = $done.Time; Start = $redraw.Time; Bell = $bell.Time; Text = $bell.Text }
        }
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "No StageBell line within $BellTimeoutSeconds s of $waveId"
}

# Guest clock minus host clock, so log times can be placed on a host recording's timeline.
function Measure-GuestClock {
    $before = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() / 1000.0
    $guest = (& $Adb -s $Device shell date +%s.%N | Out-String).Trim()
    $after = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds() / 1000.0
    $value = 0.0
    $style = [Globalization.NumberStyles]::Float
    if (-not [double]::TryParse($guest, $style, [Globalization.CultureInfo]::InvariantCulture, [ref] $value)) { return $null }
    [pscustomobject] @{ Offset = [math]::Round($value - ($before + $after) / 2, 3); PlusMinus = [math]::Round(($after - $before) / 2, 3) }
}

$clock = Measure-GuestClock
$runStart = [DateTime]::UtcNow
New-Item -ItemType Directory -Force -Path (Split-Path -Parent $Results) | Out-Null
# A lesson finished earlier still shows its verdict; clear it so the first wave starts from the prediction.
$retry = Find-Control 'Try again' -Optional
if ($retry) { Invoke-Tap $retry }
for ($wave = 1; $wave -le $Waves; $wave++) {
    Invoke-Tap (Find-Control "Predict $Prediction")
    $start = Find-Control 'Start the sell wave'
    $waveId = '{0}-{1:yyyyMMddTHHmmss}-{2}' -f $Label, $runStart, $wave
    Write-Marker "$waveId tap sent"
    $hostSent = [DateTime]::UtcNow
    Invoke-Tap $start
    $hostDone = [DateTime]::UtcNow
    Write-Marker "$waveId tap done"
    $times = Wait-Bell $waveId
    $row = [ordered] @{
        label                 = $Label
        wave                  = $wave
        id                    = $waveId
        tapSentGuest          = $times.Sent
        tapDoneGuest          = $times.Done
        waveStartGuest        = $times.Start
        bellGuest             = $times.Bell
        bellLine              = $times.Text
        bellAfterStartSeconds = [math]::Round($times.Bell - $times.Start, 3)
        startInsideTap        = $times.Start -le $times.Done
        bellAfterTapDoneSeconds = [math]::Round($times.Bell - $times.Done, 3)
        hostTapSentUtc        = $hostSent.ToString('o')
        hostTapDoneUtc        = $hostDone.ToString('o')
        guestMinusHostSeconds = $(if ($clock) { $clock.Offset } else { $null })
        clockPlusMinusSeconds = $(if ($clock) { $clock.PlusMinus } else { $null })
    }
    $row | ConvertTo-Json -Compress | Add-Content -Encoding ASCII -LiteralPath $Results
    Write-Host ('{0}: bell {1:0.000} s after the wave start ({2:0.000} s after the tap command returned): {3}' -f `
        $waveId, $row.bellAfterStartSeconds, $row.bellAfterTapDoneSeconds, $times.Text)
    Start-Sleep -Seconds $VerdictSeconds
    if ($wave -lt $Waves) { Invoke-Tap (Find-Control 'Try again') }
}
& $Adb -s $Device logcat -d -v epoch | Set-Content -Encoding ASCII -LiteralPath ('{0}.{1}.logcat.txt' -f $Results, $Label)
