# Kora automation reliability: research, implementation, and live MCP validation

## Research findings

- **openSkydive:** per-action checks, pause/stop invalidating a run's permission to act, scope/risk gates, and inspectable traces are useful. It is desktop software; its input and overlay code does not transfer directly to Android.
- **ShadowAuto:** accessibility-first observation, offline OCR fallback, and explicit finish/stop states are useful. Its shell-owned virtual display and hidden API architecture was not imported.
- **magicphone:** observe-after-mutation loops and typed task states are useful patterns. No runtime code was copied.
- **android-agent:** screenshot + tree, gesture completion callbacks, and change/stuck detection are useful; blind retries are unsafe for non-idempotent actions.
- **Opensky:** local risk classification, approval, target re-check and readback are useful control principles.
- **Reuse decision:** no source code was copied. Kora has no project license. Bundled ML Kit OCR is on-device Latin-script OCR; Bengali script is not supported by this recognizer.

## Implementation status

- [x] Resolve actions from fresh snapshots and re-check live target label/bounds before clicking.
- [x] Require fresh screen evidence; reject model/trace-only completion and strict-fail missing action `ok`.
- [x] Preserve PENDING / OBSERVING / PLANNING / EXECUTING / WAITING / VERIFYING / VERIFIED / FAILED / UNVERIFIED / CANCELLED through Executor and bridge reporting.
- [x] Distinguish settled, loading and timeout; stop a chain when the screen does not settle.
- [x] Gate consequential actions through an independent Allow/Deny request; `confirmed=true` does not grant approval; denial/timeout does not dispatch the action.
- [x] Separate action acknowledgement from verified goal completion.
- [x] Supplement accessibility text with offline OCR even when the tree contains many controls; OCR items remain non-clickable and duplicate native labels are filtered.
- [x] Normalize numeric grouping separators for evidence matching and require state evidence to belong to the named control (visible text or accessibility checked state).
- [x] Refuse ambiguous repeated labels instead of tapping the first match; resolve a fresh `#index` only when its expected label matches, and re-resolve stale indices only through one unique visible expected label.
- [x] Teach both Executor prompts and tool schemas to use `#index` for repeated labels and allow semantic intent for a Decision2 disambiguation.
- [x] Teach Executor to read back after action, use picker child values instead of container nodes, and stop once the visible postcondition is satisfied.
- [x] Route long/open-ended multi-step workflows through `dispatch_task` + `task_status`/`read_task_result`; keep `execute_goal` for short bounded workflows so MCP clients do not wait synchronously through a long plan.
- [x] Add regression coverage for lifecycle, numeric evidence, false state association, OCR supplement, target identity, risk gate, visual tokens, and missing evidence.

## Validation performed

