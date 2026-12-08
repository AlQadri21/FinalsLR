# FinalsLR Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build a native Android APK that safely switches prepared LINE Rangers
profiles, runs configured daily UI tasks, records results, and provides
floating controls on the rooted target device.

**Architecture:** Kotlin Android app with a typed Magisk-root gateway, an
application-private profile vault, Room persistence, a state-machine task
runner, OpenCV/OCR screen recognition, and a foreground floating-overlay
service. ADB is used only during development and device diagnostics; the
runtime APK uses `su` and Android APIs directly.

**Tech Stack:** JDK 21, Gradle 8.9, Android Gradle Plugin 8.7.3, Kotlin
2.0.21, compile/target SDK 35, min SDK 29, AndroidX, Room, Kotlin
coroutines, OpenCV Android SDK 4.10.0, on-device ML Kit text recognition,
Android Keystore, and JUnit.

**Spec:** `SPEC.md`

## Global Constraints

- Target device is a rooted Redmi Note 8 Pro running Android 13 with active
  display profile `1080x1920`.
- The game package is exactly `com.linecorp.LGRGS`.
- The final product is a native Android APK; ADB must not be required during
  normal runtime.
- Root access must be requested through Magisk and verified by effective UID
  `0`; a normal `adb shell` UID is not sufficient.
- Root operations must use typed, allowlisted commands; never execute raw user
  input as a shell command.
- `_LINE_COCOS_PREF_KEY.xml` is a credential/session artifact: never print,
  commit, upload, or include its contents in logs or screenshots.
- Use dummy profile fixtures before touching a real profile.
- Stop the game before swapping a profile and verify the resulting file hash.
- Missing template, ambiguous OCR, timeout, root denial, and hash mismatch must
  stop safely rather than cause blind input.
- No account creation, credential extraction, CAPTCHA/anti-cheat bypass, or
  unofficial/private API integration.
- Start with one profile and one recorded flow before enabling the
  multi-profile scheduler.
- Verified current profile file path:
  `/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml`.
  Revalidate existence and permissions at runtime; do not assume this path is
  unchanged after game updates.

## Review Focus

- **Root denial or command injection:** the app must fail closed and never turn
  profile names or paths into arbitrary shell code. Test in Task 4.
- **Crash during profile replacement:** the previous active file must be
  recoverable after every swap step. Test with injected failures in Task 5.
- **Duplicate daily execution:** the same profile/task/date must be idempotent
  and run at most once unless explicitly reset. Test in Task 10.
- **Template false positives or missing screens:** the runner must stop with a
  diagnostic instead of tapping an unrelated region. Test in Task 7 and Task 8.
- **Overlay/service lifecycle:** stopping, restarting, or losing the overlay
  must not leave a task running without a recoverable status. Test in Task 9.

---

## File Map

### Project and build files

- Create: `settings.gradle.kts` — Gradle project and repositories.
- Create: `build.gradle.kts` — root plugins and shared versions.
- Create: `gradle/libs.versions.toml` — pinned dependency catalog.
- Create: `app/build.gradle.kts` — Android application, build types, tests.
- Create: `app/proguard-rules.pro` — release keep rules.
- Create: `gradle.properties` — non-secret Gradle settings.
- Create: `.gitignore` — Android outputs, local files, signing keys, and
  profile fixtures containing secrets.
- Create: `gradlew`, `gradlew.bat`, `gradle/wrapper/*` — Gradle wrapper.

### Application source

- Create: `app/src/main/AndroidManifest.xml` — app, overlay, notification, and
  foreground-service declarations.
- Create: `app/src/main/kotlin/com/finalslr/FinalsLRApplication.kt` — app
  container and database initialization.
- Create: `app/src/main/kotlin/com/finalslr/domain/model/*` — immutable domain
  models and enums.
- Create: `app/src/main/kotlin/com/finalslr/domain/runner/*` — task state machine
  and runner contracts.
- Create: `app/src/main/kotlin/com/finalslr/data/db/*` — Room database,
  entities, DAOs, and migrations.
- Create: `app/src/main/kotlin/com/finalslr/data/vault/*` — profile import,
  hashing, encrypted storage, and manifests.
- Create: `app/src/main/kotlin/com/finalslr/platform/root/*` — typed root
  gateway, Magisk verification, and allowlisted commands.
