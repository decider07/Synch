param(
    [Parameter(Mandatory=$true)][string]$TvIp
)
$ErrorActionPreference = "Stop"

Write-Host "Building Android TV / Fire OS Receiver APK..."
.\gradlew.bat :receivers:android-fireos:assembleDebug

$apk = "receivers\android-fireos\build\outputs\apk\debug\android-fireos-debug.apk"
Write-Host "Connecting ADB to $TvIp`:5555..."
adb connect "$TvIp`:5555"
adb -s "$TvIp`:5555" install -r $apk
Write-Host "Granting SYSTEM_ALERT_WINDOW for floating laser dot..."
adb -s "$TvIp`:5555" shell appops set com.synch.receiver SYSTEM_ALERT_WINDOW allow
Write-Host "Starting ReceiverService..."
adb -s "$TvIp`:5555" shell am start-foreground-service -n com.synch.receiver/.ReceiverService
Write-Host "Done! Verify FastInputDaemon path:"
adb -s "$TvIp`:5555" shell pm path com.synch.receiver
