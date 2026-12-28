param(
    [switch]$SkipBuild,
    [switch]$WithDevice,
    [int]$FuzzMinutes = 10,
    [double]$SoakMinutes = 0,
    [string]$Serial = '10.0.0.2:15555',
    [switch]$Chaos
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

if (-not $SkipBuild) {
    & powershell -ExecutionPolicy Bypass -File tools/build_netal.ps1 -SkipNas
    if ($LASTEXITCODE) { throw "build failed: $LASTEXITCODE" }
}

& powershell -ExecutionPolicy Bypass -File tools/run_unit_tests.ps1
if ($LASTEXITCODE) { throw "unit tests failed: $LASTEXITCODE" }

if ($WithDevice) {
    $fuzzArgs = @('-Minutes', "$FuzzMinutes", '-Serial', $Serial)
    if ($Chaos) { $fuzzArgs += '-Chaos' }
    & powershell -ExecutionPolicy Bypass -File tools/fuzz_netal.ps1 @fuzzArgs
    if ($LASTEXITCODE) { throw "fuzz failed: $LASTEXITCODE" }
    if ($SoakMinutes -gt 0) {
        & powershell -ExecutionPolicy Bypass -File tools/soak_netal.ps1 -Minutes $SoakMinutes -Serial $Serial
        if ($LASTEXITCODE) { throw "soak failed: $LASTEXITCODE" }
    }
}
Write-Host "GUARDS OK"
