//! Rencana swap profil: urutan langkah aman diputuskan di core, shell
//! hanya menjalankan perintah root allowlist satu per satu.
//!
//! Urutan wajib (perilaku terbukti aplikasi lama): game dihentikan dan
//! terbukti berhenti, profil aktif dibackup + hash diverifikasi, profil
//! baru di-stage + hash diverifikasi, game dicek berhenti lagi, commit
//! atomik dengan nama yang dibutuhkan game, hash aktif diverifikasi.
//! Gagal di titik mana pun sesudah backup berarti rollback ke backup,
//! bukan membiarkan profil setengah terpasang. Isi file profil tidak
//! pernah dibaca di sini; yang dibandingkan hanya hash SHA-256.

use crate::profile::GAME_PROFILE_FILENAME;
use crate::root::GAME_PACKAGE;

/// Folder privat shell Rust. Beda dari aplikasi lama
/// (`com.finals.lr`) supaya backup dua aplikasi tidak bercampur.
pub const SHELL_PACKAGE: &str = "com.finals.lr.rustshell";
pub const GAME_PROFILE_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/_LINE_COCOS_PREF_KEY.xml";
pub const GAME_STAGED_PATH: &str =
    "/data/user/0/com.linecorp.LGRGS/shared_prefs/.finalslr-profile.tmp";
pub const BACKUP_DIRECTORY: &str =
    "/data/user/0/com.finals.lr.rustshell/files/profile-backups";
pub const STAGING_DIRECTORY: &str =
    "/data/user/0/com.finals.lr.rustshell/files/profile-staging";

/// Batas ukuran berkas profil, sama dengan aplikasi lama.
pub const MAX_PROFILE_BYTES: u64 = 2 * 1024 * 1024;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SwapStep {
    CheckRoot,
    StopGame,
    VerifyGameStopped,
    HashActiveBefore,
    BackupActive,
    VerifyBackupHash,
    StageProfile,
    VerifyStagedHash,
    VerifyGameStoppedAgain,
    CommitStaged,
    VerifyActiveHash,
}

impl SwapStep {
    pub fn label(self) -> &'static str {
        match self {
            SwapStep::CheckRoot => "Cek root Magisk",
            SwapStep::StopGame => "Hentikan game",
            SwapStep::VerifyGameStopped => "Buktikan game berhenti",
            SwapStep::HashActiveBefore => "Hash profil aktif",
            SwapStep::BackupActive => "Backup profil aktif",
            SwapStep::VerifyBackupHash => "Verifikasi hash backup",
            SwapStep::StageProfile => "Siapkan profil baru",
            SwapStep::VerifyStagedHash => "Verifikasi hash profil baru",
            SwapStep::VerifyGameStoppedAgain => "Cek game tetap berhenti",
            SwapStep::CommitStaged => "Pasang profil baru",
            SwapStep::VerifyActiveHash => "Verifikasi hash terpasang",
        }
    }

    /// Rollback hanya bila profil aktif mungkin sudah berubah,
    /// yaitu commit sudah dicoba. Gagal sebelum commit (termasuk
    /// hash backup tidak cocok) = batal tanpa menyentuh profil
    /// aktif yang sehat (audit 1.0.6).
    pub fn rollback_required_on_failure(self) -> bool {
        matches!(self, SwapStep::CommitStaged | SwapStep::VerifyActiveHash)
    }
}

/// Urutan langkah swap. Tidak ada jalan pintas: commit tidak pernah
/// mendahului backup dan verifikasi hash.
pub const SWAP_STEPS: &[SwapStep] = &[
    SwapStep::CheckRoot,
    SwapStep::StopGame,
    SwapStep::VerifyGameStopped,
    SwapStep::HashActiveBefore,
    SwapStep::BackupActive,
    SwapStep::VerifyBackupHash,
    SwapStep::StageProfile,
    SwapStep::VerifyStagedHash,
    SwapStep::VerifyGameStoppedAgain,
    SwapStep::CommitStaged,
    SwapStep::VerifyActiveHash,
];

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct SwapPlan {
    pub account_name: String,
    pub backup_path: String,
    pub staging_path: String,
    pub target_path: String,
    pub target_filename: String,
    pub game_package: String,
}

fn safe_segment(value: &str) -> bool {
    !value.is_empty()
        && value.len() <= 100
        && value
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || "._-".contains(c))
        && !value.contains("..")
}

