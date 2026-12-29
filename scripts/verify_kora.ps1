param(
    [switch]$Install,
    [int]$Cycles = 1,
    [string]$Serial = ""
)

$ErrorActionPreference = "Stop"

# Pick connected device automatically unless -Serial is provided.
if ([string]::IsNullOrWhiteSpace($Serial)) {
    $line = (adb devices | Select-String "\tdevice$" | Select-Object -First 1)
    if (-not $line) { throw "No authorized ADB device connected." }
    $Serial = ($line.ToString() -split "\t")[0].Trim()
}
Write-Host "Device: $Serial" -ForegroundColor Cyan

if ($Install) {
    Write-Host "Installing debug APK..." -ForegroundColor Yellow
    Push-Location (Split-Path $PSScriptRoot -Parent)
    .\gradlew.bat :app:installDebug --no-daemon -q
    $code = $LASTEXITCODE
    Pop-Location
    if ($code -ne 0) { throw "installDebug failed with exit code $code" }
}

$failed = $false
for ($i = 1; $i -le $Cycles; $i++) {
    Write-Host "`n=== Cycle $i / $Cycles : force-stop -> reopen ===" -ForegroundColor Cyan
    adb -s $Serial shell "am force-stop com.example.kora" | Out-Null
    Start-Sleep -Seconds 1
    adb -s $Serial shell "am start -n com.example.kora/.MainActivity" | Out-Null
    Start-Sleep -Seconds 4

    $shellProcs = @(adb -s $Serial shell "ps -A" | Select-String "com\.example\.kora:shell")
    $a11y = adb -s $Serial shell "settings get secure enabled_accessibility_services"
    $listeners = adb -s $Serial shell "settings get secure enabled_notification_listeners"

    $shellOk = $shellProcs.Count -eq 1
    $a11yOk = $a11y -match "com\.example\.kora"
    $listenerOk = $listeners -match "com\.example\.kora"

    Write-Host ("  Shizuku :shell count : {0} {1}" -f $shellProcs.Count, $(if ($shellOk) { "[PASS]" } else { "[FAIL - expected 1]" })) -ForegroundColor $(if ($shellOk) { "Green" } else { "Red" })
    Write-Host ("  Accessibility        : {0}" -f $(if ($a11yOk) { "[PASS]" } else { "[FAIL]" })) -ForegroundColor $(if ($a11yOk) { "Green" } else { "Red" })
    Write-Host ("  NoticeListener (48h) : {0}" -f $(if ($listenerOk) { "[PASS]" } else { "[FAIL]" })) -ForegroundColor $(if ($listenerOk) { "Green" } else { "Red" })

    if (-not ($shellOk -and $a11yOk -and $listenerOk)) { $failed = $true }
}

Write-Host "`n=== Recent Kora tool/system logs ===" -ForegroundColor Cyan
adb -s $Serial shell "run-as com.example.kora tail -n 12 files/kora_tools.jsonl"

if ($failed) { exit 1 }
Write-Host "`nALL CHECKS PASSED." -ForegroundColor Green
