# AGENTS.md — AutoDeck

## Project

AutoDeck is a standalone Android app derived from AutoBridge. It runs on the **phone**, connects to the Geely/Belgee head unit through CarbitLink / EasyConnection / QDLink — **USB cable only for now** — wireless connection UI is hidden/disabled (inherited wireless code remains dormant), and:

1. Emulates an Android Auto head-unit session against the phone's own Android Auto head-unit server (`127.0.0.1:5277`).
2. Shows an app launcher on the car display and launches arbitrary phone apps fullscreen through the Wi‑Fi ADB helper.
3. Falls back to normal Android Auto when Wi‑Fi ADB / car-apps setup is not ready.

Application ID: `dev.dzelenskiy.autodeck` (namespace remains `dev.caraalink` for now).
Current version defaults: `versionName = 0.2.0`, `versionCode = 6` (single source: `appVersionName`/`appVersionCode` in `gradle.properties`).

## Screen-off requirement

AutoDeck must keep working while the phone screen is off/locked: the USB session, background `AaSessionProbe` and app launcher live in `UsbLinkForegroundService` (foreground service + `PARTIAL_WAKE_LOCK`). Do not make production AA/launcher paths depend on a visible phone Activity. The known exception is restarting the AA server through Wi-Fi ADB UI automation, which needs an unlocked phone; MediaProjection mirroring also needs an unlocked phone to grant capture.

## Build / test

Use **JDK 21** — Kadb 1.3.0 is compiled with Java 21 class files and JDK 17 fails with `class file has wrong version 65.0, should be 61.0`.

```bash
./gradlew assembleDebug
./gradlew assembleRelease -x lintVitalAnalyzeRelease -x lintVitalRelease
./gradlew :app:testDebugUnitTest
```

`keystore.properties` and `local.properties` are local-only and gitignored.

## Key files

- `app/src/main/kotlin/dev/caraalink/link/CarSession.kt`
  - `onCaptureConfig`: the first car capture always starts `openAndroidAuto()` so the car shows the emulated Android Auto session (its UI and apps); the app launcher (`startDesktop()`) is an explicit mode reached from the car's status screen. `startDesktop()` onReady then starts `startAndroidAutoBackground()`.
  - `startAndroidAutoBackground()` starts `AaSessionProbe` without attaching the car display; `openAndroidAuto()` later calls `showAaSurface()` and attaches the video sink to the already-running session.
  - `startDesktop()` / `stopDesktop()` switch between app launcher and Android Auto. If AA is currently on screen, `startDesktop()` keeps its presentation up until `showDesktop` takes over so the background AA probe is not stopped by an intermediate STATUS mode.
- `app/src/main/kotlin/dev/caraalink/aa/AaSessionProbe.kt`
  - Android Auto head-unit protocol implementation.
  - Channel-open responses must be sent for every channel before metadata handling.
  - `stop()` during handshake waits for the encrypted channel and sends `ShutdownRequest`; closing mid-handshake wedges gearhead's head-unit server.
  - Preview uses `handshakeTimeoutMs = 2500`, `maxAttempts = 2`, `unlimitedReconnect = false` and auto-restarts a wedged AA server in `AaPreviewActivity`.
- `app/src/main/kotlin/dev/caraalink/aa/AaServiceDiscovery.kt`
  - Advertises head-unit config; Car Preview caps resolution at 1080p.
- `app/src/main/kotlin/dev/caraalink/desktop/`
  - Wi‑Fi ADB pairing (`DirectAdb`, `DirectAdbService`, `MdnsAdb`, `KadbBridge`), helper (`ShellMain`, `ShellDisplayService`, `HelperProvider`) and car launcher (`CarLauncherActivity`).
- `app/src/main/kotlin/dev/caraalink/video/`
  - `CarDisplay` owns the car virtual display/presentations and modes `STATUS`, `AA`, `MIRROR`, `DESKTOP`.
  - `CarStatusPresentation` shows the "Android Auto закрыт" screen (`CarScreen.CLOSED`) and the buttons «Открыть Android Auto», «Приложения авто», «Экран телефона».
