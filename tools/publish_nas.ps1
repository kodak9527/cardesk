# 发布 CarDesk 哪吒 L APK 到 NAS 更新归档（与车载工作台发布逻辑一致）。
#
# 归档路径（默认）：
#   /vol1/1000/car-nas-workbench/releases/cardesk/<channel>/
#     update.json
#     versions/<versionCode>/CarDesk-NetaL-Desktop-<version>.apk
#     history.json
#     .staging/<txn>/
#
# 更新地址（App 内置）：
#   https://10.0.0.1:9443/cardesk/<channel>/update.json
#
# 用法：
#   powershell -ExecutionPolicy Bypass -File tools/publish_nas.ps1 `
#       -Apk app/build/netalFull/CarDesk-NetaL-Desktop-1.8.4.apk `
#       -Version 1.8.4 -Code 5017 -Channel stable `
#       -Name "CarDesk 哪吒L桌面 1.8.4" -Notes "更新说明"
[CmdletBinding()]
param(
  [Parameter(Mandatory = $true)][string]$Apk,
  [Parameter(Mandatory = $true)][string]$Version,
  [Parameter(Mandatory = $true)][int]$Code,
  [ValidateSet('stable', 'preview')][string]$Channel = 'stable',
  [string]$Tag = '',
  [string]$Name = '',
  [string]$Notes = '',
  [string]$NotesFile = '',
  [string]$PublishedAt = '',
  [string]$NasHost = '10.0.0.1',
  [string]$NasUser = 'admin',
  [string]$NasRoot = '/vol1/1000/car-nas-workbench/releases/cardesk',
  [string]$NasToolDir = '/vol1/1000/car-nas-workbench/tools',
  [string]$SshKey = '',
  [string]$OutManifest = ''
)

$ErrorActionPreference = 'Stop'
$OfficialContact = [System.Net.WebUtility]::HtmlDecode('Cardesk &#x4EA4;&#x6D41;&#x53CD;&#x9988;&#x7FA4;&#xFF1A;170220182')

function Fail([string]$msg) {
  Write-Host "PUBLISH NAS FAILED: $msg"
  exit 1
}

if (-not (Test-Path -LiteralPath $Apk -PathType Leaf)) { Fail "APK not found: $Apk" }
$apkFull = (Resolve-Path -LiteralPath $Apk).Path
$apkName = Split-Path -Path $apkFull -Leaf
if ($apkName -notmatch '^CarDesk-[A-Za-z0-9._-]+\.apk$') { Fail "unexpected APK filename: $apkName" }
if ($Code -le 0) { Fail 'Code must be positive' }
if (-not $Version) { Fail 'Version required' }
if ($NasRoot -notmatch '^/[A-Za-z0-9._/-]+$' -or $NasRoot -match '\.\.' -or $NasRoot -match '//') {
  Fail 'NasRoot invalid'
}
if ($NasToolDir -notmatch '^/[A-Za-z0-9._/-]+$' -or $NasToolDir -match '\.\.' -or $NasToolDir -match '//') {
  Fail 'NasToolDir invalid'
}
$NasRoot = $NasRoot.TrimEnd('/')
$NasToolDir = $NasToolDir.TrimEnd('/')

if (-not $SshKey) {
  $SshKey = Join-Path $env:USERPROFILE '.ssh\id_ed25519'
}
if (-not (Test-Path -LiteralPath $SshKey -PathType Leaf)) { Fail "SSH key not found: $SshKey" }

if (-not $Tag) { $Tag = "v$Version" }
if (-not $Name) { $Name = [System.Net.WebUtility]::HtmlDecode('CarDesk &#x54EA;&#x5412;L&#x684C;&#x9762; ' + $Version) }
if (-not $PublishedAt) {
  $PublishedAt = [DateTime]::UtcNow.ToString("yyyy-MM-dd'T'HH:mm:ss'Z'")
}
$notesText = $Notes
if ($NotesFile) {
  if (-not (Test-Path -LiteralPath $NotesFile -PathType Leaf)) { Fail "NotesFile not found: $NotesFile" }
  $notesText = Get-Content -LiteralPath $NotesFile -Raw -Encoding UTF8
}
$notesText = $notesText.Trim()
if (-not $notesText) {
  $notesText = "$OfficialContact`n`n$Name"
} elseif (-not $notesText.StartsWith($OfficialContact)) {
  $notesText = "$OfficialContact`n`n$notesText"
}

