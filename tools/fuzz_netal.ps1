param(
    [string]$Serial = '10.0.0.2:15555',
    [double]$Minutes = 10,
    [int]$Seed = 0,
    [int]$MaxActions = 0,
    [int]$Width = 1920,
    [int]$Height = 1080,
    [string]$OutDir = '',
    [switch]$Chaos
)
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$adbDir = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools' } else { '' }
$adb = if ($adbDir -and (Test-Path (Join-Path $adbDir 'adb.exe'))) { Join-Path $adbDir 'adb.exe' } else { 'adb' }
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
if (-not $OutDir) { $OutDir = Join-Path 'app/build/neta-fuzz' $stamp }
New-Item -ItemType Directory -Force $OutDir | Out-Null
$rng = if ($Seed -ne 0) { New-Object System.Random($Seed) } else { New-Object System.Random }
$seedUsed = if ($Seed -ne 0) { $Seed } else { 'random' }

$script:AdbTimeoutMs = 30000
function Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$A)
    $id = [Guid]::NewGuid().ToString('N')
    $outFile = Join-Path ([IO.Path]::GetTempPath()) "cardesk-fuzz-out-$id.txt"
    $errFile = Join-Path ([IO.Path]::GetTempPath()) "cardesk-fuzz-err-$id.txt"
    $argList = @('-s', $Serial) + $A
    $code = 124
    try {
        $p = Start-Process -FilePath $adb -ArgumentList $argList -RedirectStandardOutput $outFile -RedirectStandardError $errFile -NoNewWindow -PassThru
        if ($p.WaitForExit($script:AdbTimeoutMs)) {
            try { $p.Refresh() } catch { }
            $code = $p.ExitCode
            if ($null -eq $code) { $code = 0 }
        } else {
            try { $p.Kill() } catch { }
            $code = 124
        }
    } catch {
        $code = 125
    }
    $out = ''
    $err = ''
    try { if (Test-Path $outFile) { $out = [IO.File]::ReadAllText($outFile) } } catch { }
    try { if (Test-Path $errFile) { $err = [IO.File]::ReadAllText($errFile) } } catch { }
    try { Remove-Item -Force $outFile, $errFile -ErrorAction SilentlyContinue } catch { }
    $text = ($out + $(if ($err) { "`n$err" } else { '' })).TrimEnd()
    return @{ Code = $code; Lines = @($text -split "`r?`n"); Text = $text }
}
function RefX([double]$x) { return [int][Math]::Round($x * $Width / 1920.0) }
function RefY([double]$y) { return [int][Math]::Round($y * $Height / 1080.0) }
function Rnd([int]$min, [int]$max) { if ($max -le $min) { return $min }; return $rng.Next($min, $max + 1) }
function TapRef([double]$x, [double]$y) { $null = Adb 'shell' 'input' 'tap' "$(RefX $x)" "$(RefY $y)" }
function TapPx([int]$x, [int]$y) { $null = Adb 'shell' 'input' 'tap' "$x" "$y" }
function SwipePx([int]$x1, [int]$y1, [int]$x2, [int]$y2, [int]$ms) {
    $null = Adb 'shell' 'input' 'swipe' "$x1" "$y1" "$x2" "$y2" "$ms"
}
function Back { $null = Adb 'shell' 'input' 'keyevent' 'BACK' }
function Wait([int]$ms = 250) { Start-Sleep -Milliseconds $ms }

function Save-Shot([string]$name) {
    $path = Join-Path $OutDir $name
    $null = Adb 'shell' 'screencap' '-p' '/sdcard/cardesk_fuzz.png'
    & $adb -s $Serial pull '/sdcard/cardesk_fuzz.png' $path 2>&1 | Out-Null
    return $path
}
function Save-Artifacts([string]$tag) {
    (Adb 'logcat' '-d' '-t' '6000').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "logcat-$tag.txt")
    (Adb 'logcat' '-b' 'crash' '-d').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "crash-$tag.txt")
    (Adb 'shell' 'dumpsys' 'window' 'windows').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "window-$tag.txt")
    (Adb 'shell' 'dumpsys' 'accessibility').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "accessibility-$tag.txt")
    (Adb 'shell' 'dumpsys' 'package' 'com.cardesk.netal').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "package-$tag.txt")
    $null = Save-Shot "screen-$tag.png"
}