- Create: `app/src/main/kotlin/com/finalslr/platform/game/*` — process,
  screenshot, input, and game-data location adapters.
- Create: `app/src/main/kotlin/com/finalslr/automation/template/*` — template
  models, repository, matcher, and recorder contracts.
- Create: `app/src/main/kotlin/com/finalslr/automation/ocr/*` — OCR interface
  and ML Kit adapter.
- Create: `app/src/main/kotlin/com/finalslr/automation/recovery/*` — failure
  handling, journals, and rollback coordination.
- Create: `app/src/main/kotlin/com/finalslr/ui/setup/*` — setup and profile
  screens.
- Create: `app/src/main/kotlin/com/finalslr/ui/overlay/*` — floating overlay
  service, controller, and state view.
- Create: `app/src/main/kotlin/com/finalslr/scheduler/*` — daily scheduler and
  profile queue.

### Tests and fixtures

- Create: `app/src/test/kotlin/com/finalslr/domain/*` — JVM domain/state tests.
- Create: `app/src/test/kotlin/com/finalslr/data/*` — vault/database tests.
- Create: `app/src/test/kotlin/com/finalslr/platform/*` — fake root/game
  adapter tests.
- Create: `app/src/test/kotlin/com/finalslr/automation/*` — matcher, OCR
  contract, and runner tests.
- Create: `app/src/androidTest/kotlin/com/finalslr/*` — device and service
  integration tests.
- Create: `fixtures/profiles/dummy-001/*` — non-secret dummy profile files.
- Create: `fixtures/screens/1080x1920/*` — synthetic or sanitized UI fixtures.
- Create: `templates/1080x1920/*` — recorded templates only after calibration;
  never store credentials or sensitive screenshots.

---

## Task 1: Prepare the Android Toolchain and Empty Project

**Files:**

- Create: all project and build files listed above.
- Modify: `PROGRESS.md` with toolchain and scaffold status.

**Interfaces:**

- Produces a buildable `:app` module with package `com.finals.lr`.
- Produces `./gradlew test` and `./gradlew assembleDebug` commands for later
  tasks.

- [ ] **Step 1: Install or verify prerequisites**

Install Android Studio or the command-line Android SDK, SDK Platform 35,
Build-Tools 35.0.0, Android SDK Platform-Tools, and accept licenses. Keep the
existing JDK 21. Do not install or modify the device root state.

- [ ] **Step 2: Initialize version control**

Run:

```powershell
git init C:\Bots\FinalsLR
```

Expected: a new repository is initialized without changing any existing
project files.

- [ ] **Step 3: Create the Gradle scaffold**

Create the settings, version catalog, root build, app build, manifest, and
minimal `FinalsLRApplication` files. Use the exact versions in the plan
header, `compileSdk = 35`, `targetSdk = 35`, `minSdk = 29`, and package
`com.finals.lr`.

- [ ] **Step 4: Add a smoke test**

Create `app/src/test/kotlin/com/finalslr/BuildSmokeTest.kt` asserting that the
test runtime can instantiate the application-independent module configuration.

- [ ] **Step 5: Verify the scaffold**

Run:

```powershell
.\gradlew.bat test
.\gradlew.bat assembleDebug
```

Expected: both commands exit 0 and produce `app/build/outputs/apk/debug/`.

- [ ] **Step 6: Commit**

```powershell
git add .
git commit -m "build: scaffold FinalsLR Android application"
```

