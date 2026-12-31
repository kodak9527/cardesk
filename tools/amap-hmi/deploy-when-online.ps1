param(
  [string]$Apk = "$env:TEMP\opencode\smali\amap-hmi3.apk",
  [string]$Device = '10.0.0.2:15555',
  [int]$WaitMinutes = 50
)
# Wait for the car to come back online, then finish the deployment in one pass:
# wake it, pull the APK over HTTP in chunks, merge, verify, install.
#
# The car sleeps when it is locked and drops the tun0 link, so this keeps
# retrying until the car answers.  Once awake the HTTP pull is far faster
# than adb push (>890 KB/s measured against 51 KB/s).
$ErrorActionPreference='Stop'
$localMd5 = (Get-FileHash $Apk -Algorithm MD5).Hash.ToLower()
$hostIp = (Get-NetIPAddress -AddressFamily IPv4 | Where-Object { $_.IPAddress -like '10.0.0.*' } |
           Select-Object -First 1 -ExpandProperty IPAddress)
if(!$hostIp){ throw 'No 10.0.0.x address on this PC' }

$deadline = (Get-Date).AddMinutes($WaitMinutes)
Write-Host "waiting for $Device (until $deadline)"
while((Get-Date) -lt $deadline){
  $o = (adb connect $Device 2>&1 | Out-String)
  if($o -match 'connected to'){
    $probe = (adb -s $Device shell 'echo ALIVE' 2>&1 | Out-String)
    if($probe -match 'ALIVE'){ break }
  }
  Start-Sleep -Seconds 10
}
if((Get-Date) -ge $deadline){ throw 'device never came back online' }
Write-Host 'device online'

adb -s $Device shell 'input keyevent KEYCODE_WAKEUP'
adb -s $Device shell 'svc power stayon true'
Start-Sleep -Seconds 2

$server = Start-Process -FilePath 'python' -ArgumentList '-X','utf8',
  "$env:TEMP\opencode\httpsrv.py",'8765' -WorkingDirectory "$env:TEMP\opencode" -WindowStyle Hidden -PassThru
try {
  Start-Sleep -Seconds 3
  $parts = 8
  $len = (Get-Item $Apk).Length
  $pull = ""
  for($i=0; $i -lt $parts; $i++){
    $pull = $pull + "curl -s --retry 3 --retry-delay 2 -o /data/local/tmp/p" + $i + ".bin http://" + $hostIp + ":8765/apkpart" + $i + ".bin; "
  }
  Write-Host 'pulling chunks'
  adb -s $Device shell $pull
  $merge = "cat"
  for($i=0; $i -lt $parts; $i++){ $merge = $merge + " /data/local/tmp/p" + $i + ".bin" }
  $merge = $merge + ' > /data/local/tmp/amap.apk; stat -c %s /data/local/tmp/amap.apk'
  Write-Host 'merging'
  $size = (adb -s $Device shell $merge | Select-Object -First 1).Trim()
  Write-Host "merged size $size (expected $len)"
  $remoteMd5 = (adb -s $Device shell 'md5sum /data/local/tmp/amap.apk' | Select-Object -First 1).Split(' ')[0].Trim().ToLower()
  Write-Host "remote md5 $remoteMd5 local md5 $localMd5"
  if($remoteMd5 -ne $localMd5){ throw 'md5 mismatch - refusing to install' }
  Write-Host 'installing'
  adb -s $Device shell 'pm install -r -g /data/local/tmp/amap.apk'
} finally {
  Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue
}
Write-Host 'deploy done'