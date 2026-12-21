//! Root allowlist: hanya perintah tetap ini yang boleh dibuatkan string
//! shell-nya. Tidak ada perintah bebas dari config/user. Di HP jalurnya
//! Magisk `su -t 0`; fallback su polos hanya untuk emulator (di luar fokus
//! rebuild ini, tapi aturannya dikunci di sini supaya tidak bocor ke HP).

pub const GAME_PACKAGE: &str = "com.linecorp.LGRGS";

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum RootCommand {
    CheckUid,
    StopGame,
    LaunchGame,
    /// Nyalakan layar dan geser kunci layar tanpa PIN. HP ber-PIN
    /// tetap terkunci: PIN tidak pernah dilewati.
    WakeScreen,
    Tap { x: u32, y: u32 },
    Swipe { x1: u32, y1: u32, x2: u32, y2: u32, ms: u32 },
    Back,
    Screencap { path: String },
    /// Screenshot ke berkas privat shell tetap, bisa dibaca aplikasi.
    ScreencapFrame,
    HashFile { path: String },
    CopyFile { from: String, to: String },
    /// Buktikan game tidak berjalan (pidof kosong), bukan asumsi.
    VerifyGameStopped,
    /// Backup profil aktif + sidecar sesi ke folder privat shell.
    BackupActiveProfile { backup_path: String },
    /// Stage profil baru ke folder game dengan owner/mode/konteks SELinux
    /// mengikuti profil aktif, seperti aplikasi lama.
    StageProfileFile { source_path: String },
    /// Commit staged jadi profil aktif + bersihkan sesi lama.
    CommitStagedProfile,
    /// Rollback: pulihkan backup (profil + sidecar) dengan verifikasi.
    RestoreProfileBackup { backup_path: String },
    /// Reset sesi REROLL external_swap patokan lama: aset eksternal
    /// dipindah sementara, `pm clear`, aset dikembalikan, UID
    /// disamakan. Hanya dikeluarkan engine sesudah konfirmasi dan
    /// gerbang anti-loss (belum pull / arsip terbukti).
    ResetRerollSession,
    /// Backup akun hasil REROLL ke folder /sdcard pilihan James:
    /// game sudah dihentikan shell, salin profil, hash sumber dan
    /// tujuan wajib sama, nama folder hasil dicetak.
    BackupRerollAccount { base_folder: String, label: String },
    /// Cek tunnel VPN (tun/wg) untuk status REROLL, baca saja.
    CheckVpn,
    /// Pasang APK OTA yang sudah diverifikasi hash oleh core,
    /// hanya dari folder privat shell.
    InstallOtaApk,
}

const GAME_PROFILE_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml";
const GAME_STAGED_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-profile.tmp";
const GAME_TRIDENT_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/trident.preferences.xml";
const GAME_COCOS_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/Cocos2dxPrefsFile.xml";
const GAME_COCOS_TMP_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-cocos.tmp";
const COCOS_SESSION_KEY_REGEX: &str =
    "name=\"(LRTKEY|USER_GAME_ID|thirdPartyToken|thirdPartyRefreshToken|userType|PROFILE_CACHE_RESET_INTERVAL_KEY)\"";
const BACKUP_PREFIX: &str = "/data/user/0/com.finals.lr.rustshell/files/profile-backups/";
const STAGING_PREFIX: &str = "/data/user/0/com.finals.lr.rustshell/files/profile-staging/";

fn allowed_backup_path(path: &str) -> Result<(), &'static str> {
    safe_path(path)?;
    let name = path.strip_prefix(BACKUP_PREFIX).ok_or("ROOT_BACKUP_PATH_TIDAK_AMAN")?;
    if name.contains('/') || !name.ends_with(".xml") || name.len() <= 4 {
        return Err("ROOT_BACKUP_PATH_TIDAK_AMAN");
    }
    Ok(())
}

fn allowed_staging_path(path: &str) -> Result<(), &'static str> {
    safe_path(path)?;
    let name = path.strip_prefix(STAGING_PREFIX).ok_or("ROOT_STAGING_PATH_TIDAK_AMAN")?;
    if name.contains('/') || !name.ends_with(".tmp") || name.len() <= 4 {
        return Err("ROOT_STAGING_PATH_TIDAK_AMAN");
    }
    Ok(())
}

fn allowed_hash_path(path: &str) -> Result<(), &'static str> {
    if path == GAME_PROFILE_PATH || path == GAME_STAGED_PATH {
        return Ok(());
    }
    allowed_backup_path(path)
}