## Task 2: Define Domain Models and the Automation State Machine

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/domain/model/ProfileId.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/model/Profile.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/model/TaskType.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/model/AutomationState.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/model/RunResult.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/model/ScreenPoint.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/runner/TaskCommand.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/runner/TaskStateMachine.kt`
- Test: `app/src/test/kotlin/com/finalslr/domain/TaskStateMachineTest.kt`
- Test: `app/src/test/kotlin/com/finalslr/domain/ProfileModelTest.kt`

**Interfaces:**

- `data class ProfileId(val value: String)`
- `data class Profile(val id: ProfileId, val displayName: String, val fileHash: String, val enabled: Boolean)`
- `data class ScreenPoint(val x: Int, val y: Int)`
- `enum class AutomationState`
- `sealed interface TaskCommand`
- `class TaskStateMachine(initial: AutomationState = CHECK_ROOT)`
- `fun transition(command: TaskCommand): TransitionResult`

- [x] **Step 1: Write failing model tests**

Test profile ID validation, stable profile equality, valid state transitions,
and rejection of transitions that skip required safety states.

- [x] **Step 2: Run the focused tests**

Run:

```powershell
.\gradlew.bat testDebugUnitTest --tests "*TaskStateMachineTest" --tests "*ProfileModelTest"
```

Expected: FAIL because the domain classes do not exist.

- [x] **Step 3: Implement the models and transition table**

Use the state order in `SPEC.md`. A transition result must include the new
state or a typed rejection reason; it must never silently skip a failure.

- [x] **Step 4: Run the focused tests**

Expected: all model and transition tests PASS.

- [x] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/domain app/src/test/kotlin/com/finalslr/domain
git commit -m "feat: define automation domain and state machine"
```

## Task 3: Add Room Persistence and Daily Idempotency

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/data/db/ProfileEntity.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/TaskRunEntity.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/TaskResultEntity.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/TemplateEntity.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/ProfileDao.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/TaskRunDao.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/AppDatabase.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/db/RunLedger.kt`
- Test: `app/src/test/kotlin/com/finalslr/data/RunLedgerTest.kt`
- Test: `app/src/androidTest/kotlin/com/finalslr/data/AppDatabaseTest.kt`

**Interfaces:**

- `interface RunLedger`
- `suspend fun isComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType): Boolean`
- `suspend fun markComplete(profileId: ProfileId, localDate: LocalDate, taskType: TaskType, result: RunResult): Unit`
- `suspend fun recordFailure(profileId: ProfileId, localDate: LocalDate, taskType: TaskType, state: AutomationState, errorCode: String): Unit`

- [x] **Step 1: Write failing idempotency tests**

Assert that the first successful `(profileId, localDate, taskType)` can be
marked complete, a second mark is idempotent, and a failed run does not count
as complete.

- [x] **Step 2: Run tests to verify failure**

Expected: FAIL because the database and ledger are not implemented.

- [x] **Step 3: Implement Room entities, DAOs, and ledger**

Add a unique database index over `profileId`, local date, and task type.
Persist timestamps in UTC and derive the completion date using the configured
device timezone.

- [x] **Step 4: Run JVM and instrumented database tests**

Run:

```powershell
.\gradlew.bat testDebugUnitTest --tests "*RunLedgerTest"
.\gradlew.bat connectedDebugAndroidTest
```

Expected: PASS with no duplicate completion rows.

- [x] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/data/db app/src/test app/src/androidTest
git commit -m "feat: persist profiles and idempotent task runs"
```

## Task 4: Implement the Typed Magisk Root Gateway

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/platform/root/RootShell.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/root/RootCommand.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/root/RootResult.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/root/MagiskRootShell.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/root/RootStatusChecker.kt`
- Test: `app/src/test/kotlin/com/finalslr/platform/root/FakeRootShellTest.kt`
- Test: `app/src/androidTest/kotlin/com/finalslr/platform/root/RootStatusCheckerTest.kt`

**Interfaces:**

- `interface RootShell { suspend fun execute(command: RootCommand): RootResult }`
- `sealed interface RootCommand`
- `object CheckEffectiveUid : RootCommand`
- `data class ForceStop(val packageName: String) : RootCommand`
- `data class LaunchPackage(val packageName: String) : RootCommand`
- `data class CaptureScreen(val outputPath: String) : RootCommand`
- `data class InputTap(val point: ScreenPoint) : RootCommand`
- `data class InputSwipe(val from: ScreenPoint, val to: ScreenPoint, val durationMs: Long) : RootCommand`
- `class RootStatusChecker(private val shell: RootShell)`

- [x] **Step 1: Write failing security tests**

Test that:

- `uid=0(root)` is accepted.
- `uid=2000(shell)` is rejected for privileged operations.
- Invalid package names and paths cannot become arbitrary command text.
- Unsupported commands are rejected before reaching `su`.

- [x] **Step 2: Run tests to verify failure**

Expected: FAIL because the gateway does not exist.

- [x] **Step 3: Implement the typed command gateway**

Use `su` through a controlled process invocation, fixed command builders, strict
argument validation, bounded execution time, and sanitized error output.
Never expose a generic `execute(String)` API to the rest of the app.

- [x] **Step 4: Run focused tests**

Expected: all fake-gateway security tests PASS.

- [ ] **Step 5: Run device root verification**

Run only on the authorized rooted Redmi (`Build.DEVICE=begonia`). The current
connected device is a Samsung SM-P615N, so the instrumentation test correctly
skips and no root request is sent to it. Re-run when the Redmi is connected.

- [ ] **Step 6: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/platform/root app/src/test app/src/androidTest
git commit -m "feat: add typed Magisk root gateway"
```

