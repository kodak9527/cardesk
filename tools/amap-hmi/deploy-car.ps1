$ErrorActionPreference='Stop'
# Deploy the patched AutoLite APK to the car over the fastest available channel.
#
# adb push only sustains ~51 KB/s on this PPP tunnel (tun0, MTU 1360): every
# sync chunk needs a round trip on a 62 ms link.  Serving the file over HTTP
# and letting the car pull it with curl gives a single unidirectional stream
# and reached 138 KB/s, about 2.7x faster, so the whole 143 MB APK lands in
# ~17 minutes instead of ~40.
#
# Usage:  powershell -File deploy-car.ps1 [-Apk <path>] [-Device 10.0.0.2:15555]
param(
  [string]$Apk = "$env:TEMP\opencode\smali\amap-hmi3.apk",
  [string]$Device = '10.0.0.2:15555',
  [int]$Port = 8765
)
$ErrorActionPreference='Stop'

# The car reaches the PC through the tun0 tunnel, so serve on the tunnel address.
$hostIp = (Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -like '10.0.0.*' } |
           Select-Object -First 1 -ExpandProperty IPAddress)
if(!$hostIp){ throw 'No 10.0.0.x address found on this PC' }
Write-Host "host $hostIp  device $Device"

$localMd5 = (Get-FileHash $Apk -Algorithm MD5).Hash.ToLower()

$job = Start-Job -ScriptBlock {
  param($dir,$ip,$port)
  Set-Location $dir
  python -X utf8 -m http.server $port --bind $ip
} -ArgumentList (Split-Path $Apk -Parent), $hostIp, $Port
try {
  Start-Sleep -Seconds 3
  $url = "http://" + $hostIp + ":" + $Port + "/" + [IO.Path]::GetFileName($Apk)
  $remote = '/data/local/tmp/amap.apk'
  Write-Host "car pulls $url"
  adb -s $Device shell "rm -f $remote; curl -s -o $remote $url; md5sum $remote"
  $remoteMd5 = (adb -s $Device shell "md5sum $remote" | Select-Object -First 1).Split(' ')[0].Trim().ToLower()
  if($remoteMd5 -ne $localMd5){ throw "md5 mismatch: car=$remoteMd5 local=$localMd5" }
  Write-Host "md5 ok $remoteMd5"
  Write-Host 'installing'
  adb -s $Device shell "pm install -r -g $remote"
  adb -s $Device shell "rm -f $remote"
} finally {
  Stop-Job $job -ErrorAction SilentlyContinue
  Remove-Job $job -Force -ErrorAction SilentlyContinue
}
