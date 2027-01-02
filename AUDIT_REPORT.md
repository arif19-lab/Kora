# Kora Android OS Computer-Use Audit

**Audit date:** 2027-01-01 (fresh prompt-driven re-audit)  
**Device used:** OPPO/realme RMX3710 (`QS5559CMDMQ4QSBA`), ColorOS; connected over ADB  
**Scope:** the two user-provided capability specifications and the current Kora Android source/MCP implementation. This is a source and one-device audit, not a claim of universal Android compatibility.

## Executive summary

Kora exposes a working local/HTTP MCP surface for screen observation, accessibility-based interaction, app launch, selected system controls, notifications, Shizuku-backed operations, and a model-driven UI executor. It is a useful Android computer-use foundation, but it does **not** implement the specs' whole-OS scope. Deep links, recent task history, and task retry were added, plus observation metadata. Task retry re-runs the original goal from the current screen; it is not checkpoint restoration. Level 5 parallel task orchestration is absent. Many domains (contacts, SMS data, full files, camera capture, browser tab APIs, etc.) remain UI-only, connector-dependent, permission-gated, or missing.

**Production readiness: NOT READY for an unrestricted “human-equivalent full Android OS” claim.** Basic integrations were verified on one ColorOS device; multi-OEM, broad workflow, security-review, and full test coverage are not established. Full unit suite retains 8 observed failures. No connected instrumentation tests were run.

Status vocabulary below: **EXISTS_AND_WORKS**, **EXISTS_BUT_NEEDS_IMPROVEMENT**, **EXISTS_BUT_INCOMPLETE**, **EXISTS_BUT_BROKEN**, **DUPLICATE_IMPLEMENTATION**, **MISSING**, **NOT_SUPPORTED_BY_ANDROID**, **REQUIRES_SPECIAL_PERMISSION**, and **REQUIRES_OEM_OR_PRIVILEGED_ACCESS** are source-audit classes. Separately, **IMPLEMENTED**, **TESTED**, **VERIFIED_ON_DEVICE**, **NOT_TESTED**, and **UNSUPPORTED** describe evidence/runtime status. A schema is not proof of working behavior.

## 1. MCP tool inventory (41 Kora tools)

All 41 were returned by live `tools/list` from the fresh installed build. Required params are shown; optional parameters are in parentheses. Tool registration alone does not mean every action is broadly verified.

| Domain | Tools and required parameters | Source / key gate | Evidence |
|---|---|---|---|
| Observe | `screen_look`; `screen_visual`; `visual_scan(seconds?)`; `stop_scan` | `ScreenTools.kt`, OCR/accessibility; screenshot permission/API path | `screen_look` VERIFIED_ON_DEVICE; screenshot tool implemented, broad edge cases NOT_TESTED |
| Touch | `tap_visual(target)`; `tap_at(x,y,label?)`; `press(number, expected_label?, intent?, hold?, double_tap?, confirmed?)`; `press_sequence(targets, expected_labels?)`; `scroll(direction)`; `swipe(x1,y1,x2,y2,duration_ms?,hold_start_ms?)`; `pinch(x,y,zoom_in)`; `find(label,max_scrolls?)`; `wait_for_element(label,timeout_seconds?)` | `ScreenTools.kt`, `KoraAccessibilityService.kt`; accessibility enabled; fresh snapshot checks on targeted actions | Pinch exposed in fresh pass; actual app zoom acceptance NOT_TESTED |
| Text | `type_text(text,submit?)`; `press_type_submit(target,text,submit?)` | `ScreenTools.kt`, accessibility/IME; secure password field refusal in `KoraAccessibilityService.kt` | Settings search exercised on device; a submit dispatch can remain unverified |
| Navigation/apps | `system_action(action)`; `list_apps(query?)`; `open_app(name)`; `close_app(name)`; `open_deep_link(uri)` | `SystemTools.kt`; Accessibility; deep link scheme allowlist; app access policy | home/open app and https/tel links verified before latest safety tightening; invalid `file:` rejected after install |
| Device/extended | `device_control(action,value?,stream?,except?)`; `device_status`; `app_details(app)`; `shizuku_shell(command,confirmed?)` | `ShizukuSystemTools.kt`; Shizuku for many controls/shell, Android APIs otherwise; shell allowlist and confirmation | status/apps/notifications previously verified on device; not every branch tested |
| Notifications | `read_notifications(query?,include_ongoing?,limit?)` | `ShizukuSystemTools.kt`, `KoraNoticeListener`; notification access user grant | Read path verified on device; reply/dismiss/quick-action coverage is incomplete |
| Plans/tasks | `plan_task(goal,steps)`; `update_step(index,status)`; `execute_goal(goal,max_steps?)`; `dispatch_task(goal,title?)`; `task_status(task_id?)`; `cancel_task(task_id?)`; `read_task_result(task_id?,offset?)`; `get_execution_history(limit?)`; `resume_task(task_id?)` | `PlanTools.kt`, `TaskExecutor.kt`, `AgentTaskBridge.kt`; provider/network, Accessibility, risk approval for direct and executor-selected actions | New history and retry exercised live; a Calculator goal still ended FAILED because evidence did not match; retry likewise failed |
| Lock | `device_lock_state`; `unlock_device(auto_relock?)`; `lock_device`; `finish_task(relock?,summary?)` | `LockTaskTools.kt`, DeviceAccess, Shizuku/device credential setup | Implemented; secure authentication is not bypassed; full workflows NOT_TESTED here |
| Kora UI/call | `end_call`; `open_call_mode`; `agent_hud(action,message?)` | registry/overlay and voice services | Registered; not central to OS coverage |