- Connected to Kora MCP over `adb forward tcp:8765 tcp:8765`; the configured server initially needed to be switched on from Kora's own USB connection page. The user's current bearer token initialized successfully. `tools/list` returned 37 tools and `device_status` responded successfully.
- Final live read-only check after the in-place update: `screen_look` returned Kora Home (`com.example.kora`) with accessibility + OCR, and MCP remained reachable.
- Live Calculator goal: `247 × 36` first returned UNVERIFIED because the visible result was formatted `8,892`; after evidence normalization the same goal returned VERIFIED with visible expression and result.
- Live current-screen Calculator goal: `58 + 76` returned VERIFIED in one `press_sequence`; visible result was `134`.
- Live app navigation goal: opened Settings → Display & brightness, returned VERIFIED, and confirmed the visible Brightness control without changing it.
- Live Quick Settings observation found a vendor inconsistency: SystemUI accessibility said the Wi-Fi tile was Off while the tile screenshot was blue and Shizuku's read-only status reported Wi-Fi enabled and connected. No Wi-Fi action was taken. Executor rejected a goal to assert this contradictory state as verified; a unit regression test covers the conflicting evidence.
- A multi-step Quick Settings task exposed a planning/recovery weakness: the Executor repeated `swipe/back`, timed out, and returned UNVERIFIED instead of claiming success.
- Live cancellation path returned `CANCELLED` from `dispatch_task`/`cancel_task`/`task_status`/`read_task_result`. It made no successful app action before cancellation.
- Live visual targeting tapped the Quick Settings Settings gear; the tool reported action acknowledgement separately from postcondition verification, and the next screenshot confirmed Android Settings opened.
- Live risk-gate test showed Allow/Deny/Stop HUD for a consequential `Send` action even with `confirmed=true`; choosing Deny returned `approval_denied_or_timed_out` and the action was not dispatched.
- Clock app live test: `execute_goal` opened ColorOS Clock → Timer, then its MCP HTTP request produced no response and timed out after 180 seconds. Direct Kora MCP calls still worked. This leaves an Executor latency/hang defect on this goal; it was not retried to avoid duplicate timers.
- Clock picker target ambiguity: a `press_sequence` of visible minute labels 13→01 was acknowledged but changed the wheel to `01:02:00` because identical numbers in the hour/minute/second wheels were resolved globally. An indexed `press` with `expected_label='01'` also hit the first matching hour label. Fresh `screen_visual` + coordinate taps selected the intended minute/hour reliably.
- Created and started 1-minute, 2-minute, and 5-minute countdowns through Kora tools. Each countdown was visibly observed running (60 s; 1 min 59 s; 4 min 51 s) and then reset. Final `screen_look` showed the original picker value `00:15:00` with a `Start` control and no active countdown. The pre-existing six 15-minute frequently used presets remained unchanged.
- Clock `Add` returned `ok=true` with `screen_changed=false`; the visible list still showed the same six 15-minute presets, so adding a custom preset remained unverified. No success was inferred from the tap acknowledgement.
- Follow-up Clock run against the updated APK: a unique visible-label `press_sequence` selected 14 minutes, and a fresh `#11` + expected label selected 15. A repeated `01` test with the same text in the hour and second pickers returned `ambiguous_target` and dispatched no tap. A multi-step `#index` chain then restored the hour and second wheels; final screen was `04:15:00` with `Start` visible, no countdown active, and all six existing presets unchanged.
- The previous 180-second wait was from my use of synchronous `execute_goal` for a long goal. The MCP server has a non-blocking `dispatch_task`/status/result path; the Live agent routing prompt now directs long workflows there. This is a caller-path fix, not a hardcoded Clock behavior.
- First post-update model run verified the 14→15 round trip but repeated two unnecessary picker taps (5 actions total). The Executor prompt was then tightened with the generic rule to use picker child values, avoid already-selected values, and stop tapping once the postcondition is visible. A second live Executor run passed in 3 actions (`open_app`, minute 14, minute 15), returned `VERIFIED` on `Gemini/gemini-flash-lite-latest`, and the independent final `screen_look` confirmed `04:15:00`, `Start`, and no running countdown.
- Live OCR test found “Auto brightness” although Accessibility omitted it. State verification was tightened; the current ColorOS UI does not expose that toggle's state in accessible text, so a state-specific goal correctly returned UNVERIFIED.
- Targeted reliability JVM tests passed after the final evidence changes.
- Full JVM suite: 54 passed / 8 failed / 62 total. The eight failures are the existing clean-baseline failures: one JVM setup test without initialized KoraApp, three TTS readout expectation failures, and four notification filter expectation failures.
- A generic connected instrumentation test had passed earlier, before the final Wi-Fi evidence guard. It was not rerun against the final build because the connected test runner had previously removed the installed package/data. Do not run connected instrumentation on the user's phone.
- Final `assembleDebug` and `assembleRelease` passed. Release APK is unsigned.
- Updated Debug APK was installed in place with `adb install -r` only after confirming the package was installed. The same MCP token worked after update, confirming Kora app data/settings survived. No uninstall occurred in this validation pass.
- This follow-up update also used only in-place `adb install -r`; MCP initialized with the same configured token and live Clock regression calls used the new code.
- `git diff --check` passed; Git printed only line-ending conversion notices.

## Device setup incident and current state

Earlier in this effort, `connectedDebugAndroidTest` caused Android's test runner to remove the installed `com.example.kora` package and the user had to restore configuration. In the latest pass the user restored the API key/permissions; MCP was enabled in-app and the new APK was applied using `adb install -r`. The token remained valid, proving app data/settings survived. No uninstall or connected instrumentation was performed in the latest pass. Keep avoiding connected instrumentation on this phone.

## Remaining limits

No broad cross-app action matrix, Bengali OCR, permission revocation, app crash recovery, or irreversible action completion was validated. Current visual-only switch states without a tied accessibility `checked` value correctly remain UNVERIFIED. Repeated-step planning/recovery and the Wi-Fi SystemUI semantic mismatch remain known defects. The app has not earned a 10/10 real-world certification.
