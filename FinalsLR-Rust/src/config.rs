//! Config NEW dan REROLL terpisah, persis pemisahan fitur v0.7.18+.
//! Tidak ada config global yang bisa membuat dua fitur bertabrakan.

#[derive(Clone, Debug, PartialEq)]
pub struct NewConfig {
    /// Akun dicentang, urutan centang = urutan proses.
    pub checked_accounts: Vec<String>,
    pub claim_7d: bool,
    pub claim_gift_box: bool,
    pub skip_done_today: bool,
    /// Pakai manual dari overlay: login sampai Lobby terbukti lalu
    /// berhenti (tanpa 7D/Gift Box/Catat). Akun tidak ditandai selesai.
    pub login_only: bool,
}

impl Default for NewConfig {
    fn default() -> Self {
        Self {
            checked_accounts: Vec::new(),
            claim_7d: true,
            claim_gift_box: true,
            skip_done_today: true,
            login_only: false,
        }
    }
}

impl NewConfig {
    /// Akun yang benar-benar diproses: hanya yang dicentang, urutan centang,
    /// yang sudah selesai hari ini dilewati bila toggle menyala.
    pub fn accounts_to_run<'a>(&'a self, done_today: &[String]) -> Vec<&'a str> {
        self.checked_accounts
            .iter()
            .map(String::as_str)
            .filter(|a| !(self.skip_done_today && done_today.iter().any(|d| d == a)))
            .fold(Vec::new(), |mut acc: Vec<&str>, a| {
                if !acc.iter().any(|x| x.eq_ignore_ascii_case(a)) { acc.push(a); }
                acc
            })
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PullMode {
    Multi,
    Single,
}

#[derive(Clone, Debug, PartialEq)]
pub struct RerollConfig {
    pub targets: Vec<String>,
    pub max_attempts: u32,
    pub pull_mode: PullMode,
    pub backup_folder: String,
    pub reset_session: bool,
    /// REROLL manual saja. Tidak ada jadwal otomatis, keputusan James.
    pub schedule_enabled: bool,
}

impl Default for RerollConfig {
    fn default() -> Self {
        Self {
            targets: vec!["izuku".into(), "katsuki".into(), "shoto".into()],
            max_attempts: 20,
            pull_mode: PullMode::Multi,
            backup_folder: "/sdcard/BackupLR".into(),
            reset_session: true,
            schedule_enabled: false,
        }
    }
}

impl RerollConfig {
    pub fn normalized(mut self) -> Self {
        let mut seen = Vec::new();
        self.targets.retain(|t| {
            let key = normalize_name(t);
            if key.is_empty() || seen.contains(&key) {
                false
            } else {
                seen.push(key);
                true
            }
        });
        self.targets.truncate(20);
        self.max_attempts = self.max_attempts.clamp(1, 100);
        self.schedule_enabled = false; // manual saja, tidak bisa dihidupkan config
        self
    }

    /// Target kosong = run ditolak sebelum reset sesi apa pun.
    pub fn validate(&self) -> Result<(), &'static str> {
        if self.targets.iter().all(|t| normalize_name(t).is_empty()) {
            return Err("REROLL_TARGET_EMPTY");
        }
        if self.targets.len() > 20
            || self.targets.iter().any(|t| normalize_name(t).chars().count() < 4)
        {
            return Err("REROLL_TARGET_INVALID");
        }
        if !self.reset_session && self.max_attempts > 1 {
            return Err("REROLL_RESET_OFF_MAX_ONE");
        }
        if !self.backup_folder.starts_with("/sdcard/")
            || self.backup_folder.contains("/Android/data/")
            || self.backup_folder.contains("..")
        {
            return Err("REROLL_BACKUP_FOLDER_INVALID");
        }
        Ok(())
    }
}

/// Normalisasi nama untuk pencocokan OCR: huruf kecil, hanya alfanumerik.
pub fn normalize_name(s: &str) -> String {
    s.chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(|c| c.to_lowercase())
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn new_only_checked_in_check_order_skip_done() {
        let cfg = NewConfig {
            checked_accounts: vec!["b".into(), "a".into(), "c".into()],
            ..Default::default()
        };
        assert_eq!(cfg.accounts_to_run(&["a".into()]), vec!["b", "c"]);
        let cfg2 = NewConfig { skip_done_today: false, ..cfg };
        assert_eq!(cfg2.accounts_to_run(&["a".into()]), vec!["b", "a", "c"]);
    }

    #[test]
    fn reroll_empty_target_rejected_and_schedule_forced_off() {
        let cfg = RerollConfig { targets: vec![], schedule_enabled: true, ..Default::default() }
            .normalized();
        assert_eq!(cfg.validate(), Err("REROLL_TARGET_EMPTY"));
        assert!(!cfg.schedule_enabled);
    }
}

#[cfg(test)]
mod audit_106_tests {
    use super::*;
    #[test]
    fn accounts_to_run_dedupes_case_insensitive() {
        let cfg = NewConfig { checked_accounts: vec!["A".into(),"a".into(),"B".into()], ..Default::default() };
        assert_eq!(cfg.accounts_to_run(&[]), vec!["A","B"]);
    }
    #[test]
    fn reroll_config_rejects_short_target_reset_off_multi_and_game_folder() {
        assert_eq!(RerollConfig{targets:vec!["ab".into()],..Default::default()}.validate(), Err("REROLL_TARGET_INVALID"));
        assert_eq!(RerollConfig{reset_session:false,max_attempts:2,..Default::default()}.validate(), Err("REROLL_RESET_OFF_MAX_ONE"));
        assert_eq!(RerollConfig{backup_folder:"/sdcard/Android/data/x".into(),..Default::default()}.validate(), Err("REROLL_BACKUP_FOLDER_INVALID"));
    }
}
