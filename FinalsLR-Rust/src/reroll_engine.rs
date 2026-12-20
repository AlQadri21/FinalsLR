//! Engine REROLL penuh: satu observasi masuk, satu perintah keluar,
//! pola yang sama dengan `new_engine.rs`. Perilaku patokan aplikasi
//! lama v0.7.25 (`RerollEngine`/`RerollJudge`/`RerollAwareness`):
//! reset sesi hanya sesudah konfirmasi, Guest Login, Terms disiplin,
//! tutorial skip, stage 1, lobby, 7D dulu, Gift Box, banner gacha,
//! pull rubi multi/satuan lalu pull tiket, TEAM dicek dari SEMUA
//! kandidat OCR, verdict target/zonk/needs-review, backup target ke
//! folder backup, zonk/needs-review diarsip ke folder zonk, lanjut
//! sampai maks percobaan.
//!
//! Shell bertugas: screenshot + template/OCR menjadi
//! [`RerollObservation`], menjalankan tap/reset/backup, dan
//! melaporkan hasil backup lewat `on_backup_finished`. Core tidak
//! menyentuh layar, file, atau isi profil `.xml`.
//!
//! Anti-loss (aturan terpenting modul ini): begitu pull tercatat
//! (`pull_recorded`, diset SEBELUM perintah pull dikeluarkan), sesi
//! tidak boleh di-reset dan attempt berikutnya tidak boleh mulai
//! sebelum arsip terbukti (folder non-kosong + hash terverifikasi
//! dilaporkan shell). Stop sesudah pull berubah menjadi arsip
//! needs-review dulu. Shell WAJIB menyimpan [`RerollEngine::serialize`]
//! sesudah setiap langkah dan sebelum menjalankan perintahnya, lalu
//! memulihkan dengan [`RerollEngine::deserialize`] sesudah restart;
//! state hasil pulihan tetap mengunci reset sampai arsip terbukti.

use crate::config::{normalize_name, PullMode, RerollConfig};
use crate::new_engine::EngineLog;
use crate::terms::{TermsAction, TermsSession, SETTLE_MS};
use crate::{Point, StableGate};

const POLL_MS: u64 = 120;
const POST_TAP_MS: u64 = 180;
const MAX_LOGIN_TAPS: u32 = 6;
const MAX_POPUP_TAPS: u32 = 40;
const MAX_TUTORIAL_TAPS: u32 = 20;
const MAX_STAGE_TAPS: u32 = 60;
const MAX_SEVEN_TAPS: u32 = 12;
const MAX_GIFT_TAPS: u32 = 12;
const MAX_BANNER_TAPS: u32 = 12;
const MAX_REVEAL_TAPS: u32 = 45;
const MAX_TEAM_READS: u32 = 6;
const MAX_SEVEN_RECHECK_CYCLES: u32 = 2;
const MAX_RELOGS_PER_ATTEMPT: u32 = 2;
const ATTEMPT_TIMEOUT_MS: u64 = 30 * 60_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct RerollEngineOptions {
    /// Lanjut attempt berikutnya sesudah target tersimpan (bawaan lama).
    pub continue_after_target_found: bool,
    /// Arsipkan akun zonk ke folder zonk sebelum reset (bawaan lama).
    /// Mematikan ini berarti James eksplisit membuang zonk terbukti
    /// tanpa arsip; needs-review dan target tetap wajib arsip.
    pub backup_non_target: bool,
}