fn safe_path(path: &str) -> Result<(), &'static str> {
    // Path hanya boleh huruf/angka dan /._- , tanpa metakarakter shell.
    if path.is_empty()
        || !path.starts_with('/')
        || path.chars().any(|c| !(c.is_ascii_alphanumeric() || "/._-".contains(c)))
        || path.contains("..")
    {
        return Err("ROOT_PATH_TIDAK_AMAN");
    }
    Ok(())
}

impl RootCommand {
    pub fn to_shell(&self) -> Result<String, &'static str> {
        Ok(match self {
            RootCommand::CheckUid => "id".into(),
            RootCommand::StopGame => format!("am force-stop {GAME_PACKAGE}"),
            RootCommand::LaunchGame => {
                format!("am start -n {GAME_PACKAGE}/.LineRangersAdr")
            }
            RootCommand::WakeScreen => "input keyevent 224; wm dismiss-keyguard".into(),
            RootCommand::Tap { x, y } => format!("input tap {x} {y}"),
            RootCommand::Swipe { x1, y1, x2, y2, ms } => {
                format!("input swipe {x1} {y1} {x2} {y2} {ms}")
            }
            RootCommand::Back => "input keyevent 4".into(),
            RootCommand::Screencap { path } => {
                safe_path(path)?;
                format!("screencap -p {path}")
            }
            RootCommand::ScreencapFrame => {
                "screencap /data/user/0/com.finals.lr.rustshell/files/frame.raw && chmod 644 /data/user/0/com.finals.lr.rustshell/files/frame.raw".into()
            }
            RootCommand::HashFile { path } => {
                allowed_hash_path(path)?;
                format!("sha256sum '{path}'")
            }
            RootCommand::VerifyGameStopped => {
                format!("test -z \"$(pidof {GAME_PACKAGE} 2>/dev/null || true)\"")
            }
            RootCommand::BackupActiveProfile { backup_path } => {
                allowed_backup_path(backup_path)?;
                backup_script(backup_path)
            }
            RootCommand::StageProfileFile { source_path } => {
                allowed_staging_path(source_path)?;
                stage_script(source_path)
            }
            RootCommand::CommitStagedProfile => commit_script(),
            RootCommand::RestoreProfileBackup { backup_path } => {
                allowed_backup_path(backup_path)?;
                restore_script(backup_path)
            }
            RootCommand::ResetRerollSession => reset_reroll_session_script(),
            RootCommand::BackupRerollAccount { base_folder, label } => {
                backup_reroll_script(base_folder, label)?
            }
            RootCommand::CheckVpn => "ip -o link show 2>/dev/null || true".into(),
            RootCommand::InstallOtaApk => install_ota_script(),
            RootCommand::CopyFile { from, to } => {
                safe_path(from)?;
                safe_path(to)?;
                format!("cp {from} {to}")
            }
        })
    }
}


fn backup_script(backup_path: &str) -> String {
    format!(
        "set -eu\n\
         source='{GAME_PROFILE_PATH}'\n\
         destination='{backup_path}'\n\
         temporary=\"${{destination}}.tmp\"\n\
         test -f \"$source\"\n\
         test ! -e \"$destination\"\n\
         rm -f \"$temporary\"\n\
         cp -p \"$source\" \"$temporary\"\n\
         mv \"$temporary\" \"$destination\"\n\
         trident='{GAME_TRIDENT_PATH}'\n\
         trident_backup=\"${{destination}}.trident.bak\"\n\
         rm -f \"$trident_backup\" \"${{trident_backup}}.tmp\"\n\
         if [ -f \"$trident\" ]; then cp -p \"$trident\" \"${{trident_backup}}.tmp\"; mv \"${{trident_backup}}.tmp\" \"$trident_backup\"; fi\n\
         cocos='{GAME_COCOS_PATH}'\n\
         cocos_backup=\"${{destination}}.cocos.bak\"\n\
         rm -f \"$cocos_backup\" \"${{cocos_backup}}.tmp\"\n\
         if [ -f \"$cocos\" ]; then cp -p \"$cocos\" \"${{cocos_backup}}.tmp\"; mv \"${{cocos_backup}}.tmp\" \"$cocos_backup\"; fi\n\
         sync"
    )
}

