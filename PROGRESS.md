# FinalsLR Progress

## Current status

**Phase:** Tasks 1–10 + `LineRangersAutoBot` + `PassiveTermsWatcher` (auto-check & auto-accept Terms of Use while overlay active, even when Bot OFF), Option-B smart non-flicker overlay, persistent root shell, Trident + Cocos session cleanup with stop/post-swap settle delays, anti-rate-limit pacing, Rust Update Server (`server/`), and Android Hybrid OTA Client (`v0.2.2`) complete & installed on `begonia` (`gyhmzldqo7huh6hu`)
**Implementation:** Full app pipeline + Rust OTA update server implemented (`server/` with `axum`/`tokio`/`sha2`, dynamic `/manifest.json`, `/bot-config.json`, `/templates/*`, `/apk/latest.apk` synced at `0.2.2` / `packVersion 3`, optional Bearer auth; Android `TermsOfUseDetector`, `PassiveTermsWatcher`, `QueryFocusedWindow` + `OverlayVisibilityGate` re-entrant `forceHide`, `InputController` display-aware swipe, `RootGameProcessController` `postStopSettleMs`, `RootCommand` `.cocos.bak` + 6-key `Cocos2dxPrefsFile.xml` cleanup, `LineRangersAutoBot` Terms + `postSwapLaunchDelayMs`, `OverlayController` **Pakai** settle delay, `FloatingOverlayService` background watcher, `MinimalJson`, `UpdateUrlValidator`, `RemoteBotConfigStore`, `UpdateSettingsStore`, `HybridOtaUpdater`, hot-reload providers, `InstallApkUpdate` via `pm install -r`, and Setup OTA UI)
**Device modifications:** Installed `app-debug.apk` (`com.finals.lr`) on Redmi Note 8 Pro (`begonia`, `gyhmzldqo7huh6hu`); no game or root configuration modified
**Design:** "Verdant Overlay" design system (`docs/design/`) approved; dark-gradient-green
tokens, three overlay densities, 18-state→7-phase mapping, and the Brown mascot are
being integrated onto this overlay per `docs/design/07-integrasi.md`
**Root changes:** None performed; existing Magisk root was only verified
**Toolchain:** JDK 21, Android Studio 2026.2.2.11, SDK Platform 35, Build-Tools
35.0.0, Platform-Tools, and Gradle 8.9 are installed. Gradle Wrapper is
generated in the project.

## Completed

- Confirmed project location: `C:\Bots\FinalsLR`
- Confirmed the project directory was empty before documentation setup.
- Scanned the connected Android device non-destructively.
- Confirmed ADB connectivity.
- Identified device as Redmi Note 8 Pro, Android 13.
- Identified active display profile as `1080x1920`.
- Identified game package as `com.linecorp.LGRGS`.
- Identified game version `12.4.4` (version code `201244`) and data directory
  `/data/user/0/com.linecorp.LGRGS`.
- Identified launcher activity `com.linecorp.LGRGS/.LineRangersAdr`; scanned
  app UID is `10177` and must be discovered at runtime, not hardcoded.
- Located the active profile file by filename and metadata only:
  `/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml`.
  Its contents were not read or copied.
- Confirmed root access through Magisk:
  `su -c id` returned `uid=0(root)`.
- Agreed on native Android APK direction.
- Agreed that “reroll” means switching prepared profile files, not creating
  accounts.
- Defined the floating overlay requirements.
- Created `AGENTS.md`.
- Created `SPEC.md`.
- Created `docs/superpowers/plans/2026-12-06-finals-lr-implementation.md`.
- Self-reviewed the implementation plan: 12 tasks and 67 executable checklist
  steps.
- Confirmed the local profile source folder exists at
  `C:\Bots\FinalsLR\account`.
- Added `account/` and other sensitive local data paths to `.gitignore`.
- Installed and verified Android SDK Platform 35 and Build-Tools 35.0.0.
- Installed official Android command-line tools after verifying the published
  SHA-1 checksum.
