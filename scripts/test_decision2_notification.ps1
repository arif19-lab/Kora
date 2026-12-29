param(
    [string]$Serial = ""
)

$ErrorActionPreference = "Stop"

if ([string]::IsNullOrWhiteSpace($Serial)) {
    $line = (adb devices | Select-String "\tdevice$" | Select-Object -First 1)
    if (-not $line) { throw "No authorized ADB device connected." }
    $Serial = ($line.ToString() -split "\t")[0].Trim()
}

# Read Gemini API key from Kora's SharedPreferences on device WITHOUT printing it.
$prefsXml = adb -s $Serial shell "run-as com.example.kora cat shared_prefs/kora_settings.xml" | Out-String
$keyMatch = [regex]::Match($prefsXml, 'name="gemini_api_key">([^<]+)<')
if (-not $keyMatch.Success) { $keyMatch = [regex]::Match($prefsXml, 'name="api_key">([^<]+)<') }
if (-not $keyMatch.Success) { throw "Could not find Gemini API key in kora_settings.xml" }
$apiKey = $keyMatch.Groups[1].Value.Trim()

$uri = "https://generativelanguage.googleapis.com/v1beta/decisions"
$headers = @{
    "Content-Type"   = "application/json"
    "x-goog-api-key" = $apiKey
}

$samples = @(
    @{ Label = "1. URGENT OTP"; Text = "App: Messages`nNotifications:`n- Bank: Your OTP code is 482910. Expires in 2 minutes." },
    @{ Label = "2. REAL CHAT";  Text = "App: Messenger`nNotifications:`n- Rafiq: Bro ajke bikal 5 tay cha khabi?" },
    @{ Label = "3. PROMO AD";   Text = "App: Shopping`nNotifications:`n- Flash Sale! Flat 50% OFF shoes today only! Buy now!" },
    @{ Label = "4. NOISE";      Text = "App: WhatsApp`nNotifications:`n- Downloading media... 42%" }
)

foreach ($s in $samples) {
    $body = @{
        model = "gemini-decision-2"
        input = @(@{ type = "text"; text = $s.Text })
        questions = @{
            worth_reading = @{
                type = "noul"
                instructions = "Should a voice assistant read this notification aloud right now? Yes for real messages/chats/OTPs/alerts; No for ads/promos/loading/progress noise."
            }
            urgent = @{
                type = "noul"
                instructions = "Is this urgent right now (OTP, bank/security alert, emergency, deadline)?"
            }
        }
    } | ConvertTo-Json -Depth 6

    Write-Host "`n=== $($s.Label) ===" -ForegroundColor Cyan
    Write-Host ($s.Text -replace "`n", " | ")
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $resp = Invoke-RestMethod -Uri $uri -Method Post -Headers $headers -Body $body
    $sw.Stop()
    Write-Host ("Latency: {0} ms" -f $sw.ElapsedMilliseconds) -ForegroundColor Yellow
    Write-Host ($resp | ConvertTo-Json -Depth 6) -ForegroundColor Green
}