$size = (Get-Item -LiteralPath $apkFull).Length
$sha = (Get-FileHash -LiteralPath $apkFull -Algorithm SHA256).Hash.ToLower()
$apkUrl = "cardesk/$Channel/versions/$Code/$apkName"
$manifest = [ordered]@{
  schema = 1
  channel = $Channel
  version = $Version
  versionCode = $Code
  tag = $Tag
  name = $Name
  notes = $notesText
  publishedAt = $PublishedAt
  apk = [ordered]@{
    name = $apkName
    url = $apkUrl
    size = [long]$size
    sha256 = $sha
  }
}
$json = ($manifest | ConvertTo-Json -Depth 5) + "`n"
$utf8 = New-Object System.Text.UTF8Encoding($false)
$tmpManifest = Join-Path ([IO.Path]::GetTempPath()) ("cardesk-update-" + [Guid]::NewGuid().ToString('N') + ".json")
[IO.File]::WriteAllText($tmpManifest, $json, $utf8)
if ($OutManifest) {
  $outDir = Split-Path -Path $OutManifest -Parent
  if ($outDir -and -not (Test-Path -LiteralPath $outDir)) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }
  [IO.File]::WriteAllText($OutManifest, $json, $utf8)
}

$sshExe = (Get-Command ssh.exe -ErrorAction SilentlyContinue)
if (-not $sshExe) { $sshExe = Get-Command ssh -ErrorAction SilentlyContinue }
$scpExe = (Get-Command scp.exe -ErrorAction SilentlyContinue)
if (-not $scpExe) { $scpExe = Get-Command scp -ErrorAction SilentlyContinue }
if (-not $sshExe -or -not $scpExe) { Fail 'ssh/scp not found' }

$sshOpts = @('-i', $SshKey, '-o', 'IdentitiesOnly=yes', '-o', 'BatchMode=yes', '-o', 'StrictHostKeyChecking=accept-new')
$remote = "$NasUser@$NasHost"
$txn = "cardesk-$Code-" + $sha.Substring(0, 8) + '-' + [DateTime]::UtcNow.ToString('yyyyMMddHHmmss')
$staging = "$NasRoot/$Channel/.staging/$txn"
$helperLocal = Join-Path $PSScriptRoot 'activate_cardesk_release.py'
if (-not (Test-Path -LiteralPath $helperLocal -PathType Leaf)) { Fail "helper not found: $helperLocal" }

function Invoke-Remote([string]$remoteCmd) {
  $prev = $ErrorActionPreference
  $ErrorActionPreference = 'Continue'
  $lines = @(& $sshExe.Source @sshOpts $remote $remoteCmd 2>&1 | ForEach-Object { "$_" })
  $code = $LASTEXITCODE
  $ErrorActionPreference = $prev
  return @{ Code = $code; Lines = $lines }
}

function Cleanup-Staging() {
  try { $null = Invoke-Remote "rm -rf '$staging'" } catch { }
}

try {
  Write-Host "== APK: $apkName ($size bytes, sha256 $sha)"
  Write-Host "== target: ${remote}:$staging"
  $r = Invoke-Remote "mkdir -p '$staging' '$NasToolDir'"
  if ($r.Code -ne 0) { Fail ("remote mkdir failed: " + ($r.Lines -join ' ')) }

  $null = & $scpExe.Source @sshOpts $helperLocal "${remote}:$NasToolDir/activate_cardesk_release.py" 2>&1
  if ($LASTEXITCODE -ne 0) { Fail 'upload helper failed' }

  $null = & $scpExe.Source @sshOpts $apkFull "${remote}:$staging/$apkName" 2>&1
  if ($LASTEXITCODE -ne 0) { Fail 'upload APK failed' }

  $null = & $scpExe.Source @sshOpts $tmpManifest "${remote}:$staging/update.json" 2>&1
  if ($LASTEXITCODE -ne 0) { Fail 'upload manifest failed' }

  $r = Invoke-Remote "sha256sum '$staging/$apkName' | cut -d' ' -f1"
  if ($r.Code -ne 0) { Fail ("remote sha256 failed: " + ($r.Lines -join ' ')) }
  $remoteSha = (($r.Lines -join '') -replace '\s', '').ToLower()
  if ($remoteSha -ne $sha) { Fail "remote sha256 mismatch: $remoteSha" }

  $r = Invoke-Remote "python3 '$NasToolDir/activate_cardesk_release.py' --root '$NasRoot' --channel '$Channel' --staging '$staging'"
  if ($r.Code -ne 0) {
    Cleanup-Staging
    Fail ("activate failed: " + ($r.Lines -join ' '))
  }
  foreach ($line in $r.Lines) { if ($line) { Write-Host $line } }
  Write-Host ("== NAS publish complete: https://{0}:9443/cardesk/{1}/update.json" -f $NasHost, $Channel)
} finally {
  try { if (Test-Path -LiteralPath $tmpManifest) { Remove-Item -LiteralPath $tmpManifest -Force } } catch { }
}