impl Default for RerollEngineOptions {
    fn default() -> Self {
        Self { continue_after_target_found: true, backup_non_target: true }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum RerollPhase {
    Idle,
    AwaitingReset,
    GuestLogin,
    Terms,
    TutorialSkip,
    StageOne,
    Lobby,
    SevenDay,
    GiftBox,
    GachaBanner,
    Gacha,
    PullReveal,
    TeamCheck,
    AwaitingArchive,
    BackupFailed,
    Finished,
    Failed,
    Stopped,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ArchiveKind {
    Target,
    Zonk,
    NeedsReview,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AttemptVerdict {
    Target,
    Zonk,
    NeedsReview,
    Aborted,
    Timeout,
    Stopped,
}

impl AttemptVerdict {
    pub fn label(self) -> &'static str {
        match self {
            AttemptVerdict::Target => "TARGET",
            AttemptVerdict::Zonk => "BUKAN_TARGET",
            AttemptVerdict::NeedsReview => "NEEDS_REVIEW",
            AttemptVerdict::Aborted => "ABORT",
            AttemptVerdict::Timeout => "TIMEOUT",
            AttemptVerdict::Stopped => "STOPPED",
        }
    }
}

/// Hasil satu attempt, setara log `hasil-attempt` aplikasi lama:
/// durasi, verdict, nama Ranger, folder backup.
#[derive(Clone, Debug, PartialEq)]
pub struct AttemptResult {
    pub stats: crate::stats::AccountStats,
    pub attempt: u32,
    pub started_ms: u64,
    pub finished_ms: u64,
    pub duration_ms: u64,
    pub verdict: AttemptVerdict,
    pub ranger_name: Option<String>,
    pub seen_names: Vec<String>,
    pub backup_folder: Option<String>,
    pub reason: Option<String>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PullKind {
    RubyMulti,
    RubySingle,
    Ticket,
}

#[derive(Clone, Debug, PartialEq)]
pub enum RerollAction {
    Wait { wait_ms: u64 },
    Tap { point: Point, wait_ms: u64, label: &'static str },
    Swipe { from: Point, to: Point, wait_ms: u64, label: &'static str },
    /// Shell: hentikan game, reset sesi, buka game, lalu lapor
    /// `on_session_ready`. Hanya dikeluarkan bila reset terkonfirmasi
    /// dan tidak ada pull belum terarsip.
    ResetSession,
    /// Shell: buka game tanpa reset (reset dimatikan di setting /
    /// relog akun yang sama), lalu lapor `on_session_ready` bila
    /// dari fase AwaitingReset.
    LaunchGame,
    /// Pull tercatat di core sebelum perintah ini keluar. Shell
    /// simpan state dulu, baru tap.
    Pull { point: Point, kind: PullKind, wait_ms: u64 },
    /// Kembali dari gacha menuju TEAM (tap back/My Team bila titik ada).
    GoToTeam { point: Option<Point>, wait_ms: u64 },
    /// Kembali mengecek 7D karena tiket tidak terbukti di gacha.
    RecheckSevenDay { point: Option<Point>, wait_ms: u64 },
    /// Shell: hentikan game, backup akun target, verifikasi hash,
    /// lapor `on_backup_finished`.
    BackupTarget { label: String, backup_folder: String },
    ArchiveZonk { label: String, backup_folder: String },
    ArchiveNeedsReview { reason: String, backup_folder: String },
    Done { found_target: bool, saved_count: u32 },
    Fail { code: &'static str },
    Stopped,
}

#[derive(Clone, Debug)]
pub struct RerollOut {
    pub action: RerollAction,
    pub phase: RerollPhase,
    pub attempt: u32,
    pub stage: &'static str,
    pub detail: String,
    pub logs: Vec<EngineLog>,
    /// Overlay harus sembunyi selama Terms.
    pub terms_hold: bool,
    /// Terisi tepat saat satu attempt selesai dicatat.
    pub attempt_result: Option<AttemptResult>,
}

/// Observasi satu frame dari shell. Titik `Some` berarti template
/// bukti terlihat usable di 2340x1080; flag `*_done/verified`
/// berarti shell punya bukti tahap itu selesai (template/warna),
/// bukan tebakan. `popup_close_point` hanya untuk popup penghalang,
/// bukan tombol X panel yang sedang dikerjakan.
#[derive(Clone, Debug, Default)]
pub struct RerollObservation {
    pub guest_login_point: Option<Point>,
    pub tap_to_start_point: Option<Point>,
    pub terms_checkboxes: Option<Vec<(Point, bool)>>,
    pub terms_agree_point: Option<Point>,
    pub tutorial_skip_point: Option<Point>,
    pub stage_one_point: Option<Point>,
    pub stage_one_done: bool,
    pub lobby: bool,
    pub seven_day_point: Option<Point>,
    pub seven_day_verified: bool,
    pub gift_box_point: Option<Point>,
    pub gift_box_done: bool,
    pub gacha_banner_point: Option<Point>,
    pub gacha_open: bool,
    pub pull_multi_point: Option<Point>,
    pub pull_single_point: Option<Point>,
    /// Tombol pull tiket terbukti ada di layar gacha.
    pub ticket_pull_point: Option<Point>,
    /// Rubi tidak cukup / pull rubi terbukti habis.
    pub pulls_exhausted: bool,
    pub reveal_point: Option<Point>,
    pub back_point: Option<Point>,
    pub team_point: Option<Point>,
    /// `Some` hanya saat layar TEAM dan OCR sudah dijalankan;
    /// `Some(vec![])` = OCR kosong (needs-review, bukan zonk).
    pub team_ocr_candidates: Option<Vec<String>>,
    pub popup_close_point: Option<Point>,
}

/// Folder arsip zonk/needs-review, aturan aplikasi lama:
/// `BackupLR` -> `BackupLRS`, selain itu tambah `-zonk`.
pub fn discard_folder(base_folder: &str) -> String {
    if base_folder.ends_with("BackupLR") {
        format!("{base_folder}S")
    } else {
        format!("{base_folder}-zonk")
    }
}

const SAMPAH_TOKENS: &[&str] = &[
    "inuse", "inus", "expup", "lv", "lvl", "level", "max", "new",
    "equip", "equipped", "empty", "none", "gear", "team", "sortby",
];

fn simplify(text: &str) -> String {
    text.chars()
        .filter(|c| c.is_ascii_alphanumeric())
        .flat_map(|c| c.to_lowercase())
        .collect()
}

/// Cocokkan satu kandidat OCR ke target, tahan salah baca umum
/// (`1zuku`/`lzuku` -> izuku, `Sh0to` -> shoto) dan fuzzy >= 0,78,
/// persis `RerollJudge.matchTarget` aplikasi lama. Nama yang
/// dikembalikan ejaan target sebagaimana dicatat James.
pub fn match_target_name(candidate: &str, targets: &[String]) -> Option<String> {
    let s = simplify(candidate);
    if s.is_empty() {
        return None;
    }
    let s_norm: String = if s.chars().filter(|c| c.is_alphabetic()).count() >= 3 {
        s.chars()
            .map(|ch| match ch {
                '0' => 'o',
                '1' => 'i',
                '5' => 's',
                other => other,
            })
            .collect()
    } else {
        s.clone()
    };
    let normalized: Vec<(String, String)> = targets
        .iter()
        .filter_map(|t| {
            let clean = simplify(t);
            if clean.is_empty() { None } else { Some((clean, t.trim().to_string())) }
        })
        .collect();
    for cand in [&s, &s_norm] {
        for (target_clean, target_out) in &normalized {
            if cand.contains(target_clean.as_str()) {
                return Some(target_out.clone());
            }
            if target_clean.len() < 4 {
                continue;
            }
            for piece in word_pieces(cand) {
                if sequence_similarity_ratio(target_clean, &piece) >= 0.78 {
                    return Some(target_out.clone());
                }
            }
        }
    }
    None
}

fn word_pieces(s: &str) -> Vec<String> {
    let mut pieces = Vec::new();
    let mut current = String::new();
    for ch in s.chars() {
        if ch.is_ascii_lowercase() {
            current.push(ch);
        } else {
            if current.len() >= 4 {
                pieces.push(current.clone());
            }
            current.clear();
        }
    }
    if current.len() >= 4 {
        pieces.push(current);
    }
    pieces
}

/// Rasio kemiripan setara Python difflib SequenceMatcher.ratio().
fn sequence_similarity_ratio(a: &str, b: &str) -> f64 {
    if a.is_empty() && b.is_empty() {
        return 1.0;
    }
    let total = a.len() + b.len();
    if total == 0 {
        return 1.0;
    }
    let matches = count_matching_chars(a.as_bytes(), 0, a.len(), b.as_bytes(), 0, b.len());
    (2.0 * matches as f64) / total as f64
}

fn count_matching_chars(
    a: &[u8], a_start: usize, a_end: usize,
    b: &[u8], b_start: usize, b_end: usize,
) -> usize {
    let (mut best_len, mut best_i, mut best_j) = (0usize, a_start, b_start);
    let mut prev = vec![0usize; b_end - b_start + 1];
    let mut curr = vec![0usize; b_end - b_start + 1];
    for i in a_start..a_end {
        for j in b_start..b_end {
            let b_idx = j - b_start;
            if a[i] == b[j] {
                let run = prev[b_idx] + 1;
                curr[b_idx + 1] = run;
                if run > best_len {
                    best_len = run;
                    best_i = i + 1 - run;
                    best_j = j + 1 - run;
                }
            } else {
                curr[b_idx + 1] = 0;
            }
        }
        std::mem::swap(&mut prev, &mut curr);
        curr.iter_mut().for_each(|v| *v = 0);
    }
    if best_len == 0 {
        return 0;
    }
    best_len
        + count_matching_chars(a, a_start, best_i, b, b_start, best_j)
        + count_matching_chars(a, best_i + best_len, a_end, b, best_j + best_len, b_end)
}

/// Saring kandidat OCR menjadi nama Ranger rapi tanpa duplikat.
pub fn extract_ranger_names(candidates: &[String]) -> Vec<String> {
    let mut result: Vec<String> = Vec::new();
    let mut seen: Vec<String> = Vec::new();
    for raw in candidates {
        let trimmed = raw.trim();
        if trimmed.chars().count() < 4 {
            continue;
        }
        if trimmed.chars().all(|c| c.is_ascii_digit() || " /:.+-".contains(c)) {
            continue;
        }
        let key = simplify(trimmed);
        if key.is_empty()
            || SAMPAH_TOKENS.contains(&key.as_str())
            || seen.contains(&key)
            || (key.starts_with("lv") && key[2..].chars().next().is_some_and(|c| c.is_ascii_digit()))
        {
            continue;
        }
        seen.push(key);
        let formatted = if trimmed == trimmed.to_uppercase()
            && trimmed.chars().any(|c| c.is_alphabetic())
        {
            let lower = trimmed.to_lowercase();
            let mut chars = lower.chars();
            match chars.next() {
                Some(first) => first.to_uppercase().collect::<String>() + chars.as_str(),
                None => lower,
            }
        } else {
            trimmed.to_string()
        };
        result.push(formatted);
    }
    result
}

#[derive(Clone, Debug, PartialEq)]
pub enum TeamJudgement {
    Target(String),
    /// Ada nama terbaca dan tidak ada target di kandidat mana pun.
    /// Zonk final tetap butuh konsistensi kartu pertama antar-bacaan
    /// di engine; satu bacaan saja belum vonis.
    Readable { first_name: String, names: Vec<String> },
    Empty,
}

/// Nilai SEMUA kandidat OCR TEAM, bukan cuma kandidat pertama.
pub fn judge_team_candidates(candidates: &[String], targets: &[String]) -> TeamJudgement {
    for candidate in candidates {
        if let Some(hit) = match_target_name(candidate, targets) {
            return TeamJudgement::Target(hit);
        }
    }
    let names = extract_ranger_names(candidates);
    match names.first() {
        Some(first) => TeamJudgement::Readable { first_name: first.clone(), names },
        None => TeamJudgement::Empty,
    }
}

/// Label folder aman arsip zonk dari nama terlihat.
pub fn sanitize_discard_label(names: &[String]) -> String {
    let joined = names
        .iter()
        .map(|n| n.trim().to_lowercase())
        .collect::<Vec<_>>()
        .join("-");
    let mut label: String = joined
        .chars()
        .map(|c| if c.is_ascii_alphanumeric() || c == '_' || c == '-' { c } else { '-' })
        .collect();
    label = label.trim_matches('-').chars().take(48).collect();
    label = label.trim_matches('-').to_string();
    if label.chars().next().is_some_and(|c| c.is_ascii_alphanumeric()) {
        label
    } else {
        "non-target".into()
    }
}

pub struct RerollEngine {
    config: RerollConfig,
    options: RerollEngineOptions,
    phase: RerollPhase,
    attempt: u32,
    attempt_started_ms: u64,
    phase_started_ms: u64,
    terms: TermsSession,
    terms_seen: bool,
    terms_absent_gate: StableGate,
    terms_scrolls: u32,
    login_taps: u32,
    popup_taps: u32,
    tutorial_taps: u32,
    stage_taps: u32,
    seven_taps: u32,
    gift_taps: u32,
    banner_taps: u32,
    reveal_taps: u32,
    reveal_absent_gate: StableGate,
    team_back_taps: u32,
    team_back_last_ms: Option<u64>,
    stage_done: bool,
    seven_done: bool,
    gift_done: bool,
    ruby_pulls: u32,
    ticket_pulled: bool,
    pull_recorded: bool,
    archive_proven: bool,
    archive_kind: Option<ArchiveKind>,
    pending_verdict: Option<AttemptVerdict>,
    pending_ranger: Option<String>,
    pending_reason: Option<String>,
    seen_names: Vec<String>,
    first_card: Option<(String, u32)>,
    team_reads: u32,
    seven_recheck_cycles: u32,
    relogs: u32,
    saved_count: u32,
    stop_pending: bool,
    backup_failures: u32,
    results: Vec<AttemptResult>,
}

impl RerollEngine {
    pub fn new(config: RerollConfig) -> Result<Self, &'static str> {
        Self::with_options(config, RerollEngineOptions::default())
    }

    pub fn with_options(
        config: RerollConfig,
        options: RerollEngineOptions,
    ) -> Result<Self, &'static str> {
        let config = config.normalized();
        config.validate()?;
        Ok(Self {
            config,
            options,
            phase: RerollPhase::Idle,
            attempt: 0,
            attempt_started_ms: 0,
            phase_started_ms: 0,
            terms: TermsSession::new(),
            terms_seen: false,
            terms_absent_gate: StableGate::new(),
            terms_scrolls: 0,
            login_taps: 0,
            popup_taps: 0,
            tutorial_taps: 0,
            stage_taps: 0,
            seven_taps: 0,
            gift_taps: 0,
            banner_taps: 0,
            reveal_taps: 0,
            reveal_absent_gate: StableGate::new(),
            team_back_taps: 0,
            team_back_last_ms: None,
            stage_done: false,
            seven_done: false,
            gift_done: false,
            ruby_pulls: 0,
            ticket_pulled: false,
            pull_recorded: false,
            archive_proven: false,
            archive_kind: None,
            pending_verdict: None,
            pending_ranger: None,
            pending_reason: None,
            seen_names: Vec::new(),
            first_card: None,
            team_reads: 0,
            seven_recheck_cycles: 0,
            relogs: 0,
            saved_count: 0,
            stop_pending: false,
            backup_failures: 0,
            results: Vec::new(),
        })
    }

    pub fn phase(&self) -> RerollPhase {
        self.phase
    }
    pub fn attempt(&self) -> u32 {
        self.attempt
    }
    pub fn saved_count(&self) -> u32 {
        self.saved_count
    }
    pub fn results(&self) -> &[AttemptResult] {
        &self.results
    }
    pub fn pull_recorded(&self) -> bool {
        self.pull_recorded
    }
    pub fn ruby_pulls(&self) -> u32 {
        self.ruby_pulls
    }
    pub fn ticket_pulled(&self) -> bool {
        self.ticket_pulled
    }
    /// Pull terbukti/terindikasi walau latch pull_recorded hilang:
    /// hitungan rubi/tiket atau fase sesudah gacha (audit 1.0.8).
    fn pull_indicated(&self) -> bool {
        self.ruby_pulls > 0
            || self.ticket_pulled
            || matches!(
                self.phase,
                RerollPhase::PullReveal
                    | RerollPhase::TeamCheck
                    | RerollPhase::AwaitingArchive
                    | RerollPhase::BackupFailed
            )
    }
    pub fn archive_proven(&self) -> bool {
        self.archive_proven
    }
    pub fn is_terminal(&self) -> bool {
        matches!(self.phase, RerollPhase::Finished | RerollPhase::Failed | RerollPhase::Stopped)
    }

    /// Gerbang anti-loss: reset sesi hanya sah bila belum ada pull,
    /// atau arsip pull itu sudah terbukti.
    pub fn can_reset_session(&self) -> bool {
        // Invariant anti-loss (audit 1.0.8): ruby_pulls>0, tiket
        // ter-pull, atau fase >=PullReveal tanpa pull_recorded
        // tetap tidak boleh reset; hanya arsip terbukti membuka.
        self.archive_proven || (!self.pull_recorded && !self.pull_indicated())
    }

    fn stage(&self) -> &'static str {
        match self.phase {
            RerollPhase::Idle => "Siap",
            RerollPhase::AwaitingReset => "Reset",
            RerollPhase::GuestLogin => "Login",
            RerollPhase::Terms => "Terms",
            RerollPhase::TutorialSkip => "Tutorial",
            RerollPhase::StageOne => "Stage 1",
            RerollPhase::Lobby => "Lobby",
            RerollPhase::SevenDay => "7D",
            RerollPhase::GiftBox => "Gift Box",
            RerollPhase::GachaBanner | RerollPhase::Gacha | RerollPhase::PullReveal => "Gacha",
            RerollPhase::TeamCheck => "TEAM",
            RerollPhase::AwaitingArchive | RerollPhase::BackupFailed => "Backup",
            RerollPhase::Finished | RerollPhase::Failed | RerollPhase::Stopped => "Selesai",
        }
    }

    fn log(stage: &'static str, action: &str, result: String, evidence: String) -> EngineLog {
        EngineLog { stage, action: action.to_string(), result, evidence }
    }

    fn out(
        &self,
        action: RerollAction,
        detail: &str,
        logs: Vec<EngineLog>,
    ) -> RerollOut {
        RerollOut {
            action,
            phase: self.phase,
            attempt: self.attempt,
            stage: self.stage(),
            detail: detail.to_string(),
            logs,
            terms_hold: self.phase == RerollPhase::Terms && self.terms_seen,
            attempt_result: None,
        }
    }

    fn wait(&self, detail: &str) -> RerollOut {
        self.out(RerollAction::Wait { wait_ms: POLL_MS }, detail, Vec::new())
    }

    fn tap(&self, point: Point, label: &'static str, detail: &str, logs: Vec<EngineLog>) -> RerollOut {
        self.out(RerollAction::Tap { point, wait_ms: POST_TAP_MS, label }, detail, logs)
    }

    fn goto(&mut self, phase: RerollPhase, now_ms: u64) {
        self.phase = phase;
        self.phase_started_ms = now_ms;
    }

    /// Mulai run. `reset_confirmed` adalah konfirmasi eksplisit James
    /// di UI; tanpa itu reset sesi ditolak sebelum apa pun disentuh.
    pub fn confirm_and_start(&mut self, now_ms: u64, reset_confirmed: bool) -> RerollOut {
        if !self.can_reset_session() {
            // State pulihan sesudah restart dengan pull belum terarsip:
            // perintah satu-satunya adalah arsip, bukan reset.
            return self.enter_archive(
                now_ms,
                ArchiveKind::NeedsReview,
                AttemptVerdict::NeedsReview,
                None,
                Some("pull_belum_terarsip".into()),
            );
        }
        if !matches!(
            self.phase,
            RerollPhase::Idle | RerollPhase::Finished | RerollPhase::Failed | RerollPhase::Stopped
        ) {
            return self.out(
                RerollAction::Fail { code: "REROLL_ALREADY_RUNNING" },
                "REROLL sudah berjalan",
                Vec::new(),
            );
        }
        if self.config.reset_session && !reset_confirmed {
            return self.out(
                RerollAction::Fail { code: "REROLL_RESET_NOT_CONFIRMED" },
                "Reset sesi belum dikonfirmasi",
                vec![Self::log("Reset", "reset-ditolak", "belum-konfirmasi".into(),
                    "evt=reroll-reset-not-confirmed".into())],
            );
        }
        self.attempt = 1;
        self.saved_count = 0;
        self.results.clear();
        self.stop_pending = false;
        let logs = vec![Self::log(
            "Reset",
            "mulai-reroll",
            format!("attempt=1/{} target={}", self.config.max_attempts,
                self.config.targets.join(",")),
            "evt=reroll-start".into(),
        )];
        self.begin_attempt(now_ms, logs, None)
    }

    fn begin_attempt(
        &mut self,
        now_ms: u64,
        logs: Vec<EngineLog>,
        result: Option<AttemptResult>,
    ) -> RerollOut {
        debug_assert!(self.can_reset_session());
        self.attempt_started_ms = now_ms;
        self.terms = TermsSession::new();
        self.terms_seen = false;
        self.terms_absent_gate.reset();
        self.terms_scrolls = 0;
        self.login_taps = 0;
        self.popup_taps = 0;
        self.tutorial_taps = 0;
        self.stage_taps = 0;
        self.seven_taps = 0;
        self.gift_taps = 0;
        self.banner_taps = 0;
        self.reveal_taps = 0;
        self.reveal_absent_gate.reset();
        self.team_back_taps = 0;
        self.team_back_last_ms = None;
        self.stage_done = false;
        self.seven_done = false;
        self.gift_done = false;
        self.ruby_pulls = 0;
        self.ticket_pulled = false;
        self.pull_recorded = false;
        self.archive_proven = false;
        self.archive_kind = None;
        self.pending_verdict = None;
        self.pending_ranger = None;
        self.pending_reason = None;
        self.seen_names.clear();
        self.first_card = None;
        self.team_reads = 0;
        self.seven_recheck_cycles = 0;
        self.relogs = 0;
        self.backup_failures = 0;
        self.goto(RerollPhase::AwaitingReset, now_ms);
        let (action, detail) = if self.config.reset_session {
            (RerollAction::ResetSession, "Reset sesi attempt ini")
        } else {
            (RerollAction::LaunchGame, "Reset sesi mati di setting, membuka game")
        };
        let mut out = self.out(action, detail, logs);
        out.attempt_result = result;
        out
    }

    /// Laporan shell sesudah ResetSession/LaunchGame dijalankan.
    pub fn on_session_ready(&mut self, now_ms: u64, ok: bool) -> RerollOut {
        if self.phase != RerollPhase::AwaitingReset {
            return self.wait("Laporan sesi diabaikan, fase tidak menunggu reset");
        }
        if !ok {
            let result = self.finalize_result(
                now_ms,
                AttemptVerdict::Aborted,
                None,
                None,
                Some("REROLL_SESSION_RESET_FAILED".into()),
            );
            self.goto(RerollPhase::Failed, now_ms);
            let mut out = self.out(
                RerollAction::Fail { code: "REROLL_SESSION_RESET_FAILED" },
                "Reset sesi gagal, berhenti aman",
                vec![Self::log("Reset", "reset-gagal", "FAIL".into(),
                    "evt=reroll-session-reset-failed".into())],
            );
            out.attempt_result = Some(result);
            return out;
        }
        self.goto(RerollPhase::GuestLogin, now_ms);
        self.out(
            RerollAction::Wait { wait_ms: POLL_MS },
            "Sesi siap, menunggu Guest Login",
            vec![Self::log("Reset", "sesi-siap", "OK".into(), "evt=reroll-session-ready".into())],
        )
    }

    fn finalize_result(
        &mut self,
        now_ms: u64,
        verdict: AttemptVerdict,
        ranger_name: Option<String>,
        backup_folder: Option<String>,
        reason: Option<String>,
    ) -> AttemptResult {
        let result = AttemptResult {
            attempt: self.attempt,
            started_ms: self.attempt_started_ms,
            finished_ms: now_ms,
            duration_ms: now_ms.saturating_sub(self.attempt_started_ms),
            verdict,
            ranger_name,
            seen_names: self.seen_names.clone(),
            backup_folder,
            reason,
            stats: crate::stats::AccountStats::default(),
        };
        self.results.push(result.clone());
        result
    }

    fn result_log(result: &AttemptResult) -> EngineLog {
        Self::log(
            "REROLL",
            "hasil-attempt",
            format!(
                "attempt={} durasiMs={} verdict={} target={} backup={}",
                result.attempt,
                result.duration_ms,
                result.verdict.label(),
                result.ranger_name.as_deref().unwrap_or("-"),
                result.backup_folder.as_deref().unwrap_or("-"),
            ),
            format!("seenNames={} abort={}",
                if result.seen_names.is_empty() { "-".into() } else { result.seen_names.join(",") },
                result.reason.as_deref().unwrap_or("-")),
        )
    }

    fn archive_action(&self) -> RerollAction {
        match self.archive_kind {
            Some(ArchiveKind::Target) => RerollAction::BackupTarget {
                label: self.pending_ranger.clone().unwrap_or_else(|| "target".into()),
                backup_folder: self.config.backup_folder.clone(),
            },
            Some(ArchiveKind::Zonk) => RerollAction::ArchiveZonk {
                label: sanitize_discard_label(&self.seen_names),
                backup_folder: discard_folder(&self.config.backup_folder),
            },
            _ => RerollAction::ArchiveNeedsReview {
                reason: self.pending_reason.clone().unwrap_or_else(|| "needs-review".into()),
                backup_folder: discard_folder(&self.config.backup_folder),
            },
        }
    }

    fn enter_archive(
        &mut self,
        now_ms: u64,
        kind: ArchiveKind,
        verdict: AttemptVerdict,
        ranger: Option<String>,
        reason: Option<String>,
    ) -> RerollOut {
        // Kind yang sudah menunggu arsip tidak ditimpa Stop/timeout:
        // target/zonk yang sudah divonis tetap diarsip sebagai dirinya.
        if matches!(self.phase, RerollPhase::AwaitingArchive | RerollPhase::BackupFailed)
            && self.archive_kind.is_some()
        {
            return self.out(self.archive_action(), "Menunggu arsip terbukti", Vec::new());
        }
        self.archive_kind = Some(kind);
        self.pending_verdict = Some(verdict);
        if ranger.is_some() {
            self.pending_ranger = ranger;
        }
        if reason.is_some() {
            self.pending_reason = reason;
        }
        self.archive_proven = false;
        self.goto(RerollPhase::AwaitingArchive, now_ms);
        let detail = match kind {
            ArchiveKind::Target => "Target ketemu, backup akun dulu",
            ArchiveKind::Zonk => "Bukan target, arsip zonk dulu sebelum reset",
            ArchiveKind::NeedsReview => "Belum terbaca, arsip needs-review, jangan reset",
        };
        let logs = vec![Self::log(
            "Backup",
            "arsip-diminta",
            format!("verdict={} target={}", verdict.label(),
                self.pending_ranger.as_deref().unwrap_or("-")),
            format!("reason={}", self.pending_reason.as_deref().unwrap_or("-")),
        )];
        self.out(self.archive_action(), detail, logs)
    }

    /// Laporan shell sesudah backup/arsip. Arsip hanya terbukti bila
    /// folder non-kosong DAN hash terverifikasi; selain itu engine
    /// tetap mengunci reset dan shell bisa `retry_backup`.
    pub fn on_backup_finished(
        &mut self,
        now_ms: u64,
        folder: Option<String>,
        hash_verified: bool,
    ) -> RerollOut {
        if !matches!(self.phase, RerollPhase::AwaitingArchive | RerollPhase::BackupFailed) {
            return self.wait("Laporan backup diabaikan, tidak sedang menunggu arsip");
        }
        let folder = folder.filter(|f| !f.trim().is_empty());
        if folder.is_none() || !hash_verified {
            self.backup_failures += 1;
            self.goto(RerollPhase::BackupFailed, now_ms);
            return self.out(
                RerollAction::Fail { code: "REROLL_BACKUP_FAILED" },
                "Backup belum terbukti, akun tidak di-reset",
                vec![Self::log("Backup", "backup-belum-terbukti",
                    format!("gagal={}", self.backup_failures),
                    format!("folder={} hashVerified={}",
                        folder.as_deref().unwrap_or("-"), hash_verified))],
            );
        }
        // Tidak terjadi: cabang None/hash-gagal sudah keluar di atas.
        let Some(folder) = folder else {
            return self.out(
                RerollAction::Fail { code: "REROLL_BACKUP_FAILED" },
                "Backup belum terbukti, akun tidak di-reset",
                Vec::new(),
            );
        };
        self.archive_proven = true;
        let kind = self.archive_kind.unwrap_or(ArchiveKind::NeedsReview);
        let verdict = self.pending_verdict.unwrap_or(AttemptVerdict::NeedsReview);
        if kind == ArchiveKind::Target {
            self.saved_count += 1;
        }
        let result = self.finalize_result(
            now_ms,
            verdict,
            self.pending_ranger.clone(),
            Some(folder),
            self.pending_reason.clone(),
        );
        let logs = vec![Self::result_log(&result)];
        if self.stop_pending {
            self.stop_pending = false;
            self.goto(RerollPhase::Stopped, now_ms);
            let mut out = self.out(RerollAction::Stopped,
                "Arsip terbukti, REROLL berhenti", logs);
            out.attempt_result = Some(result);
            return out;
        }
        if kind == ArchiveKind::NeedsReview {
            self.goto(RerollPhase::Failed, now_ms);
            let mut out = self.out(
                RerollAction::Fail { code: "REROLL_NEEDS_REVIEW" },
                "Akun needs-review terarsip, berhenti untuk dicek James",
                logs,
            );
            out.attempt_result = Some(result);
            return out;
        }
        if self.attempt >= self.config.max_attempts
            || (kind == ArchiveKind::Target && !self.options.continue_after_target_found)
        {
            self.goto(RerollPhase::Finished, now_ms);
            let mut out = self.out(
                RerollAction::Done {
                    found_target: self.saved_count > 0,
                    saved_count: self.saved_count,
                },
                if self.saved_count > 0 { "REROLL selesai, target tersimpan" }
                else { "REROLL selesai, target tidak ketemu" },
                logs,
            );
            out.attempt_result = Some(result);
            return out;
        }
        self.attempt += 1;
        self.begin_attempt(now_ms, logs, Some(result))
    }

    /// Minta ulang perintah arsip sesudah backup gagal / restart.
    pub fn retry_backup(&mut self, now_ms: u64) -> RerollOut {
        if matches!(self.phase, RerollPhase::AwaitingArchive | RerollPhase::BackupFailed) {
            self.goto(RerollPhase::AwaitingArchive, now_ms);
            return self.out(self.archive_action(), "Mengulang backup/arsip", Vec::new());
        }
        self.resume_action(now_ms)
    }

    /// Stop dari overlay/notifikasi. Sesudah pull, Stop tidak pernah
    /// langsung berhenti: arsip needs-review dulu.
    pub fn request_stop(&mut self, now_ms: u64) -> RerollOut {
        if self.pull_recorded && !self.archive_proven {
            self.stop_pending = true;
            if matches!(self.phase, RerollPhase::AwaitingArchive | RerollPhase::BackupFailed) {
                // Jangan Wait: shell menunggu frame dan fase ini
                // selalu Wait, bot bisa berputar selamanya.
                return self.out(self.archive_action(),
                    "Stop diterima, mengarsip dulu", Vec::new());
            }
            return self.enter_archive(
                now_ms,
                ArchiveKind::NeedsReview,
                AttemptVerdict::NeedsReview,
                None,
                Some("dihentikan_sesudah_pull".into()),
            );
        }
        if self.is_terminal() || self.phase == RerollPhase::Idle {
            self.goto(RerollPhase::Stopped, now_ms);
            return self.out(RerollAction::Stopped, "REROLL berhenti", Vec::new());
        }
        let result = self.finalize_result(
            now_ms,
            AttemptVerdict::Stopped,
            None,
            None,
            Some("dihentikan_pengguna".into()),
        );
        self.goto(RerollPhase::Stopped, now_ms);
        let mut out = self.out(RerollAction::Stopped, "REROLL dihentikan James",
            vec![Self::result_log(&result)]);
        out.attempt_result = Some(result);
        out
    }

    /// Abort dari shell (jaringan, layar kosong, dll). Alasan
    /// resumable sebelum pull = relog akun yang sama maks 2x;
    /// sesudah pull selalu arsip needs-review.
    pub fn on_attempt_aborted(
        &mut self,
        now_ms: u64,
        reason: &str,
        resumable: bool,
    ) -> RerollOut {
        if self.phase == RerollPhase::Idle || self.is_terminal() {
            return self.wait("Abort diabaikan, REROLL tidak berjalan");
        }
        if self.pull_recorded && !self.archive_proven {
            return self.enter_archive(
                now_ms,
                ArchiveKind::NeedsReview,
                AttemptVerdict::NeedsReview,
                None,
                Some(reason.to_string()),
            );
        }
        if resumable && self.relogs < MAX_RELOGS_PER_ATTEMPT && !self.is_terminal() {
            self.relogs += 1;
            self.login_taps = 0;
            self.popup_taps = 0;
            self.goto(RerollPhase::GuestLogin, now_ms);
            return self.out(
                RerollAction::LaunchGame,
                "Relog akun yang sama, progres dipertahankan",
                vec![Self::log("Login", "relog",
                    format!("relog={} reason={}", self.relogs, reason),
                    "evt=reroll-relog".into())],
            );
        }
        self.end_attempt_without_archive(now_ms, AttemptVerdict::Aborted, reason)
    }

    fn end_attempt_without_archive(
        &mut self,
        now_ms: u64,
        verdict: AttemptVerdict,
        reason: &str,
    ) -> RerollOut {
        debug_assert!(self.can_reset_session());
        let result = self.finalize_result(
            now_ms, verdict, None, None, Some(reason.to_string()));
        let logs = vec![Self::result_log(&result)];
        if self.attempt >= self.config.max_attempts {
            self.goto(RerollPhase::Finished, now_ms);
            let mut out = self.out(
                RerollAction::Done {
                    found_target: self.saved_count > 0,
                    saved_count: self.saved_count,
                },
                "Maks percobaan tercapai",
                logs,
            );
            out.attempt_result = Some(result);
            return out;
        }
        self.attempt += 1;
        self.begin_attempt(now_ms, logs, Some(result))
    }

    fn fail_run(&mut self, now_ms: u64, code: &'static str) -> RerollOut {
        if self.pull_recorded && !self.archive_proven {
            return self.enter_archive(
                now_ms,
                ArchiveKind::NeedsReview,
                AttemptVerdict::NeedsReview,
                None,
                Some(code.to_string()),
            );
        }
        let result = self.finalize_result(
            now_ms, AttemptVerdict::Aborted, None, None, Some(code.to_string()));
        self.goto(RerollPhase::Failed, now_ms);
        let mut out = self.out(RerollAction::Fail { code }, code,
            vec![Self::result_log(&result)]);
        out.attempt_result = Some(result);
        out
    }

    /// Perintah aman pertama sesudah restart/pulihan state.
    pub fn resume_action(&mut self, now_ms: u64) -> RerollOut {
        if self.pull_recorded && !self.archive_proven
            && matches!(
                self.phase,
                RerollPhase::Idle
                    | RerollPhase::AwaitingReset
                    | RerollPhase::Finished
                    | RerollPhase::Failed
                    | RerollPhase::Stopped
            )
        {
            return self.enter_archive(
                now_ms,
                ArchiveKind::NeedsReview,
                AttemptVerdict::NeedsReview,
                None,
                Some("pull_belum_terarsip_sesudah_restart".into()),
            );
        }
        match self.phase {
            RerollPhase::AwaitingArchive | RerollPhase::BackupFailed => {
                self.out(self.archive_action(), "Lanjut arsip yang tertunda", Vec::new())
            }
            RerollPhase::AwaitingReset => {
                let action = if self.config.reset_session {
                    RerollAction::ResetSession
                } else {
                    RerollAction::LaunchGame
                };
                self.out(action, "Lanjut reset sesi attempt ini", Vec::new())
            }
            _ => self.wait("Lanjut dari fase tersimpan, kirim observasi berikutnya"),
        }
    }

    /// Restore khusus "Ulangi backup/arsip": pull tercatat belum
    /// terarsip selalu masuk arsip needs-review, fase apa pun.
    /// Tidak boleh kembali ke poll_gacha lalu pull lagi
    /// (audit 2026-12-20).
    pub fn resume_archive_only(&mut self, now_ms: u64) -> RerollOut {
        if self.pull_recorded && !self.archive_proven
            && !matches!(self.phase,
                RerollPhase::AwaitingArchive | RerollPhase::BackupFailed)
        {
            return self.enter_archive(
                now_ms,
                ArchiveKind::NeedsReview,
                AttemptVerdict::NeedsReview,
                None,
                Some("ulangi_backup_tanpa_pull_baru".into()),
            );
        }
        self.resume_action(now_ms)
    }

    fn phase_timeout_ms(&self) -> Option<u64> {
        Some(match self.phase {
            RerollPhase::GuestLogin => 300_000,
            RerollPhase::Terms => 180_000,
            RerollPhase::TutorialSkip => 300_000,
            RerollPhase::StageOne => 600_000,
            RerollPhase::Lobby => 300_000,
            RerollPhase::SevenDay => 180_000,
            RerollPhase::GiftBox => 120_000,
            RerollPhase::GachaBanner => 120_000,
            RerollPhase::Gacha => 300_000,
            RerollPhase::PullReveal => 180_000,
            RerollPhase::TeamCheck => 300_000,
            _ => return None,
        })
    }

    pub fn poll(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        match self.phase {
            RerollPhase::Idle => return self.wait("REROLL belum dimulai"),
            RerollPhase::AwaitingReset => {
                return self.wait("Menunggu laporan reset sesi dari shell")
            }
            RerollPhase::AwaitingArchive | RerollPhase::BackupFailed => {
                return self.wait("Menunggu arsip terbukti, reset terkunci")
            }
            RerollPhase::Finished | RerollPhase::Failed | RerollPhase::Stopped => {
                return self.wait("REROLL selesai")
            }
            _ => {}
        }
        let attempt_elapsed = now_ms.saturating_sub(self.attempt_started_ms);
        let phase_elapsed = now_ms.saturating_sub(self.phase_started_ms);
        if attempt_elapsed > ATTEMPT_TIMEOUT_MS
            || self.phase_timeout_ms().is_some_and(|limit| phase_elapsed > limit)
        {
            if self.pull_recorded && !self.archive_proven {
                return self.enter_archive(
                    now_ms,
                    ArchiveKind::NeedsReview,
                    AttemptVerdict::NeedsReview,
                    None,
                    Some("timeout_sesudah_pull".into()),
                );
            }
            return self.end_attempt_without_archive(now_ms, AttemptVerdict::Timeout, "timeout");
        }

        // Popup penghalang di fase awal, kecuali Terms/TEAM.
        if obs.terms_checkboxes.is_none()
            && !matches!(self.phase, RerollPhase::Terms | RerollPhase::TeamCheck)
        {
            if let Some(point) = obs.popup_close_point {
                if self.popup_taps >= MAX_POPUP_TAPS {
                    return self.fail_run(now_ms, "POPUP_TOO_MANY");
                }
                self.popup_taps += 1;
                return self.tap(point, "tutup-popup", "Menutup popup penghalang", vec![
                    Self::log("Popup", "tutup-popup",
                        format!("tap={}", self.popup_taps), "evt=reroll-popup-close".into())]);
            }
        }

        match self.phase {
            RerollPhase::GuestLogin => self.poll_guest_login(now_ms, obs),
            RerollPhase::Terms => self.poll_terms(now_ms, obs),
            RerollPhase::TutorialSkip => self.poll_tutorial(now_ms, obs),
            RerollPhase::StageOne => self.poll_stage_one(now_ms, obs),
            RerollPhase::Lobby => self.poll_lobby(now_ms, obs),
            RerollPhase::SevenDay => self.poll_seven_day(now_ms, obs),
            RerollPhase::GiftBox => self.poll_gift_box(now_ms, obs),
            RerollPhase::GachaBanner => self.poll_gacha_banner(now_ms, obs),
            RerollPhase::Gacha => self.poll_gacha(now_ms, obs),
            RerollPhase::PullReveal => self.poll_pull_reveal(now_ms, obs),
            RerollPhase::TeamCheck => self.poll_team(now_ms, obs),
            _ => self.wait("Menunggu layar berikutnya"),
        }
    }

    fn after_login_phase(&self, obs: &RerollObservation) -> RerollPhase {
        if self.gift_done {
            RerollPhase::GachaBanner
        } else if self.seven_done {
            RerollPhase::GiftBox
        } else if self.stage_done {
            RerollPhase::SevenDay
        } else if obs.stage_one_done {
            RerollPhase::Lobby
        } else if obs.lobby || obs.stage_one_point.is_some() {
            RerollPhase::StageOne
        } else {
            RerollPhase::TutorialSkip
        }
    }

    fn poll_guest_login(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if obs.terms_checkboxes.is_some() {
            self.goto(RerollPhase::Terms, now_ms);
            return self.poll_terms(now_ms, obs);
        }
        if let Some(point) = obs.guest_login_point {
            if self.login_taps >= MAX_LOGIN_TAPS {
                return self.fail_run(now_ms, "GUEST_LOGIN_STUCK");
            }
            self.login_taps += 1;
            return self.tap(point, "guest-login", "Menekan Guest Login", vec![
                Self::log("Login", "tekan-guest-login",
                    format!("tap={}", self.login_taps), "evt=reroll-guest-login".into())]);
        }
        if let Some(point) = obs.tap_to_start_point {
            return self.tap(point, "tap-to-start", "Menekan Tap to Start", Vec::new());
        }
        if obs.tutorial_skip_point.is_some()
            || obs.stage_one_point.is_some()
            || obs.stage_one_done
            || obs.lobby
        {
            if obs.stage_one_done {
                self.stage_done = true;
            }
            let next = self.after_login_phase(obs);
            self.goto(next, now_ms);
            return self.wait("Sudah masuk, lanjut tahap berikutnya");
        }
        self.wait("Menunggu Guest Login")
    }

    fn poll_terms(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        let Some(checkboxes) = &obs.terms_checkboxes else {
            // Terms hilang stabil >=900 ms (audit 1.0.8), bukan
            // 2 poll 120 ms. Bukti tutorial/lobby tetap jalan.
            let absent_stable =
                self.terms_absent_gate.observe(true, now_ms, 900, 2);
            if self.terms_seen && absent_stable
                || obs.tutorial_skip_point.is_some()
                || obs.lobby
            {
                self.terms.terms_gone();
                let next = self.after_login_phase(obs);
                self.goto(next, now_ms);
                let mut out = self.wait("Terms selesai, overlay tampil lagi");
                out.terms_hold = false;
                return out;
            }
            return self.wait("Menunggu layar Terms");
        };
        self.terms_seen = true;
        self.terms_absent_gate.reset();
        // Semua tercentang tapi Agree belum terlihat: gulir mencari
        // Agree (maks 4 putaran, patokan lama), jangan vonis gagal.
        if obs.terms_agree_point.is_none()
            && !checkboxes.is_empty()
            && checkboxes.iter().all(|(_, checked)| *checked)
            && self.terms_scrolls < 4
        {
            self.terms_scrolls += 1;
            return self.out(
                RerollAction::Swipe {
                    from: Point::new(1170, 810),
                    to: Point::new(1170, 378),
                    wait_ms: SETTLE_MS,
                    label: "terms-scroll",
                },
                "Menggulir Terms mencari Agree",
                vec![Self::log("Terms", "scroll-terms",
                    format!("scroll={}", self.terms_scrolls), "evt=terms-scroll".into())],
            );
        }
        match self.terms.poll(checkboxes, obs.terms_agree_point) {
            TermsAction::HideOverlay => {
                self.out(RerollAction::Wait { wait_ms: 50 },
                    "Overlay disembunyikan selama Terms", Vec::new())
            }
            TermsAction::TapCheckbox { index, point } => {
                self.out(
                    RerollAction::Tap { point, wait_ms: SETTLE_MS, label: "terms-checkbox" },
                    "Mencentang Terms, menunggu verifikasi",
                    vec![Self::log("Terms", "centang-checkbox",
                        format!("checkbox={}", index + 1), "evt=terms-centang".into())],
                )
            }
            TermsAction::VerifyWait { index } => {
                self.out(RerollAction::Wait { wait_ms: SETTLE_MS },
                    "Menunggu centang terverifikasi",
                    vec![Self::log("Terms", "tunggu-verifikasi",
                        format!("checkbox={}", index + 1), "evt=terms-verify-wait".into())])
            }
            TermsAction::TapAgree { point } => {
                self.out(
                    RerollAction::Tap { point, wait_ms: SETTLE_MS, label: "terms-agree" },
                    "Semua tercentang, menekan Agree",
                    vec![Self::log("Terms", "tekan-agree", "OK".into(),
                        "evt=terms-agree semua-terverifikasi".into())],
                )
            }
            TermsAction::ShowOverlay | TermsAction::Done => {
                let next = self.after_login_phase(obs);
                self.goto(next, now_ms);
                self.wait("Terms selesai")
            }
            TermsAction::Fail(code) => self.fail_run(now_ms, code),
        }
    }

    fn poll_tutorial(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if obs.stage_one_done {
            self.stage_done = true;
            self.goto(RerollPhase::Lobby, now_ms);
            return self.wait("Tutorial selesai, menunggu lobby");
        }
        if obs.lobby || obs.stage_one_point.is_some() {
            self.goto(RerollPhase::StageOne, now_ms);
            return self.wait("Masuk stage 1");
        }
        if let Some(point) = obs.tutorial_skip_point {
            if self.tutorial_taps >= MAX_TUTORIAL_TAPS {
                return self.fail_run(now_ms, "TUTORIAL_SKIP_STUCK");
            }
            self.tutorial_taps += 1;
            return self.tap(point, "tutorial-skip", "Melewati tutorial", vec![
                Self::log("Tutorial", "skip-tutorial",
                    format!("tap={}", self.tutorial_taps), "evt=reroll-tutorial-skip".into())]);
        }
        self.wait("Menunggu tutorial")
    }

    fn poll_stage_one(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if obs.stage_one_done {
            self.stage_done = true;
            self.goto(RerollPhase::Lobby, now_ms);
            return self.wait("Stage 1 selesai, menunggu lobby");
        }
        if let Some(point) = obs.stage_one_point {
            if self.stage_taps >= MAX_STAGE_TAPS {
                return self.fail_run(now_ms, "STAGE_ONE_STUCK");
            }
            self.stage_taps += 1;
            return self.tap(point, "stage-satu", "Menjalankan stage 1", vec![
                Self::log("Stage 1", "stage-satu",
                    format!("tap={}", self.stage_taps), "evt=reroll-stage-one".into())]);
        }
        self.wait("Menunggu bukti stage 1 selesai")
    }

    fn poll_lobby(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if self.seven_done {
            self.goto(RerollPhase::GiftBox, now_ms);
            return self.wait("Lobby terbukti, membuka Gift Box");
        }
        if obs.lobby {
            self.goto(RerollPhase::SevenDay, now_ms);
            return self.wait("Lobby terbukti, membuka 7D dulu");
        }
        self.wait("Menunggu lobby")
    }

    fn poll_seven_day(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if obs.seven_day_verified {
            self.seven_done = true;
            self.goto(RerollPhase::GiftBox, now_ms);
            return self.wait("7D terverifikasi, membuka Gift Box");
        }
        if let Some(point) = obs.seven_day_point {
            if self.seven_taps >= MAX_SEVEN_TAPS {
                return self.fail_run(now_ms, "SEVEN_DAY_UNVERIFIED");
            }
            self.seven_taps += 1;
            return self.tap(point, "7d", "Membuka/claim 7D", vec![
                Self::log("7D", "klaim-7d",
                    format!("tap={}", self.seven_taps), "evt=reroll-7d".into())]);
        }
        // Gift Box terlihat bukan alasan melewati 7D yang belum beres.
        self.wait("Menunggu ikon/panel 7D")
    }

    fn poll_gift_box(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if obs.gift_box_done {
            self.gift_done = true;
            self.goto(RerollPhase::GachaBanner, now_ms);
            return self.wait("Gift Box selesai, menuju banner gacha");
        }
        if let Some(point) = obs.gift_box_point {
            if self.gift_taps >= MAX_GIFT_TAPS {
                return self.fail_run(now_ms, "GIFTBOX_STUCK");
            }
            self.gift_taps += 1;
            return self.tap(point, "gift-box", "Membuka/claim Gift Box", vec![
                Self::log("Gift Box", "giftbox",
                    format!("tap={}", self.gift_taps), "evt=reroll-giftbox".into())]);
        }
        self.wait("Menunggu Gift Box")
    }

    fn poll_gacha_banner(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if obs.gacha_open {
            self.goto(RerollPhase::Gacha, now_ms);
            return self.poll_gacha(now_ms, obs);
        }
        if let Some(point) = obs.gacha_banner_point {
            if self.banner_taps >= MAX_BANNER_TAPS {
                return self.fail_run(now_ms, "GACHA_BANNER_STUCK");
            }
            self.banner_taps += 1;
            return self.tap(point, "gacha-banner", "Membuka banner gacha", vec![
                Self::log("Gacha", "buka-banner",
                    format!("tap={}", self.banner_taps), "evt=reroll-gacha-banner".into())]);
        }
        self.wait("Menunggu banner gacha")
    }

    fn record_pull(&mut self, now_ms: u64) {
        // Dicatat sebelum perintah pull keluar: crash sesudah ini
        // tetap mengunci reset sampai arsip terbukti.
        self.pull_recorded = true;
        self.archive_proven = false;
        self.reveal_taps = 0;
        self.reveal_absent_gate.reset();
        self.goto(RerollPhase::PullReveal, now_ms);
    }

    fn poll_gacha(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if self.ticket_pulled {
            self.goto(RerollPhase::TeamCheck, now_ms);
            return self.out(
                RerollAction::GoToTeam {
                    point: obs.team_point.or(obs.back_point),
                    wait_ms: POST_TAP_MS,
                },
                "Pull tiket selesai, menuju TEAM",
                vec![Self::log("Gacha", "gacha-selesai", "OK".into(),
                    "evt=reroll-gacha-done".into())],
            );
        }
        // Urutan pull (audit 1.0.8): rubi multi/satuan sesuai
        // setting DULU, tiket sesudah pull rubi habis
        // (pulls_exhausted dari observer). Tiket yang terbukti
        // sejak awal tidak boleh mendahului rubi.
        if obs.pulls_exhausted {
            if let Some(point) = obs.ticket_pull_point {
                self.ticket_pulled = true;
                self.record_pull(now_ms);
                return self.out(
                    RerollAction::Pull { point, kind: PullKind::Ticket, wait_ms: POST_TAP_MS },
                    "Pull gacha tiket sesudah pull rubi",
                    vec![Self::log("Gacha", "pull-tiket", "OK".into(),
                        "evt=reroll-pull-ticket".into())],
                );
            }
        }
        if obs.pulls_exhausted {
            if self.seven_recheck_cycles < MAX_SEVEN_RECHECK_CYCLES {
                self.seven_recheck_cycles += 1;
                self.seven_done = false;
                self.gift_done = false;
                self.seven_taps = 0;
                self.gift_taps = 0;
                self.banner_taps = 0;
                self.goto(RerollPhase::SevenDay, now_ms);
                return self.out(
                    RerollAction::RecheckSevenDay { point: obs.back_point, wait_ms: POST_TAP_MS },
                    "Tiket tidak terbukti di gacha, cek ulang 7D",
                    vec![Self::log("Gacha", "cek-ulang-7D",
                        format!("siklus={}/{}", self.seven_recheck_cycles,
                            MAX_SEVEN_RECHECK_CYCLES),
                        "evt=reroll-recheck-7d".into())],
                );
            }
            if self.pull_recorded {
                return self.enter_archive(
                    now_ms,
                    ArchiveKind::NeedsReview,
                    AttemptVerdict::NeedsReview,
                    None,
                    Some("tanpa_tiket_sesudah_pull".into()),
                );
            }
            return self.end_attempt_without_archive(
                now_ms, AttemptVerdict::Aborted, "tanpa_tiket");
        }
        // Pola lama: MULTI = multi, multi, satuan berulang;
        // SATUAN = selalu satuan. Titik cadangan dipakai bila
        // titik utama tidak terlihat.
        let (kind, point) = match self.config.pull_mode {
            PullMode::Single => (
                PullKind::RubySingle,
                obs.pull_single_point.or(obs.pull_multi_point),
            ),
            PullMode::Multi => {
                if self.ruby_pulls % 3 == 2 {
                    (PullKind::RubySingle, obs.pull_single_point.or(obs.pull_multi_point))
                } else {
                    (PullKind::RubyMulti, obs.pull_multi_point.or(obs.pull_single_point))
                }
            }
        };
        let Some(point) = point else {
            return self.wait("Menunggu tombol pull gacha");
        };
        self.ruby_pulls += 1;
        let pull_no = self.ruby_pulls;
        self.record_pull(now_ms);
        self.out(
            RerollAction::Pull { point, kind, wait_ms: POST_TAP_MS },
            "Pull gacha rubi",
            vec![Self::log("Gacha", "pull-rubi",
                format!("ke={} mode={:?}", pull_no, self.config.pull_mode),
                "evt=reroll-pull-ruby".into())],
        )
    }

    fn poll_pull_reveal(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        if let Some(point) = obs.reveal_point {
            if self.reveal_taps >= MAX_REVEAL_TAPS {
                self.goto(RerollPhase::Gacha, now_ms);
                return self.wait("Reveal selesai, kembali ke gacha");
            }
            self.reveal_taps += 1;
            self.reveal_absent_gate.reset();
            return self.tap(point, "gacha-reveal", "Membuka hasil pull", Vec::new());
        }
        if obs.team_ocr_candidates.is_some() {
            self.goto(RerollPhase::TeamCheck, now_ms);
            return self.poll_team(now_ms, obs);
        }
        if obs.gacha_open {
            // Reveal selesai stabil >=900 ms (audit 1.0.8).
            if self.reveal_absent_gate.observe(true, now_ms, 900, 2) {
                self.goto(RerollPhase::Gacha, now_ms);
                return self.wait("Pull selesai, kembali ke gacha");
            }
        }
        self.wait("Menunggu hasil pull")
    }

    fn poll_team(&mut self, now_ms: u64, obs: &RerollObservation) -> RerollOut {
        let Some(candidates) = &obs.team_ocr_candidates else {
            if let Some(point) = obs.team_point {
                self.team_back_taps = 0;
                return self.tap(point, "ke-team", "Menuju layar TEAM", Vec::new());
            }
            if let Some(point) = obs.back_point {
                // Back tanpa bukti TEAM dibatasi (audit 1.0.8):
                // maks 2x berjarak >=1500 ms, lalu tunggu bukti
                // (timeout fase sesudah pull = arsip needs-review,
                // bukan Back tanpa batas yang bisa keluar game).
                if self.team_back_taps >= 2 {
                    return self.wait(
                        "Back TEAM sudah 2x, menunggu bukti layar TEAM");
                }
                if self.team_back_last_ms
                    .map(|last| now_ms.saturating_sub(last) < 1_500)
                    .unwrap_or(false)
                {
                    return self.wait("Menunggu jeda Back TEAM");
                }
                self.team_back_taps += 1;
                self.team_back_last_ms = Some(now_ms);
                return self.tap(point, "ke-team-back",
                    "Kembali menuju TEAM (Back terbatas)", vec![
                        Self::log("TEAM", "back-ke-team",
                            format!("back={}/2", self.team_back_taps),
                            "evt=reroll-team-back".into())]);
            }
            return self.wait("Menunggu layar TEAM / OCR");
        };
        self.team_back_taps = 0;
        self.team_reads += 1;
        match judge_team_candidates(candidates, &self.config.targets) {
            TeamJudgement::Target(name) => {
                for seen in extract_ranger_names(candidates) {
                    if !self.seen_names.contains(&seen) {
                        self.seen_names.push(seen);
                    }
                }
                self.enter_archive(
                    now_ms,
                    ArchiveKind::Target,
                    AttemptVerdict::Target,
                    Some(name),
                    None,
                )
            }
            TeamJudgement::Readable { first_name, names } => {
                for seen in names {
                    if !self.seen_names.contains(&seen) {
                        self.seen_names.push(seen);
                    }
                }
                let key = normalize_name(&first_name);
                let consistent = match &mut self.first_card {
                    Some((prev, count)) if *prev == key => {
                        *count += 1;
                        *count
                    }
                    _ => {
                        self.first_card = Some((key, 1));
                        1
                    }
                };
                if consistent >= 2 {
                    // Kartu pertama konsisten bukan target dan tidak
                    // ada target di kandidat mana pun: zonk terbukti.
                    if self.options.backup_non_target {
                        return self.enter_archive(
                            now_ms,
                            ArchiveKind::Zonk,
                            AttemptVerdict::Zonk,
                            Some(first_name),
                            None,
                        );
                    }
                    let result = self.finalize_result(
                        now_ms,
                        AttemptVerdict::Zonk,
                        Some(first_name),
                        None,
                        Some("arsip_zonk_dimatikan_setting".into()),
                    );
                    let logs = vec![Self::result_log(&result)];
                    if self.attempt >= self.config.max_attempts {
                        self.goto(RerollPhase::Finished, now_ms);
                        let mut out = self.out(
                            RerollAction::Done {
                                found_target: self.saved_count > 0,
                                saved_count: self.saved_count,
                            },
                            "Maks percobaan tercapai",
                            logs,
                        );
                        out.attempt_result = Some(result);
                        return out;
                    }
                    self.attempt += 1;
                    // Zonk terbukti + arsip dimatikan eksplisit:
                    // disposisi akun jelas, pull latch dilepas.
                    self.pull_recorded = false;
                    self.archive_proven = true;
                    return self.begin_attempt(now_ms, logs, Some(result));
                }
                if self.team_reads >= MAX_TEAM_READS {
                    return self.enter_archive(
                        now_ms,
                        ArchiveKind::NeedsReview,
                        AttemptVerdict::NeedsReview,
                        None,
                        Some("team_ocr_inconsistent".into()),
                    );
                }
                self.wait("Kartu pertama belum konsisten, baca TEAM lagi")
            }
            TeamJudgement::Empty => {
                if self.team_reads >= MAX_TEAM_READS {
                    return self.enter_archive(
                        now_ms,
                        ArchiveKind::NeedsReview,
                        AttemptVerdict::NeedsReview,
                        None,
                        Some("team_ocr_empty".into()),
                    );
                }
                self.wait("OCR TEAM kosong, baca lagi (bukan vonis zonk)")
            }
        }
    }

    // --- Serialisasi sederhana untuk disimpan shell ---

    /// State lengkap sebagai teks baris `key=value` berversi.
    /// Shell simpan sesudah setiap langkah, sebelum menjalankan
    /// perintah yang dikeluarkan langkah itu.
    pub fn serialize(&self) -> String {
        let mut lines = vec!["finalslr-reroll-state-v1".to_string()];
        let mut push = |key: &str, value: String| lines.push(format!("{key}={value}"));
        push("targets", self.config.targets.iter().map(|t| escape(t)).collect::<Vec<_>>().join(","));
        push("max_attempts", self.config.max_attempts.to_string());
        push("pull_mode", match self.config.pull_mode {
            PullMode::Multi => "multi".into(),
            PullMode::Single => "single".into(),
        });
        push("backup_folder", escape(&self.config.backup_folder));
        push("reset_session", bool_str(self.config.reset_session));
        push("continue_after_target", bool_str(self.options.continue_after_target_found));
        push("backup_non_target", bool_str(self.options.backup_non_target));
        push("phase", phase_str(self.phase).into());
        push("attempt", self.attempt.to_string());
        push("attempt_started_ms", self.attempt_started_ms.to_string());
        push("phase_started_ms", self.phase_started_ms.to_string());
        push("stage_done", bool_str(self.stage_done));
        push("seven_done", bool_str(self.seven_done));
        push("gift_done", bool_str(self.gift_done));
        push("ruby_pulls", self.ruby_pulls.to_string());
        push("ticket_pulled", bool_str(self.ticket_pulled));
        push("pull_recorded", bool_str(self.pull_recorded));
        push("archive_proven", bool_str(self.archive_proven));
        push("archive_kind", match self.archive_kind {
            Some(ArchiveKind::Target) => "target".into(),
            Some(ArchiveKind::Zonk) => "zonk".into(),
            Some(ArchiveKind::NeedsReview) => "needs-review".into(),
            None => "".into(),
        });
        push("pending_verdict", self.pending_verdict.map(|v| v.label().to_string()).unwrap_or_default());
        push("pending_ranger", escape(self.pending_ranger.as_deref().unwrap_or("")));
        push("pending_reason", escape(self.pending_reason.as_deref().unwrap_or("")));
        push("seen_names", self.seen_names.iter().map(|n| escape(n)).collect::<Vec<_>>().join(","));
        push("team_reads", self.team_reads.to_string());
        push("terms_seen", bool_str(self.terms_seen));
        push("terms_scrolls", self.terms_scrolls.to_string());
        push("login_taps", self.login_taps.to_string());
        push("popup_taps", self.popup_taps.to_string());
        push("tutorial_taps", self.tutorial_taps.to_string());
        push("stage_taps", self.stage_taps.to_string());
        push("seven_taps", self.seven_taps.to_string());
        push("gift_taps", self.gift_taps.to_string());
        push("banner_taps", self.banner_taps.to_string());
        push("reveal_taps", self.reveal_taps.to_string());
        push("first_card_name", escape(self.first_card.as_ref().map(|(n, _)| n.as_str()).unwrap_or("")));
        push("first_card_count", self.first_card.as_ref().map(|(_, c)| *c).unwrap_or(0).to_string());
        push("seven_recheck_cycles", self.seven_recheck_cycles.to_string());
        push("team_back_taps", self.team_back_taps.to_string());
        push("relogs", self.relogs.to_string());
        push("saved_count", self.saved_count.to_string());
        push("stop_pending", bool_str(self.stop_pending));
        push("backup_failures", self.backup_failures.to_string());
        push("result_count", self.results.len().to_string());
        for (i, r) in self.results.iter().enumerate() {
            push(
                &format!("result.{i}"),
                [
                    r.attempt.to_string(),
                    r.started_ms.to_string(),
                    r.finished_ms.to_string(),
                    r.duration_ms.to_string(),
                    r.verdict.label().to_string(),
                    escape(r.ranger_name.as_deref().unwrap_or("")),
                    escape(r.backup_folder.as_deref().unwrap_or("")),
                    escape(r.reason.as_deref().unwrap_or("")),
                    r.seen_names.iter().map(|n| escape(n)).collect::<Vec<_>>().join(","),
                ]
                .join("|"),
            );
        }
        lines.join("\n")
    }

    pub fn deserialize(saved: &str) -> Result<Self, &'static str> {
        let mut lines = saved.lines();
        if lines.next() != Some("finalslr-reroll-state-v1") {
            return Err("REROLL_STATE_VERSION_UNKNOWN");
        }
        let mut fields: Vec<(String, String)> = Vec::new();
        for line in lines {
            if line.is_empty() {
                continue;
            }
            let (key, value) = line.split_once('=').ok_or("REROLL_STATE_MALFORMED")?;
            fields.push((key.to_string(), value.to_string()));
        }
        let get = |key: &str| -> Result<&str, &'static str> {
            fields
                .iter()
                .find(|(k, _)| k == key)
                .map(|(_, v)| v.as_str())
                .ok_or("REROLL_STATE_MALFORMED")
        };
        let get_u32 = |key: &str| -> Result<u32, &'static str> {
            get(key)?.parse().map_err(|_| "REROLL_STATE_MALFORMED")
        };
        let get_u64 = |key: &str| -> Result<u64, &'static str> {
            get(key)?.parse().map_err(|_| "REROLL_STATE_MALFORMED")
        };
        let get_bool = |key: &str| -> Result<bool, &'static str> {
            match get(key)? {
                "1" => Ok(true),
                "0" => Ok(false),
                _ => Err("REROLL_STATE_MALFORMED"),
            }
        };
        let targets: Vec<String> = {
            let raw = get("targets")?;
            if raw.is_empty() {
                Vec::new()
            } else {
                raw.split(',').map(unescape).collect::<Result<_, _>>()?
            }
        };
        let config = RerollConfig {
            targets,
            max_attempts: get_u32("max_attempts")?,
            pull_mode: match get("pull_mode")? {
                "multi" => PullMode::Multi,
                "single" => PullMode::Single,
                _ => return Err("REROLL_STATE_MALFORMED"),
            },
            backup_folder: unescape(get("backup_folder")?)?,
            reset_session: get_bool("reset_session")?,
            schedule_enabled: false,
        };
        let options = RerollEngineOptions {
            continue_after_target_found: get_bool("continue_after_target")?,
            backup_non_target: get_bool("backup_non_target")?,
        };
        let mut engine = Self::with_options(config, options)?;
        engine.phase = parse_phase(get("phase")?)?;
        engine.attempt = get_u32("attempt")?;
        engine.attempt_started_ms = get_u64("attempt_started_ms")?;
        engine.phase_started_ms = get_u64("phase_started_ms")?;
        engine.stage_done = get_bool("stage_done")?;
        engine.seven_done = get_bool("seven_done")?;
        engine.gift_done = get_bool("gift_done")?;
        engine.ruby_pulls = get_u32("ruby_pulls")?;
        engine.ticket_pulled = get_bool("ticket_pulled")?;
        engine.pull_recorded = get_bool("pull_recorded")?;
        engine.archive_proven = get_bool("archive_proven")?;
        engine.archive_kind = match get("archive_kind")? {
            "" => None,
            "target" => Some(ArchiveKind::Target),
            "zonk" => Some(ArchiveKind::Zonk),
            "needs-review" => Some(ArchiveKind::NeedsReview),
            _ => return Err("REROLL_STATE_MALFORMED"),
        };
        engine.pending_verdict = match get("pending_verdict")? {
            "" => None,
            other => Some(parse_verdict(other)?),
        };
        let pending_ranger = unescape(get("pending_ranger")?)?;
        engine.pending_ranger = if pending_ranger.is_empty() { None } else { Some(pending_ranger) };
        let pending_reason = unescape(get("pending_reason")?)?;
        engine.pending_reason = if pending_reason.is_empty() { None } else { Some(pending_reason) };
        engine.seen_names = {
            let raw = get("seen_names")?;
            if raw.is_empty() {
                Vec::new()
            } else {
                raw.split(',').map(unescape).collect::<Result<_, _>>()?
            }
        };
        engine.team_reads = get_u32("team_reads")?;
        engine.terms_seen = get_bool("terms_seen")?;
        engine.terms_scrolls = get_u32("terms_scrolls")?;
        engine.login_taps = get_u32("login_taps")?;
        engine.popup_taps = get_u32("popup_taps")?;
        engine.tutorial_taps = get_u32("tutorial_taps")?;
        engine.stage_taps = get_u32("stage_taps")?;
        engine.seven_taps = get_u32("seven_taps")?;
        engine.gift_taps = get_u32("gift_taps")?;
        engine.banner_taps = get_u32("banner_taps")?;
        engine.reveal_taps = get_u32("reveal_taps")?;
        let first_card_name = unescape(get("first_card_name")?)?;
        let first_card_count = get_u32("first_card_count")?;
        engine.first_card = if first_card_name.is_empty() || first_card_count == 0 {
            None
        } else {
            Some((first_card_name, first_card_count))
        };
        engine.seven_recheck_cycles = get_u32("seven_recheck_cycles")?;
        // Field baru 1.0.8 opsional: state 1.0.7 tetap terbaca.
        engine.team_back_taps = get("team_back_taps")
            .ok()
            .and_then(|v| v.parse().ok())
            .unwrap_or(0);
        engine.relogs = get_u32("relogs")?;
        engine.saved_count = get_u32("saved_count")?;
        engine.stop_pending = get_bool("stop_pending")?;
        engine.backup_failures = get_u32("backup_failures")?;
        let result_count = get_u32("result_count")? as usize;
        for i in 0..result_count {
            let raw = get(&format!("result.{i}"))?;
            let parts: Vec<&str> = raw.split('|').collect();
            if parts.len() != 9 {
                return Err("REROLL_STATE_MALFORMED");
            }
            let parse_u32 = |s: &str| s.parse::<u32>().map_err(|_| "REROLL_STATE_MALFORMED");
            let parse_u64 = |s: &str| s.parse::<u64>().map_err(|_| "REROLL_STATE_MALFORMED");
            let ranger = unescape(parts[5])?;
            let folder = unescape(parts[6])?;
            let reason = unescape(parts[7])?;
            engine.results.push(AttemptResult {
                attempt: parse_u32(parts[0])?,
                started_ms: parse_u64(parts[1])?,
                finished_ms: parse_u64(parts[2])?,
                duration_ms: parse_u64(parts[3])?,
                verdict: parse_verdict(parts[4])?,
                ranger_name: if ranger.is_empty() { None } else { Some(ranger) },
                backup_folder: if folder.is_empty() { None } else { Some(folder) },
                reason: if reason.is_empty() { None } else { Some(reason) },
                stats: crate::stats::AccountStats::default(),
                seen_names: if parts[8].is_empty() {
                    Vec::new()
                } else {
                    parts[8].split(',').map(unescape).collect::<Result<_, _>>()?
                },
            });
        }
        if engine.phase != RerollPhase::Idle && engine.attempt == 0 {
            return Err("REROLL_STATE_MALFORMED");
        }
        if matches!(engine.phase, RerollPhase::AwaitingArchive | RerollPhase::BackupFailed)
            && engine.archive_kind.is_none()
        {
            return Err("REROLL_STATE_MALFORMED");
        }
        // Kombinasi tak konsisten tidak boleh membuka latch
        // anti-loss: tiket ter-pull wajib tercatat, fase terminal
        // tidak boleh menyembunyikan pull belum terarsip.
        if engine.ticket_pulled && !engine.pull_recorded {
            return Err("REROLL_STATE_MALFORMED");
        }
        // Invariant anti-loss (audit 1.0.8): pull terindikasi
        // (ruby_pulls>0 / fase sesudah gacha) tanpa pull_recorded
        // dan tanpa arsip terbukti ditolak, bukan dibuka reset-nya.
        if engine.pull_indicated()
            && !engine.pull_recorded
            && !engine.archive_proven
        {
            return Err("REROLL_STATE_MALFORMED");
        }
        if engine.is_terminal() && engine.pull_recorded && !engine.archive_proven {
            return Err("REROLL_STATE_MALFORMED");
        }
        Ok(engine)
    }
}