- Created the minimal Android Gradle/Kotlin scaffold and smoke test.
- Generated the Gradle 8.9 wrapper.
- Smoke test passed with package contract `com.finals.lr`.
- Debug APK built at `app/build/outputs/apk/debug/app-debug.apk`.
- Added validated profile/domain models and a state machine that rejects skipped
  safety states and requires root verification to be the initial state.
- Unit tests cover profile ID/hash validation, state order, failure handling,
  and the complete planned state sequence.
- Added Room profile/run/result/template entities, DAOs, schema export, and a
  unique daily completion key `(profileId, localDate, taskType)`.
- Added a run ledger that is idempotent, preserves successful completion
  records, and permits retry after failure.
- RunLedger unit tests passed; in-memory Room instrumentation passed on Android
  device `SM-P615N - 12`; full `test` and `assembleDebug` passed.
- Added a typed Magisk root gateway with allowlisted game commands, validated
  paths/coordinates, timeout bounds, and sanitized process failures.
- Root security unit tests passed. Instrumentation ran on `SM-P615N - 12`;
  actual root check was skipped because it is not the authorized Redmi target.
- Added Android Keystore AES-GCM profile storage, SHA-256 manifests, streaming
  import for Android document-picker content, fixed game-data location
  validation, and a persistent swap journal.
- Safe switch engine tests cover stopped-game requirement, hash verification,
  rollback on failure/cancellation, retry recovery, and failure injection.
- Full unit suite and debug APK build passed after Task 5.
- Added typed process control, bounded stop polling, root-backed input,
  app-specific screenshot capture, and a supported-display guard for `1080x1920`.
- Fake-adapter unit tests, `compileDebugAndroidTestKotlin`, full unit/build
  verification, and connected instrumentation passed on `SM-P615N - 12`.
- Synthetic screenshot instrumentation passed; tests requiring the authorized
  `begonia` skipped on the Samsung. No game stop/start or game-file action ran.
- Added profile-scoped template storage/recording, confidence-gated tap decisions,
  OpenCV exact/scaled image matching, and bundled ML Kit OCR with explicit
  ambiguous/empty/failure results.
- Synthetic OpenCV tests cover exact, scaled, missing, unrelated, and mismatched
  display-profile cases. OCR ambiguity and configurable confidence contracts
  have JVM tests.
- Focused instrumentation and full `test assembleDebug` passed after Task 7;
  no real game screenshots or inputs were used.
- Added a single-profile runner with preflight checks, ordered state transitions,
  per-task idempotency, template-gated taps, OCR confirmation, timeouts/retries,
  typed failure events, and cancellation recovery.
- Failure-path JVM tests cover root denial, missing templates, ambiguous OCR,
  slow matcher timeout, game crash, rollback recovery, and cancellation. Full
  `test assembleDebug` passed after Task 8.
- Completed Task 9 setup UI, encrypted document-picker profile import flow,
  `SafeDryRunSimulator`, `AppContainer` runtime wiring in `FinalsLRApplication`,
  `OverlayController`, and foreground `FloatingOverlayService` (fixing notification
  target to `SetupActivity`, unifying state/notification observation, and gating
  stop confirmation safely).
- Completed Task 10 multi-profile queue and daily scheduler: `ProfileQueue`
  (deterministic ordering, disabled/completed filtering, failed-profile retry
  eligibility), `ScheduleConfig`, `SharedPreferencesScheduleStore`,
  `AlarmManagerScheduleAlarm`, `DailyScheduler`, `TaskWorker`,
  `ScheduledTaskService`, `ScheduledRunReceiver`, and `stateMachineFactory`
  support in `DailyTaskRunner` for multi-profile sequential runs.
- Verified on `begonia` (`Redmi Note 8 Pro - 13`): fixed `DeviceDisplayProfile.from()`
  to read `WindowManager.maximumWindowMetrics` (`1080x1920` instead of usable
  `1080x1798`), fixed Android Toybox compatibility in `RootCommand` (`stat -c`
  + `chown`/`chmod`/`chcon` instead of unsupported `--reference`), and added
  `/data/data` path support in `GameDataLocator` / `RootedProfileSwapStore`.
