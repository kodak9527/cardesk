$ErrorActionPreference='Stop'
$src=$PSScriptRoot
Push-Location "$env:TEMP/opencode/smali"
try {
$jar=(Resolve-Path (Join-Path (Split-Path (Get-Command d8).Source) '../../platforms/android-33/android.jar')).Path
function Check-Build {if($LASTEXITCODE){throw 'build failed'}}
@"
import zipfile,pathlib
with zipfile.ZipFile("amap-high2-signed.apk") as a:
 for name,dest in [("classes.dex","road-input.dex"),("classes2.dex","road-helper.dex")]:
  pathlib.Path(dest).write_bytes(a.read(name))
"@ | python -; Check-Build
java -Xmx2g -cp '*' org.jf.baksmali.Main d road-input.dex -o road-base; Check-Build
$provider='road-base/com/amap/location/f/b/a/d/b.smali'
$s=Get-Content $provider -Raw
if(!$s.Contains('Lcom/cardesk/hmi/Hmi;')){
$s=$s.Replace('    invoke-virtual {p1, v0}, Landroid/content/Context;', "    invoke-static {p1}, Lcom/cardesk/hmi/Hmi;->init(Landroid/content/Context;)V`n    invoke-virtual {p1, v0}, Landroid/content/Context;")
$s=$s.Replace('    invoke-virtual {v0, p1}, Landroid/location/LocationManager;->removeUpdates', "    invoke-static {p1}, Lcom/cardesk/hmi/Hmi;->remove(Landroid/location/LocationListener;)V`n    invoke-virtual {v0, p1}, Landroid/location/LocationManager;->removeUpdates")

$s=$s -replace '(->requestLocationUpdates\([^\r\n]+)', ('$1' + "`n    invoke-static {v3, v7, v8}, Lcom/cardesk/hmi/Hmi;->add(Ljava/lang/String;Landroid/location/LocationListener;Landroid/os/Looper;)V")
if(([regex]::Matches($s,'Lcom/cardesk/hmi/Hmi;')).Count -ne 3){throw 'hook mismatch'}
[IO.File]::WriteAllText((Resolve-Path $provider).Path,$s)
}
java -Xmx2g -cp '*' org.jf.smali.Main a road-base -o road-primary.dex; Check-Build
New-Item -ItemType Directory -Force road-code | Out-Null
javac -encoding UTF-8 -cp $jar -d road-code "$src/Hmi.java" "$src/Coords.java" "$src/CardeskFullscreenHelper.java"; Check-Build
# 只编我们自己的三个类。老 helper dex（CardeskFullscreenHelper + CardeskSerialLocation）不再合并进来：
# 串口定位（直读 /dev/pts/0）已被 Hmi（连原厂 INavInfoService.getLastLocation）方案取代，
# 两套定位同跑会互相覆盖。放大键/日夜同步/状态栏逻辑由新版 CardeskFullscreenHelper 承担。
$cls = Get-ChildItem road-code -Recurse -Filter *.class | ForEach-Object { $_.FullName }
d8 --min-api 26 --lib $jar --output road-code $cls; Check-Build
@"
import zipfile as z
with z.ZipFile('amap-high2-signed.apk') as a,z.ZipFile('road-raw.apk','w') as b:
 for i in a.infolist():
  n=i.filename
  if n.startswith('META-INF/'):continue
  path={'classes.dex':'road-primary.dex','classes2.dex':'road-code/classes.dex'}.get(n)
  b.writestr(i,open(path,'rb').read() if path else a.read(n))
"@ | python -; Check-Build
zipalign -f -p 4 road-raw.apk road-aligned.apk; Check-Build
apksigner sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out amap-hmi2.apk road-aligned.apk; Check-Build
apksigner verify --min-sdk-version 30 --print-certs amap-hmi2.apk; Check-Build
} finally {Pop-Location}