## Task 5: Build the Profile Vault and Safe Swap/Rollback Engine

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/data/vault/ProfileManifest.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/vault/ProfileImporter.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/vault/ProfileVault.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/vault/Sha256Hasher.kt`
- Create: `app/src/main/kotlin/com/finalslr/data/vault/KeyStoreCipher.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/game/GameDataLocator.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/game/ProfileSwitcher.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/game/SwapJournal.kt`
- Create: `fixtures/profiles/dummy-001/_LINE_COCOS_PREF_KEY.xml`
- Create: `fixtures/profiles/dummy-002/_LINE_COCOS_PREF_KEY.xml`
- Test: `app/src/test/kotlin/com/finalslr/data/vault/ProfileVaultTest.kt`
- Test: `app/src/test/kotlin/com/finalslr/platform/game/ProfileSwitcherTest.kt`

**Interfaces:**

- `interface GameDataLocator { suspend fun locate(): GameDataLocation }`
- `interface ProfileSwitcher { suspend fun switchTo(profileId: ProfileId): SwapResult }`
- `data class SwapResult(val profileId: ProfileId, val activeHash: String, val backupPath: String)`
- `data class GameDataLocation(val packageName: String, val targetFilePath: String, val backupDirectory: String)`
- `interface SwapJournal { suspend fun begin(profileId: ProfileId, activePath: String, backupPath: String): Unit; suspend fun commit(): Unit; suspend fun rollback(): Unit }`

- [x] **Step 1: Create dummy fixtures and failing vault tests**

Test import, file hashing, profile manifest creation, and rejection of an
unexpected filename. The fixture contents must be dummy values and never real
session data.

- [x] **Step 2: Run vault tests to verify failure**

Expected: FAIL because the vault and manifest code do not exist.

- [x] **Step 3: Implement import and protected storage**

Import through the Android document picker, copy into app-private storage, hash
the file, and persist only metadata plus the protected file reference.

- [x] **Step 4: Write failure-injection swap tests**

Inject failures after stop, backup, copy, and verification. Assert that every
failure leaves a recoverable backup and never reports success.

- [x] **Step 5: Implement swap journal and rollback**

Require the game process controller to report stopped before file operations.
Use a temporary destination, verify SHA-256, then commit the replacement.

- [x] **Step 6: Run all vault/swap tests**

Expected: PASS for successful swap, missing file, hash mismatch, and every
failure-injection rollback case.

- [x] **Step 7: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/data/vault app/src/main/kotlin/com/finalslr/platform/game fixtures app/src/test
git commit -m "feat: add secure profile vault and rollback-safe switching"
```

## Task 6: Add Game Process, Screenshot, and Input Adapters

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/platform/game/GameProcessController.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/game/ScreenCapture.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/game/InputController.kt`
- Create: `app/src/main/kotlin/com/finalslr/platform/game/DeviceDisplayProfile.kt`
- Test: `app/src/test/kotlin/com/finalslr/platform/game/GameAdapterTest.kt`
- Test: `app/src/androidTest/kotlin/com/finalslr/platform/game/GameDeviceSmokeTest.kt`

**Interfaces:**

- `interface GameProcessController { suspend fun stop(): Unit; suspend fun launch(): Unit; suspend fun restart(): Unit }`
- `interface ScreenCapture { suspend fun capture(): Bitmap }`
- `interface InputController { suspend fun tap(point: ScreenPoint): Unit; suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long): Unit }`
- `data class DeviceDisplayProfile(val width: Int, val height: Int, val density: Int)`

- [x] **Step 1: Write fake-adapter tests**

Assert that stop/launch/restart call the typed root gateway in the correct
order and that input coordinates outside `1080x1920` are rejected.

- [x] **Step 2: Implement adapters**

Use the package constant `com.linecorp.LGRGS`, typed root commands, and a
screen-capture implementation that does not require ADB at runtime.

- [x] **Step 3: Run JVM tests**

Expected: all fake-adapter tests PASS.

- [ ] **Step 4: Run authorized-device smoke test**

Deferred: the connected device is `SM-P615N - 12`, not the authorized Redmi
`begonia`. The synthetic screenshot instrumentation passed using a fake root
shell; Redmi display/root checks were skipped. No game stop/start or real root
game action was performed.

- [x] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/platform/game app/src/test app/src/androidTest
git commit -m "feat: add runtime game process and input adapters"
```

