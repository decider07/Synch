param(
    [Parameter(Mandatory=$true)][string]$RokuIp,
    [Parameter(Mandatory=$true)][string]$DevPassword
)
$ErrorActionPreference = "Stop"

$src = "receivers\roku-brightscript"
$zip = "receivers\roku-brightscript\cytv-roku.zip"
if (Test-Path $zip) { Remove-Item $zip }
Compress-Archive -Path "$src\manifest", "$src\source", "$src\components" -DestinationPath $zip

Write-Host "Uploading $zip to Roku Developer Installer ($RokuIp)..."
curl.exe --user "rokudev:$DevPassword" --digest -F "mysubmit=Install" -F "archive=@$zip" "http://$RokuIp/plugin_install"
