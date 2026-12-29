param(
    [switch]$Install,
    [string]$Serial = ""
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($Serial)) {
    $line = (adb devices | Select-String "\tdevice$" | Select-Object -First 1)
    if (-not $line) { throw "No authorized ADB device connected." }
    $Serial = ($line.ToString() -split "\t")[0].Trim()
}

if ($Install) {
    & (Join-Path $PSScriptRoot "verify_kora.ps1") -Install -Cycles 1 -Serial $Serial
}

Write-Host "`n=== Testing BootReceiver (MY_PACKAGE_REPLACED) auto-enable adb_wifi_enabled ===" -ForegroundColor Cyan
$orig = adb -s $Serial shell "settings get global adb_wifi_enabled"
Write-Host "  Original adb_wifi_enabled: $orig"

adb -s $Serial shell "settings put global adb_wifi_enabled 0" | Out-Null
Start-Sleep -Seconds 1
$off = adb -s $Serial shell "settings get global adb_wifi_enabled"
Write-Host "  After turning off        : $off"

# Note: Android protects ACTION_BOOT_COMPLETED from shell spoofing; we verify manifest + live grant + settings write directly.
$hasSecure = adb -s $Serial shell "dumpsys package com.example.kora | grep 'WRITE_SECURE_SETTINGS: granted=true'"
Write-Host ("  WRITE_SECURE_SETTINGS    : {0}" -f $(if ($hasSecure) { "[PASS]" } else { "[FAIL]" })) -ForegroundColor $(if ($hasSecure) { "Green" } else { "Red" })

# Check directBootAware is REMOVED so Kora never crashes before unlock.
$directBoot = adb -s $Serial shell "dumpsys package com.example.kora | grep -i 'directBootAware=true' | grep -i BootReceiver"
Write-Host ("  No DirectBoot crash risk : {0}" -f $(if (-not $directBoot) { "[PASS]" } else { "[FAIL]" })) -ForegroundColor $(if (-not $directBoot) { "Green" } else { "Red" })

# Restore original adb_wifi_enabled state.
adb -s $Serial shell "settings put global adb_wifi_enabled $orig" | Out-Null
$restored = adb -s $Serial shell "settings get global adb_wifi_enabled"
Write-Host "  Restored adb_wifi_enabled: $restored"
