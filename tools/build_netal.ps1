if ($env:JAVA17_HOME) { $env:JAVA_HOME=$env:JAVA17_HOME }
$env:Path="$env:JAVA_HOME/bin;$env:Path"
$ErrorActionPreference='Stop'
Set-Location "$PSScriptRoot/.."
$lib=(Get-ChildItem ~/.gradle/wrapper/dists/gradle-8.9-bin -Recurse -Filter kotlin-compiler-embeddable-*.jar | Select-Object -First 1).DirectoryName
$bt="$env:ANDROID_HOME/build-tools/35.0.0"
$android="$env:ANDROID_HOME/platforms/android-35/android.jar"
$std="$lib/kotlin-stdlib-1.9.23.jar"
$src='../main/java/com/cardesk/launcher'
function CheckExit { if ($LASTEXITCODE) {throw "Build failed $LASTEXITCODE"} }
$out='app/build/netalFull'
$ver='1.8.2'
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
& "$bt/aapt2.exe" link --manifest "$out/AndroidManifest.xml" --rename-manifest-package com.cardesk.netal --min-sdk-version 26 --target-sdk-version 29 --version-code 5015 --version-name "$ver-netaL" -I $android -A app/src/main/assets --java "$out/gen" -o "$out/base.apk" "$out/res.zip"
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



