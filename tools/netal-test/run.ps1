$dir='app/build/netalFull'; $std=(Get-ChildItem ~/.gradle/wrapper/dists/gradle-8.9-bin -Recurse -Filter kotlin-stdlib-1.9.23.jar | Select-Object -First 1).FullName
$cp="$dir/test;$dir/home.jar;$std;$env:ANDROID_HOME/platforms/android-35/android.jar"
javac --release 17 -encoding UTF-8 -cp $cp -d "$dir/test" tools/netal-test/*.java
if ($LASTEXITCODE) {throw 'javac failed'}
java -ea -cp $cp CheckNeta
if ($LASTEXITCODE) {throw 'checks failed'}
