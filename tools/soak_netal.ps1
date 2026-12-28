param(
    [string]$Serial = '10.0.0.2:15555',
    [double]$Minutes = 120,
    [int]$CycleSeconds = 30,
    [int]$Width = 1920,
    [int]$Height = 1080,
    [string]$OutDir = '',
    [switch]$RestartOnFailure
)
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
$adbDir = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools' } else { '' }
$adb = if ($adbDir -and (Test-Path (Join-Path $adbDir 'adb.exe'))) { Join-Path $adbDir 'adb.exe' } else { 'adb' }
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
if (-not $OutDir) { $OutDir = Join-Path 'app/build/neta-soak' $stamp }
New-Item -ItemType Directory -Force $OutDir | Out-Null

$script:AdbTimeoutMs = 30000
function Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$A)
    $id = [Guid]::NewGuid().ToString('N')
    $outFile = Join-Path ([IO.Path]::GetTempPath()) "cardesk-soak-out-$id.txt"
    $errFile = Join-Path ([IO.Path]::GetTempPath()) "cardesk-soak-err-$id.txt"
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
function TapRef([double]$x, [double]$y) { $null = Adb 'shell' 'input' 'tap' "$(RefX $x)" "$(RefY $y)" }
function SwipeRef([double]$x1, [double]$y1, [double]$x2, [double]$y2, [int]$ms) {
    $null = Adb 'shell' 'input' 'swipe' "$(RefX $x1)" "$(RefY $y1)" "$(RefX $x2)" "$(RefY $y2)" "$ms"
}
function Back { $null = Adb 'shell' 'input' 'keyevent' 'BACK' }
function Wait([int]$ms = 300) { Start-Sleep -Milliseconds $ms }
function Save-Shot([string]$name) {
    $path = Join-Path $OutDir $name
    $null = Adb 'shell' 'screencap' '-p' '/sdcard/cardesk_soak.png'
    & $adb -s $Serial pull '/sdcard/cardesk_soak.png' $path 2>&1 | Out-Null
    return $path
}
function Save-Artifacts([string]$tag) {
    (Adb 'logcat' '-d' '-t' '6000').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "logcat-$tag.txt")
    (Adb 'logcat' '-b' 'crash' '-d').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "crash-$tag.txt")
    (Adb 'shell' 'dumpsys' 'window' 'windows').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "window-$tag.txt")
    (Adb 'shell' 'dumpsys' 'accessibility').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "accessibility-$tag.txt")
    (Adb 'shell' 'dumpsys' 'meminfo' 'com.cardesk.netal').Text | Out-File -Encoding UTF8 (Join-Path $OutDir "meminfo-$tag.txt")
    $null = Save-Shot "screen-$tag.png"
}
function Get-CrashReason {
    $crash = Adb 'logcat' '-b' 'crash' '-d' '-t' '100'
    if ($crash.Text -match 'FATAL EXCEPTION|Process: com\.cardesk\.netal|ANR in com\.cardesk\.netal') {
        return "crash-buffer"
    }
    $tail = Adb 'logcat' '-d' '-t' '2500'
    if ($tail.Text -match 'Path bounds must not be negative|FATAL EXCEPTION|ANR in com\.cardesk\.netal|CarDesk/App.*stack=') {
        return 'main-log-crash-pattern'
    }
    return ''
}
function Get-MemTotal {
    $m = Adb 'shell' 'dumpsys' 'meminfo' 'com.cardesk.netal'
    $line = ($m.Lines | Where-Object { $_ -match '^\s*TOTAL\s+\d' } | Select-Object -First 1)
    if ($line) { return ($line -replace '\s+', ' ').Trim() }
    return 'n/a'
}
function Get-Focus {
    return (Adb 'shell' 'dumpsys' 'window' '|' 'grep' 'mCurrentFocus' '|' 'tail' '-1').Text.Trim()
}
function Get-Pid { return (Adb 'shell' 'pidof' 'com.cardesk.netal').Text.Trim() }

$state = Adb 'get-state'
if ($state.Code -ne 0 -or $state.Text.Trim() -ne 'device') {
    Write-Host "SOAK FAILED: device $Serial not online"
    exit 2
}

$summary = New-Object System.Collections.Generic.List[string]
$summary.Add("start=$(Get-Date -Format o) minutes=$Minutes cycleSeconds=$CycleSeconds width=$Width height=$Height")
$metrics = New-Object System.Collections.Generic.List[string]
$metrics.Add('time,cycle,pid,focus,memTotal,version,crashedA11y,result')
$started = Get-Date
$deadline = $started.AddMinutes($Minutes)
$cycle = 0
$failures = 0
$maxFailures = 3

