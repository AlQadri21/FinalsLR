# FinalsLR — Agent Instructions

## Project purpose

FinalsLR is an Android application for managing prepared LINE Rangers account
profiles on an owned/rooted Android device. It switches a prepared
`_LINE_COCOS_PREF_KEY.xml` profile, runs approved daily login/event tasks through
the game UI, records results, and exposes floating controls.

Per the device owner's explicit decision (2026-12-09), the `REROLL` mode
creates a new guest session on the owner's own device and backs up the target
account pref. This project is still **not** for extracting other people's
credentials, bypassing CAPTCHA/anti-cheat, or reverse-engineering private
services.

## Current target environment

- Device: Redmi Note 8 Pro
- Android: 13
- ABI: `arm64-v8a`
- Active display: `1080x2340` portrait / `2340x1080` landscape
- Game package: `com.linecorp.LGRGS`
- Verified profile file path:
  `/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml`
- Root manager: Magisk
- Root was verified with `su -c id` returning `uid=0(root)`

The final product is a native Android APK. ADB is for development and
diagnostics only; it must not be required during normal runtime.

## Architecture decisions

- Kotlin/Android native is the primary implementation language.
- Use Magisk-granted `su` for controlled file and process operations.
- Use OpenCV for screenshot/template matching.
- Use on-device OCR for event and reward text.
- Use Room/SQLite for profile and task history.
- Use Android Keystore and app-private storage for sensitive data.
- Use a foreground service plus overlay permission for floating controls.
- Use the fixed device display profile: `2340x1080` landscape / `1080x2340` portrait (`DisplayProfiles`).
- Discover the real game data path before hardcoding it.

## Required workflow

1. Read `SPEC.md` and `PROGRESS.md` before making changes.
2. For non-trivial changes, use the Superpowers brainstorming workflow first.
3. Do not write implementation code until the relevant design is approved.
4. After design approval, create an implementation plan before coding.
5. Use test-first development for logic and file/profile operations.
6. Use a dummy profile fixture before testing real account files.
7. Run verification before claiming a task is complete.
8. Update `PROGRESS.md` after meaningful work.
9. Every new release version must add a `CHANGELOG.md` entry (newest on
   top) before its APK/zip is handed over, with: date, versionCode,
   packVersion, and sections Update/Fitur, Perbaikan, Bug yang
   diperbaiki, and Diketahui/belum teruji — including HP test status and
   push/merge/OTA status. No version ships without its changelog entry.

## Security and data handling

- Treat `_LINE_COCOS_PREF_KEY.xml` as a credential/session artifact.
- Never print its contents, commit it, upload it, or include it in screenshots.
- Log profile IDs, hashes, timestamps, and outcomes—not raw secrets.
- Back up before swapping and fail closed when validation fails.
- Never modify the device, root state, bootloader, or game data destructively
  without explicit user approval and a rollback/backup plan.

## Automation rules

- Stop the game before swapping a profile.
- Verify the selected profile and file hash before launching the game.
- Never perform blind taps after a template match failure.
- Use timeouts, retry limits, screenshots on failure, and safe rollback.
- Do not switch profiles while a task is still running.
- Keep manual floating controls available to stop or pause execution.

## Repository layout

```text
FinalsLR/
├── AGENTS.md
├── SPEC.md
├── PROGRESS.md
├── app/                  # Android application (future)
├── docs/                 # Design and operational documentation
├── fixtures/             # Dummy profiles and test screenshots only
└── templates/            # Calibrated UI templates, no secrets
```

