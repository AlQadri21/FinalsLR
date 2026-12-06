# FinalsLR Progress

## Current status

**Phase:** Task 8 complete — single-profile daily task runner
**Implementation:** Scaffold, domain/state machine, Room, typed root gateway, encrypted vault, safe swap engine, game adapters, template matching, OCR, and daily runner implemented
**Device modifications:** None performed  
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
- Scanned account-folder metadata only: 16 profile directories, each with
  `_LINE_COCOS_PREF_KEY.xml`, `info.txt`, and `team.png`; file contents were
  not read.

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

1. Run the authorized-device smoke test when the Redmi (`begonia`) is
   connected.
2. Decide whether to import `info.txt` and `team.png` as optional profile
   metadata.
3. Confirm the app import/copy workflow for the 16 prepared profile folders.
4. Build the first floating overlay prototype.
5. Add multi-profile queue and daily scheduler.
6. Record and test one daily-login flow.

## Not started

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

- Confirm whether `info.txt` and `team.png` should be imported as profile
  metadata or left only in the source folder. No secret contents are needed.
- The current proposal is to import/copy profiles into protected app storage;
  confirm whether that matches the intended workflow.
- Which exact daily login, event, and mission steps belong in version one?
- How many profiles should one scheduled run process?
- What local time should the daily schedule use?

## Change log

### 2026-12-06

- Initialized project documentation.
- Recorded device and root verification results.
- Added initial technical specification and workflow rules.