- Added OCR/action polling (`homeWaitTimeoutMs`, `pollIntervalMs`) in
  `DailyTaskRunner`, diagnostic failure PNG persistence in `SafeRecoveryManager`,
  `FileTaskDefinitionStore`, profile/run-history management in `SetupActivity`,
  and in-app `CalibrationActivity` for template recording & task configuration.
- Added `README.md`, `docs/operations.md`, and `docs/device-calibration.md`.
- Verified with `gradlew.bat test lint assembleDebug assembleRelease --no-daemon`:
  **69/69** JVM unit tests across 20 suites passed (`0` failures, `0` skipped),
  `lint` passed with `0` errors, `app-debug.apk` and
  `app-release-unsigned.apk` built cleanly, and `app-debug.apk` was installed
  on `begonia` (`gyhmzldqo7huh6hu`). Earlier `connectedDebugAndroidTest` on
  `begonia` confirmed `AppDatabaseTest`, `OpenCvTemplateMatcherTest`,
  `OverlayServiceTest`, and synthetic `GameDeviceSmokeTest` pass, while
  `RootStatusCheckerTest` returned `Denied(COMMAND_FAILED)` pending manual
  Magisk Superuser grant for `com.finals.lr`.
- Scanned account-folder metadata only: 16 profile directories, each with
  `_LINE_COCOS_PREF_KEY.xml`, `info.txt`, and `team.png`; file contents were
  not read.
- Audited the existing presentation layer: no `res/` directory, no theme, no
  overlay service, and a single placeholder `TextView` — the UI layer is
  greenfield, not a consolidation problem.
- Wrote the "Verdant Overlay" dark-gradient-green design system under
  `docs/design/`: interface inventory and reference analysis, three-tier design
  tokens with measured WCAG contrast, nine component specifications, overlay UX
  with a 18-state-to-7-phase mapping, mascot specification, and a curated asset
  manifest.
- Curated 19 assets (±84 KB) from the 3,499-image inventory. Discovered that
  `u32-brown-body.png` is a parts atlas, not a flat sprite; sliced it into 14
  named parts plus `rig.json` so the mascot animates per limb.
- Built a self-contained interactive prototype at `docs/design/preview/index.html`
  (assets embedded as base64; opens offline) covering all three overlay
  densities, the safety gating, the capture-blackout behaviour, and the full
  mascot poke/drag reaction ladder.
- Rejected `color-text-tertiary` at 40% alpha after measuring 3.53:1 contrast;
  raised to 54% (5.34:1) to meet WCAG AA.
- Design system approved by the owner; implementation started.
- Added the resource foundation: `colors.xml` (three-tier tokens), `dimens.xml`,
  `strings.xml` (all UI text, nothing hardcoded in Kotlin), `themes.xml`, 24
  shape/gradient drawables, 14 vector control icons, and the 19 curated PNGs in
  `drawable-nodpi`.
- Added pure, JVM-tested overlay logic: `RunPhase` (18 states to 7 phases),
  `OverlayUiState` (safety gating lives in the state, not in the views),
  `OverlayStateReducer`, `OcclusionPolicy`, `CaptureGate`, `BrownRig`, and
  `MascotReaction`.
- Added the Android layer: `OverlayController` (four separate windows so the game
  keeps the rest of the screen), `OverlayService` (foreground service, specialUse
  type, secret-visibility notification), `BrownMascotView` (eight-part rig),
  `ProgressRingView`, `DragHandler`, `OverlayBus`, and a rewritten `MainActivity`
  setup screen with permission and display checks.
- Stop confirmation is rendered inline in the card rather than as a dialog, so it
  does not take focus from the game while the person decides.
