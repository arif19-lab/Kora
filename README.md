# Kora

Kora is an Android AI voice and agent assistant built with Kotlin and Jetpack Compose. It combines real-time Gemini Live voice interaction, multi-provider OpenAI-compatible text execution with streaming reasoning, native personal memory, MCP tool support, and Android device automation via Accessibility & Shizuku.

> **Version:** `0.0.1` · **Package:** `com.example.kora` · **Min SDK:** Android 8.0 (API 26) · **Target SDK:** Android 35

---

## Features

- **Home Chat & Streaming Reasoning**
  - Real-time SSE streaming for replies and model thinking (`reasoning_content`, `reasoning`, `thinking`, `thought`, `<think>`).
  - Compact collapsible **`Worked >>`** activity panel grouping tool calls and reasoning cleanly per turn.
  - Per-message model badge, copy, read aloud (TTS), and quote actions.
  - Cross-provider session continuity (recent 40 messages + tool actions kept verbatim; older turns condensed automatically).
  - Mika-style `+` composer sheet with **Camera**, **Photos** (with recent thumbnails & Android All/Limited photo access), **Files**, **Clipboard**, **Switch model** (live in-sheet model picker with search & Free filter), **Thinking level** (`Off` / `Low` / `Medium` / `High`), and **Device files**.
  - Bordered attachment preview strip above the composer (up to 80% screen width, horizontally scrollable).

- **Gemini Live Voice & Wake Word**
  - Real-time bidirectional voice call mode using Gemini Live.
  - Optional on-device wake word detection (`WakeWordService`, **disabled by default** — enable from Settings).

- **Multi-Provider Executor**
  - Built-in Gemini default or any OpenAI-compatible provider (OpenRouter, Groq, Ollama, custom endpoints).
  - Per-provider encrypted key storage and saved model selection (switching to Gemini preserves each provider's selected model).
  - Automatic cross-provider fallback handling with latency readout in model tests (`Working -- replied -[ ok > 1.4s ]`).

- **MCP Tools & Personal Memory**
  - Built-in MCP client with auto-refresh and server health recovery (includes Parallel Search MCP).
  - Mem0-style native `PersonalMemory` injected into Live, Chat, and Executor prompts with sensitive-data filtering.
  - Reinstall-safe JSON backup/restore via `/sdcard/Documents/Kora/kora_personal_memory.json` (with Shizuku fallback).

- **Android Automation**
  - Accessibility Service & Shizuku integration for opening apps, reading screens, and device controls.
  - Smart loading-screen wait handling for more reliable multi-step actions.
  - Guided pairing wizard for Accessibility and Wireless Debugging / Shizuku (including Android 13–15 Restricted Settings guidance).

---

## Requirements

- Android 8.0+ (API 26); Android 11–15 recommended for full features.
- A **Gemini API key** and/or an **OpenAI-compatible provider API key** (configured in-app; never hardcoded in source).
- Optional: [Shizuku](https://shizuku.rikka.app/) for elevated shell automation and reinstall backup restore.

---

## Build from Source

1. Clone the repository:
   ```bash
   git clone https://github.com/arif19-lab/Kora.git
   cd Kora
   ```
2. Open the project in **Android Studio** (Gradle `9.6.0`, AGP `9.5.3`, Java `11`).
3. Sync Gradle and run the `app` configuration on a device or emulator.
4. To build release APKs with ABI splits (`arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal`):
   - In Android Studio: **Build → Generate Signed App Bundle / APK → APK → release**
   - Outputs are automatically named `Kora-<versionName>-<abi>-release.apk`.

---

## Privacy & Security

- API keys are encrypted locally using Android Keystore (`KeystoreKeyCipher`).
- Personal memory filters out sensitive secrets before saving.
- Release keystores (`*.jks`, `*.keystore`), `local.properties`, `.env*`, and build outputs (`app/build/`, `app/release/`, `*.apk`, `*.aab`) are excluded via `.gitignore`.
- **Never commit API keys or signing keystores to this repository.**

---

## License

No license file has been added yet. All rights reserved by the repository owner (`arif19-lab`).