## Task 7: Implement Template Matching, Recorder Contracts, and OCR

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/automation/template/Template.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/template/TemplateAction.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/template/TemplateRepository.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/template/TemplateMatcher.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/template/TemplateRecorder.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/ocr/OcrEngine.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/ocr/MlKitOcrEngine.kt`
- Create: `fixtures/screens/1080x1920/synthetic-button.png`
- Test: `app/src/test/kotlin/com/finalslr/automation/TemplateMatcherTest.kt`
- Test: `app/src/test/kotlin/com/finalslr/automation/OcrContractTest.kt`

**Interfaces:**

- `data class Template(val id: String, val displayProfile: String, val imagePath: String)`
- `data class MatchResult(val found: Boolean, val confidence: Float, val bounds: Rect?)`
- `data class TemplateAction(val id: String, val templateId: String, val tapOffset: ScreenPoint, val minConfidence: Float, val timeoutMs: Long, val retryLimit: Int)`
- `interface TemplateMatcher { fun find(frame: Bitmap, template: Template): MatchResult }`
- `interface OcrEngine { suspend fun read(frame: Bitmap, region: Rect?): OcrResult }`
- `interface TemplateRecorder { suspend fun record(state: String, frame: Bitmap, region: Rect): Template }`

- [x] **Step 1: Write matcher tests**

Test exact synthetic match, scaled/shifted match, missing template, and a
below-threshold false match. The initial default confidence is `0.90` and is
configurable per action.

- [x] **Step 2: Run tests to verify failure**

Expected: FAIL because the matcher and template models do not exist.

- [x] **Step 3: Implement repository and OpenCV matcher**

Store templates under the display profile, return match coordinates and
confidence, and never return a tap instruction for a below-threshold result.

- [x] **Step 4: Add OCR contract and fake tests**

Test that ambiguous OCR returns an explicit `AMBIGUOUS` result rather than a
claim-success result.

- [x] **Step 5: Integrate on-device OCR**

Add ML Kit text recognition behind `OcrEngine`; keep the runner independent of
the concrete OCR provider.

- [x] **Step 6: Run automation unit tests**

Expected: matcher and OCR contract tests PASS without requiring a real game
screen or network connection.

- [x] **Step 7: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/automation fixtures/screens app/src/test
git commit -m "feat: add safe template matching and OCR contracts"
```

## Task 8: Implement the Single-Profile Daily Task Runner

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/domain/runner/DailyTaskRunner.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/runner/DailyTaskDependencies.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/runner/TaskDefinition.kt`
- Create: `app/src/main/kotlin/com/finalslr/domain/runner/RunEvent.kt`
- Create: `app/src/main/kotlin/com/finalslr/automation/recovery/RecoveryManager.kt`
- Test: `app/src/test/kotlin/com/finalslr/domain/DailyTaskRunnerTest.kt`

**Interfaces:**

- `data class TaskDefinition(val taskType: TaskType, val actions: List<TemplateAction>)`
- `sealed interface RunEvent`
- `data class DailyTaskDependencies(val stateMachine: TaskStateMachine, val profileSwitcher: ProfileSwitcher, val gameController: GameProcessController, val frameSource: ScreenCapture, val inputController: InputController, val matcher: TemplateMatcher, val ocr: OcrEngine, val ledger: RunLedger, val recovery: RecoveryManager)`
- `class DailyTaskRunner(private val dependencies: DailyTaskDependencies) { suspend fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> }`

- [x] **Step 1: Write fake-adapter runner tests**

Test the complete happy path from root check through verification and completion.
Test missing template, OCR ambiguity, timeout, game crash, and rollback events.

- [x] **Step 2: Run tests to verify failure**

Expected: FAIL because the runner does not exist.

- [x] **Step 3: Implement the runner**

Compose the interfaces from Tasks 2–7. Every action must capture a frame,
match/verify before input, enforce timeout/retry limits, and emit a typed
`RunEvent`.

- [x] **Step 4: Run runner tests**

Expected: all happy-path and failure-path tests PASS.

- [x] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/domain/runner app/src/main/kotlin/com/finalslr/automation/recovery app/src/test
git commit -m "feat: run verified daily tasks for one profile"
```

