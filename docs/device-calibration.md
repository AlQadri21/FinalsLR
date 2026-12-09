# Device Calibration — Redmi Note 8 Pro (`begonia`)

## Verified Device Inventory

| Item | Verified Value |
|---|---|
| Device | Redmi Note 8 Pro (`begonia`) |
| Android | 13 |
| Display | `1080x2340` physical, `1080x2340` active override (`WindowManager.maximumWindowMetrics`) |
| Game package | `com.linecorp.LGRGS` |
| Game version | `12.4.4` (version code `201244`) |
| Launcher activity | `com.linecorp.LGRGS/.LineRangersAdr` |
| Active profile file | `/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml` |
| Magisk root | `su -c id` → `uid=0(root)` (`context=u:r:magisk:s0`) |

## Calibration Checklist (Run on Device)

1. Verify **Root ●** and **Overlay ●** indicators in `SetupActivity` after granting Magisk Superuser to `com.finals.lr`.
2. Run `connectedDebugAndroidTest` with `begonia` connected to confirm `RootStatusCheckerTest` and `GameDeviceSmokeTest` pass.
3. Import one dummy profile first and verify **Kelola profil tersimpan**.
4. Open **Kalibrasi template & alur tugas** to capture and save `1080x2340` templates for:
   - Home screen confirmation
   - Daily login claim flow
   - Configured event/mission claim flows
5. Save `TaskDefinition` entries with explicit OCR confirmation text.
6. Run **Uji aman (Dry-Run)**, then test one real profile with backup/rollback verification before enabling multi-profile scheduling.
