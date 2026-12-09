param(
    [string]$Tag = "v2.0.0"
)
$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$OutDir = Join-Path $RootDir "dist\releases"
$StageDir = Join-Path $RootDir "build\receiver-stage"

if (Test-Path $StageDir) { Remove-Item $StageDir -Recurse -Force }
New-Item -ItemType Directory -Force -Path $OutDir, $StageDir | Out-Null

Write-Host "==> Building receivers/web-shared..."
Push-Location (Join-Path $RootDir "receivers\web-shared")
try {
    npm ci
    if ($LASTEXITCODE -ne 0) { throw "npm ci failed" }
    npm run build
    if ($LASTEXITCODE -ne 0) { throw "npm run build failed" }
} finally {
    Pop-Location
}

# 1. Samsung Tizen (.wgt)
$TizenStage = Join-Path $StageDir "tizen"
New-Item -ItemType Directory -Force -Path (Join-Path $TizenStage "dist") | Out-Null
Copy-Item (Join-Path $RootDir "receivers\tizen-web\config.xml") (Join-Path $TizenStage "config.xml") -Force
$Html = Get-Content (Join-Path $RootDir "receivers\tizen-web\index.html") -Raw
$Html = $Html -replace '\.\./web-shared/dist/', './dist/' -replace 'CYTV Web TV Receiver', 'Synch TV Receiver'
Set-Content (Join-Path $TizenStage "index.html") $Html -NoNewline
Copy-Item (Join-Path $RootDir "receivers\web-shared\dist\*") (Join-Path $TizenStage "dist") -Recurse -Force

$TizenOut = Join-Path $OutDir "Synch-$Tag-tizen-receiver.wgt"
$TizenZip = Join-Path $OutDir "Synch-$Tag-tizen-receiver.zip"
if (Test-Path $TizenOut) { Remove-Item $TizenOut -Force }
if (Test-Path $TizenZip) { Remove-Item $TizenZip -Force }
Compress-Archive -Path "$TizenStage\*" -DestinationPath $TizenZip -Force
Move-Item $TizenZip $TizenOut -Force
Write-Host "==> Packaged Tizen: $TizenOut"

# 2. LG webOS (.ipk)
$WebOsStage = Join-Path $StageDir "webos"
New-Item -ItemType Directory -Force -Path (Join-Path $WebOsStage "dist") | Out-Null
Copy-Item (Join-Path $RootDir "receivers\webos-ipk\appinfo.json") (Join-Path $WebOsStage "appinfo.json") -Force
Copy-Item (Join-Path $TizenStage "index.html") (Join-Path $WebOsStage "index.html") -Force
Copy-Item (Join-Path $RootDir "receivers\web-shared\dist\*") (Join-Path $WebOsStage "dist") -Recurse -Force
Copy-Item (Join-Path $RootDir "mobile-remote\src\main\res\mipmap-hdpi\ic_launcher.png") (Join-Path $WebOsStage "icon.png") -Force
Copy-Item (Join-Path $RootDir "mobile-remote\src\main\res\mipmap-xxhdpi\ic_launcher.png") (Join-Path $WebOsStage "largeIcon.png") -Force

$WebOsOut = Join-Path $OutDir "Synch-$Tag-webos-receiver.ipk"
if (Test-Path $WebOsOut) { Remove-Item $WebOsOut -Force }
npx --yes -p @webos-tools/cli ares-package -o $OutDir $WebOsStage
if ($LASTEXITCODE -ne 0) { throw "ares-package failed" }
$GeneratedIpk = Get-ChildItem -Path $OutDir -Filter "*.ipk" | Sort-Object LastWriteTime -Descending | Select-Object -First 1
if ($GeneratedIpk -and $GeneratedIpk.FullName -ne $WebOsOut) {
    Move-Item $GeneratedIpk.FullName $WebOsOut -Force
}
Write-Host "==> Packaged webOS: $WebOsOut"

# 3. Roku OS (.zip)
$RokuOut = Join-Path $OutDir "Synch-$Tag-roku-receiver.zip"
if (Test-Path $RokuOut) { Remove-Item $RokuOut -Force }
Compress-Archive -Path (Join-Path $RootDir "receivers\roku-brightscript\*") -DestinationPath $RokuOut -Force
Write-Host "==> Packaged Roku: $RokuOut"