- Manifest now declares `SYSTEM_ALERT_WINDOW`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_SPECIAL_USE`, and `POST_NOTIFICATIONS`.
- Fixed during self-review: `BrownMascotView` consumed ACTION_DOWN, which would
  have made the mascot undraggable; the mascot host is now a fixed-size window so
  a longer speech bubble cannot move him.
- Verification after Task 9: `test assembleDebug` passed. 84 unit tests, 0
  failures (35 new). No Kotlin warnings. Debug APK built.

## Current decisions

- Final product: native Android APK.
- Primary language: Kotlin.
- Runtime ADB dependency: none.
- Root access: Magisk `su`, granted per application.
- UI automation: screenshot/template matching first, OCR where needed.
- Initial target resolution: `1080x1920`.
- Persistence: Room/SQLite.
- Sensitive data: app-private storage and no raw-secret logging.
- Development workflow: Superpowers brainstorming → approved design →
  implementation plan → test-first implementation → verification.

## Next steps

1. Open **FinalsLR** on the connected Redmi Note 8 Pro (`begonia`) and grant
   **Magisk Superuser** access to `com.finals.lr` (plus overlay/notification/battery
   permissions), then re-run `connectedDebugAndroidTest` to verify
   `RootStatusCheckerTest` and `GameDeviceSmokeTest` pass on `begonia`.
2. Confirm the open decisions below (`info.txt`/`team.png` metadata handling,
   first-release task flow, schedule time/timezone, and max profiles per run).
3. Use **Kalibrasi template & alur tugas** (`CalibrationActivity`) on `begonia`
   to record `1080x1920` UI templates and save `TaskDefinition` flows, test
   dry-run, and test one authorized profile (Task 11).
4. After acceptance on device, sign release APK and mark `SPEC.md` as
   Implemented (Task 12).
5. Finish the design integration in `docs/design/07-integrasi.md` §6: swap the `UiKit`
   tokens, add the HUD density, wire `OcclusionPolicy` into `OverlayVisibilityGate`, and
   attach the Brown mascot window.
6. Decide whether to import `info.txt` and `team.png` as optional profile metadata.

## Not started

- The overlay has never been rendered on a device.
- `OverlayBus` has no producer: the overlay renders whatever state is submitted,
  and nothing submits yet. The HUD's primary button reports "runner belum
  terhubung" instead of pretending to start a run.
- Authorized-device process/display/root smoke test remains pending.
- No game file has been read, copied, or modified.
- No game data file has been read, copied, or modified.
- Vault and swap tests use dummy profiles/fake stores; no real profile has been
  imported or switched.
- No UI template has been captured.
- No automation action has been executed.
- No scheduler has been configured.
- No real profile has been used in testing.

## Open questions

- **Capture blackout (blocking for the overlay task):** `RootScreenCapture` uses
  root `screencap`, which records the whole framebuffer including our own
  overlay windows and the mascot. Decide between the occlusion-mask contract and
  the hide-and-settle contract described in `docs/design/04-overlay-ux.md` §6
  before the overlay ships; without it, template matching can fail or match on
  our own pixels.
- Should the mascot be enabled by default, or opt-in on first run?
- Confirm whether `info.txt` and `team.png` should be imported as profile
  metadata or left only in the source folder. No secret contents are needed.
- The current proposal is to import/copy profiles into protected app storage;
  confirm whether that matches the intended workflow.
- Which exact daily login, event, and mission steps belong in version one?
- How many profiles should one scheduled run process?
- What local time should the daily schedule use?

## Change log

### 2026-12-08

- Implemented the floating overlay foundation against the approved design system
  (resources, pure logic with tests, windows, service, mascot, setup screen).
- `test assembleDebug` passed; 84 unit tests, 0 failures.
- Added `local.properties` to this worktree so Gradle can find the SDK; it stays
  gitignored.
- Audited the presentation layer and recorded that it is greenfield.
- Added the "Verdant Overlay" design system under `docs/design/` (6 documents),
  19 curated assets, a mascot rig manifest, and a self-contained interactive
  prototype.
- Raised the capture-blackout contract as a blocking question for the overlay
  implementation task.
- No implementation code was written; no device, root state, or game data was
  touched.

### 2026-12-06

- Initialized project documentation.
- Recorded device and root verification results.
- Added initial technical specification and workflow rules.

### 2026-12-07

- Fixed floating overlay crash, added `VIBRATE` click/hold haptics, compacted floating layout, and switched floating bot control to single-button Option B (`Bot: OFF ↔ Bot: ON` sequential runner via `OverlayAction.ToggleBot`).
- Bundled 5 calibrated `1920x1080` LINE Rangers UI templates, implemented `LineRangersAutoBot` (title → popup dismissal → daily login → Gift Box claim), and filtered debug APK ABI to `arm64-v8a` (~44 MB).
- Implemented **"Upgrade Ngebut + Anti Rate-Limit"**:
  - `CaptureScreenRaw` + `RawScreencapDecoder` (raw `screencap` with auto-fallback to PNG) enabled in `AppContainer`.
  - `PersistentRootProcessRunner` (`su -t 0` persistent shell with UUID sentinels, subshell isolation for `set -eu`, timeout recovery, and broken-pipe reconnect).
  - `OpenCvTemplateMatcher` single-frame grayscale caching + zero-copy ROI scanning (`findInRegion`), preserving `0.75..1.25` scales for instrumentation.
  - Fixed `LineRangersAutoBot.isAcceptAllButtonActive` vivid-pixel detection (`isVividButtonPixel`) so active yellow `ACCEPT ALL` buttons are tapped properly while greyed/dimmed buttons close cleanly; added ROI queries, already-running profile skip, and fast `NETWORK_ERROR` retry-once/fail-fast detection.
  - Added `BotPacingConfig` (4s inter-profile delay, 20s every 10 accounts, +12s on `NETWORK_ERROR`, auto-halt after 3 consecutive `NETWORK_ERROR`s with `NETWORK_RATE_LIMITED`) across `OverlayController`, `FloatingOverlayService`, `TaskWorker`, and `AppContainer`.
- Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon`: **95/95** JVM unit tests across **24** suites passed (`0` failures, `0` skipped), `lint` passed with `0` errors, `compileDebugAndroidTestKotlin` compiled, and `app-debug.apk` (44 MB) installed via `adb install -r` onto `begonia` (`gyhmzldqo7huh6hu`).