fn bool_str(value: bool) -> String {
    if value { "1".into() } else { "0".into() }
}

fn phase_str(phase: RerollPhase) -> &'static str {
    match phase {
        RerollPhase::Idle => "idle",
        RerollPhase::AwaitingReset => "awaiting-reset",
        RerollPhase::GuestLogin => "guest-login",
        RerollPhase::Terms => "terms",
        RerollPhase::TutorialSkip => "tutorial-skip",
        RerollPhase::StageOne => "stage-one",
        RerollPhase::Lobby => "lobby",
        RerollPhase::SevenDay => "seven-day",
        RerollPhase::GiftBox => "gift-box",
        RerollPhase::GachaBanner => "gacha-banner",
        RerollPhase::Gacha => "gacha",
        RerollPhase::PullReveal => "pull-reveal",
        RerollPhase::TeamCheck => "team-check",
        RerollPhase::AwaitingArchive => "awaiting-archive",
        RerollPhase::BackupFailed => "backup-failed",
        RerollPhase::Finished => "finished",
        RerollPhase::Failed => "failed",
        RerollPhase::Stopped => "stopped",
    }
}

fn parse_phase(raw: &str) -> Result<RerollPhase, &'static str> {
    Ok(match raw {
        "idle" => RerollPhase::Idle,
        "awaiting-reset" => RerollPhase::AwaitingReset,
        "guest-login" => RerollPhase::GuestLogin,
        "terms" => RerollPhase::Terms,
        "tutorial-skip" => RerollPhase::TutorialSkip,
        "stage-one" => RerollPhase::StageOne,
        "lobby" => RerollPhase::Lobby,
        "seven-day" => RerollPhase::SevenDay,
        "gift-box" => RerollPhase::GiftBox,
        "gacha-banner" => RerollPhase::GachaBanner,
        "gacha" => RerollPhase::Gacha,
        "pull-reveal" => RerollPhase::PullReveal,
        "team-check" => RerollPhase::TeamCheck,
        "awaiting-archive" => RerollPhase::AwaitingArchive,
        "backup-failed" => RerollPhase::BackupFailed,
        "finished" => RerollPhase::Finished,
        "failed" => RerollPhase::Failed,
        "stopped" => RerollPhase::Stopped,
        _ => return Err("REROLL_STATE_MALFORMED"),
    })
}

