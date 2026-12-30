$ErrorActionPreference='Stop'
$dest="$env:LOCALAPPDATA/Cardesk/NavCheck"
New-Item -Type Directory -Force $dest | Out-Null
Copy-Item "$PSScriptRoot/Probe.java","$PSScriptRoot/AndroidManifest.xml" $dest
Push-Location $dest
try {
$jar=(Resolve-Path (Join-Path (Split-Path (Get-Command d8).Source) '../../platforms/android-33/android.jar')).Path
javac -encoding UTF-8 -cp $jar -d . Probe.java
if($LASTEXITCODE){throw "build failed"}
d8 --min-api 26 --lib $jar --output . (Get-ChildItem com/cardesk/navcheck/*.class).FullName
if($LASTEXITCODE){throw "build failed"}
aapt package -f -M AndroidManifest.xml -I $jar -F raw.apk
if($LASTEXITCODE){throw "build failed"}
aapt add raw.apk classes.dex
if($LASTEXITCODE){throw "build failed"}
apksigner sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out check.apk raw.apk
if($LASTEXITCODE){throw "build failed"}
} finally {Pop-Location}