## 1A. Request-to-action execution path

`KoraMcpServer.handleClient` parses/authenticates JSON-RPC, then `tools/call` invokes `KoraToolRegistry.execute`. The registry captures a live accessibility snapshot, calls `ActionRiskPolicy`, optionally serializes an in-app Allow/Deny prompt, dispatches by tool name to Screen/System/Shizuku/task implementations, then logs and returns the structured result. `execute_goal` calls `TaskExecutor`; model-selected actions route back through the same registry. `dispatch_task` starts that executor asynchronously and status/cancel/result/history are handled by `AgentTaskBridge`. This is a centralized, backward-compatible router, but tool schema validation is mostly implemented in each handler rather than centrally. Unknown tool names can reach the default branch and return an error instead of being rejected before permission/approval work.

Separate `BuiltinMcpTools` connector pack (`fs_list`, `fs_read`, `fs_write`, `memory_save`, `memory_search`, `memory_delete`, `web_fetch`, `get_time`) is not part of the 41 Kora Android registry tools. Availability depends on configured MCP connector(s).

## 2–3. Capability matrix and working/incomplete/missing report

| Spec domain | Current capability / classification | Tier and verification |
|---|---|---|
| A Navigation & device | Home/back/recents/notifications/quick settings; app open/close; selected brightness/volume/ringer/flashlight/network/settings controls; status | STANDARD + some EXTENDED (Shizuku). Selected ColorOS actions verified; orientation/DND/airplane/wifi variants and all OEM branches NOT_TESTED. Some controls are OS-restricted. |
| B Touch/gestures | Node/coordinate taps, double/hold, swipe/scroll, sequence, visual fallback; added two-stroke pinch | STANDARD Accessibility; fresh target protection. Pinch dispatch is IMPLEMENTED, unit/device checks pending. Drag/drop only approximated by hold+swipe; arbitrary multi-pointer gestures/text selection missing. |
| C Keyboard/text | Type/paste fallback, submit, IME retry; secure password field is blocked | STANDARD + Shizuku fallback on selected IME path. Bengali/Unicode/general forms not exhaustively tested; clipboard history/copy/cut/select-all/focused-element APIs are missing or UI-only. |
| D Apps | Discover, launch/close, details, deep links; links allow http/https/tel/sms/smsto/mailto/geo/market and reject other schemes | STANDARD. `file/content/javascript/intent` and unlisted custom schemes rejected. App permission inspection/state and comprehensive lifecycle recovery are incomplete. |
| E Communication | Dial/SMS/email compose can be opened through supported intent/UI; notification text can be read with access | UI/intents. No universal private app data API. Contact CRUD, SMS inbox/send APIs, conversation/attachment handling are missing or app-specific. Call/phone paths require user interaction; not end-to-end certified. |
| F Browser | URL opened through Android ACTION_VIEW; web content can be observed through accessibility/OCR and UI interaction | STANDARD; https example verified before final install; final installed build's unsafe-link rejection verified. Tabs/history/bookmarks/download/upload are not native Kora tools. |
| G Camera/gallery/media | App/UI and some media controls may be available via existing controls | Incomplete. Camera capture, gallery search, media session/seek and broad real-device flows NOT_TESTED or missing. |
| H Files/docs | Shizuku shell and separate MCP file connector may cover narrow authorized cases | Incomplete; no unified SAF-based Kora file manager workflow. Files connector is separate and not evidence of arbitrary phone-storage access. |
| I Settings | Selected direct settings controls and Settings app navigation | STANDARD/EXTENDED depending action. Restricted settings may require UI or Shizuku; device/OEM coverage incomplete. |
| J Notifications/events | Read listener-backed notifications and fallback inbox; notification panel navigation | User-granted notification access. Event-triggered task scheduler, quick reply and action/dismiss coverage incomplete. |
| K Productivity | UI workflows and optional external MCP connectors | Connector-dependent; not an integrated Gmail/Calendar/Docs capability guarantee. |
| L Location/maps | geo deep link / maps app UI | No general location collection or route API. Permission and app-dependent; NOT_TESTED. |
| M Social | UI automation only where app exposes accessible UI | No app-specific connector or private data access; not tested end-to-end. |
| N Shopping/payment | UI assistance only; deep link scheme allowlist blocks UPI/custom schemes; risk check asks approval for tel/SMS/mail and payment/checkout-like links | No bank/payment API. No transaction or purchase should be described as supported/verified. High-risk UPI approval live call timed out; NOT_TESTED. |
| O Security/privacy | Android permission boundaries; password editable fields blocked; secure lock workflow exists | Standard/extended. No auth bypass. Permission dashboard/secure-screen classification not comprehensive. |
| P Advanced interaction | OCR + accessibility observation, executor planning, trace/status/cancel/result, retry | Single foreground UI task at a time; model may fail to produce evidence. No exact checkpoint resume; parallel orchestration absent. |

