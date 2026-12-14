# FinalsLR Technical Specification

**Status:** v0.7.24 (versionCode 37, packVersion 26) — audit penuh fokus HP 2340x1080; NEW/REROLL terpisah (hub dua kartu), NEW hanya akun dicentang urut centang, jadwal memaksa NEW, REROLL manual + konfirmasi reset; `MID`/`PROGRES` fail-closed; belum teruji HP/push/merge/OTA live.  
**Created:** 2026-12-06  
**Updated:** 2026-12-10  
**Target:** Android 13, rooted Redmi Note 8 Pro, 1080x2340
**Prepared profile source folder:** `C:\Bots\FinalsLR\account`

## 1. Summary

FinalsLR is a native Android APK that manages prepared LINE Rangers account
profiles. A profile consists of a user-provided folder containing a
`_LINE_COCOS_PREF_KEY.xml` file. The application safely switches profiles, starts
the game, performs configured daily login and event/mission actions through UI
automation, records outcomes, and provides a floating control panel.

Per the device owner's explicit decision (2026-12-09, refined 2026-12-10),
`REROLL` verifies VPN tunnel connectivity (`CheckVpnTunnel`), resets guest
sessions via `external_swap` (`mv` `/storage/emulated/0/Android/data/com.linecorp.LGRGS`
to `.rerollbak` → `pm clear` → `mv` back + conditional UID `chown`/`restorecon`
with zero ~1.6 GB asset re-download), re-verifies VPN connectivity before
launching the game, executes the full bundled `2340x1080` tutorial/ticket-gacha/
landscape-Terms flow, judges the TEAM screen by OCR for Izuku/Katsuki/Shoto,
archives target accounts to `/sdcard/BackupLR/<USER_GAME_ID>-<ranger>-<DD-MM>`
and non-target accounts to `/sdcard/BackupLRS/<USER_GAME_ID>-<ranger>-<DD-MM>`,
and continues automatically to the next attempt until `maxAttempts` or manual Stop.
Profile switching for prepared profiles remains the `NEW` flow.

### Bot modes

| Mode | Scope | Status |
|---|---|---|
| `NEW` | Daily login + Gift Box claim, then done | Ready |
| `MID` | Non-battle tasks following the server day (MON–FRI), no level-up | Not ready — per-day task list not configured |
| `PROGRES` | New-account progression (tutorial, Special Quest, stages) | Not ready — flow not calibrated |
| `REROLL` | New guest reroll (`external_swap`, VPN guard, BackupLR/BackupLRS) hunting Izuku/Katsuki/Shoto (2340x1080 pack) | Ready (v0.7.3) — JVM-verified; pending device run |

The mode is selected with `mode` in `bot-config.json` (OTA) and shown in
**Kontrol → Auto Bot**. `MID`/`PROGRES` fail closed before the game is
touched. `REROLL` runs `RerollEngine`, not the profile queue, and stops via
the overlay stop control. Display profile is the owner's device:
2340x1080 landscape / 1080x2340 portrait (`DisplayProfiles`, 13:6). Yellow-level accounts are
only allowed on `NEW` (`BotModePolicy`); an unreadable level indicator means
the account is skipped, never guessed. The indicator detector itself still
needs calibration screenshots from the device.

## 2. Goals

- Import and manage multiple prepared account profiles.
- Safely back up and switch the active profile file.
- Run daily login and configured event/mission claim flows.
- Record which profile ran, when it ran, and which tasks succeeded.
- Skip profiles already completed for the current schedule window.
- Provide floating Previous, Next, Restart, Start, Stop, and Log controls.
- Operate from the phone after initial setup without a cable or ADB.
- Fail safely with rollback, screenshots, and useful error records.

## 3. Non-goals

- Obtaining or extracting credentials from accounts or devices without
  authorization.
- Bypassing CAPTCHA, anti-cheat, rate limits, or access controls.
- Calling an unofficial/private game API.
- Cloud synchronization of profile files or session artifacts.
- Supporting every screen resolution in the first release.

