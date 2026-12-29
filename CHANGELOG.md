# Changelog

All notable changes to **Kora** will be documented in this file.

## [0.0.1] - 2026-12-30

### Added
- **Home Chat & Streaming Reasoning:** Real-time SSE streaming replies and reasoning display (`reasoning_content`, `reasoning`, `thinking`, `thought`, `<think>`).
- **Collapsible `Worked >>` Panel:** Groups tool calls and reasoning into one expandable panel per turn with monospace tool cards (`OK` / `FAIL` badges) and blockquote-style reasoning.
- **Mika-style `+` Composer Sheet:** Camera, Photos (with recent thumbnails & Android All/Limited media permission), Files, Clipboard, Switch model (live in-sheet provider model picker with search & Free filter), Thinking level (`Off` / `Low` / `Medium` / `High`), and Device files.
- **Attachment Preview Strip:** Bordered horizontal thumbnail preview bar above the composer (capped at 80% screen width).
- **Session Continuity:** Preserves recent 40 messages (including tool actions) verbatim across app restarts and provider switches, condensing older turns automatically.
- **Gemini Live & Wake Word:** Real-time bidirectional voice mode and optional on-device Wake Word (off by default).
- **Multi-Provider Executor:** OpenAI-compatible provider support with Android Keystore encrypted keys, per-provider saved model persistence, cross-provider fallback handling, and response latency display in model tests.
- **MCP & Personal Memory:** Built-in MCP client (Parallel Search MCP) and Mem0-style native `PersonalMemory` with secret filtering and reinstall-safe JSON backup/restore (`/sdcard/Documents/Kora/kora_personal_memory.json`).
- **Android Automation:** Accessibility Service and Shizuku integration with guided Android 13–15 Restricted Settings setup and smart loading-screen waits.
- **Versioned ABI-Split Releases:** Automatic `Kora-<versionName>-<abi>-release.apk` naming (`arm64-v8a`, `armeabi-v7a`, `x86_64`, `universal`).
