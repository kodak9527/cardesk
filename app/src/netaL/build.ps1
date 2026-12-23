if ($env:JAVA17_HOME) { $env:JAVA_HOME=$env:JAVA17_HOME }
$env:Path="$env:JAVA_HOME/bin;$env:Path"
$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$lib=(Get-ChildItem ~/.gradle/wrapper/dists/gradle-8.9-bin -Recurse -Filter kotlin-compiler-embeddable-*.jar | Select-Object -First 1).DirectoryName
$bt="$env:ANDROID_HOME/build-tools/35.0.0"
$android="$env:ANDROID_HOME/platforms/android-35/android.jar"
$std="$lib/kotlin-stdlib-1.9.23.jar"
$src='../main/java/com/cardesk/launcher'
function CheckExit { if ($LASTEXITCODE) {throw "Build failed $LASTEXITCODE"} }
$out="../../../app/build/netaL"
New-Item -Force -ItemType Directory "$out/res/mipmap-xxxhdpi" | Out-Null
Copy-Item ../main/res/mipmap-xxxhdpi/ic_launcher.png "$out/res/mipmap-xxxhdpi/"
& java -cp "$lib/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath "$android;$std" "$src/core/Wallpapers.kt" "$src/ui/widget/WallpaperRenderer.kt" Home.kt -d "$out/home.jar"
CheckExit
& "$bt/aapt.exe" package -f -M AndroidManifest.xml -A assets -S "$out/res" -I $android -F "$out/base.apk"
CheckExit
& "$bt/d8.bat" --min-api 26 --lib $android --output $out "$out/home.jar" $std
CheckExit
Push-Location $out
try {
 & "$bt/aapt.exe" add base.apk classes.dex
 CheckExit
 & "$bt/zipalign.exe" -f 4 base.apk aligned.apk
 CheckExit
 & "$bt/apksigner.bat" sign --ks "$HOME/.android/debug.keystore" --ks-pass pass:android --out CarDesk-NetaL.apk aligned.apk
 CheckExit
 & "$bt/apksigner.bat" verify CarDesk-NetaL.apk
 CheckExit
} finally { Pop-Location }