while ($true) {
    if ((Get-Date) -ge $deadline) { break }
    $cycle++
    $cycleStart = Get-Date
    $result = 'ok'

    # Metrics before interactions
    $procId = Get-Pid
    $focus = Get-Focus
    $mem = Get-MemTotal
    $ver = (Adb 'shell' 'dumpsys' 'package' 'com.cardesk.netal' '|' 'grep' '-m1' 'versionName').Text.Trim()
    $a11y = Adb 'shell' 'dumpsys' 'accessibility' '|' 'grep' 'Crashed services'
    $crashed = if ($a11y.Text -match 'com\.cardesk\.netal') { 'yes' } else { 'no' }

    $reason = Get-CrashReason
    if (-not $procId) { if (-not $reason) { $reason = 'process-not-running' } }
    if ($crashed -eq 'yes' -and -not $reason) {
        Wait 2800
        $a11y2 = Adb 'shell' 'dumpsys' 'accessibility' '|' 'grep' 'Crashed services'
        if ($a11y2.Text -match 'com\.cardesk\.netal') {
            $reason = 'accessibility-service-crashed-not-healed'
        } else {
            $crashed = 'healed'
        }
    }

    if ($reason) {
        $failures++
        $result = "FAIL:$reason"
        $summary.Add("FAIL cycle=$cycle time=$(Get-Date -Format o) reason=$reason")
        Save-Artifacts ("failure-c{0:d3}" -f $cycle)
        Write-Host "SOAK FAILURE cycle=$cycle reason=$reason"
        if ($RestartOnFailure -and $failures -lt $maxFailures) {
            $null = Adb 'shell' 'am' 'force-stop' 'com.cardesk.netal'
            $null = Adb 'shell' 'am' 'start' '-n' 'com.cardesk.netal/com.cardesk.launcher.MainActivity'
            Wait 2500
        } else {
            break
        }
    } else {
        # Benign periodic interactions: open/close overlays, map swipe, top bar feedback, theme toggle every 5th cycle
        TapRef 1339 28; Wait 350; Back; Wait 300          # settings
        TapRef 200 28; Wait 350; Back; Wait 300           # energy
        TapRef 1860 28; Wait 150; TapRef 1795 28; Wait 150
        SwipeRef 1280 480 1120 560 350; Wait 250          # map drag
        TapRef 1848 806; Wait 250; TapRef 1848 875; Wait 250
        if (($cycle % 5) -eq 0) { TapRef 1631 28; Wait 850 } # day/night rebuild
        Back; Wait 200
        $afterReason = Get-CrashReason
        if (-not (Get-Pid)) { $afterReason = 'process-died-after-cycle' }
        if ($afterReason) {
            $failures++
            $result = "FAIL:$afterReason"
            $summary.Add("FAIL cycle=$cycle (post-actions) reason=$afterReason")
            Save-Artifacts ("failure-c{0:d3}" -f $cycle)
            if ($RestartOnFailure -and $failures -lt $maxFailures) {
                $null = Adb 'shell' 'am' 'start' '-n' 'com.cardesk.netal/com.cardesk.launcher.MainActivity'
                Wait 2500
            } else {
                break
            }
        }
    }

    $metrics.Add("$(Get-Date -Format o),$cycle,$procId,$($focus -replace ',', ' '),$($mem -replace ',', ' '),$ver,$crashed,$result")
    if (($cycle % 2) -eq 1 -or $failures -gt 0) { $null = Save-Shot ("cycle-{0:d3}.png" -f $cycle) }
    Write-Host "soak cycle=$cycle elapsed=$([int]((Get-Date) - $started).TotalSeconds)s mem=$mem result=$result"

    $spent = ((Get-Date) - $cycleStart).TotalSeconds
    $sleepMs = [int](($CycleSeconds - $spent) * 1000)
    if ($sleepMs -gt 0) {
        $remaining = ($deadline - (Get-Date)).TotalMilliseconds
        if ($remaining -gt 0) { Start-Sleep -Milliseconds ([Math]::Min($sleepMs, [int]$remaining)) }
    }
}

$summary.Add("end=$(Get-Date -Format o) cycles=$cycle failures=$failures")
$summary | Out-File -Encoding UTF8 (Join-Path $OutDir 'soak-summary.txt')
$metrics | Out-File -Encoding UTF8 (Join-Path $OutDir 'metrics.csv')
(Adb 'logcat' '-d' '-t' '6000').Text | Out-File -Encoding UTF8 (Join-Path $OutDir 'logcat-final.txt')
if (-not (Test-Path (Join-Path $OutDir 'screen-final.png'))) { $null = Save-Shot 'screen-final.png' }
Write-Host "SOAK DONE cycles=$cycle failures=$failures out=$OutDir"
if ($failures -gt 0) { exit 1 }
exit 0