fn parse_verdict(raw: &str) -> Result<AttemptVerdict, &'static str> {
    Ok(match raw {
        "TARGET" => AttemptVerdict::Target,
        "BUKAN_TARGET" => AttemptVerdict::Zonk,
        "NEEDS_REVIEW" => AttemptVerdict::NeedsReview,
        "ABORT" => AttemptVerdict::Aborted,
        "TIMEOUT" => AttemptVerdict::Timeout,
        "STOPPED" => AttemptVerdict::Stopped,
        _ => return Err("REROLL_STATE_MALFORMED"),
    })
}

/// Percent-encoding byte: hanya [A-Za-z0-9._/-] yang lolos apa adanya.
fn escape(raw: &str) -> String {
    let mut out = String::new();
    for byte in raw.bytes() {
        if byte.is_ascii_alphanumeric() || matches!(byte, b'.' | b'_' | b'-' | b'/') {
            out.push(byte as char);
        } else {
            out.push_str(&format!("%{byte:02X}"));
        }
    }
    out
}

fn unescape(raw: &str) -> Result<String, &'static str> {
    let bytes = raw.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' {
            if i + 2 >= bytes.len() {
                return Err("REROLL_STATE_MALFORMED");
            }
            let hi = (bytes[i + 1] as char).to_digit(16).ok_or("REROLL_STATE_MALFORMED")?;
            let lo = (bytes[i + 2] as char).to_digit(16).ok_or("REROLL_STATE_MALFORMED")?;
            out.push(((hi << 4) | lo) as u8);
            i += 3;
        } else {
            out.push(bytes[i]);
            i += 1;
        }
    }
    String::from_utf8(out).map_err(|_| "REROLL_STATE_MALFORMED")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn engine(max_attempts: u32) -> RerollEngine {
        RerollEngine::new(RerollConfig { max_attempts, ..Default::default() }).unwrap()
    }

    fn obs() -> RerollObservation {
        RerollObservation::default()
    }

    /// Jalan pintas observasi sampai fase Gacha terbuka.
    fn drive_to_gacha(e: &mut RerollEngine, start_ms: u64) -> u64 {
        let mut now = start_ms;
        let out = e.confirm_and_start(now, true);
        assert_eq!(out.action, RerollAction::ResetSession);
        now += 1_000;
        e.on_session_ready(now, true);
        // Guest Login -> tutorial terlihat.
        now += 1_000;
        let mut o = obs();
        o.guest_login_point = Some(Point::new(1200, 950));
        assert!(matches!(e.poll(now, &o).action, RerollAction::Tap { .. }));
        now += 1_000;
        o = obs();
        o.tutorial_skip_point = Some(Point::new(2100, 100));
        e.poll(now, &o); // masuk TutorialSkip
        now += 1_000;
        assert!(matches!(e.poll(now, &o).action, RerollAction::Tap { .. }));
        now += 1_000;
        o = obs();
        o.stage_one_done = true;
        e.poll(now, &o); // Tutorial -> Lobby
        now += 1_000;
        o = obs();
        o.lobby = true;
        e.poll(now, &o); // Lobby -> 7D
        now += 1_000;
        o = obs();
        o.seven_day_verified = true;
        e.poll(now, &o); // 7D -> Gift Box
        now += 1_000;
        o = obs();
        o.gift_box_done = true;
        e.poll(now, &o); // Gift Box -> banner
        now += 1_000;
        o = obs();
        o.gacha_open = true;
        o.pull_multi_point = Some(Point::new(1700, 900));
        o.pull_single_point = Some(Point::new(1300, 900));
        o.pulls_exhausted = true;
        o.ticket_pull_point = Some(Point::new(1300, 900));
        // Poll ini langsung pull tiket; pemanggil yang mau pull rubi
        // memakai drive_to_gacha_ruby.
        let out = e.poll(now, &o);
        assert!(matches!(out.action,
            RerollAction::Pull { kind: PullKind::Ticket, .. }), "{out:?}");
        now
    }

    fn reveal_done(e: &mut RerollEngine, now: u64) -> u64 {
        let mut o = obs();
        o.gacha_open = true;
        e.poll(now + 1_000, &o);
        e.poll(now + 2_000, &o); // reveal absent 2x -> Gacha
        now + 2_000
    }

    #[test]
    fn reset_requires_confirmation_and_targets() {
        let mut e = engine(20);
        let out = e.confirm_and_start(0, false);
        assert_eq!(out.action, RerollAction::Fail { code: "REROLL_RESET_NOT_CONFIRMED" });
        assert_eq!(e.phase(), RerollPhase::Idle);
        assert!(RerollEngine::new(RerollConfig { targets: vec![], ..Default::default() }).is_err());
    }

    #[test]
    fn full_flow_target_in_later_candidate_backup_then_next_attempt() {
        let mut e = engine(2);
        let now = drive_to_gacha(&mut e, 0);
        assert!(e.pull_recorded());
        assert!(!e.can_reset_session());
        let now = reveal_done(&mut e, now);
        // Gacha sesudah tiket -> TEAM.
        let mut o = obs();
        o.gacha_open = true;
        o.team_point = Some(Point::new(400, 950));
        let out = e.poll(now + 1_000, &o);
        assert!(matches!(out.action, RerollAction::GoToTeam { .. }), "{out:?}");
        // Target di kandidat bukan pertama tetap ketemu.
        o = obs();
        o.team_ocr_candidates = Some(vec!["Brown".into(), "Izuku Midoriya".into()]);
        let out = e.poll(now + 2_000, &o);
        assert!(matches!(out.action, RerollAction::BackupTarget { .. }), "{out:?}");
        // Backup belum terbukti: reset tetap terkunci.
        let out = e.on_backup_finished(now + 3_000, Some("/sdcard/BackupLR/x".into()), false);
        assert_eq!(out.action, RerollAction::Fail { code: "REROLL_BACKUP_FAILED" });
        assert!(!e.can_reset_session());
        let out = e.retry_backup(now + 4_000);
        assert!(matches!(out.action, RerollAction::BackupTarget { .. }));
        // Terbukti: hasil tercatat, attempt 2 mulai dengan reset.
        let out = e.on_backup_finished(
            now + 5_000, Some("/sdcard/BackupLR/izuku-15-12".into()), true);
        assert_eq!(out.action, RerollAction::ResetSession);
        assert_eq!(out.attempt, 2);
        let result = out.attempt_result.expect("hasil attempt");
        assert_eq!(result.verdict, AttemptVerdict::Target);
        assert_eq!(result.ranger_name.as_deref(), Some("izuku"));
        assert_eq!(result.backup_folder.as_deref(), Some("/sdcard/BackupLR/izuku-15-12"));
        assert!(result.duration_ms > 0);
        assert_eq!(e.saved_count(), 1);
    }

    #[test]
    fn zonk_needs_consistent_first_card_and_archives_to_discard_folder() {
        let mut e = engine(1);
        let now = drive_to_gacha(&mut e, 0);
        let now = reveal_done(&mut e, now);
        let mut o = obs();
        o.gacha_open = true;
        e.poll(now + 1_000, &o); // GoToTeam
        o = obs();
        o.team_ocr_candidates = Some(vec!["Brown".into(), "Cony".into()]);
        let out = e.poll(now + 2_000, &o);
        assert!(matches!(out.action, RerollAction::Wait { .. }), "{out:?}");
        // Bacaan kedua kartu pertama sama: zonk, arsip ke BackupLRS.
        let out = e.poll(now + 3_000, &o);
        match out.action {
            RerollAction::ArchiveZonk { backup_folder, .. } => {
                assert_eq!(backup_folder, "/sdcard/BackupLRS");
            }
            other => panic!("bukan ArchiveZonk: {other:?}"),
        }
        let out = e.on_backup_finished(now + 4_000, Some("/sdcard/BackupLRS/brown".into()), true);
        assert_eq!(out.action, RerollAction::Done { found_target: false, saved_count: 0 });
        assert_eq!(out.attempt_result.unwrap().verdict, AttemptVerdict::Zonk);
    }

    #[test]
    fn empty_ocr_is_needs_review_never_reset() {
        let mut e = engine(20);
        let now = drive_to_gacha(&mut e, 0);
        let now = reveal_done(&mut e, now);
        let mut o = obs();
        o.gacha_open = true;
        e.poll(now + 1_000, &o);
        o = obs();
        o.team_ocr_candidates = Some(vec![]);
        let mut out = e.poll(now + 2_000, &o);
        for i in 1..MAX_TEAM_READS {
            out = e.poll(now + 2_000 + i as u64 * 1_000, &o);
        }
        assert!(matches!(out.action, RerollAction::ArchiveNeedsReview { .. }), "{out:?}");
        assert!(!e.can_reset_session());
        let out = e.on_backup_finished(
            now + 20_000, Some("/sdcard/BackupLRS/needs-review".into()), true);
        assert_eq!(out.action, RerollAction::Fail { code: "REROLL_NEEDS_REVIEW" });
        assert_eq!(e.phase(), RerollPhase::Failed);
    }

    #[test]
    fn anti_loss_stop_after_pull_and_restart_serialize() {
        let mut e = engine(20);
        let now = drive_to_gacha(&mut e, 0);
        assert!(e.pull_recorded() && !e.can_reset_session());
        // Restart: serialize -> deserialize, kunci reset tetap ada.
        let saved = e.serialize();
        let mut restored = RerollEngine::deserialize(&saved).unwrap();
        assert!(restored.pull_recorded());
        assert!(!restored.can_reset_session());
        // Mulai/reset baru ditolak, perintahnya arsip needs-review.
        let out = restored.confirm_and_start(now + 1_000, true);
        assert!(matches!(out.action, RerollAction::ArchiveNeedsReview { .. }), "{out:?}");
        // Stop juga tidak langsung berhenti sebelum arsip terbukti.
        let out = restored.request_stop(now + 2_000);
        // Stop di AwaitingArchive mengeluarkan aksi arsip lagi,
        // bukan Wait yang bisa berputar selamanya (audit 1.0.6).
        assert!(matches!(out.action, RerollAction::ArchiveNeedsReview { .. }), "{out:?}");
        assert_ne!(restored.phase(), RerollPhase::Stopped);
        // Backup tanpa hash tidak membuka kunci.
        restored.on_backup_finished(now + 3_000, Some("/sdcard/BackupLRS/x".into()), false);
        assert!(!restored.can_reset_session());
        // Arsip terbukti -> Stop yang tertunda baru berlaku.
        let out = restored.on_backup_finished(
            now + 4_000, Some("/sdcard/BackupLRS/needs-review".into()), true);
        assert_eq!(out.action, RerollAction::Stopped);
        assert!(restored.can_reset_session());
        assert_eq!(out.attempt_result.unwrap().verdict, AttemptVerdict::NeedsReview);
    }

    #[test]
    fn deserialize_rejects_inconsistent_anti_loss_state() {
        let mut e = engine(20);
        let _now = drive_to_gacha(&mut e, 0);
        let saved = e.serialize();
        let broken = saved.replace("pull_recorded=1", "pull_recorded=0");
        assert!(RerollEngine::deserialize(&broken).is_err());
    }

    #[test]
    fn restart_after_pull_can_still_judge_team() {
        let mut e = engine(1);
        let now = drive_to_gacha(&mut e, 0);
        let now = reveal_done(&mut e, now);
        let mut o = obs();
        o.gacha_open = true;
        e.poll(now + 1_000, &o); // GoToTeam
        let mut restored = RerollEngine::deserialize(&e.serialize()).unwrap();
        assert_eq!(restored.phase(), RerollPhase::TeamCheck);
        o = obs();
        o.team_ocr_candidates = Some(vec!["Sh0to".into()]);
        let out = restored.poll(now + 2_000, &o);
        assert!(matches!(out.action, RerollAction::BackupTarget { .. }), "{out:?}");
    }

    #[test]
    fn pull_pattern_multi_multi_single_then_ticket() {
        let mut e = engine(20);
        // Ke gacha tanpa tiket dulu: pakai jalur manual singkat
        // dengan memanipulasi observasi dari drive yang sama tapi
        // berhenti sebelum pull tiket tidak bisa; jadi bangun ulang:
        // confirm -> ... -> banner, lalu gacha rubi.
        let mut now = 0u64;
        e.confirm_and_start(now, true);
        now += 1_000;
        e.on_session_ready(now, true);
        for make in [
            |o: &mut RerollObservation| o.tutorial_skip_point = Some(Point::new(1, 1)),
            |o: &mut RerollObservation| o.stage_one_done = true,
            |o: &mut RerollObservation| o.lobby = true,
            |o: &mut RerollObservation| o.seven_day_verified = true,
            |o: &mut RerollObservation| o.gift_box_done = true,
        ] {
            now += 1_000;
            let mut o = obs();
            make(&mut o);
            e.poll(now, &o);
        }
        // Fase sekarang GachaBanner.
        let mut kinds = Vec::new();
        for _ in 0..3 {
            now += 1_000;
            let mut o = obs();
            o.gacha_open = true;
            o.pull_multi_point = Some(Point::new(1700, 900));
            o.pull_single_point = Some(Point::new(1300, 900));
            let out = e.poll(now, &o);
            match out.action {
                RerollAction::Pull { kind, .. } => kinds.push(kind),
                other => panic!("bukan pull: {other:?}"),
            }
            now = reveal_done(&mut e, now);
        }
        assert_eq!(kinds, vec![PullKind::RubyMulti, PullKind::RubyMulti, PullKind::RubySingle]);
        // Rubi habis + tiket ada: pull tiket.
        now += 1_000;
        let mut o = obs();
        o.gacha_open = true;
        o.pulls_exhausted = true;
        o.ticket_pull_point = Some(Point::new(1300, 900));
        let out = e.poll(now, &o);
        assert!(matches!(out.action,
            RerollAction::Pull { kind: PullKind::Ticket, .. }), "{out:?}");
    }

    #[test]
    fn timeout_after_pull_archives_before_timeout_no_pull_next_attempt() {
        // Sesudah pull: timeout -> arsip needs-review.
        let mut e = engine(20);
        let now = drive_to_gacha(&mut e, 0);
        let out = e.poll(now + ATTEMPT_TIMEOUT_MS + 1, &obs());
        assert!(matches!(out.action, RerollAction::ArchiveNeedsReview { .. }), "{out:?}");

        // Sebelum pull: timeout fase -> attempt berikutnya.
        let mut e = engine(20);
        e.confirm_and_start(0, true);
        e.on_session_ready(1_000, true);
        let out = e.poll(400_000, &obs()); // GuestLogin timeout 300 dtk (loading lama)
        assert_eq!(out.action, RerollAction::ResetSession);
        assert_eq!(out.attempt, 2);
        assert_eq!(out.attempt_result.unwrap().verdict, AttemptVerdict::Timeout);
    }

    #[test]
    fn judge_fuzzy_sampah_and_discard_label() {
        let targets = vec!["izuku".to_string(), "shoto".to_string()];
        assert_eq!(match_target_name("1zuku", &targets).as_deref(), Some("izuku"));
        assert_eq!(match_target_name("lzuku", &targets).as_deref(), Some("izuku"));
        assert_eq!(match_target_name("Sh0to", &targets).as_deref(), Some("shoto"));
        assert_eq!(match_target_name("Brown", &targets), None);
        assert_eq!(
            judge_team_candidates(&["IN USE".into(), "Lv 5".into()], &targets),
            TeamJudgement::Empty
        );
        assert_eq!(discard_folder("/sdcard/BackupLR"), "/sdcard/BackupLRS");
        assert_eq!(discard_folder("/sdcard/Arsip"), "/sdcard/Arsip-zonk");
        assert_eq!(sanitize_discard_label(&["Brown".into(), "Cony".into()]), "brown-cony");
    }

    #[test]
    fn terms_discipline_and_scroll_for_agree() {
        let mut e = engine(20);
        e.confirm_and_start(0, true);
        e.on_session_ready(1_000, true);
        let mut o = obs();
        o.terms_checkboxes = Some(vec![(Point::new(500, 400), false), (Point::new(500, 700), false)]);
        o.terms_agree_point = Some(Point::new(1170, 950));
        let out = e.poll(2_000, &o);
        assert!(out.terms_hold);
        assert!(matches!(out.action, RerollAction::Wait { .. })); // sembunyi overlay dulu
        let out = e.poll(3_000, &o);
        assert!(matches!(out.action, RerollAction::Tap { label: "terms-checkbox", .. }));
        // Frame basi belum tercentang: tunggu, bukan tap ulang.
        let out = e.poll(4_000, &o);
        assert!(matches!(out.action, RerollAction::Wait { .. }), "{out:?}");
        // Semua tercentang, Agree belum terlihat: scroll.
        o.terms_checkboxes = Some(vec![(Point::new(500, 400), true), (Point::new(500, 700), true)]);
        o.terms_agree_point = None;
        let out = e.poll(5_000, &o);
        assert!(matches!(out.action, RerollAction::Swipe { label: "terms-scroll", .. }), "{out:?}");
        // Agree terlihat: tap Agree.
        o.terms_agree_point = Some(Point::new(1170, 950));
        let out = e.poll(6_000, &o);
        assert!(matches!(out.action, RerollAction::Tap { label: "terms-agree", .. }), "{out:?}");
    }

    #[test]
    fn pull_rubi_dulu_walau_tiket_terbukti() {
        // Audit 1.0.8: tiket terbukti sejak awal tidak boleh
        // mendahului pull rubi multi/satuan sesuai setting.
        let mut e = engine(20);
        let mut now = 0u64;
        e.confirm_and_start(now, true);
        now += 1_000;
        e.on_session_ready(now, true);
        for make in [
            |o: &mut RerollObservation| o.tutorial_skip_point = Some(Point::new(1, 1)),
            |o: &mut RerollObservation| o.stage_one_done = true,
            |o: &mut RerollObservation| o.lobby = true,
            |o: &mut RerollObservation| o.seven_day_verified = true,
            |o: &mut RerollObservation| o.gift_box_done = true,
        ] {
            now += 1_000;
            let mut o = obs();
            make(&mut o);
            e.poll(now, &o);
        }
        now += 1_000;
        let mut o = obs();
        o.gacha_open = true;
        o.pull_multi_point = Some(Point::new(1700, 900));
        o.pull_single_point = Some(Point::new(1300, 900));
        o.ticket_pull_point = Some(Point::new(1300, 900));
        o.pulls_exhausted = false;
        let out = e.poll(now, &o);
        assert!(matches!(out.action,
            RerollAction::Pull { kind: PullKind::RubyMulti, .. }), "{out:?}");
        assert_eq!(e.ruby_pulls(), 1);
        assert!(!e.ticket_pulled());
    }

    #[test]
    fn team_back_maks_dua_berjarak_lalu_tunggu_bukti() {
        let mut e = engine(20);
        let now = drive_to_gacha(&mut e, 0);
        let now = reveal_done(&mut e, now);
        let mut o = obs();
        o.gacha_open = true;
        o.back_point = Some(Point::new(196, 57));
        let out = e.poll(now + 1_000, &o); // GoToTeam -> TeamCheck
        assert!(matches!(out.action, RerollAction::GoToTeam { .. }));
        // Back 1, jeda, Back 2, lalu tidak ada Back ketiga.
        let out = e.poll(now + 2_000, &o);
        assert!(matches!(out.action,
            RerollAction::Tap { label: "ke-team-back", .. }), "{out:?}");
        let out = e.poll(now + 2_500, &o);
        assert!(matches!(out.action, RerollAction::Wait { .. }), "{out:?}");
        let out = e.poll(now + 3_500, &o);
        assert!(matches!(out.action,
            RerollAction::Tap { label: "ke-team-back", .. }), "{out:?}");
        for t in [5_000u64, 10_000, 20_000] {
            let out = e.poll(now + t, &o);
            assert!(matches!(out.action, RerollAction::Wait { .. }),
                "Back ketiga tidak boleh keluar t={t}: {out:?}");
        }
        // Bukti TEAM tetap diterima sesudah batas Back.
        o.team_ocr_candidates = Some(vec![]);
        let out = e.poll(now + 21_000, &o);
        assert!(matches!(out.action, RerollAction::Wait { .. }));
    }

    #[test]
    fn anti_loss_ruby_pulls_tanpa_pull_recorded_ditolak() {
        let mut e = engine(20);
        let _now = drive_to_gacha(&mut e, 0);
        let saved = e.serialize()
            .replace("phase=pull-reveal", "phase=gacha")
            .replace("ruby_pulls=0", "ruby_pulls=2")
            .replace("ticket_pulled=1", "ticket_pulled=0")
            .replace("pull_recorded=1", "pull_recorded=0");
        assert!(RerollEngine::deserialize(&saved).is_err(),
            "ruby_pulls>0 tanpa pull_recorded harus ditolak");
        // State 1.0.7 tanpa field team_back_taps tetap terbaca.
        let legacy: String = e.serialize().lines()
            .filter(|l| !l.starts_with("team_back_taps="))
            .collect::<Vec<_>>().join("\n");
        assert!(RerollEngine::deserialize(&legacy).is_ok());
    }

    #[test]
    fn terms_hilang_fade_in_tidak_menvonis_cepat() {
        let mut e = engine(20);
        e.confirm_and_start(0, true);
        e.on_session_ready(1_000, true);
        let mut o = obs();
        o.terms_checkboxes = Some(vec![(Point::new(500, 400), true)]);
        o.terms_agree_point = Some(Point::new(1170, 950));
        e.poll(2_000, &o);
        assert_eq!(e.phase(), RerollPhase::Terms);
        // Terms hilang 120-240 ms (fade-out): masih fase Terms.
        let absent = obs();
        e.poll(2_120, &absent);
        assert_eq!(e.phase(), RerollPhase::Terms);
        e.poll(2_240, &absent);
        assert_eq!(e.phase(), RerollPhase::Terms);
        // Stabil >=900 ms: baru lanjut.
        e.poll(3_020, &absent);
        assert_ne!(e.phase(), RerollPhase::Terms);
    }

    #[test]
    fn serialize_roundtrip_preserves_results_and_config() {
        let mut e = engine(3);
        let now = drive_to_gacha(&mut e, 0);
        let now = reveal_done(&mut e, now);
        let mut o = obs();
        o.gacha_open = true;
        e.poll(now + 1_000, &o);
        o = obs();
        o.team_ocr_candidates = Some(vec!["Katsuki".into()]);
        e.poll(now + 2_000, &o);
        e.on_backup_finished(now + 3_000, Some("/sdcard/BackupLR/katsuki".into()), true);
        let restored = RerollEngine::deserialize(&e.serialize()).unwrap();
        assert_eq!(restored.attempt(), 2);
        assert_eq!(restored.saved_count(), 1);
        assert_eq!(restored.results().len(), 1);
        assert_eq!(restored.results()[0].ranger_name.as_deref(), Some("katsuki"));
        assert!(RerollEngine::deserialize("bukan-state").is_err());
    }
}
