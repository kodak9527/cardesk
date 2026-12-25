param(
    [string]$Serial = '10.0.0.2:15555',
    [string]$Apk = '',
    [switch]$Direct
)
$ErrorActionPreference = 'Continue'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
if (-not $Apk) { $Apk = 'app\build\netalFull\CarDesk-NetaL-Desktop-2.1.12.apk' }
if (-not (Test-Path $Apk)) { Write-Host "APK not found: $Apk"; exit 1 }
$adbDir = if ($env:ANDROID_HOME) { Join-Path $env:ANDROID_HOME 'platform-tools' } else { '' }
$adb = if ($adbDir -and (Test-Path (Join-Path $adbDir 'adb.exe'))) { Join-Path $adbDir 'adb.exe' } else { 'adb' }

if ($Direct) {
    Write-Host "Direct package update (no reboot, keeps privileged perms)..."
    & $adb -s $Serial install -r -d $Apk
    if ($LASTEXITCODE -ne 0) { Write-Host "Direct install failed"; exit 5 }
    & $adb -s $Serial shell "appops set com.cardesk.netal android:mock_location allow" | Out-Null
    Write-Host "Direct install complete. No reboot required."
    exit 0
}

$id = (& $adb -s $Serial shell id 2>&1 | Out-String)
if ($id -notmatch 'uid=0') {
    Write-Host "ABORT: adb shell is not root. Run 'adb root' first or use a rooted/debuggable head unit."
    exit 2
}

$null = (& $adb -s $Serial shell "mount -o remount,rw /system 2>/dev/null" 2>&1 | Out-String)
$probe = (& $adb -s $Serial shell "touch /system/.cardesk_rw_test 2>/dev/null; echo RC=`$?; rm -f /system/.cardesk_rw_test 2>/dev/null" 2>&1 | Out-String)
if ($probe -notmatch 'RC=0') {
    Write-Host "ABORT: /system is read-only (dm-verity is probably enforcing)."
    Write-Host "No files were changed. This unit needs verity disabled / writable-system / an engineering ROM before a system-privileged install."
    Write-Host $probe.Trim()
    exit 3
}

Write-Host "Pushing APK to /system/priv-app/CarDeskNetaL/ ..."
& $adb -s $Serial shell "mkdir -p /system/priv-app/CarDeskNetaL"
if ($LASTEXITCODE -ne 0) { Write-Host "mkdir failed"; exit 4 }
& $adb -s $Serial push $Apk "/system/priv-app/CarDeskNetaL/CarDesk.apk" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "push apk failed"; exit 4 }
& $adb -s $Serial push "system-patch\privapp-permissions-com.cardesk.netal.xml" "/system/etc/permissions/privapp-permissions-com.cardesk.netal.xml" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "push privapp xml failed"; exit 4 }
& $adb -s $Serial push "system-patch\hiddenapi-package-whitelist-cardesk-netal.xml" "/system/etc/sysconfig/hiddenapi-package-whitelist-cardesk-netal.xml" | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "push hiddenapi xml failed"; exit 4 }
& $adb -s $Serial shell "chmod 644 /system/priv-app/CarDeskNetaL/CarDesk.apk /system/etc/permissions/privapp-permissions-com.cardesk.netal.xml /system/etc/sysconfig/hiddenapi-package-whitelist-cardesk-netal.xml; restorecon -R /system/priv-app/CarDeskNetaL /system/etc/permissions/privapp-permissions-com.cardesk.netal.xml /system/etc/sysconfig/hiddenapi-package-whitelist-cardesk-netal.xml 2>/dev/null; sync"
& $adb -s $Serial shell "appops set com.cardesk.netal android:mock_location allow" | Out-Null
Write-Host "System files written. Reboot the head unit, then grant runtime permissions:"
Write-Host "  adb -s $Serial shell appops set com.cardesk.netal android:mock_location allow"
Write-Host "  adb -s $Serial shell pm grant --user 0 com.cardesk.netal android.permission.DUMP"
Write-Host "  adb -s $Serial shell pm grant --user 0 com.cardesk.netal android.permission.RECORD_AUDIO"
Write-Host "  adb -s $Serial shell appops set com.cardesk.netal SYSTEM_ALERT_WINDOW allow"
Write-Host "  adb -s $Serial shell cmd notification allow_listener com.cardesk.netal/com.cardesk.launcher.core.media.MediaNotificationListener"
Write-Host "Verify:"
Write-Host "  adb -s $Serial shell dumpsys package com.cardesk.netal | grep -E 'codePath|INTERNAL_SYSTEM_WINDOW|CONTROL_CAR_CLIMATE|CAR_VENDOR_EXTENSION'"
