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

Write-Host "`n=== Posting test URGENT notification ===" -ForegroundColor Cyan
adb -s $Serial shell "cmd notification post -t 'Security Alert' kora_test_urgent 'Your bank OTP code is 849201. Expires in 2 minutes.'" | Out-Null
Start-Sleep -Seconds 5

Write-Host "=== Checking Kora proactive log & Kora Alert ===" -ForegroundColor Cyan
adb -s $Serial shell "run-as com.example.kora tail -n 15 files/kora_tools.jsonl" | Select-String "proactive|decision2|tts"
$alertHit = adb -s $Serial shell "dumpsys notification --noredact" | Select-String "Kora Alert"
if ($alertHit) {
    Write-Host "[PASS] Kora Alert notification posted!" -ForegroundColor Green
    $alertHit | Select-Object -First 3
} else {
    Write-Host "[INFO] Check above log (shell package may be skipped or API key missing)." -ForegroundColor Yellow
}