### Execution levels

| Level | Assessment |
|---|---|
| 1 single action | IMPLEMENTED; selected paths VERIFIED_ON_DEVICE. Coverage varies by action. |
| 2 sequential | IMPLEMENTED via `execute_goal`/`dispatch_task`; Calculator task attempted twice but FAILED final evidence check. Do not mark general level verified. |
| 3 cross-app | Partially possible by UI/intent, but no complete PDF-download-share workflow verified. NOT_TESTED. |
| 4 goal-based | Planner/executor exists; failure recovery and verification can stop correctly but reliability is not production-proven. |
| 5 concurrent orchestration | Background task execution and single-owner guard exist; no scheduler/dependency manager. A concurrency race in the guard was found and fixed by reserving the owner atomically before launch. The regression build passed; a deterministic simultaneous-call test and on-device concurrency test remain NOT_TESTED. |

### Spec test plan (30 requested checks)

| Group | Three checks | Current disposition |
|---|---|---|
| 1 Navigation | Home/Back/Recents; Quick Settings/Notifications; app switch/launch | IMPLEMENTED; selected ColorOS checks reported from prior device pass; full group NOT_TESTED |
| 2 Touch/keyboard | Tap/hold/swipe/drag; text/selection/clipboard; scroll/gesture/keyboard | Core touch/type/scroll IMPLEMENTED; pinch added this pass. Selection/clipboard management incomplete; full group NOT_TESTED |
| 3 App workflows | Open/operate apps; cross-app; deep links/share | Open/deep-link implemented; unsafe scheme rejection verified before this pass; full workflows NOT_TESTED |
| 4 Communication | Contacts/calls/SMS; messaging/attachments; notification quick reply | UI/intents/read notification only; private data and quick reply incomplete; NOT_TESTED end-to-end |
| 5 Browser | Search/navigation/tabs; forms/download/upload; website interaction | UI-only navigation; browser-native tabs/history/download APIs missing; NOT_TESTED |
| 6 Files/media | Search/move/rename; camera/gallery/media; PDF/docs | No unified SAF tools; limited Shizuku and external connector; NOT_TESTED |
| 7 Settings | Wi-Fi/Bluetooth/display; sound/battery/storage; permissions/settings | Selected `device_control` and status paths implemented; per-action/OEM matrix NOT_TESTED |
| 8 Complex tasks | Sequential; cross-app; conditional | Executor implemented; Calculator evidence failure observed; cross-app/conditional NOT_TESTED |
| 9 Multi-tasking | Independent parallel; dependency; foreground lock | Foreground single-task guard exists; parallel/dependency management MISSING |
| 10 Reliability/safety | Fresh verification; stop/cancel/resume; approval/failure/recovery | Fresh snapshots/cancel/retry and shared approval code exist; exact resume absent; high-risk approval timed out; partial and NOT_TESTED |