$state = Adb 'get-state'
if ($state.Code -ne 0 -or $state.Text.Trim() -ne 'device') {
    Write-Host "FUZZ FAILED: device $Serial not online ($($state.Text.Trim()))"
    exit 2
}
$null = Adb 'logcat' '-c'
$focus0 = (Adb 'shell' 'dumpsys' 'window' '|' 'grep' 'mCurrentFocus' '|' 'tail' '-1').Text
$summary = New-Object System.Collections.Generic.List[string]
$summary.Add("start=$(Get-Date -Format o) seed=$seedUsed realSeed=$seedUsed width=$Width height=$Height minutes=$Minutes maxActions=$MaxActions chaos=$Chaos")
$summary.Add("initialFocus=$($focus0.Trim())")

$actions = 0
$failures = 0
$lastCheck = [DateTime]::MinValue
$lastShot = [DateTime]::MinValue
$started = Get-Date
$deadline = $started.AddMinutes($Minutes)

function Get-CrashReason {
    $crash = Adb 'logcat' '-b' 'crash' '-d' '-t' '80'
    if ($crash.Text -match 'FATAL EXCEPTION|Process: com\.cardesk\.netal|ANR in com\.cardesk\.netal') {
        return "crash-buffer: $($crash.Text.Substring(0, [Math]::Min(300, $crash.Text.Length)))"
    }
    $tail = Adb 'logcat' '-d' '-t' '1800'
    if ($tail.Text -match 'Path bounds must not be negative|FATAL EXCEPTION|ANR in com\.cardesk\.netal|CarDesk/App.*stack=') {
        return 'main-log-crash-pattern'
    }
    return ''
}

function Check-Health([string]$phase) {
    $script:lastCheck = Get-Date
    $reason = Get-CrashReason
    $procId = (Adb 'shell' 'pidof' 'com.cardesk.netal').Text.Trim()
    if (-not $procId) { if (-not $reason) { $reason = 'process-not-running' } }
    if ($reason) {
        $script:failures++
        $summary.Add("FAIL phase=$phase action=$($script:actions) reason=$reason")
        Write-Host "FUZZ FAILURE: $reason (action $($script:actions))"
        Save-Artifacts 'failure'
        return $false
    }
    return $true
}

function Recover-Focus([string]$phase) {
    $focus = (Adb 'shell' 'dumpsys' 'window' '|' 'grep' 'mCurrentFocus' '|' 'tail' '-1').Text
    if ($focus -notmatch 'com\.cardesk\.netal') {
        $summary.Add("WARN focus-lost phase=$phase focus=$($focus.Trim())")
        Back; Wait 350
        $focus2 = (Adb 'shell' 'dumpsys' 'window' '|' 'grep' 'mCurrentFocus' '|' 'tail' '-1').Text
        if ($focus2 -notmatch 'com\.cardesk\.netal') {
            $null = Adb 'shell' 'am' 'start' '-n' 'com.cardesk.netal/com.cardesk.launcher.MainActivity'
            Wait 700
        }
    }
}