## Task 9: Build Setup UI and Floating Overlay

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/ui/setup/SetupActivity.kt`
- Create: `app/src/main/kotlin/com/finalslr/ui/setup/SetupViewModel.kt`
- Create: `app/src/main/kotlin/com/finalslr/ui/overlay/FloatingOverlayService.kt`
- Create: `app/src/main/kotlin/com/finalslr/ui/overlay/OverlayController.kt`
- Create: `app/src/main/kotlin/com/finalslr/ui/overlay/OverlayDependencies.kt`
- Create: `app/src/main/kotlin/com/finalslr/ui/overlay/OverlayState.kt`
- Modify: `app/src/main/AndroidManifest.xml`
- Test: `app/src/test/kotlin/com/finalslr/ui/OverlayControllerTest.kt`
- Test: `app/src/androidTest/kotlin/com/finalslr/ui/OverlayServiceTest.kt`

**Interfaces:**

- `sealed interface OverlayAction { object Previous; object Next; object Restart; object Start; object Stop }`
- `data class OverlayDependencies(val queue: ProfileQueue, val runner: DailyTaskRunner, val gameController: GameProcessController)`
- `class OverlayController(private val dependencies: OverlayDependencies) { suspend fun dispatch(action: OverlayAction): OverlayState }`
- `data class OverlayState(val profileId: ProfileId?, val state: AutomationState, val queuePosition: Int, val lastError: String?)`

- [x] **Step 1: Write controller tests**

Test Previous/Next are rejected while a task is running, Restart uses the game
controller, Stop cancels the runner, and all actions update observable state.

- [x] **Step 2: Implement setup screens**

Provide root status, overlay permission, notification permission, battery
optimization guidance, profile import, and a dry-run entry point.

- [x] **Step 3: Implement the foreground overlay service**

Use `TYPE_APPLICATION_OVERLAY`, a draggable compact panel, persistent
notification, and lifecycle-safe cancellation. Do not keep a hidden task alive
after the service is stopped.

- [x] **Step 4: Run unit and instrumentation tests**

Expected: controller tests PASS; `compileDebugAndroidTestKotlin` passes (on-device `OverlayServiceTest` execution pending attached Android 13 device).

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/AndroidManifest.xml app/src/main/kotlin/com/finalslr/ui app/src/test app/src/androidTest
git commit -m "feat: add setup flow and floating controls"
```

## Task 10: Add Multi-Profile Queue and Daily Scheduler

**Files:**

- Create: `app/src/main/kotlin/com/finalslr/scheduler/ProfileQueue.kt`
- Create: `app/src/main/kotlin/com/finalslr/scheduler/DailyScheduler.kt`
- Create: `app/src/main/kotlin/com/finalslr/scheduler/ScheduleConfig.kt`
- Create: `app/src/main/kotlin/com/finalslr/scheduler/ScheduleStore.kt`
- Create: `app/src/main/kotlin/com/finalslr/scheduler/TaskWorker.kt`
- Modify: `app/src/main/kotlin/com/finalslr/domain/runner/DailyTaskRunner.kt`
- Test: `app/src/test/kotlin/com/finalslr/scheduler/ProfileQueueTest.kt`
- Test: `app/src/test/kotlin/com/finalslr/scheduler/DailySchedulerTest.kt`

**Interfaces:**