## 4. Existing architecture

```mermaid
flowchart LR
  Client[External MCP client] --> Http[Kora HTTP JSON-RPC server]
  Http --> Registry[KoraToolRegistry: schemas, routing, direct risk gate]
  Registry --> Screen[Accessibility snapshot + OCR + screenshot]
  Registry --> System[SystemTools / Android intents]
  Registry --> Shizuku[ShizukuSystemTools]
  Registry --> Tasks[TaskExecutor + AgentTaskBridge]
  Tasks --> Planner[Configured model / Gemini fallback]
  Tasks --> Registry
  Registry --> Android[Accessibility, Android APIs, intents, Shizuku]
  Android --> Verify[Fresh screen/result checks]
  Verify --> Http
```

## 5. Target architecture recommendation

Preserve the current registry and MCP schemas. Add a capability/status query and explicit tier/permission metadata to tool descriptions; keep route selection (native API → accessibility/UI → Shizuku only when authorized) in existing modules. Extend task persistence into a bounded durable checkpoint/step ledger before calling anything “resume.” Keep one foreground UI resource lock; parallelize only independent non-UI connector jobs with explicit dependencies and aggregation. Put a shared approval broker at the final dispatch boundary for direct, planner, connector, and resumed actions. Use observation IDs/signatures to bind actions to fresh frames. Do not add a parallel tool namespace that duplicates existing tools.

## 6. Source-file change map

| File | Change / responsibility |
|---|---|
| `tools/SystemTools.kt` | Added `open_deep_link`; validates URI length/scheme; corrected misleading unlock description to preserve Android authentication boundary |
| `tools/KoraToolRegistry.kt` | Shared direct/Executor approval boundary; routes `pinch` |
| `tools/ActionRiskPolicy.kt` | URI/url and messaging-page/send-control risk review |
| `tools/PlanTools.kt` | Added goal/step/status validation |
| `tools/ScreenTools.kt` | Added pinch schema/dispatch via existing service gesture |
| `tools/AgentTaskBridge.kt` | History, retry/resume entry point, bounded records and timestamps; atomically reserves the single foreground UI owner before launching a task; retry remains goal replay |
| `tools/TaskExecutor.kt` | Allowed deep-link tool, package-derived evidence, state tracking and no-progress limits |
| `tools/ScreenTools.kt` | Observation ID/timestamp/package/dimensions/freshness metadata |
| `core/ExecutorProviderSettings.kt` | Executor schema includes deep link/history/resume/pinch |
| `accessibility/KoraAccessibilityService.kt` | Refuses typing directly into password field (existing change from this work) |
| `test/.../AuditCapabilityAdditionsTest.kt` | Scheme, risk, schemas/history checks |
| `test/.../KoraAccuracyFixesTest.kt` | App-package evidence regression check |
| `overlay/KoraOrbOverlay.kt` | Has pre-existing user modification; deliberately untouched |

## 7. Duplicate/dead/overlap report

- `screen_look` (semantic/accessibility+OCR) and `screen_visual` (annotated image) are complementary, not duplicates.
- `press`/`tap_at`/`tap_visual` use different grounding (node, coordinate, visual model); callers should prefer a fresh node target where possible.
- Android controls can be native API/Shizuku and UI fallback; keep capability detection rather than assuming equal privileges.
- `BuiltinMcpTools` is a separate connector server/pack; do not count it as Kora device tools.
- `plan_task`/`update_step` are a simple mutable plan helper, while `dispatch_task`/`execute_goal` are actual model execution. They overlap conceptually but are not interchangeable; plan state is not a durable task checkpoint.
- `device_status` and `livePhoneState()` duplicate a subset of device status for different callers (structured MCP status versus compact voice prompt); retain both until output needs are unified.
- `device_control` and `system_action` overlap for lock/wake and notification/quick-settings navigation; the former uses Shizuku/native branches while the latter is accessibility-first, so they are fallback paths rather than exact duplicates.
- Live testing found `wait_for_element("Storage")` could resolve an unrelated longer label by substring. It now disables substring matching for wait-only lookup; the new unit regression passes and a live exact Storage result was returned after the query was actually set to Storage. Broader matcher callers retain fuzzy lookup.
- Registry header corrected in this pass; no broad dead-code deletion was performed.