- `app/src/main/kotlin/dev/caraalink/MainActivity.kt`
  - Cold-launch AA server check/restart via Wi‑Fi ADB.
- `app/src/main/java/dev/caraalink/desktop/KadbBridge.java`
  - Java wrapper around Kadb 1.3.0 (compiled with Kotlin 2.2).
- `app/src/main/java/kotlin/coroutines/jvm/internal/SpillingKt.java`
  - Compatibility shim needed because app compiles with Kotlin 1.9.24 while Kadb expects Kotlin 2.2 stdlib `SpillingKt`.

## Known pitfalls

- Do not probe `/127.0.0.1:5277` with a connect+close check; closing an AA connection mid-handshake can wedge gearhead's developer head-unit server. Use `isListening()` (bind probe) and the session probe itself.
- `AaSessionProbe` must send `CHANNEL_OPEN_RESPONSE` before handling `MEDIA_PLAYBACK` / `NAVIGATION` metadata.
- `AaPreviewActivity` holds `FLAG_KEEP_SCREEN_ON`; otherwise the phone's ~30s screen timeout ends the AA session and the reconnect can wedge the server.
- `DirectAdb.runShellCommand(context, command, { log })` — the log lambda is the 3rd positional argument, not trailing because `socketTimeoutMs` is last.
- When launching adb shell commands from background, remember AA settings is opened on top of the app; send `input keyevent 4` to return to the previous screen/app where appropriate.

## Subagents

The VoltAgent `awesome-claude-code-subagents` collection is installed locally for both agent runtimes:

- **OpenCode**: `~/.config/opencode/agents/*.md` — 172 converted agents, `mode: subagent`, OpenCode V2 frontmatter (`description`, `permissions` mapped from the original Claude `tools`). Model is intentionally omitted so subagents inherit the parent session model. OpenCode loads them globally; no restart is needed (`/reload` forces a full reload).
- **Claude Code**: `~/.claude/agents/*.md` — the original 173 files from the upstream repository.

Use them by asking the primary agent to run a compatible subagent, e.g. `code-reviewer`, `frontend-developer`, `backend-developer`, `ui-designer`, `debugger`, `test-automator`, `android-*`/`kotlin-*` specialists where present. Subagents can be launched in the background and in parallel: the primary agent keeps working on other tasks and receives each subagent's result when it finishes. Read-only/reviewer agents keep their original tool restrictions via OpenCode permissions.

**Project rule: ALWAYS use subagents for work — including small edits.** The primary agent is the coordinator, not the implementer: it talks to the user, plans, dispatches subagents, verifies their results against the code, and reports.
- **Any code change** — feature, bug fix, refactor, one-line fix, resource/string edit, release or diagnostic investigation — MUST be delegated to an implementation subagent (e.g. `kotlin-specialist` for Android/Kotlin, `debugger` for investigations, `test-automator` for tests) in the background/parallel. Do not edit production code or resources directly from the primary agent.
- **Any UX/design decision or screen redesign** MUST first go through `ui-designer` (or another design subagent); the primary agent must not invent UX on its own.
- **Any change/review/investigation** MUST also involve read-only subagents (`code-reviewer`, `security-auditor`, `debugger`, etc.) as appropriate, and the primary agent must check their findings against the code and report/apply fixes.
- If subagents are not available or a task cannot be delegated, say so explicitly before acting; never silently work alone.

## Conventions

- All user-facing strings are in `app/src/main/res/values*/strings.xml` (en, ru; Arabic language support was removed).
- Keep changes consistent with existing style; do not commit build outputs, APKs, logs, keystore files or local properties.
- Never commit without explicit permission in a task request.
- Release workflows use JDK 21 and publish under `d-zelenskiy/AutoDeck`; main release tags `v<version>`, alpha pre-releases `v<version>-alpha.<run_number>` from branch `alpha`.
