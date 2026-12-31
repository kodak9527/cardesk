<#
车机验收脚本：定位守护（navcheck）+ 新版高德（amap-hmi3）。

用法：
  powershell -NoProfile -ExecutionPolicy Bypass -File tools/navcheck/verify_car.ps1
  powershell ... -Step guard    只装守护并看它的自报状态
  powershell ... -Step amap     只装新版高德并截图
  powershell ... -Step nav      只装新版高德、进导航页、截图

车机休眠时 adb 连不上，脚本会一直重连直到 -WaitMinutes 用完。
#>
param(
  [string]$Serial = '10.0.0.2:15555',
  [int]$WaitMinutes = 30,
  [string]$Step = 'all',
  [string]$Out = "$env:TEMP/opencode"
)

$ErrorActionPreference = 'Continue'
$NavCheckApk = "$env:LOCALAPPDATA/Cardesk/NavCheck/check.apk"
$AmapApk = "$env:TEMP/opencode/smali/amap-hmi3.apk"
New-Item -ItemType Directory -Force -Path $Out | Out-Null

function Say([string]$text) { Write-Host ("[" + (Get-Date -Format 'HH:mm:ss') + "] " + $text) }

function Connect([string]$serial, [int]$minutes) {
    $deadline = (Get-Date).AddMinutes($minutes)
    while ((Get-Date) -lt $deadline) {
        $out = & adb connect $serial 2>&1 | Out-String
        if ($out -match 'connected to') { Say "connected $serial"; return $true }
        Start-Sleep -Seconds 10
    }
    Say "timeout waiting for $serial"
    return $false
}

function Sh([string]$cmd) { & adb -s $Serial shell $cmd | Out-String }

function GnssFingerprint([string]$tag) {
    Say "GNSS $tag"
    Write-Host (Sh "dumpsys location | grep -E 'svUsedTotal|Number of (CN0|location reports)|maxCn0' | head -6")
    Write-Host ("HAL pid: " + (Sh "pidof android.hardware.gnss@1.0-service").Trim())
}

function Shot([string]$name) {
    $path = Join-Path $Out $name
    cmd.exe /c "adb -s $Serial exec-out screencap -p > $path"
    Say "screenshot -> $path"
}

if (-not (Connect $Serial $WaitMinutes)) { exit 1 }

Say ("adbd uid = " + (Sh "id -u").Trim() + "  (0 means root)")

if ($Step -eq 'guard' -or $Step -eq 'all') {
    Say "install navcheck"
    & adb -s $Serial install -r -g $NavCheckApk | Out-String | Write-Host
    Sh "am start-foreground-service -n com.cardesk.navcheck/.Heal --es foreground 1" | Write-Host
    Start-Sleep -Seconds 5
    Sh "am start-foreground-service -n com.cardesk.navcheck/.Heal --es mode dump" | Write-Host
    Start-Sleep -Seconds 3
    Write-Host (Sh "logcat -d -s NavHeal:I | tail -12")
    GnssFingerprint 'before'
}

if ($Step -eq 'amap' -or $Step -eq 'nav' -or $Step -eq 'all') {
    Say "install patched AutoLite"
    Sh "am force-stop com.autonavi.amapautolite" | Write-Host
    & adb -s $Serial install -r $AmapApk | Out-String | Write-Host
    Sh "am start --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.autonavi.amapautolite" | Write-Host
    Start-Sleep -Seconds 10
    Shot 'amap_home.png'
}

if ($Step -eq 'nav') {
    Say "navigation page screenshot (start a route first if the map is idle)"
    Start-Sleep -Seconds 5
    Shot 'amap_nav.png'
    Write-Host (Sh "logcat -d -s CardeskHmi:I | grep diag | tail -5")
}

Say "done"
