# Kora

**Kora** is an autonomous Android AI voice and phone-control agent built with Kotlin and Jetpack Compose. Instead of being just a chat wrapper, Kora combines a real-time **two-brain architecture**, **on-device Wireless ADB (TLS / SPAKE2 / mDNS)**, **Shizuku privileged shell recovery**, **neural on-device Wake Word**, **full MCP Client + Server + OAuth 2.1**, and **native Personal Memory** — all running directly on your phone.

> **Version:** `0.0.1` · **Package:** `com.example.kora` · **Min SDK:** Android 8.0 (API 26) · **Target SDK:** Android 35

---

## Why Kora Is Different

### Two-Brain Autonomous Architecture
- **Live Voice Brain (Gemini Live):** Real-time bidirectional voice calls with parallel mic pre-roll buffering so your very first words after wake aren't clipped.
- **Executor Brain (Multi-Provider Tool Loop):** Dedicated multi-step tool-calling loop with real-time SSE streaming replies and reasoning (`reasoning_content`, `reasoning`, `thinking`, `thought`, `<think>`).
- Seamless handoff and **cross-provider fallback** between built-in Gemini and any OpenAI-compatible provider (OpenRouter, Groq, Ollama, custom endpoints) — preserving your conversation context, tool action history, and per-provider model selections.

### PC-Free Phone Control & Self-Healing Automation
- **Built-in Wireless Debugging Stack (`adb/`):** Hardware Keystore-wrapped RSA/TLS 1.3 ADB identity, mDNS port discovery, SPAKE2 pairing, and live pairing-code reading directly from the Android Settings dialog — **no computer needed**.
- **Shizuku Privileged UserService (`KoraShellUserService`):** Elevated shell execution alongside Accessibility Service and UIAutomator fallback.
- **Auto-Recovery (`RecoveryManager` & `BootReceiver`):** Detects broken/stopped Accessibility (`EnabledNotRunning`), restarts automatically, and restores services after reboot or app updates.
- **Smart Loading-Screen Settlement:** Waits cleanly when target apps show spinners or partial screens instead of tapping blindly too early.
- **Non-Blocking Agent HUD & Overlay FX:** Live compact status pill with cancel control and visual feedback while tasks execute.

### On-Device Neural Wake Word & Audio Pipeline
- Streaming **openWakeWord ONNX** detector paired with **Silero VAD** (`WakeWordDetector`, `SileroVad`).
- Parallel mic start with a ring buffer that flushes pre-roll audio upon connection, cutting wake-to-live dead time dramatically.
- Fast mic reopen and automatic recovery after network drops so the wake-word loop never gets stuck off.
- *Disabled by default — enable anytime in Settings.*

### Full MCP Ecosystem (Client + Server + OAuth 2.1)
- **MCP Client (`McpClientManager`):** Browse a built-in service catalog with brand logos, connect keyless/API-key/OAuth servers (including **Parallel Search MCP**), auto-refresh stale tool schemas, and self-heal on RPC errors.
- **Inbound MCP Server (`KoraMcpServer`):** Exposes a lightweight HTTP JSON-RPC 2.0 MCP server from your phone so desktop tools and computers can interact with Kora.
- **OAuth 2.1 + PKCE (`McpOAuthFlow`):** Native secure sign-in flow for protected MCP servers.

### Native Personal Memory & Reinstall Resilience
- Automatically extracts durable facts (`ADD` / `UPDATE` / `DELETE`) from conversations while blocking sensitive secrets.
- Injected into Live, Chat, and Executor prompts so every model remembers you consistently.
- Mirrors to `/sdcard/Documents/Kora/kora_personal_memory.json` with automatic restore across app reinstalls (including Shizuku shell fallback on Android 11–15).

### Guardrails, Proactive Alerts & Clean Chat UX
- **Per-App Access Policies (`AppAccessStore`):** Control what Kora is allowed to touch per app.
- **Proactive Notification Watcher (`KoraNoticeListener`, `KoraProactiveNotifier`):** 48-hour rolling local notification inbox with urgent alert filtering powered by `gemini-decision-2`.
- **Clean Composer & Activity View:** Compact collapsible **`Worked >>`** panel with monospace tool cards (`OK` / `FAIL` badges) and reasoning blockquotes; `+` bottom sheet with **Camera**, **Photos** (recent thumbnails & Android All/Limited media access), **Files**, **Clipboard**, **Switch model** (live in-sheet model picker with search & Free filter), **Thinking level** (`Off` / `Low` / `Medium` / `High`), and **Device files**; bordered horizontal attachment preview strip (up to 80% screen width).

### Built-in Toolset (20+ Actions)
- **Lock / Unlock Control:** `device_lock_state`, `unlock_device` (with optional `auto_relock`), `lock_device`
- **Screen & UI Automation:** `screen_look`, `press`, `press_sequence`, `tap_at`, `type_text`, `scroll`, `swipe`, `wait_for_element`, `system_action` (`back` / `home` / `recents`)
- **App Management:** `open_app`, `close_app`, `list_apps`, `app_details`
- **Device & Notifications:** `device_control` (volume, brightness, Wi-Fi, Bluetooth, DND, settings), `device_status`, `read_notifications`

---

## Requirements

- Android 8.0+ (API 26); Android 11–15 recommended for Wireless Debugging and full automation features.
- A **Gemini API key** and/or an **OpenAI-compatible provider API key** (configured in-app; never hardcoded in source).
- Optional: [Shizuku](https://shizuku.rikka.app/) for elevated shell automation and reinstall backup restore.

---

## Build from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/arif19-lab/Kora.git
   cd Kora
   ```
2. Open in **Android Studio** (Gradle `9.6.0`, AGP `9.5.3`, Java `11`).
3. Sync Gradle and run the `app` configuration on your device or emulator.
4. Release APK builds use ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `universal`) and automatically produce versioned filenames:
   `Kora-<versionName>-<abi>-release.apk`

---

## Privacy & Security

- API keys and ADB identity keys are encrypted locally with Android Keystore (`KeystoreKeyCipher`).
- Personal memory filters out sensitive secrets before saving.
- Release keystores (`*.jks`, `*.keystore`), `local.properties`, `.env*`, and build artifacts (`app/build/`, `app/release/`, `*.apk`, `*.aab`) are excluded via `.gitignore`.
- **Never commit API keys or signing keystores to this repository.**

---

## License

No license file has been added yet. All rights reserved by the repository owner (`arif19-lab`).