fn stage_script(source_path: &str) -> String {
    format!(
        "set -eu\n\
         source='{source_path}'\n\
         target='{GAME_PROFILE_PATH}'\n\
         temporary='{GAME_STAGED_PATH}'\n\
         test -f \"$source\"\n\
         test -f \"$target\"\n\
         owner=\"$(stat -c '%u:%g' \"$target\")\"\n\
         mode=\"$(stat -c '%a' \"$target\")\"\n\
         context=\"$(stat -c '%C' \"$target\" 2>/dev/null || true)\"\n\
         rm -f \"$temporary\"\n\
         cp \"$source\" \"$temporary\"\n\
         chown \"$owner\" \"$temporary\"\n\
         chmod \"$mode\" \"$temporary\"\n\
         if [ -n \"$context\" ] && [ \"$context\" != \"?\" ]; then chcon \"$context\" \"$temporary\" 2>/dev/null || restorecon -D \"$temporary\" 2>/dev/null || true; else restorecon -D \"$temporary\" 2>/dev/null || true; fi\n\
         sha256sum \"$temporary\""
    )
}

fn commit_script() -> String {
    format!(
        "set -eu\n\
         test -f '{GAME_STAGED_PATH}'\n\
         test -f '{GAME_PROFILE_PATH}'\n\
         context=\"$(stat -c '%C' '{GAME_PROFILE_PATH}' 2>/dev/null || true)\"\n\
         mv '{GAME_STAGED_PATH}' '{GAME_PROFILE_PATH}'\n\
         if [ -n \"$context\" ] && [ \"$context\" != \"?\" ]; then chcon \"$context\" '{GAME_PROFILE_PATH}' 2>/dev/null || restorecon -D '{GAME_PROFILE_PATH}' 2>/dev/null || true; else restorecon -D '{GAME_PROFILE_PATH}' 2>/dev/null || true; fi\n\
         trident='{GAME_TRIDENT_PATH}'\n\
         rm -f \"$trident\" \"${{trident}}.bak\" '{GAME_PROFILE_PATH}.bak'\n\
         cocos='{GAME_COCOS_PATH}'\n\
         cocos_tmp='{GAME_COCOS_TMP_PATH}'\n\
         rm -f \"$cocos_tmp\" \"${{cocos}}.bak\"\n\
         if [ -f \"$cocos\" ]; then\n\
         cocos_owner=\"$(stat -c '%u:%g' \"$cocos\")\"\n\
         cocos_mode=\"$(stat -c '%a' \"$cocos\")\"\n\
         cocos_ctx=\"$(stat -c '%C' \"$cocos\" 2>/dev/null || true)\"\n\
         grep -vE '{COCOS_SESSION_KEY_REGEX}' \"$cocos\" > \"$cocos_tmp\" || true\n\
         if [ -s \"$cocos_tmp\" ] && grep -q '</map>' \"$cocos_tmp\"; then\n\
         chown \"$cocos_owner\" \"$cocos_tmp\"\n\
         chmod \"$cocos_mode\" \"$cocos_tmp\"\n\
         if [ -n \"$cocos_ctx\" ] && [ \"$cocos_ctx\" != \"?\" ]; then chcon \"$cocos_ctx\" \"$cocos_tmp\" 2>/dev/null || restorecon -D \"$cocos_tmp\" 2>/dev/null || true; else restorecon -D \"$cocos_tmp\" 2>/dev/null || true; fi\n\
         mv \"$cocos_tmp\" \"$cocos\"\n\
         else rm -f \"$cocos_tmp\"; fi\n\
         fi\n\
         sync"
    )
}