## 4. Verified environment

| Item | Value |
|---|---|
| Device | Redmi Note 8 Pro |
| Android | 13 |
| ABI | arm64-v8a |
| Display | 1080x2340 portrait / 2340x1080 landscape (device native) |
| Game package | `com.linecorp.LGRGS` |
| Game version | `12.4.4` (version code `201244`) |
| Launcher activity | `com.linecorp.LGRGS/.LineRangersAdr` |
| Game data directory | `/data/user/0/com.linecorp.LGRGS` |
| Profile file | `/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml` |
| Game app UID | `10177` on the scanned device (runtime value; do not hardcode) |
| ADB | Available for development |
| Root | Magisk; `su -c id` returned `uid=0(root)` |

The normal `adb shell` user remains `uid=2000(shell)`. The application must
request and verify Magisk root through `su`; it must not assume every shell is
root.

## 5. Architecture

```text
Kotlin Android APK
├── Profile Manager
├── Root/File Controller
├── Game Process Controller
├── Screenshot and Template Engine
├── OCR Engine
├── Task State Machine
├── Scheduler
├── Floating Overlay Service
├── Room/SQLite Repository
└── Log, Screenshot, and Recovery Manager
```

### 5.1 Profile Manager

Prepared profiles are organized under the project-local `account/` folder on
the development PC. This folder is local sensitive input and must remain
excluded from Git. During Android setup, the user imports each prepared profile
into application-managed storage on the phone. Each profile has a stable ID
and display name. Raw file contents stay private and are never written to logs.

Expected source layout (confirm actual folder names/content without displaying
the credential file):

```text
C:\Bots\FinalsLR\account\
├── profile-001\
│   ├── _LINE_COCOS_PREF_KEY.xml
│   ├── info.txt
│   └── team.png
├── profile-002\
│   ├── _LINE_COCOS_PREF_KEY.xml
│   ├── info.txt
│   └── team.png
└── ...
```

Observed metadata: the account folder currently contains 16 profile
subdirectories, each with three files: `_LINE_COCOS_PREF_KEY.xml`, `info.txt`,
and `team.png`. File contents were not read. The app's import flow must support
selecting this folder or its profile subfolders with Android's document picker.
Importing copies the credential file into protected app storage and may retain
the image/description as optional profile metadata; source files remain
untouched.

Suggested logical record:

```text
Profile
├── id
├── displayName
├── sourceFolder
├── fileHash
├── enabled
├── lastRunAt
├── lastDailyLoginStatus
├── lastClaimStatus
├── lastError
└── createdAt
```

The application may retain the original folder reference or copy the required
file into protected app storage. The final choice must be made after checking
the user's current folder layout.

### 5.2 Root and file controller

Responsibilities:

1. Request root through Magisk.
2. Confirm effective UID is `0`.
3. Discover the game data path using metadata only.
4. Stop the game before any file operation.
5. Back up the current active file.
6. Validate the selected profile and expected hash.
7. Replace the active file safely.
8. Verify the replacement.
9. Launch the game.
10. Restore the previous profile if the operation fails.

No real profile file is used during development until a backup and rollback
procedure has been tested with dummy fixtures.

### 5.3 UI automation

LINE Rangers may expose limited accessibility metadata because it uses
custom-rendered/Cocos UI. Therefore the primary detection method is:

- Screenshot capture
- OpenCV template matching
- OCR for text and reward/status confirmation
- Root-controlled input for tap and swipe

AccessibilityService may be added as a fallback, but the first version should
not depend on accessibility labels being available.

### 5.4 Template recorder

The recorder is a one-time calibration tool:

1. User manually walks through the desired game flow.
2. The app captures screenshots at each important state.
3. User marks the relevant button or screen region.
4. The app stores a template, action, timeout, and verification condition.
5. The flow is tested in dry-run mode before automation is enabled.

Templates are organized by display profile:

```text
templates/
└── 1080x2340/
    ├── home/
    ├── daily-login/
    ├── events/
    └── claims/
```

Each action must have a positive verification condition. A missing template
must stop the flow instead of causing blind taps.

### 5.5 Task state machine

```text
CHECK_ROOT
→ CHECK_PERMISSIONS
→ SELECT_PROFILE
→ BACKUP_ACTIVE_PROFILE
→ STOP_GAME
→ SWAP_PROFILE
→ VERIFY_PROFILE
→ LAUNCH_GAME
→ WAIT_FOR_HOME
→ LOGIN_DAILY
→ OPEN_EVENT
→ CLAIM_TASKS
→ VERIFY_RESULTS
→ SAVE_RUN
→ MARK_PROFILE_COMPLETE
→ NEXT_PROFILE
→ FINISHED
```

Failure states capture a screenshot, save an error code, stop automation, and
attempt rollback where safe.

### 5.6 Floating overlay

The overlay is a draggable floating bubble/panel displayed above the game.
Required controls:

- Current profile and queue position
- Previous profile
- Next profile
- Restart game
- Start/pause/stop task
- Current state
- Last error/log summary

Implementation requirements:

- `SYSTEM_ALERT_WINDOW` permission
- Foreground service
- Persistent notification
- Battery optimization guidance
- No profile switch while a task is running
- Confirmation before manually abandoning a running task

### 5.7 Scheduler and persistence

Room/SQLite stores profiles, daily runs, task results, templates, settings, and
errors. The scheduler starts a foreground execution service and records every
state transition.

The daily completion key should include at least:

```text
profileId + localDate + taskType
```

This prevents the same task from being claimed repeatedly by accident.

## 6. First-time setup flow

```text
Install APK
→ Grant Magisk root
→ Grant overlay permission
→ Grant notification permission
→ Configure battery optimization
→ Import profile folders/files
→ Discover game data path
→ Run template recorder
→ Test one profile in dry-run
→ Run one profile for real
→ Enable multi-profile queue and schedule
```

## 7. Normal daily flow

```text
Open app or wait for schedule
→ Validate root and profiles
→ Select the next incomplete profile
→ Stop game
→ Backup and swap profile
→ Launch game
→ Detect home screen
→ Perform daily login
→ Open configured event/mission
→ Claim and verify
→ Save result
→ Continue to next profile
```

## 8. Error handling

The following conditions must stop safely:

- Root denied or Magisk unavailable
- Profile file missing or hash mismatch
- Game data path unavailable
- Game cannot launch
- Template not found
- OCR result is ambiguous
- Network timeout
- Game crash
- Task timeout

Every failure should record profile ID, state, timestamp, error code, and a
sanitized screenshot. Never record raw profile contents.

## 9. Development phases

1. **Design approval**
2. **Safe device/path inventory**
3. **Android project skeleton and root checker**
4. **Profile database and dummy fixtures**
5. **Backup/swap/rollback implementation**
6. **Floating overlay foundation**
7. **Template recorder**
8. **Single-profile login flow**
9. **Single-profile event/claim flow**
10. **Multi-profile queue and Previous/Next**
11. **Scheduler, notifications, and recovery**
12. **Release APK and repeated device testing**

## 10. Acceptance criteria

- A profile can be selected and switched without corrupting its source file.
- A failed swap restores the previous active profile.
- One profile can complete the configured flow without manual taps.
- The application records login and claim outcomes.
- Completed profiles are skipped for the configured date/task.
- Floating controls can restart, stop, and navigate profiles safely.
- The application works after setup without an attached cable.
- Errors produce a useful state, log entry, and screenshot.

## 11. Open decisions

- Exact structure and profile folder names under `C:\Bots\FinalsLR\account`.
- Exact daily login and event/mission flow to record.
- Which events are included in the first release.
- Schedule time and timezone.
- Maximum profiles per run.
- Whether profiles remain in their existing folders or are copied into
  application-managed storage.