### 2026-12-08

- Audited live `begonia` logs and `com.linecorp.LGRGS/shared_prefs/` after account-switch & overlay-flicker feedback:
  - **Fixed `su -t 0` process leak:** Implemented `AutoCloseable` on `MagiskRootShell` / `RootShell.kt` (`PersistentRootProcessRunner.close()`) and updated `SetupViewModel.loadStatus()` to reuse `container.rootStatusChecker` (eliminating repeated shell spawns and Magisk toast quota spam).
  - **Backup & clear stale Trident session cache on swap:** Updated `RootCommand` (`backupCommand`, `commitCommand`, `restoreCommand`) to back up `trident.preferences.xml` as `.trident.bak`, remove stale `trident.preferences.xml` + `.bak` after atomic profile swap commit without touching `Cocos2dxPrefsFile.xml` or `files/.res`, and restore `.trident.bak` symmetrically on rollback.
  - **Eliminated overlay flicker during bot screenshots:** Extended `OverlayVisibilityGate` with an `isObstructing` predicate and updated `FloatingOverlayService` to anchor top-left (`Gravity.TOP | Gravity.START`), auto-collapse to a compact Mini Pill in the top-left safe zone when `Bot: ON`, and skip screenshot hiding unless the user drags the panel over active controls.
- Added unit coverage in `PersistentRootShellTest`, `ProfileSwapRootCommandTest`, and `OverlayVisibilityGateTest`.
- Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon`: **99/99** JVM unit tests across **25** suites passed (`0` failures, `0` skipped), `lint` passed with `0` errors, `compileDebugAndroidTestKotlin` compiled, and `app-debug.apk` (44 MB) installed via `adb install -r` onto `begonia` (`gyhmzldqo7huh6hu`) with no leaked `su` processes running.
- Implemented **Rust Update Server + Android Hybrid OTA Client**:
  - Created Rust server in `server/` (`Cargo.toml`, `src/main.rs`, `README.md`, `releases/` seeded with `release.json`, `bot-config.json`, and 5 `1920x1080` PNG templates) serving `/health`, live-SHA-256 `/manifest.json`, `/bot-config.json`, `/templates/{display_profile}/{file_name}`, and streaming `/apk/latest.apk` with optional `FINALS_UPDATE_TOKEN` Bearer auth. `cargo test` passed (`4/4`) and `cargo build --release` built `finalslr-update-server.exe` (`1.45 MB`).
  - Added Android OTA client under `app/src/main/kotlin/com/finalslr/update/` (`MinimalJson`, `UpdateUrlValidator`, `RemoteBotConfigStore`, `UpdateSettingsStore`, `HybridOtaUpdater`), added `INTERNET` + `network_security_config.xml` + root `InstallApkUpdate` (`pm install -r`, 60s timeout), wired hot-reload config providers into `LineRangersAutoBot`, `OverlayController`, `TaskWorker`, and `AppContainer`, and added the **UPDATE DARI SERVER (OTA)** card/dialogs in `SetupActivity` + `SetupViewModel`.
- Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon`: **105/105** JVM unit tests across **26** suites passed (`0` failures, `0` skipped), `lint` passed with `0` errors, `compileDebugAndroidTestKotlin` compiled, and `app-debug.apk` (`44.08 MB`) installed via `adb install -r` onto `begonia` (`gyhmzldqo7huh6hu`).
- Implemented **Auto-Centang & Auto-Accept LINE GAME Terms of Use** (`v0.2.0` / `versionCode 2` / `packVersion 2`):
  - Added `TermsOfUseDetector` (`detectTermsOfUse`, `analyzeTermsOfUsePixels`, `isTermsTitleText`, `isAgreeButtonText`) calibrated from live `LINE GAME` Terms screenshot: verifies solid `#00B900` top header, light neutral page background, teal `Full Text >` pills (`#56C39C`), dynamic checkbox bounding boxes positioned above each pill with inner-50%-core checked-state classification, and solid green `Agree` button (distinguishing it from `Disagree` text).
  - Added display-dimension-aware `InputController.swipe(from, to, durationMs, displayWidth, displayHeight)` and `RootInputController` override backed by `InputSwipe`.
  - Integrated portrait Terms handling into `LineRangersAutoBot` (`waitForGameAndEnter` + `dismissPopupsUntilLobby`) using isolated OCR region verification (title band below header, header text excluding top-right `X`, padded `Agree` box), sequential tapping of unchecked checkboxes (`MAX_CHECKBOX_RETRIES = 2`), `Agree` tap once all checkboxes are ticked, bounded swipe-up fallback (`MAX_TERMS_SCROLLS = 2`), and action cap (`MAX_TERMS_ACTIONS = 16`, `TERMS_ACCEPT_TIMEOUT` / `TERMS_AGREE_NOT_FOUND`).
  - Added `autoAcceptTerms` and `termsCheckboxDelayMs` to `AutoBotConfig`, `RemoteBotConfigStore`, and `server/releases/bot-config.json`; bumped `app/build.gradle.kts` (`versionCode = 2`, `versionName = "0.2.0"`), updated `server/releases/release.json` (`packVersion = 2`, `apkVersionCode = 2`), and synced `server/releases/apk/latest.apk` (`43.97 MB`).
  - Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**115/115** JVM unit tests across **27** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), `cargo test` in `server/` (**4/4** passed), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Implemented **Surgical `Cocos2dxPrefsFile.xml` Session Cleanup + Stop/Post-Swap Settle Delays** (`v0.2.1` / `versionCode 3` / `packVersion 3`):
  - Extended `RootCommand` (`backupCommand`, `commitCommand`, `restoreCommand`) to back up `Cocos2dxPrefsFile.xml` as `.cocos.bak`, remove stale `.bak` backups (`_LINE_COCOS_PREF_KEY.xml.bak`, `trident.preferences.xml.bak`, `Cocos2dxPrefsFile.xml.bak`), and strip only the 6 stale identity/session keys (`LRTKEY`, `USER_GAME_ID`, `thirdPartyToken`, `thirdPartyRefreshToken`, `userType`, `PROFILE_CACHE_RESET_INTERVAL_KEY`) from `Cocos2dxPrefsFile.xml` with `</map>` validation and atomic `chown`/`chmod`/`chcon`/`mv` swap while preserving resource/language keys (`KEY_RESOURCE_STATUS`, `UDK_ANDROID_*`, `LANGUAGE_TYPE_SETTING_KEY`, `LAST_RESOLUTION_KEY`) and restoring `.cocos.bak` on rollback. Verified the exact `grep -vE` script read-only on `begonia` (`raw=171 filtered=165 has_end=1 has_res=1`).
  - Added `postStopSettleMs` (`600L` in `AppContainer`) on `RootGameProcessController.stop()` and configurable `postSwapLaunchDelayMs` (`1500L` default, `0..15000 ms` via `RemoteBotConfigStore` / `bot-config.json`) between `VERIFY_PROFILE` and `LAUNCH_GAME` in both `LineRangersAutoBot.run()` (**Bot: ON**) and `OverlayController.switchProfileOnly()` (**Pakai** via `OverlayDependencies.postSwapLaunchDelayMsProvider`).
  - Bumped `app/build.gradle.kts` (`versionCode = 3`, `versionName = "0.2.1"`), updated `server/releases/bot-config.json` & `server/releases/release.json` (`packVersion = 3`), synced `server/releases/apk/latest.apk` (`43.97 MB`), and added unit coverage in `ProfileSwapRootCommandTest`, `GameAdapterTest`, `OverlayControllerTest`, `LineRangersAutoBotTest`, and `HybridOtaUpdaterTest`.
  - Verified with `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**118/118** JVM unit tests across **27** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), `cargo test` in `server/` (**4/4** passed), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).
- Implemented **Passive Terms of Use Auto-Acceptor (Bot OFF support)** (`v0.2.2` / `versionCode 4`):
  - Added read-only `QueryFocusedWindow` (`dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' || true`) and `isTermsOfUseWindowFocused(...)` in `RootCommand.kt` so idle polling performs zero `screencap` calls when `LineGamePrivacyPolicyTermsActivity` is not focused.
  - Upgraded `OverlayVisibilityGate` with re-entrant `AtomicInteger` `hideDepth` and `forceHide = true` parameter, and updated `FloatingOverlayService.isInTopLeftSafeZone()` to return `false` in portrait mode so the overlay hides cleanly once during Terms handling and never blocks the `LINE GAME` header/checkboxes/Agree button while remaining flicker-free in landscape.
  - Extracted shared `isTermsOfUseVerifiedByOcr` in `TermsOfUseDetector.kt`, created `PassiveTermsWatcher.kt` (`runLoop()` / `acceptCurrentTermsSession()` with OCR verification, retry loading, sequential checkbox ticking, Agree tap, scroll fallback, busy pause, and failure cooldown), and wired `passiveTermsWatcherFactory` via `OverlayDependencies` + `AppContainer` into `FloatingOverlayService` (`Dispatchers.Default`, cancelled in `onDestroy()`).
  - Bumped `app/build.gradle.kts` (`versionCode = 4`, `versionName = "0.2.2"`), updated `server/releases/release.json` (`apkVersionCode = 4`, `packVersion = 3`), and synced `server/releases/apk/latest.apk` (`44 MB`).
  - Added unit coverage in `FakeRootShellTest`, `OverlayVisibilityGateTest`, and `PassiveTermsWatcherTest`; verified `cargo test` (`4/4` passed), `gradlew.bat testDebugUnitTest lint assembleDebug compileDebugAndroidTestKotlin --no-daemon` (**123/123** JVM unit tests across **28** suites passed with `0` failures, `0` errors, `0` skipped; `lint` `0` errors; `compileDebugAndroidTestKotlin` compiled), and `adb -s gyhmzldqo7huh6hu install -r app-debug.apk` (`Success`).