fn restore_script(backup_path: &str) -> String {
    format!(
        "set -eu\n\
         backup='{backup_path}'\n\
         target='{GAME_PROFILE_PATH}'\n\
         temporary=\"${{target}}.finalslr-restore.tmp\"\n\
         test -f \"$backup\"\n\
         expected=\"$(sha256sum \"$backup\" | cut -d ' ' -f 1)\"\n\
         ref=\"$backup\"\n\
         if [ -f \"$target\" ]; then ref=\"$target\"; fi\n\
         owner=\"$(stat -c '%u:%g' \"$ref\")\"\n\
         mode=\"$(stat -c '%a' \"$ref\")\"\n\
         context=\"$(stat -c '%C' \"$ref\" 2>/dev/null || true)\"\n\
         cp \"$backup\" \"$temporary\"\n\
         chown \"$owner\" \"$temporary\"\n\
         chmod \"$mode\" \"$temporary\"\n\
         if [ -n \"$context\" ] && [ \"$context\" != \"?\" ]; then chcon \"$context\" \"$temporary\" 2>/dev/null || restorecon -D \"$temporary\" 2>/dev/null || true; else restorecon -D \"$temporary\" 2>/dev/null || true; fi\n\
         actual=\"$(sha256sum \"$temporary\" | cut -d ' ' -f 1)\"\n\
         test \"$actual\" = \"$expected\"\n\
         mv \"$temporary\" \"$target\"\n\
         if [ -n \"$context\" ] && [ \"$context\" != \"?\" ]; then chcon \"$context\" \"$target\" 2>/dev/null || restorecon -D \"$target\" 2>/dev/null || true; else restorecon -D \"$target\" 2>/dev/null || true; fi\n\
         trident='{GAME_TRIDENT_PATH}'\n\
         trident_backup=\"${{backup}}.trident.bak\"\n\
         if [ -f \"$trident_backup\" ]; then\n\
         trident_tmp=\"${{trident}}.finalslr-restore.tmp\"\n\
         cp \"$trident_backup\" \"$trident_tmp\"\n\
         chown \"$owner\" \"$trident_tmp\"\n\
         chmod \"$mode\" \"$trident_tmp\"\n\
         if [ -n \"$context\" ] && [ \"$context\" != \"?\" ]; then chcon \"$context\" \"$trident_tmp\" 2>/dev/null || restorecon -D \"$trident_tmp\" 2>/dev/null || true; else restorecon -D \"$trident_tmp\" 2>/dev/null || true; fi\n\
         mv \"$trident_tmp\" \"$trident\"\n\
         else rm -f \"$trident\" \"${{trident}}.bak\"; fi\n\
         cocos='{GAME_COCOS_PATH}'\n\
         cocos_backup=\"${{backup}}.cocos.bak\"\n\
         rm -f '{GAME_COCOS_TMP_PATH}' \"${{cocos}}.bak\" '{GAME_PROFILE_PATH}.bak'\n\
         if [ -f \"$cocos_backup\" ]; then\n\
         cocos_ref=\"$cocos_backup\"\n\
         if [ -f \"$cocos\" ]; then cocos_ref=\"$cocos\"; fi\n\
         cocos_owner=\"$(stat -c '%u:%g' \"$cocos_ref\")\"\n\
         cocos_mode=\"$(stat -c '%a' \"$cocos_ref\")\"\n\
         cocos_ctx=\"$(stat -c '%C' \"$cocos_ref\" 2>/dev/null || true)\"\n\
         cocos_tmp=\"${{cocos}}.finalslr-restore.tmp\"\n\
         cp \"$cocos_backup\" \"$cocos_tmp\"\n\
         chown \"$cocos_owner\" \"$cocos_tmp\"\n\
         chmod \"$cocos_mode\" \"$cocos_tmp\"\n\
         if [ -n \"$cocos_ctx\" ] && [ \"$cocos_ctx\" != \"?\" ]; then chcon \"$cocos_ctx\" \"$cocos_tmp\" 2>/dev/null || restorecon -D \"$cocos_tmp\" 2>/dev/null || true; else restorecon -D \"$cocos_tmp\" 2>/dev/null || true; fi\n\
         mv \"$cocos_tmp\" \"$cocos\"\n\
         fi\n\
         rm -f '{GAME_STAGED_PATH}'\n\
         sync"
    )
}

const GAME_EXT_ASSETS_DIR: &str = "/storage/emulated/0/Android/data/com.linecorp.LGRGS";
const GAME_EXT_ASSETS_BAK_DIR: &str =
    "/storage/emulated/0/Android/data/com.linecorp.LGRGS.rerollbak";
const GAME_EXT_ASSETS_STASH_DIR: &str =
    "/storage/emulated/0/Android/data/com.linecorp.LGRGS.pmclear_leftover";
const GAME_MEDIA_ASSETS_DIR: &str = "/data/media/0/Android/data/com.linecorp.LGRGS";
pub const OTA_APK_PATH: &str =
    "/data/user/0/com.finals.lr.rustshell/files/ota/latest.apk";