impl SwapPlan {
    /// `backup_name` dan `staging_name` dibuat shell (acak, tanpa nama
    /// akun) dan divalidasi ketat di sini sebelum jadi path root.
    pub fn new(
        account_name: &str,
        backup_name: &str,
        staging_name: &str,
    ) -> Result<Self, &'static str> {
        if account_name.trim().is_empty() {
            return Err("SWAP_AKUN_KOSONG");
        }
        if !safe_segment(backup_name) || !backup_name.ends_with(".xml") {
            return Err("SWAP_NAMA_BACKUP_TIDAK_AMAN");
        }
        if !safe_segment(staging_name) || !staging_name.ends_with(".tmp") {
            return Err("SWAP_NAMA_STAGING_TIDAK_AMAN");
        }
        Ok(Self {
            account_name: account_name.trim().to_string(),
            backup_path: format!("{BACKUP_DIRECTORY}/{backup_name}"),
            staging_path: format!("{STAGING_DIRECTORY}/{staging_name}"),
            target_path: GAME_PROFILE_PATH.into(),
            target_filename: GAME_PROFILE_FILENAME.into(),
            game_package: GAME_PACKAGE.into(),
        })
    }

    pub fn steps(&self) -> &'static [SwapStep] {
        SWAP_STEPS
    }
}

/// Keputusan sesudah satu langkah selesai: lanjut, selesai, atau rollback.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SwapDecision {
    Continue(SwapStep),
    Done,
    Rollback,
    AbortBeforeBackup,
}

pub fn decide_after(step: SwapStep, succeeded: bool) -> SwapDecision {
    if !succeeded {
        return if step.rollback_required_on_failure() {
            SwapDecision::Rollback
        } else {
            SwapDecision::AbortBeforeBackup
        };
    }
    let index = SWAP_STEPS.iter().position(|s| *s == step);
    match index {
        Some(i) if i + 1 < SWAP_STEPS.len() => SwapDecision::Continue(SWAP_STEPS[i + 1]),
        _ => SwapDecision::Done,
    }
}

/// Hash yang dibandingkan harus SHA-256 hex penuh; hash kosong/pendek
/// tidak pernah dianggap cocok.
pub fn hashes_match(expected: &str, actual: &str) -> bool {
    let valid = |h: &str| h.len() == 64 && h.chars().all(|c| c.is_ascii_hexdigit());
    valid(expected) && valid(actual) && expected.eq_ignore_ascii_case(actual)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn plan_paths_and_target_filename() {
        let plan = SwapPlan::new("Cony-3", "backup-abc.xml", "profile-abc.tmp").unwrap();
        assert_eq!(
            plan.backup_path,
            "/data/user/0/com.finals.lr.rustshell/files/profile-backups/backup-abc.xml"
        );
        assert_eq!(plan.target_filename, "_LINE_COCOS_PREF_KEY.xml");
        assert!(plan.target_path.ends_with("/shared_prefs/_LINE_COCOS_PREF_KEY.xml"));
        assert!(SwapPlan::new("Cony-3", "../jahat.xml", "profile-abc.tmp").is_err());
        assert!(SwapPlan::new(" ", "backup-abc.xml", "profile-abc.tmp").is_err());
        assert!(SwapPlan::new("Cony-3", "backup-abc.xml", "profile-abc.xml").is_err());
    }

    #[test]
    fn commit_never_before_backup_and_hash() {
        let position = |step: SwapStep| SWAP_STEPS.iter().position(|s| *s == step).unwrap();
        assert!(position(SwapStep::StopGame) < position(SwapStep::BackupActive));
        assert!(position(SwapStep::BackupActive) < position(SwapStep::VerifyBackupHash));
        assert!(position(SwapStep::VerifyStagedHash) < position(SwapStep::CommitStaged));
        assert!(position(SwapStep::VerifyGameStoppedAgain) < position(SwapStep::CommitStaged));
        assert_eq!(SWAP_STEPS.last(), Some(&SwapStep::VerifyActiveHash));
    }

    #[test]
    fn failure_decisions() {
        assert_eq!(
            decide_after(SwapStep::CheckRoot, false),
            SwapDecision::AbortBeforeBackup
        );
        assert_eq!(
            decide_after(SwapStep::VerifyBackupHash, false),
            SwapDecision::AbortBeforeBackup
        );
        assert_eq!(
            decide_after(SwapStep::StageProfile, false),
            SwapDecision::AbortBeforeBackup
        );
        assert_eq!(
            decide_after(SwapStep::CommitStaged, false),
            SwapDecision::Rollback
        );
        assert_eq!(
            decide_after(SwapStep::VerifyActiveHash, false),
            SwapDecision::Rollback
        );
        assert_eq!(decide_after(SwapStep::VerifyActiveHash, true), SwapDecision::Done);
    }

    #[test]
    fn hash_match_is_strict() {
        let hash = "a".repeat(64);
        assert!(hashes_match(&hash, &hash.to_uppercase()));
        assert!(!hashes_match("", ""));
        assert!(!hashes_match(&hash, &"b".repeat(64)));
        assert!(!hashes_match("abc", "abc"));
    }
}