- `class ProfileQueue(private val profileDao: ProfileDao, private val runLedger: RunLedger) { suspend fun nextIncomplete(date: LocalDate): ProfileId? }`
- `data class ScheduleConfig(val hour: Int, val minute: Int, val timezone: String, val enabled: Boolean)`
- `interface ScheduleStore { fun save(config: ScheduleConfig): Unit; fun load(): ScheduleConfig? }`
- `class DailyScheduler(private val schedulerStore: ScheduleStore) { fun schedule(config: ScheduleConfig): Unit; fun cancel(): Unit }`

- [x] **Step 1: Write queue and duplicate-run tests**

Test ordering, disabled profiles, completed profiles, failed-profile retry
policy, and no duplicate completion for the same local date/task.

- [x] **Step 2: Implement the queue**

Select profiles deterministically by configured order and use `RunLedger` from
Task 3 to skip only successful completed tasks.

- [x] **Step 3: Implement scheduled foreground execution**

Use Android scheduling APIs to enqueue work, acquire the required foreground
execution state, and release it on success, failure, or cancellation.

- [x] **Step 4: Run scheduler tests**

Expected: all queue, scheduler, and worker tests PASS (`gradlew.bat test` passed 64/64 tests).

- [ ] **Step 5: Commit**

```powershell
git add app/src/main/kotlin/com/finalslr/scheduler app/src/main/kotlin/com/finalslr/domain/runner app/src/test
git commit -m "feat: schedule and queue daily profile tasks"
```

## Task 11: Calibrate on the Authorized Device

**Files:**

- Modify: `PROGRESS.md`
- Create: `docs/device-calibration.md`
- Create: `templates/1080x1920/*` through the recorder only

- [x] **Step 1: Perform metadata-only path discovery**

Completed 2026-12-06 using `pm path`, `dumpsys package`, and root `find`/`ls`.
Confirmed package data directory and profile filename without reading file
contents. Runtime must still revalidate path and permissions.

- [ ] **Step 2: Import one prepared profile**

Use a backup and confirm the manifest/hash. Do not import more profiles until
one profile passes the dry-run.

- [ ] **Step 3: Record the home, daily-login, event, claim, and success states**

Use sanitized screenshots and the recorder. Do not include profile files or
session data in the repository.

- [ ] **Step 4: Run dry-run mode**

Expected: the runner recognizes each state and emits planned actions without
sending taps.

- [ ] **Step 5: Run one real profile**

Only after dry-run approval, execute the configured flow for one authorized
profile. Verify the database record, screenshot-on-error behavior, and
rollback path.

- [ ] **Step 6: Commit only sanitized calibration assets**

```powershell
git add docs/device-calibration.md templates/1080x1920 PROGRESS.md
git commit -m "test: calibrate first device and UI flow"
```

## Task 12: Release Hardening and Verification

**Files:**

- Create: `README.md`
- Create: `docs/operations.md`
- Modify: `PROGRESS.md`
- Modify: `SPEC.md` status from Draft to Implemented only after acceptance.

- [ ] **Step 1: Add operational documentation**

Document first-time permissions, profile import, backup/restore, floating
controls, schedule setup, logs, and safe shutdown.

- [ ] **Step 2: Run the complete test suite**

Run:

```powershell
.\gradlew.bat test
.\gradlew.bat connectedDebugAndroidTest
.\gradlew.bat lint
.\gradlew.bat assembleRelease
```

Expected: all commands exit 0; no raw profile data appears in build outputs
or logs.

- [ ] **Step 3: Perform the acceptance checklist**

Verify every criterion in `SPEC.md` section 10 with one profile first, then a
small multi-profile queue.

- [ ] **Step 4: Review the release artifact**

Confirm the APK installs, requests only documented permissions, starts without
ADB, displays the overlay, and fails safely when Magisk is denied.

- [ ] **Step 5: Commit release documentation**

```powershell
git add README.md docs PROGRESS.md SPEC.md
git commit -m "docs: document FinalsLR operations and release verification"
```

## Execution Order and Stop Points

Execute tasks in order. Stop for a review after:

1. Task 1 — buildable project.
2. Task 5 — safe dummy profile swapping.
3. Task 8 — one-profile fake-adapter runner.
4. Task 11 — first authorized-device dry run.

Do not proceed from dummy fixtures to real profile files without an explicit
review of the backup, hash verification, and rollback evidence.