fn reset_reroll_session_script() -> String {
    // Persis external_swap aplikasi lama, ditambah force-stop dan
    // bukti game berhenti di awal. Aset ~1,6 GB tidak diunduh ulang.
    format!(
        "set -eu\n\
         am force-stop {GAME_PACKAGE}\n\
         test -z \"$(pidof {GAME_PACKAGE} 2>/dev/null || true)\"\n\
         ext='{GAME_EXT_ASSETS_DIR}'\n\
         bak='{GAME_EXT_ASSETS_BAK_DIR}'\n\
         stash='{GAME_EXT_ASSETS_STASH_DIR}'\n\
         media='{GAME_MEDIA_ASSETS_DIR}'\n\
         if [ -e \"$bak\" ]; then\n\
         ext_has_files=\"$(find \"$ext\" -type f 2>/dev/null | head -n 1 || true)\"\n\
         if [ ! -e \"$ext\" ] || [ -z \"$ext_has_files\" ]; then\n\
         rm -rf \"$ext\"\n\
         mv \"$bak\" \"$ext\"\n\
         else\n\
         exit 11\n\
         fi\n\
         fi\n\
         if [ ! -d \"$ext\" ]; then\n\
         exit 12\n\
         fi\n\
         mv \"$ext\" \"$bak\"\n\
         test -d \"$bak\"\n\
         test ! -e \"$ext\"\n\
         clear_out=\"$(pm clear {GAME_PACKAGE} 2>&1 || true)\"\n\
         case \"$clear_out\" in\n\
         *Success*) ;;\n\
         *)\n\
         mv \"$bak\" \"$ext\" || true\n\
         sync\n\
         exit 13\n\
         ;;\n\
         esac\n\
         if [ -e \"$ext\" ]; then\n\
         recreated_files=\"$(find \"$ext\" -type f 2>/dev/null | head -n 1 || true)\"\n\
         if [ -n \"$recreated_files\" ]; then\n\
         rm -rf \"$stash\"\n\
         mv \"$ext\" \"$stash\"\n\
         else\n\
         rm -rf \"$ext\"\n\
         fi\n\
         fi\n\
         mv \"$bak\" \"$ext\"\n\
         test -d \"$ext\"\n\
         test ! -e \"$bak\"\n\
         uid=\"$(dumpsys package {GAME_PACKAGE} 2>/dev/null | grep -m1 'userId=' | sed 's/.*userId=//; s/[^0-9].*//' || true)\"\n\
         case \"$uid\" in ''|*[!0-9]*) uid=\"\" ;; esac\n\
         if [ -n \"$uid\" ] && [ -d \"$media\" ]; then\n\
         probe=\"$media/files/.res\"\n\
         if [ ! -e \"$probe\" ]; then\n\
         probe=\"$media\"\n\
         fi\n\
         owner=\"$(stat -c '%u' \"$probe\" 2>/dev/null || true)\"\n\
         case \"$owner\" in ''|*[!0-9]*) owner=\"\" ;; esac\n\
         if [ -n \"$owner\" ] && [ \"$owner\" != \"$uid\" ]; then\n\
         chown -R \"$uid\" \"$media\"\n\
         restorecon -R \"$media\" 2>/dev/null || true\n\
         fi\n\
         fi\n\
         sync"
    )
}

fn backup_reroll_script(base_folder: &str, label: &str) -> Result<String, &'static str> {
    safe_path(base_folder)?;
    if !base_folder.starts_with("/sdcard/")
        || base_folder.ends_with('/')
        || base_folder.len() > 120
    {
        return Err("ROOT_BACKUP_FOLDER_TIDAK_AMAN");
    }
    if label.is_empty()
        || label.len() > 64
        || label.starts_with('.')
        || label.contains("..")
        || !label.chars().all(|c| c.is_ascii_alphanumeric() || "._-".contains(c))
    {
        return Err("ROOT_BACKUP_LABEL_TIDAK_AMAN");
    }
    Ok(format!(
        "set -eu\n\
         test -z \"$(pidof {GAME_PACKAGE} 2>/dev/null || true)\"\n\
         source='{GAME_PROFILE_PATH}'\n\
         test -f \"$source\"\n\
         destination_dir='{base_folder}/{label}'\n\
         n=2\n\
         while [ -e \"$destination_dir\" ]; do\n\
         destination_dir='{base_folder}/{label}'-\"$n\"\n\
         n=$((n + 1))\n\
         done\n\
         mkdir -p \"$destination_dir\"\n\
         cp -p \"$source\" \"$destination_dir/_LINE_COCOS_PREF_KEY.xml\" 2>/dev/null || cp \"$source\" \"$destination_dir/_LINE_COCOS_PREF_KEY.xml\"\n\
         test -s \"$destination_dir/_LINE_COCOS_PREF_KEY.xml\"\n\
         src_hash=\"$(sha256sum \"$source\" | cut -d ' ' -f 1)\"\n\
         dst_hash=\"$(sha256sum \"$destination_dir/_LINE_COCOS_PREF_KEY.xml\" | cut -d ' ' -f 1)\"\n\
         test \"$src_hash\" = \"$dst_hash\"\n\
         sync\n\
         printf '%s\\n' \"$(basename \"$destination_dir\")\""
    ))
}

