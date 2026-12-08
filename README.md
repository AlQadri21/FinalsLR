# FinalsLR

Native Android APK (Kotlin) for managing prepared LINE Rangers account profiles on a rooted Android 13 device, switching `_LINE_COCOS_PREF_KEY.xml` safely with SHA-256 verification and automatic rollback, running calibrated daily tasks via OpenCV template matching and ML Kit OCR, and exposing floating controls.

## Scope & Safety Rules

- **No account creation or credential extraction:** only manages user-prepared `_LINE_COCOS_PREF_KEY.xml` files.
- **No blind taps:** actions require a template match above `minConfidence` (default `0.90`) and OCR confirmation.
- **Fail-closed root gateway:** [RootCommand.kt](app/src/main/kotlin/com/finalslr/platform/root/RootCommand.kt) only accepts typed allowlisted commands; no arbitrary shell execution.
- **Encrypted profile vault:** [ProfileVault.kt](app/src/main/kotlin/com/finalslr/data/vault/ProfileVault.kt) encrypts imported profiles with Android Keystore (`AES/GCM/NoPadding`) and never logs raw XML contents.

## Build & Verification

Set `ANDROID_HOME` (for example `%LOCALAPPDATA%\Android\Sdk`) and run:

```powershell
.\gradlew.bat test lint assembleDebug assembleRelease
```

To run device instrumentation tests on the authorized Redmi Note 8 Pro (`begonia`):

```powershell
.\gradlew.bat connectedDebugAndroidTest
```

## Documentation

- [SPEC.md](SPEC.md) — Technical specification.
- [PROGRESS.md](PROGRESS.md) — Current implementation status.
- [docs/operations.md](docs/operations.md) — First-time setup, profile import, floating controls, scheduling, and recovery.
- [docs/device-calibration.md](docs/device-calibration.md) — Verified `begonia` device inventory and UI calibration checklist.
