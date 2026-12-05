# FinalsLR Progress

## Current status

**Phase:** Implementation planning  
**Implementation:** Not started  
**Device modifications:** None performed  
**Root changes:** None performed; existing Magisk root was only verified
**Toolchain:** JDK 21 available; Android SDK, Android Studio, and Gradle are
not installed yet.

## Completed

- Confirmed project location: `C:\Bots\FinalsLR`
- Confirmed the project directory was empty before documentation setup.
- Scanned the connected Android device non-destructively.
- Confirmed ADB connectivity.
- Identified device as Redmi Note 8 Pro, Android 13.
- Identified active display profile as `1080x1920`.
- Identified game package as `com.linecorp.LGRGS`.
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

## Next steps after implementation-plan approval

1. Install/verify Android SDK Platform 35, Build-Tools 35.0.0, and Gradle.
2. Initialize Git and create the Android Studio/Kotlin project skeleton.
3. Confirm the exact prepared profile folder layout.
4. Discover the game data path using metadata only.
5. Add root permission/status checking.
6. Add dummy profile fixtures and test backup/swap/rollback.
7. Build the first floating overlay prototype.
8. Build the template recorder.
9. Record and test one daily-login flow.

## Not started

- No APK project exists yet.
- No game file has been read, copied, or modified.
- No UI template has been captured.
- No automation action has been executed.
- No scheduler has been configured.
- No real profile has been used in testing.

## Open questions

- Are the prepared profile folders already stored on the phone?
- Should the app import/copy them into protected app storage?
- Which exact daily login, event, and mission steps belong in version one?
- How many profiles should one scheduled run process?
- What local time should the daily schedule use?

## Change log

### 2026-12-06

- Initialized project documentation.
- Recorded device and root verification results.
- Added initial technical specification and workflow rules.

