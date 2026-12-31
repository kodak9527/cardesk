$ErrorActionPreference='Stop'
$src=$PSScriptRoot
Push-Location "$env:TEMP/opencode/smali"
try {
$jar=(Resolve-Path (Join-Path (Split-Path (Get-Command d8).Source) '../../platforms/android-33/android.jar')).Path
function Check-Build {if($LASTEXITCODE){throw 'build failed'}}
@"
import zipfile,pathlib
with zipfile.ZipFile("amap-high2-signed.apk") as a:
 pathlib.Path("road-input.dex").write_bytes(a.read("classes.dex"))
"@ | python -; Check-Build
java -Xmx2g -cp '*' org.jf.baksmali.Main d road-input.dex -o road-base; Check-Build
$provider='road-base/com/amap/location/f/b/a/d/b.smali'
$s=Get-Content $provider -Raw -Encoding utf8
if(!$s.Contains('Lcom/cardesk/hmi/Hmi;')){
$s=$s.Replace('    invoke-virtual {p1, v0}, Landroid/content/Context;', "    invoke-static {p1}, Lcom/cardesk/hmi/Hmi;->init(Landroid/content/Context;)V`n    invoke-virtual {p1, v0}, Landroid/content/Context;")
$s=$s.Replace('    invoke-virtual {v0, p1}, Landroid/location/LocationManager;->removeUpdates', "    invoke-static {p1}, Lcom/cardesk/hmi/Hmi;->remove(Landroid/location/LocationListener;)V`n    invoke-virtual {v0, p1}, Landroid/location/LocationManager;->removeUpdates")

$s=$s -replace '(->requestLocationUpdates\([^\r\n]+)', ('$1' + "`n    invoke-static/range {v3 .. v8}, Lcom/cardesk/hmi/Hmi;->add(Ljava/lang/String;JFLandroid/location/LocationListener;Landroid/os/Looper;)V")
if(([regex]::Matches($s,'Lcom/cardesk/hmi/Hmi;')).Count -ne 3){throw 'hook mismatch'}
[IO.File]::WriteAllText((Resolve-Path $provider).Path,$s)
}
# Observe actual AutoLite GPS callbacks. Both arguments are low registers here.
$listener='road-base/com/amap/location/f/b/a/b/a$a.smali'
$s=Get-Content $listener -Raw -Encoding utf8
$entry='(?m)(^\.method public onLocationChanged\(Landroid/location/Location;\)V\r?\n    \.registers 6\r?\n)'
if(([regex]::Matches($s,$entry)).Count -ne 1){throw 'GPS listener entry mismatch'}
$observe='    invoke-static {p0, p1}, Lcom/cardesk/hmi/Hmi;->observeGps(Landroid/location/LocationListener;Landroid/location/Location;)V'
$s=[regex]::Replace($s,$entry,('$1'+$observe+"`n"))
[IO.File]::WriteAllText((Resolve-Path $listener).Path,$s)
# Route legacy visibility requests through the mode selected by the map button.
$chrome='Lcom/autonavi/amapauto/CardeskChrome;'
$viewRx='invoke-virtual \{(\w+), (\w+)\}, Landroid/view/View;->setSystemUiVisibility\(I\)V'
$viewRep='invoke-static {$1, $2}, '+$chrome+'->setSysUi(Landroid/view/View;I)V'
$windowRx='invoke-virtual \{(\w+), (\w+)\}, Landroid/view/Window;->(addFlags|clearFlags)\(I\)V'
$windowRep='invoke-static {$1, $2}, '+$chrome+'->$3(Landroid/view/Window;I)V'
$views=0
$windows=0
foreach($f in (Get-ChildItem road-base -Recurse -Filter *.smali)){
  $t=[IO.File]::ReadAllText($f.FullName)
  if(!$t.Contains('setSystemUiVisibility(I)V') -and !$t.Contains('Flags(I)V')){continue}
  $views+=[regex]::Matches($t,$viewRx).Count
  $windows+=[regex]::Matches($t,$windowRx).Count
  $u=[regex]::Replace([regex]::Replace($t,$viewRx,$viewRep),$windowRx,$windowRep)
  if($u -cne $t){[IO.File]::WriteAllText($f.FullName,$u)}
}
Write-Host "chrome calls: $views views, $windows windows"
if($views -ne 25 -or $windows -ne 22){throw 'Unexpected map SDK calls'}
java -Xmx2g -cp '*' org.jf.smali.Main a road-base -o road-primary.dex; Check-Build
$classes=New-Item -ItemType Directory -Path ("road-code/"+[guid]::NewGuid().ToString('N')) -Force
javac -encoding UTF-8 -cp $jar -d $classes.FullName "$src/Hmi.java" "$src/Coords.java" "$src/FixPolicy.java" "$src/CardeskFullscreenHelper.java" "$src/CardeskChrome.java"; Check-Build
$cls = (Get-ChildItem $classes.FullName -Recurse -Filter *.class).FullName
d8 --min-api 26 --lib $jar --output road-code $cls; Check-Build
javac -encoding UTF-8 -cp "$($classes.FullName);$jar" -d $classes.FullName "$src/ChromeTest.java" "$src/FixPolicyTest.java"; Check-Build
java -cp $classes.FullName com.cardesk.hmi.FixPolicyTest; Check-Build
java -cp "$($classes.FullName);$jar" com.autonavi.amapauto.ChromeTest; Check-Build
python "$src/package_chrome.py"; Check-Build
zipalign -f -p 4 road-raw.apk road-aligned.apk; Check-Build
apksigner sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out amap-hmi3.apk road-aligned.apk; Check-Build
apksigner verify --min-sdk-version 30 --print-certs amap-hmi3.apk; Check-Build
zipalign -c -p 4 amap-hmi3.apk; Check-Build
python -B "$src/verify_chrome.py"; Check-Build
} finally {Pop-Location}