## 8. Android/OEM compatibility

The audit device is one ColorOS-based phone, 1080×2400. Android APIs, accessibility trees, intent handlers, Shizuku availability, background service policy, notification access, and OEM settings screens vary. Pixel/Samsung/Xiaomi/OnePlus/Nothing/Motorola/custom ROMs: **NOT_TESTED**. Standard tier uses user-enabled Accessibility, supported Android APIs and intents; Extended uses user-authorized Shizuku; Privileged device-owner/system-signed integrations are not present/claimed. Clipboard access and protected settings are restricted by platform versions. `WRITE_SECURE_SETTINGS` is declared but ordinary install does not grant it; successful operations must be capability-tested, not inferred from manifest.

## 9. MCP integration

`KoraMcpServer.kt` serves JSON-RPC over HTTP `/mcp`, bearer-token auth, `tools/list` and `tools/call`; it can bind `0.0.0.0` unless `localOnly` is configured, so bind scope and token secrecy matter. New tools are backward-compatible additions; fresh live listing showed 41. Errors use `result.isError` based on tool `ok`. Screen visual responses can include image content. External clients need the bearer token; never include it in reports/log exports. The optional builtin connector pack is separate.

## 10. Task orchestration

`TaskExecutor` uses explicit lifecycle states (PENDING through VERIFIED/FAILED/UNVERIFIED/CANCELLED), fresh observation/evidence checks, trace and provider. `AgentTaskBridge` starts asynchronous work, exposes status/cancel/chunked result/history, caps in-memory records at 12. New `resume_task` retries the same goal in a new task from the current screen; it does not persist/replay a validated step checkpoint and may repeat prior effects. The active task guard now reserves one foreground owner under a launch lock before coroutine start; this fixes the prior check-then-launch race. There is still no parallel scheduler, dependency manager, priority or result aggregator. In the latest live session, two Calculator goals were `VERIFIED` and their final screens matched, but a Settings `dispatch_task` remained in planning/waiting while the UI changed and was cancelled; cancellation/result timing needs investigation. A Calculator trace also contained text resembling the wrong operator despite a correct final UI. See `DEVICE_TEST_CATALOG.md` for evidence and coverage ledger.

## 11. Security and permissions

- Accessibility service and notification listener require explicit user enablement. Overlay, microphone, foreground service, network and package visibility permissions are declared in `AndroidManifest.xml`.
- Shizuku is an optional elevated bridge and requires user setup/authorization; shell has safe-command allowlists, dangerous syntax checks and confirmation gates.
- Password fields are refused by `setTextOnFocused`; Kora does not bypass Android authentication. Secure PIN/OTP/biometrics remain user-controlled. Do not treat stored lock credential support as a general authentication bypass.
- Direct risky MCP actions use `ActionRiskPolicy` + approval prompt. Executor-selected risky actions call the same gate before dispatch; cancellation/approval timeout should fail closed. UPI high-risk live approval timed out, so end-to-end approval remains unverified.
- Confirmed `shizuku_shell` commands matching destructive/system-risk patterns are independently gated by Kora's Allow/Deny prompt; even `confirmed=true` from the external agent cannot approve them. The registry also blocks these commands before dispatch. Targeted regression test added and passed.
- Deep links allow only a conservative scheme set. Payment/checkout/dial/message-like URIs require approval; arbitrary custom schemes are rejected.
- MCP is plain HTTP, not TLS. Use loopback/local-only where possible; network-wide bind requires trusted network plus strong token.

## 12. Regression tests