fn install_ota_script() -> String {
    format!(
        "set -eu\n\
         apk='{OTA_APK_PATH}'\n\
         test -f \"$apk\"\n\
         size=\"$(stat -c '%s' \"$apk\")\"\n\
         pm install -r -S \"$size\" < \"$apk\""
    )
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RootPath {
    /// HP James: Magisk global mount namespace. Selalu pertama, berhenti di sini.
    MagiskGlobal,
    /// Hanya emulator. Tidak pernah dicoba di HP.
    PlainSuEmulatorOnly,
}

pub fn root_attempt_order(is_emulator: bool) -> &'static [RootPath] {
    if is_emulator {
        &[RootPath::MagiskGlobal, RootPath::PlainSuEmulatorOnly]
    } else {
        &[RootPath::MagiskGlobal]
    }
}

/// Penolakan izin eksplisit tidak pernah di-fallback.
pub fn may_fallback(explicitly_denied: bool, timed_out: bool) -> bool {
    !explicitly_denied && !timed_out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn allowlist_and_path_safety() {
        assert_eq!(RootCommand::StopGame.to_shell().unwrap(),
            "am force-stop com.linecorp.LGRGS");
        // Hanya menyalakan layar dan membuka kunci tanpa PIN.
        assert_eq!(RootCommand::WakeScreen.to_shell().unwrap(),
            "input keyevent 224; wm dismiss-keyguard");
        assert!(RootCommand::HashFile { path: "/data/x; rm -rf /".into() }
            .to_shell().is_err());
        assert!(RootCommand::CopyFile {
            from: "/sdcard/BackupLR/a.xml".into(),
            to: "/data/user/0/com.linecorp.LGRGS/shared_prefs/x.xml".into(),
        }.to_shell().is_ok());
    }

    #[test]
    fn swap_commands_are_allowlisted() {
        let backup = "/data/user/0/com.finals.lr.rustshell/files/profile-backups/backup-abc.xml";
        assert!(RootCommand::BackupActiveProfile { backup_path: backup.into() }
            .to_shell().unwrap().contains("trident"));
        assert!(RootCommand::RestoreProfileBackup { backup_path: backup.into() }
            .to_shell().unwrap().contains("expected"));
        assert!(RootCommand::BackupActiveProfile {
            backup_path: "/data/user/0/com.finals.lr/files/profile-backups/backup-abc.xml".into()
        }.to_shell().is_err(), "folder aplikasi lama tidak disentuh");
        assert!(RootCommand::StageProfileFile {
            source_path: "/sdcard/jahat.tmp".into()
        }.to_shell().is_err());
        assert!(RootCommand::HashFile { path: "/etc/passwd".into() }.to_shell().is_err());
        assert!(RootCommand::VerifyGameStopped.to_shell().unwrap().contains("pidof"));
        assert!(RootCommand::CommitStagedProfile.to_shell().unwrap()
            .contains(".finalslr-profile.tmp"));
    }

    #[test]
    fn reroll_and_ota_commands_are_allowlisted() {
        let reset = RootCommand::ResetRerollSession.to_shell().unwrap();
        assert!(reset.contains("pm clear com.linecorp.LGRGS"));
        assert!(reset.contains("rerollbak"));
        let backup = RootCommand::BackupRerollAccount {
            base_folder: "/sdcard/BackupLR".into(),
            label: "izuku-20261215-1".into(),
        }.to_shell().unwrap();
        assert!(backup.contains("src_hash") && backup.contains("dst_hash"));
        assert!(RootCommand::BackupRerollAccount {
            base_folder: "/data/user/0/jahat".into(),
            label: "x".into(),
        }.to_shell().is_err());
        assert!(RootCommand::BackupRerollAccount {
            base_folder: "/sdcard/BackupLR".into(),
            label: "../jahat".into(),
        }.to_shell().is_err());
        assert!(RootCommand::InstallOtaApk.to_shell().unwrap()
            .contains("com.finals.lr.rustshell/files/ota/latest.apk"));
        assert!(RootCommand::CheckVpn.to_shell().unwrap().contains("ip -o link"));
    }

    #[test]
    fn hp_never_falls_back() {
        assert_eq!(root_attempt_order(false), &[RootPath::MagiskGlobal]);
        assert!(!may_fallback(true, false));
        assert!(!may_fallback(false, true));
    }
}
