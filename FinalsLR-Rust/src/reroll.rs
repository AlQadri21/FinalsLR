//! State machine REROLL: reset -> login -> tutorial -> stage -> 7D ->
//! tiket -> gift-box -> gacha -> cek kartu -> backup. Akun kuning dilarang.
//! OCR tidak terbaca bukan vonis zonk: needs-review, tidak di-reset.

use crate::config::{normalize_name, RerollConfig};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AccountMark {
    Yellow,
    NotYellow,
    Unknown,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RerollStage {
    Reset,
    Login,
    Tutorial,
    Stage,
    SevenDay,
    Ticket,
    GiftBox,
    Gacha,
    CheckCard,
    Backup,
}

#[derive(Clone, Debug, PartialEq)]
pub enum Verdict {
    /// Target ketemu, nama target sesuai tulisan James.
    Pass(String),
    /// Kartu terbaca konsisten dan bukan target.
    FailConfirmed,
    /// OCR kosong/bertentangan: arsip needs-review, jangan reset.
    NeedsReview,
}

/// Nilai semua kandidat OCR kartu, bukan cuma kandidat pertama.
pub fn judge(candidates: &[String], targets: &[String]) -> Verdict {
    let readable: Vec<String> = candidates
        .iter()
        .map(|c| normalize_name(c))
        .filter(|c| c.len() >= 3)
        .collect();
    if readable.is_empty() {
        return Verdict::NeedsReview;
    }
    for target in targets {
        let t = normalize_name(target);
        if t.len() < 4 {
            continue;
        }
        if readable.iter().any(|c| c.contains(&t) || t.contains(c.as_str())) {
            return Verdict::Pass(target.clone());
        }
    }
    // Konsisten = semua kandidat terbaca menunjuk nama yang sama-ish.
    let first = &readable[0];
    if readable.iter().all(|c| c == first || c.contains(first.as_str()) || first.contains(c.as_str())) {
        Verdict::FailConfirmed
    } else {
        Verdict::NeedsReview
    }
}

#[derive(Clone, Debug, PartialEq)]
pub enum RerollAction {
    Work(RerollStage),
    Backup { target: String },
    ArchiveNeedsReview,
    NextAttempt { attempt: u32 },
    Stop(&'static str),
}

#[derive(Debug)]
pub struct RerollRun {
    config: RerollConfig,
    attempt: u32,
    ticket_pulled: bool,
}

impl RerollRun {
    pub fn new(config: RerollConfig) -> Result<Self, &'static str> {
        let config = config.normalized();
        config.validate()?;
        Ok(Self { config, attempt: 1, ticket_pulled: false })
    }

    pub fn attempt(&self) -> u32 {
        self.attempt
    }

    /// Gerbang awal attempt: akun kuning/unknown tidak pernah di-reroll.
    pub fn begin_attempt(&self, mark: AccountMark) -> RerollAction {
        match mark {
            AccountMark::Yellow => RerollAction::Stop("REROLL_YELLOW_FORBIDDEN"),
            AccountMark::Unknown => RerollAction::Stop("REROLL_MARK_UNKNOWN"),
            AccountMark::NotYellow => RerollAction::Work(RerollStage::Reset),
        }
    }

    pub fn on_ticket_pulled(&mut self) {
        self.ticket_pulled = true;
    }

    /// Stop sesudah tiket ditarik: akun wajib diarsip dulu, tidak hilang.
    pub fn on_stop_requested(&self) -> RerollAction {
        if self.ticket_pulled {
            RerollAction::ArchiveNeedsReview
        } else {
            RerollAction::Stop("DIHENTIKAN_PENGGUNA")
        }
    }

    pub fn on_verdict(&mut self, verdict: Verdict) -> RerollAction {
        match verdict {
            Verdict::Pass(target) => RerollAction::Backup { target },
            Verdict::NeedsReview => RerollAction::ArchiveNeedsReview,
            Verdict::FailConfirmed => {
                if self.attempt >= self.config.max_attempts {
                    RerollAction::Stop("REROLL_MAX_ATTEMPTS")
                } else {
                    self.attempt += 1;
                    self.ticket_pulled = false;
                    RerollAction::NextAttempt { attempt: self.attempt }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn target_in_later_candidate_is_found() {
        let targets = vec!["izuku".to_string()];
        let cands = vec!["Cony".to_string(), "Izuku Midoriya".to_string()];
        assert_eq!(judge(&cands, &targets), Verdict::Pass("izuku".into()));
    }

    #[test]
    fn unreadable_is_needs_review_not_fail() {
        let targets = vec!["izuku".to_string()];
        assert_eq!(judge(&[], &targets), Verdict::NeedsReview);
        assert_eq!(
            judge(&["Brown".into(), "Cony".into()], &targets),
            Verdict::NeedsReview
        );
        assert_eq!(
            judge(&["Brown".into(), "brown".into()], &targets),
            Verdict::FailConfirmed
        );
    }

    #[test]
    fn yellow_forbidden_and_stop_after_pull_archives() {
        let mut run = RerollRun::new(RerollConfig::default()).unwrap();
        assert_eq!(run.begin_attempt(AccountMark::Yellow),
            RerollAction::Stop("REROLL_YELLOW_FORBIDDEN"));
        run.on_ticket_pulled();
        assert_eq!(run.on_stop_requested(), RerollAction::ArchiveNeedsReview);
    }
}
