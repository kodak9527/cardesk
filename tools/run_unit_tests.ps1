param(
    [switch]$Rebuild
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root
if ($env:JAVA17_HOME) { $env:JAVA_HOME = $env:JAVA17_HOME }
$env:Path = "$env:JAVA_HOME\bin;$env:Path"

if ($Rebuild) {
    & powershell -ExecutionPolicy Bypass -File tools/build_netal.ps1 -SkipNas
    if ($LASTEXITCODE) { throw "build_netal failed: $LASTEXITCODE" }
}

$out = 'app/build/netalFull'
$homeJar = Join-Path $out 'home.jar'
if (-not (Test-Path $homeJar)) { throw "home.jar not found; run tools/build_netal.ps1 -SkipNas first" }

$platforms = Get-ChildItem "$env:ANDROID_HOME/platforms" -Directory | Where-Object { $_.Name -match '^android-\d+$' }
$android = (($platforms | Sort-Object { [int]($_.Name -replace 'android-', '') } -Descending | Select-Object -First 1).FullName) + '\android.jar'

$roots = @()
foreach ($r in @(
    (Join-Path $env:USERPROFILE '.gradle'),
    $env:GRADLE_USER_HOME,
    (Join-Path (Split-Path $env:ANDROID_HOME) 'gradle-home'),
    $env:ANDROID_HOME
)) {
    if ($r -and (Test-Path $r) -and ($roots -notcontains $r)) { $roots += $r }
}

$compiler = $null
$std = $null
foreach ($r in $roots) {
    $hits = Get-ChildItem $r -Recurse -Filter 'kotlin-compiler-embeddable-*.jar' -ErrorAction SilentlyContinue
    foreach ($hit in $hits) {
        $sib = Get-ChildItem $hit.DirectoryName -Filter 'kotlin-stdlib-*.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($sib) { $compiler = $hit; $std = $sib; break }
    }
    if ($compiler) { break }
}
if (-not $compiler) { throw 'kotlin-compiler-embeddable jar with sibling kotlin-stdlib not found' }
$lib = $compiler.DirectoryName
$stdJar = $std.FullName

$junit = $null
$hamcrest = $null
foreach ($r in $roots) {
    if (-not $junit) {
        $junit = Get-ChildItem $r -Recurse -Filter 'junit-4.13.2.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
    }
    if (-not $hamcrest) {
        $hamcrest = Get-ChildItem $r -Recurse -Filter 'hamcrest-core-1.3.jar' -ErrorAction SilentlyContinue | Select-Object -First 1
    }
    if ($junit -and $hamcrest) { break }
}
if (-not $junit -or -not $hamcrest) { throw 'junit-4.13.2.jar / hamcrest-core-1.3.jar not found in Gradle caches' }

$tests = @(
    'app/src/test/java/com/cardesk/launcher/core/NetaInvariantTest.kt',
    'app/src/test/java/com/cardesk/launcher/core/PipRenderPlanTest.kt',
    'app/src/test/java/com/cardesk/launcher/core/SystemStatusPolicyTest.kt',
    'app/src/test/java/com/cardesk/launcher/core/NetaLocationBridgeParsersTest.kt',
    'app/src/test/java/com/cardesk/launcher/vehicle/HvacLogicTest.kt',
    'app/src/test/java/com/cardesk/launcher/vehicle/HvacCodecTest.kt'
)
$classes = @(
    'com.cardesk.launcher.core.NetaInvariantTest',
    'com.cardesk.launcher.core.PipRenderPlanTest',
    'com.cardesk.launcher.core.SystemStatusPolicyTest',
    'com.cardesk.launcher.core.NetaLocationBridgeParsersTest',
    'com.cardesk.launcher.vehicle.HvacLogicTest',
    'com.cardesk.launcher.vehicle.HvacCodecTest'
)
$tests = $tests | Where-Object { Test-Path $_ }

$testOut = Join-Path $out 'unit-tests'
if (Test-Path $testOut) { Remove-Item -Recurse -Force $testOut }
New-Item -ItemType Directory -Force $testOut | Out-Null

$cp = "$android;$stdJar;$homeJar;$($junit.FullName);$($hamcrest.FullName)"
$kotlincArgs = @('-Xmx2g', '-cp', "$lib/*", 'org.jetbrains.kotlin.cli.jvm.K2JVMCompiler',
    '-no-stdlib', '-no-reflect', "-Xfriend-paths=$homeJar", '-classpath', $cp, '-d', $testOut) + $tests
& java @kotlincArgs
if ($LASTEXITCODE) { throw "unit test compile failed: $LASTEXITCODE" }

$runCp = "$testOut;$homeJar;$stdJar;$($junit.FullName);$($hamcrest.FullName);$android"
& java -cp $runCp org.junit.runner.JUnitCore @classes
if ($LASTEXITCODE) { throw "unit tests failed: $LASTEXITCODE" }
Write-Host "UNIT TESTS OK"