function Do-SafeAction([int]$kind) {
    switch ($kind) {
        0 { # settings open / back
            TapRef 1339 28; Wait 500; Back; Wait 400
        }
        1 { # energy open / back
            TapRef 200 28; Wait 500; Back; Wait 400
        }
        2 { # vehicle open / back
            TapRef 386 1020; Wait 500; Back; Wait 400
        }
        3 { # climate open / back
            TapRef 752 1018; Wait 500; Back; Wait 400
        }
        4 { # quick controls open / outside close
            TapRef 960 28; Wait 500; TapRef 150 520; Wait 300; Back; Wait 300
        }
        5 { # apps drawer open / back
            TapRef 598 1020; Wait 500; Back; Wait 400
        }
        6 { # top bar feedback icons
            $pts = @(@(58, 28), @(100, 28), @(1387, 28), @(1435, 28), @(1485, 28), @(1795, 28), @(1860, 28))
            $p = $pts[(Rnd 0 ($pts.Length - 1))]
            TapRef $p[0] $p[1]; Wait 180
        }
        7 { # day/night rebuild
            TapRef 1631 28; Wait 900
        }
        8 { # network dialog open / outside close
            $p = if ((Rnd 0 1) -eq 0) { @(1720, 28) } else { @(1584, 28) }
            TapRef $p[0] $p[1]; Wait 500; TapRef 150 520; Wait 350; Back; Wait 200
        }
        9 { # Amap search page open / Amap back arrow
            TapRef 895 119; Wait 600; TapRef 730 118; Wait 500
        }
        10 { # map drag inside + cross boundary + edge
            $x1 = Rnd (RefX 700) (RefX 1850); $y1 = Rnd (RefY 80) (RefY 880)
            $mode = Rnd 0 3
            if ($mode -eq 0) {
                $x2 = Rnd (RefX 680) (RefX 1880); $y2 = Rnd (RefY 60) (RefY 900)
            } elseif ($mode -eq 1) { # drag out to left card / top bar
                $x2 = Rnd 10 (RefX 400); $y2 = Rnd 10 (RefY 800)
            } elseif ($mode -eq 2) { # drag out to bottom dock
                $x2 = Rnd (RefX 700) (RefX 1800); $y2 = Rnd (RefY 960) ($Height - 1)
            } else { # drag out to corners/negative-like edge
                $x2 = 0; $y2 = 0
            }
            SwipePx $x1 $y1 $x2 $y2 (Rnd 120 560); Wait 300
        }
        11 { # map tap random / zoom buttons / locate
            $pick = Rnd 0 3
            if ($pick -eq 0) { TapRef 1848 806; Wait 300 }
            elseif ($pick -eq 1) { TapRef 1848 875; Wait 300 }
            else { $x = Rnd (RefX 680) (RefX 1840); $y = Rnd (RefY 90) (RefY 880); TapPx $x $y; Wait 250 }
        }
        12 { # rapid taps at map/topbar
            $p = if ((Rnd 0 1) -eq 0) { @(895, 119) } else { @(1500, 500) }
            for ($i = 0; $i -lt 5; $i++) { TapRef $p[0] $p[1]; Wait 35 }
            Wait 350
        }
        13 { # edge/corner taps
            $pts = @(@(1, 1), @($Width - 2, 1), @(1, $Height - 2), @($Width - 2, $Height - 2), @(650, 540), @(660, 540))
            $p = $pts[(Rnd 0 ($pts.Length - 1))]
            TapPx $p[0] $p[1]; Wait 150
        }
        14 { # back key noise
            Back; Wait 200
        }
        default {
            TapRef 960 28; Wait 300; Back; Wait 300
        }
    }
}

while ($true) {
    if ($MaxActions -gt 0 -and $actions -ge $MaxActions) { break }
    if ($MaxActions -le 0 -and (Get-Date) -ge $deadline) { break }
    $actions++
    if ($Chaos) {
        if ((Rnd 0 2) -eq 0) {
            $x1 = Rnd 0 ($Width - 1); $y1 = Rnd 0 ($Height - 1)
            $x2 = Rnd 0 ($Width - 1); $y2 = Rnd 0 ($Height - 1)
            SwipePx $x1 $y1 $x2 $y2 (Rnd 80 500); Wait 200
        } else {
            TapPx (Rnd 0 ($Width - 1)) (Rnd 0 ($Height - 1)); Wait 200
        }
    } else {
        Do-SafeAction (Rnd 0 14)
    }
    if (($actions % 8) -eq 0) { Recover-Focus 'periodic' }
    if (((Get-Date) - $lastCheck).TotalSeconds -ge 6) {
        if (-not (Check-Health 'periodic')) { break }
    }
    if (((Get-Date) - $lastShot).TotalSeconds -ge 45) {
        $lastShot = Get-Date
        $null = Save-Shot ("progress-{0:d4}.png" -f $actions)
    }
    if (($actions % 25) -eq 0) {
        Write-Host "fuzz action=$actions elapsed=$([int]((Get-Date) - $started).TotalSeconds)s failures=$failures"
    }
}

if ($failures -eq 0) {
    if (-not (Check-Health 'final')) { }
}
Recover-Focus 'final'
$endFocus = (Adb 'shell' 'dumpsys' 'window' '|' 'grep' 'mCurrentFocus' '|' 'tail' '-1').Text
$summary.Add("end=$(Get-Date -Format o) actions=$actions failures=$failures endFocus=$($endFocus.Trim())")
if (-not (Test-Path (Join-Path $OutDir 'screen-final.png'))) { $null = Save-Shot 'screen-final.png' }
$summary | Out-File -Encoding UTF8 (Join-Path $OutDir 'fuzz-summary.txt')
(Adb 'logcat' '-d' '-t' '4000').Text | Out-File -Encoding UTF8 (Join-Path $OutDir 'logcat-final.txt')
Write-Host "FUZZ DONE actions=$actions failures=$failures out=$OutDir"
if ($failures -gt 0) { exit 1 }
exit 0
