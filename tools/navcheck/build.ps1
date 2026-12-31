$ErrorActionPreference='Stop'
$dest="$env:LOCALAPPDATA/Cardesk/NavCheck"
New-Item -Type Directory -Force -Path $dest | Out-Null
Copy-Item "$PSScriptRoot/Probe.java","$PSScriptRoot/Heal.java","$PSScriptRoot/HealPolicy.java","$PSScriptRoot/HealPolicyTest.java","$PSScriptRoot/Vendor.java","$PSScriptRoot/AdbShell.java","$PSScriptRoot/AdbShellTest.java","$PSScriptRoot/GnssActions.java","$PSScriptRoot/Shell.java","$PSScriptRoot/Su.java","$PSScriptRoot/AndroidManifest.xml" $dest
Push-Location $dest
try {
$jar=(Resolve-Path (Join-Path (Split-Path (Get-Command d8).Source) '../../platforms/android-33/android.jar')).Path
$work=Join-Path $dest "work"
New-Item -Type Directory -Force -Path $work | Out-Null
New-Item -Type Directory -Force -Path "$work/dex" | Out-Null
New-Item -Type Directory -Force -Path "$work/stubout" | Out-Null
# 1) 编译隐藏接口的桩类（只用于让 javac 生成 invoke-virtual，不进 APK）
Write-Output "PSScriptRoot=[$PSScriptRoot] stubExists=$(Test-Path "$PSScriptRoot/stub/android/app/HozonPermissionManager.java")"
javac -encoding UTF-8 -d "$work/stubout" "$PSScriptRoot/stub/android/app/HozonPermissionManager.java" "$PSScriptRoot/stub/android/util/Log.java"
if($LASTEXITCODE){throw "stub build failed"}
# 2) 编译应用代码
javac -encoding UTF-8 -cp "$jar;$work/stubout" -d $work Probe.java Heal.java HealPolicy.java HealPolicyTest.java Vendor.java AdbShell.java AdbShellTest.java GnssActions.java Shell.java Su.java
if($LASTEXITCODE){throw "build failed"}
java -cp "$work;$work/stubout" com.cardesk.navcheck.HealPolicyTest
if($LASTEXITCODE){throw "unit test failed"}
# 3) dex：桩类不进包，只作为 lib 供 d8 解析符号
d8 --min-api 26 --lib $jar --lib "$work/stubout" --output "$work/dex" (Get-ChildItem "$work/com/cardesk/navcheck/*.class" | Where-Object { $_.Name -notlike '*Test*' }).FullName
if($LASTEXITCODE){throw "build failed"}
aapt package -f -M AndroidManifest.xml -I $jar -F raw.apk
if($LASTEXITCODE){throw "build failed"}
Copy-Item "$work/dex/classes.dex" "$dest/classes.dex" -Force
aapt add raw.apk classes.dex
if($LASTEXITCODE){throw "build failed"}
apksigner sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out check.apk raw.apk
if($LASTEXITCODE){throw "build failed"}
Write-Output "APK: $dest/check.apk"
} finally {Pop-Location}
