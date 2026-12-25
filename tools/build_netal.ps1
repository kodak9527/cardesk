param(
  [switch]$SkipNas,
  [string]$NasNotes = '',
  [string]$NasName = ''
)
if ($env:JAVA17_HOME) { $env:JAVA_HOME=$env:JAVA17_HOME }
$env:Path="$env:JAVA_HOME/bin;$env:Path"
$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot/.."
$roots=@()
foreach ($r in @(
  (Join-Path $env:USERPROFILE '.gradle'),
  $env:GRADLE_USER_HOME,
  (Join-Path (Split-Path $env:ANDROID_HOME) 'gradle-home'),
  $env:ANDROID_HOME
)) { if ($r -and (Test-Path $r) -and ($roots -notcontains $r)) { $roots += $r } }
$compiler=$null
$root=$null
$std=$null
foreach ($r in $roots) {
  $hits=Get-ChildItem $r -Recurse -Filter 'kotlin-compiler-embeddable-*.jar' -ErrorAction SilentlyContinue
  foreach ($hit in $hits) {
    $sib=Get-ChildItem $hit.DirectoryName -Filter 'kotlin-stdlib-*.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($sib) { $compiler=$hit; $std=$sib; $root=$r; break }
  }
  if ($compiler) { break }
}
if (-not $compiler) { throw 'kotlin-compiler-embeddable jar with sibling kotlin-stdlib not found' }
$lib=$compiler.DirectoryName
$std=$std.FullName
$bt=(Get-ChildItem "$env:ANDROID_HOME/build-tools" -Directory | Sort-Object Name -Descending | Select-Object -First 1).FullName
if (-not $bt) { throw 'Android build-tools not found' }
$android=(Get-ChildItem "$env:ANDROID_HOME/platforms" -Directory | Where-Object { $_.Name -match '^android-\d+$' } | Sort-Object { [int]($_.Name -replace 'android-','') } -Descending | Select-Object -First 1).FullName
if (-not $android) { throw 'Android platform jar not found' }
$android="$android/android.jar"
$src='../main/java/com/cardesk/launcher'
function CheckExit { if ($LASTEXITCODE) {throw "Build failed $LASTEXITCODE"} }
$out='app/build/netalFull'
$ver='2.1.10'
$verCode=5037
$apkName="CarDesk-NetaL-Desktop-$ver.apk"
New-Item -Force -ItemType Directory "$out/gen" | Out-Null
$manifest=(Get-Content app/src/main/AndroidManifest.xml -Encoding UTF8 -Raw).Replace('${applicationId}','com.cardesk.netal').Replace('<manifest ','<manifest package="com.cardesk.launcher" ')
$extraPerms=@(
 'android.permission.DUMP',
 'android.permission.WRITE_SECURE_SETTINGS',
 'android.permission.READ_FRAME_BUFFER',
 'android.permission.ACTIVITY_EMBEDDING',
 'android.permission.MANAGE_ACTIVITY_STACKS',
 'android.permission.SET_APPOP',
 'android.permission.REAL_GET_TASKS',
 'android.permission.INTERACT_ACROSS_USERS',
 'android.car.permission.CAR_TIRES',
 'android.car.permission.CAR_MILEAGE',
 'android.car.permission.CAR_ENERGY_BATTERY',
 'android.car.permission.CAR_DYNAMICS_STATE'
)
$permLines=($extraPerms | ForEach-Object { '    <uses-permission android:name="' + $_ + '" />' }) -join [Environment]::NewLine
$manifest=$manifest.Replace('    <application', $permLines + [Environment]::NewLine + '    <application')
# Neta L build label: CarDesk 哪吒L桌面 (XML numeric entities keep this script ASCII-safe for Windows PowerShell 5).
$manifest=$manifest.Replace('android:label="@string/app_name"', 'android:label="CarDesk &#x54EA;&#x5412;L&#x684C;&#x9762;"')
[IO.File]::WriteAllText("$PWD/$out/AndroidManifest.xml",$manifest)
& "$bt/aapt2.exe" compile --dir app/src/main/res -o "$out/res.zip"
CheckExit
& "$bt/aapt2.exe" link --manifest "$out/AndroidManifest.xml" --rename-manifest-package com.cardesk.netal --min-sdk-version 26 --target-sdk-version 29 --version-code $verCode --version-name "$ver-netaL" -I $android -A app/src/main/assets --java "$out/gen" -o "$out/base.apk" "$out/res.zip"
CheckExit
& javac --release 8 -d "$out/gen" "$out/gen/com/cardesk/launcher/R.java"
CheckExit
& java -Xmx5g -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$android;$std;$out/gen" app/src/main/java -d "$out/home.jar"
CheckExit
& jar uf "$out/home.jar" -C "$out/gen" com
CheckExit
& "$bt/d8.bat" --min-api 26 --lib $android --output $out "$out/home.jar" $std
CheckExit
Push-Location $out
try {
 & "$bt/aapt.exe" add base.apk classes.dex
 CheckExit
 & "$bt/zipalign.exe" -f 4 base.apk aligned.apk
 CheckExit
 & "$bt/apksigner.bat" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out $apkName aligned.apk
 CheckExit
 & "$bt/apksigner.bat" verify $apkName
 CheckExit
 Write-Host "APK: $out/$apkName"
} finally { Pop-Location }

if (-not $SkipNas) {
  $apkPath = "$out/$apkName"
  $nameArg = if ($NasName) { $NasName } else { [System.Net.WebUtility]::HtmlDecode('CarDesk &#x54EA;&#x5412;L&#x684C;&#x9762; ' + $ver) }
  $pubArgs = @('-Version', $ver, '-Code', $verCode, '-Channel', 'stable', '-Name', $nameArg)
  if ($NasNotes) { $pubArgs += @('-Notes', $NasNotes) }
  & powershell -ExecutionPolicy Bypass -File tools/publish_nas.ps1 -Apk $apkPath @pubArgs
  if ($LASTEXITCODE) { throw "NAS publish failed $LASTEXITCODE" }
}



