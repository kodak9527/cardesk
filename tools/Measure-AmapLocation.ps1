param([string]$Serial='10.0.0.2:15555',[int]$Samples=3,[int]$Seconds=5)
$ErrorActionPreference='Stop'
function Read-CarState([string]$Command) {
    $result = & adb -s $Serial shell $Command
    if ($LASTEXITCODE -ne 0) { throw "ADB failed: $Command" }
    return $result
}
$previous = $null
for ($i=0; $i -lt $Samples; $i++) {
    if ($i) { Start-Sleep -Seconds $Seconds }
    $up = [double]::Parse(((Read-CarState 'cat /proc/uptime') -split ' ')[0],[cultureinfo]::InvariantCulture)
    $state = Read-CarState 'dumpsys location'
    $fix = $state | Where-Object { $_ -match 'last location=Location\[gps ' } | Select-Object -First 1
    $age = $null
    if ($fix -match 'et=\+(?:(\d+)d)?(?:(\d+)h)?(?:(\d+)m(?!s))?(?:(\d+)s)?(?:(\d+)ms)?(?= |\])') {
        $age = [math]::Round($up-86400*[double]$Matches[1]-3600*[double]$Matches[2]-60*[double]$Matches[3]-[double]$Matches[4]-0.001*[double]$Matches[5],1)
    }
    $line = Read-CarState 'logcat -d -s CardeskSerialLoc:I | grep source=nmea | tail -1'
    $marker = if ($line -match '^(.{18}).*source=nmea #(\d+)') { "$($Matches[1]) #$($Matches[2])" } else { 'unknown' }
    $owners = foreach ($proc in (Read-CarState 'ps -A')) {
        if ($proc -match '^\S+\s+(\d+)\s+.*\s+(android\.hardware\.gnss@\S+|com\.autonavi\.amapautolite\S*)$') {
            $id=$Matches[1]
            if (Read-CarState "ls -l /proc/$id/fd 2>/dev/null | grep /dev/pts/ || true") { $id }
        }
    }
    [pscustomobject]@{
        Time=Get-Date -Format HH:mm:ss
        SystemGpsAgeSeconds=$age
        SystemFixChanged=if ($previous -and $fix) { $previous -ne $fix } else { 'unknown' }
        SerialLogMarker=$marker
        PtsOwnerPids=$owners -join ','
    }
    $previous=$fix
}
