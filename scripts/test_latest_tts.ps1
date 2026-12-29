param(
    [string]$Serial = "",
    [switch]$Install
)

$ErrorActionPreference = "Stop"
$proj = "C:\Users\Imran\Kora"

if (-not $Serial) {
    $line = (adb devices | Select-String "\tdevice$" | Select-Object -First 1)
    if (-not $line) { throw "No authorized ADB device found." }
    $Serial = ($line.ToString() -split "\t")[0].Trim()
}
Write-Host "Device: $Serial"

if ($Install) {
    Write-Host "Building & installing debug APK..."
    Push-Location $proj
    try {
        & .\gradlew.bat :app:installDebug --no-daemon -q
        if ($LASTEXITCODE -ne 0) { throw "Gradle installDebug failed." }
    } finally {
        Pop-Location
    }
}

# Restart app cleanly so the latest code is running.
adb -s $Serial shell am force-stop com.example.kora
Start-Sleep -Milliseconds 600
adb -s $Serial shell am start -n com.example.kora/.MainActivity | Out-Null
Start-Sleep -Seconds 3

$logStartLines = (adb -s $Serial shell "run-as com.example.kora sh -c 'wc -l < files/kora_tools.jsonl 2>/dev/null || echo 0'").Trim()
if (-not ($logStartLines -match '^\d+$')) { $logStartLines = "0" }
$startNum = [int]$logStartLines

# Post 3 notifications rapidly: 2 old-ish + 1 final latest with a super long group title.
$ts = Get-Date -Format "HHmmss"
Write-Host "Posting 3 rapid notifications (tag prefix kora_latest_$ts)..."
adb -s $Serial shell "cmd notification post -t 'BCS Preparation & Job Updates Group 2026 (14 messages)' kora_latest_${ts}_1 'First old message that should be skipped'"
Start-Sleep -Milliseconds 120
adb -s $Serial shell "cmd notification post -t 'BCS Preparation & Job Updates Group 2026 (14 messages)' kora_latest_${ts}_2 'Second old message that should be skipped'"
Start-Sleep -Milliseconds 120
adb -s $Serial shell "cmd notification post -t 'BCS Preparation & Job Updates Group 2026 | Admin 98765 (14 messages)' kora_latest_${ts}_3 'Only this latest message should speak https://example.com/abc'"

Write-Host "Waiting 5s for burst window + Decision 2 + TTS..."
Start-Sleep -Seconds 5

Write-Host "`n--- New kora_tools.jsonl entries ---"
adb -s $Serial shell "run-as com.example.kora sh -c 'tail -n +$($startNum + 1) files/kora_tools.jsonl 2>/dev/null'" | Select-String "decision2|speak|tts|proactive|summary"