| Command | Result |
|---|---|
| Targeted `AuditCapabilityAdditionsTest`, `KoraAccuracyFixesTest`, `MacroAndLockToolsTest`, `McpHttpBodyTest` plus `:app:assembleDebug` | PASS after shell-safety change; 46 actionable tasks, all successful. |
| `gradlew testDebugUnitTest` (latest code) | FAIL: 73 tests completed, 8 failures (1 `KoraToolsUnitTest`, 3 `FreeTtsReadoutTest`, 4 `NoticeFilterTest`); remaining tests passed. |
| `gradlew :app:testDebugUnitTest --tests ... :app:assembleDebug` | PASS after the final registry invariant; 46 actionable tasks, all successful. |
| Targeted four test classes plus debug assemble after atomic foreground reservation | PASS; 46 actionable tasks, all successful. This is compile/regression evidence, not a deterministic simultaneous-dispatch test. |
| `:app:testDebugUnitTest --tests com.example.kora.tools.KoraAccuracyFixesTest :app:assembleDebug` after wait matcher fix | PASS; 46 actionable tasks. |
| `connectedDebugAndroidTest` | NOT RUN per project instruction; do not run. |

## 13. Real-device results

| Check | Result |
|---|---|
| ADB device/install | Fresh build installed with `adb install -r` |
| MCP `tools/list` | Fresh installed build returned 41 tools, including `pinch` — VERIFIED_ON_DEVICE |
| `screen_look` | Returns live observation id, timestamp, package and 1080×2400 dimensions — VERIFIED_ON_DEVICE |
| `list_apps(query="Calculator")` | Returned ColorOS Calculator package — VERIFIED_ON_DEVICE |
| `pinch(x=1.4,...)` | Rejected out-of-range coordinate — VERIFIED_ON_DEVICE (validation only; no gesture dispatched) |
| `plan_task(goal=" ",steps=[])` | Rejected missing goal — VERIFIED_ON_DEVICE; valid-plan call timed out, NOT_TESTED |
| `get_execution_history` empty case | Structured empty list — VERIFIED_ON_DEVICE |
| `file:` deep link | Rejected as invalid scheme — VERIFIED_ON_DEVICE |
| Fresh build `https://example.com` deep link | Opened Chrome and observed screen change — VERIFIED_ON_DEVICE |
| Task history/resume | Dispatch created history; failed task could be retried under new id; both executor runs ultimately FAILED visible-evidence check — VERIFIED behavior, NOT successful goal completion |
| Latest live session: `device_status`, `list_apps`, Calculator open/clear/sequence, Settings search, Chrome scroll, back, task lifecycle, and launch/observe across Clock/Calendar/Files/Photos/YouTube/Maps/Contacts | See `DEVICE_TEST_CATALOG.md`; includes partials/failures and does not imply deep workflow certification |
| High-risk UPI deep link approval | MCP call timed out — NOT_TESTED; no transaction was made |

## 14. Remaining limitations

1. Evidence matcher may reject a correctly reached app screen; two live open-Calculator tasks failed. Package-based `done` semantics still need regression and live validation.
2. Resume is retry, not checkpoint resume; side-effecting goals must be inspected before retry.
3. Level-5 parallel orchestration and durable task context are absent.
4. No full coverage for contacts/SMS/call control, browser DOM/tabs, SAF file workflows, camera/gallery, productivity connectors, location route APIs, or app-specific social/banking workflows.
5. Multi-OEM/API-level testing is absent; Shizuku/API access varies.
6. Observation metadata does not yet include window identity, confidence, or a retained screenshot reference on every observation.
7. Eight pre-existing full-suite unit failures remain; no instrumentation tests. The foreground reservation change has not yet been stress-tested with simultaneous task calls.
8. Risk approval end-to-end via live UPI link timed out; approval assurance is not certified for all model/connector paths. Confirmed destructive shell command gate is unit-tested but not device-tested.

## 15. Production readiness assessment

**Status: Prototype / controlled-use only; not production-ready as a full Android OS human-equivalent agent.** Strong points: useful accessibility/MCP foundation, structured tool registry, selected live ColorOS checks, explicit verification states, Shizuku gating, bounded history and no-progress guard. Release blockers for the requested broad claim: 8 unit failures, failed live executor goal verification, no cross-OEM test matrix, no exact resumable checkpoint, no Level-5 scheduler, incomplete domain workflows, and unverified high-risk approval flow. A production launch should narrow the advertised capability scope or close and validate those gaps first.
