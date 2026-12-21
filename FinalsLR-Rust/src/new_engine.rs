//! Engine NEW penuh: satu frame masuk, satu perintah keluar.
//! Perilaku persis patokan aplikasi lama v0.7.25: login guest,
//! Terms disiplin, popup + don't-show sekali per popup, lobby bukti
//! gabungan, 7D dulu (NEW attendance biru / COMEBACK GET kuning,
//! GO tidak pernah ditekan), Gift Box kosong selesai, sisa claim
//! manual. Shell hanya screencap, tap, overlay, log.

use crate::config::NewConfig;
use crate::login::{LoginDecision, LoginPacer, LoginScreen};
use crate::cutpack_rules::{error_action, point_in_free_ads, ErrorAction, ErrorKind};
use crate::popup::{PopupDecision, PopupId, PopupTracker};
use crate::templates::*;
use crate::terms::{TermsAction, TermsSession, SETTLE_MS};
use crate::terms_detector::detect_terms;
use crate::stats::{read_account_stats, read_attendance_stamp, read_lobby_level, AccountStats};
use crate::vision::{Match, RgbFrame};
use crate::{Point, StableGate};

#[derive(Clone, Debug, PartialEq)]
pub enum EngineAction {
    Tap { point: Point, wait_ms: u64 },
    Swipe { from: Point, to: Point, wait_ms: u64 },
    Wait { wait_ms: u64 },
    Done { outcome: &'static str },
    Fail { code: &'static str },
    /// Shell menyimpan frame ini sebagai screenshot statistik akun.
    CaptureStats { wait_ms: u64 },
    /// Tombol Back Android (keluar menu gacha tanpa pull).
    Back { wait_ms: u64 },
}

#[derive(Clone, Debug)]
pub struct EngineLog {
    pub stage: &'static str,
    pub action: String,
    pub result: String,
    pub evidence: String,
}

#[derive(Clone, Debug)]
pub struct EngineOut {
    pub action: EngineAction,
    pub stage: &'static str,
    pub detail: String,
    pub logs: Vec<EngineLog>,
    /// Overlay harus sembunyi (Terms) atau boleh tampil.
    pub terms_hold: bool,
    /// Akun selesai sesudah aksi ini dijalankan shell.
    pub terminal_outcome: Option<&'static str>,
    /// Level/ruby/tiket terbaca (kosong = belum terkalibrasi).
    pub stats: AccountStats,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Phase {
    Enter,
    Popup,
    SevenDay,
    GiftBox,
    /// Sesudah Gift Box: wajib kembali ke Lobby terbukti sebelum
    /// Catat (desain bot sadar layar, laporan HP 2026-12-20).
    GiftExit,
    Stats,
    Finished,
}

const BOOT_TIMEOUT_MS: u64 = 300_000;
const LOADING_TIMEOUT_MS: u64 = 300_000;
const POPUP_TIMEOUT_MS: u64 = 120_000;
/// Antrean popup akun baru bisa 20+ popup; tiap popup yang
/// benar-benar ditutup memperpanjang budget sampai batas total
/// ini, bukan mati di tengah antrean (log HP 2026-12-15:
/// POPUP_DISMISS_TIMEOUT sesudah 12 tap).
const POPUP_EXTENSION_MS: u64 = 60_000;
/// Sesudah popup terverifikasi hilang, layar bisa loading lama
/// (popup Sale: ~1 menit loading sesudah X, laporan HP
/// 2026-12-21). Budget tunggu sesudah clear dibuat lebih panjang
/// dari durasi loading itu; tetap dibatasi ACCOUNT_CAP_MS.
const POPUP_CLEARED_LOADING_MS: u64 = 150_000;
const LOBBY_IDLE_TIMEOUT_MS: u64 = 300_000;
const SEVEN_DAY_TIMEOUT_MS: u64 = 60_000;
const GIFTBOX_TIMEOUT_MS: u64 = 30_000;
const GIFT_EXIT_TIMEOUT_MS: u64 = 25_000;
/// Pakai & masuk: lobby tanpa popup selama ini baru dianggap siap.
const LOGIN_ONLY_CLEAN_MS: u64 = 4_000;
/// Ronde ACCEPT satuan per akun sebelum sisa diserahkan manual.
const GIFT_SINGLE_ROUNDS: u32 = 2;
/// Respons klik (laporan HP 2026-12-15): tunggu sesudah tap dan
/// poll dipersingkat; verifikasi tetap dari frame segar berikutnya.
/// Settle Terms/don't-show tetap 900 ms, tidak dikorbankan.
const POST_TAP_MS: u64 = 180;
const POLL_MS: u64 = 120;
/// Loading terbukti: poll lebih lambat, layar memang belum bergerak.
const LOADING_POLL_MS: u64 = 600;
/// Jeda tutup popup: log HP 2026-12-20 tutup popup 3x dalam
/// 1 dtk, layar belum sempat berubah lalu divonis gagal. Jeda
/// tap Guest Login diatur [`LoginPacer`] (bertambah per tap).
const POPUP_CLOSE_COOLDOWN_MS: u64 = 900;
const MAX_TAP_START_TAPS: u32 = 8;
/// Skor home_7d tertinggi selama jendela 9 dtk yang masih boleh
/// dianggap "ikon 7D tidak ada" (Anya 0,693; ikon sehat >=0,95).
const SEVEN_ABSENT_MAX_SCORE: f64 = 0.75;
/// Jeda minimum antar tap menu gacha (menu bisa lambat terbuka).
const STATS_RETAP_MS: u64 = 10_000;
const MAX_POPUP_TAPS: u32 = 40;
const POPUP_TOTAL_TIMEOUT_MS: u64 = 300_000;
const STATS_TIMEOUT_MS: u64 = 45_000;
const LOADING_HEARTBEAT_MS: u64 = 15_000;
/// Plafon absolut satu akun di core (audit 1.0.6): loading/
/// portrait/Terms yang terbukti tidak boleh memperpanjang
/// tanpa batas sampai mengunci batch semalaman.
const ACCOUNT_CAP_MS: u64 = 720_000;
/// Loading / dialog jaringan di tengah tahap menghentikan jam
/// tahap itu, maksimal sekian per akun supaya tetap ada ujungnya.
const STAGE_HOLD_MAX_MS: u64 = 150_000;
/// Dialog jaringan tidak terlihat selama ini = sudah pulih;
/// berikutnya gangguan baru dengan jatah RETRY baru.
const ERROR_INCIDENT_GAP_MS: u64 = 30_000;
/// CANCEL dialog keluar game sebelum divonis macet.
const END_GAME_MAX_TAPS: u32 = 8;
/// Popup susulan di atas lobby sebelum panel 7D / Gift Box
/// terbuka: maks tutup per tahap, dan maks OK per popup yang
/// hanya punya OK.
const LATE_POPUP_MAX: u32 = 10;
const LATE_OK_MAX: u32 = 3;
/// Jeda minimum antar tap ikon 7D / Gift Box di lobby.
const ICON_RETAP_MS: u64 = 2_400;

/// Disiplin don't-show sama seperti Terms: klik sekali, tunggu
/// settle, verifikasi dari frame baru. Retry hanya bila dua
/// observasi segar membuktikan kotak belum berubah (belum
/// tercentang), maks 2 klik. Frame basi tidak memicu klik kedua
/// yang mematikan centang (bug HP 2026-12-15).
#[derive(Clone)]
struct DontShowVerify {
    point: Point,
    /// Tanda isi kotak sebelum klik: rata-rata RGB + rasio terang.
    before: (f64, f64, f64, f64),
    tapped_at_ms: u64,
    taps: u32,
    fresh_unchecked: u32,
    last_verify_ms: u64,
}

const DONT_SHOW_SETTLE_MS: u64 = 900;
const DONT_SHOW_MAX_TAPS: u32 = 2;

pub struct NewEngine {
    config: NewConfig,
    phase: Phase,
    phase_started_ms: Option<u64>,
    terms: TermsSession,
    terms_active: bool,
    terms_absent_gate: StableGate,
    terms_scrolls: u32,
    login: LoginPacer,
    popup_last_close_ms: Option<u64>,
    end_game_last_tap_ms: Option<u64>,
    end_game_taps: u32,
    gift_congrats_taps: u32,
    tap_start_taps: u32,
    boot_heartbeat_ms: Option<u64>,
    // Popup
    tracker: PopupTracker,
    popup_taps: u32,
    popup_deadline_ms: Option<u64>,
    loading_deadline_ms: Option<u64>,
    idle_since_ms: Option<u64>,
    dont_show_done_for: Option<PopupId>,
    popup_started_ms: Option<u64>,
    popup_absent_gate: StableGate,
    /// Verifikasi centang don't-show: sesudah klik, tunggu settle
    /// lalu bandingkan isi kotak centang dengan sebelum klik.
    dont_show_verify: Option<DontShowVerify>,
    lobby_gift_point: Point,
    // 7D
    seven_open_taps: u32,
    seven_opened_ms: Option<u64>,
    seven_panel_seen: bool,
    seven_claim_tapped: bool,
    seven_glow_taps: u32,
    seven_get_taps: u32,
    seven_rewards_taps: u32,
    seven_close_taps: u32,
    seven_no_claim_gate: StableGate,
    seven_checks: u32,
    seven_verified: bool,
    seven_lobby_idle_since_ms: Option<u64>,
    seven_d7_max: f64,
    seven_back_gate: StableGate,
    /// Divonis "7D tidak ada"; dicek sekali lagi sesudah Gift Box.
    seven_absent: bool,
    seven_rechecked: bool,
    terms_restarts: u32,
    pre_loading_popup: bool,
    // Gift Box
    gift_open_taps: u32,
    gift_accept_taps: u32,
    gift_ok_taps: u32,
    gift_rewards_taps: u32,
    gift_confirmed_ok: bool,
    gift_claim_evidence: bool,
    gift_opened_ms: Option<u64>,
    gift_accept_tapped_ms: Option<u64>,
    gift_empty_gate: StableGate,
    gift_leftover_gate: StableGate,
    gift_free_only_gate: StableGate,
    gift_btn_left_gate: StableGate,
    gift_reward_gate: StableGate,
    gift_inactive_gate: StableGate,
    gift_unknown_gate: StableGate,
    gift_started: bool,
    gift_single_rounds: u32,
    login_lobby_since_ms: Option<u64>,
    gift_any_accept: bool,
    exit_backs: u32,
    exit_close_taps: u32,
    exit_ok_taps: u32,
    exit_lobby_gate: StableGate,
    exit_stray_gate: StableGate,
    polls: u64,
    // Loading lama: heartbeat + perpanjangan budget terbukti loading.
    loading_since_ms: Option<u64>,
    loading_heartbeat_ms: Option<u64>,
    // Statistik sesudah claim: outcome asli disimpan, tahap Stats
    // tidak boleh menggagalkan akun yang claim-nya sudah beres.
    stats: AccountStats,
    pending_outcome: Option<&'static str>,
    stats_step: u8,
    stats_gacha_taps: u32,
    stats_last_gacha_tap_ms: u64,
    stats_close_taps: u32,
    stats_heartbeat_ms: Option<u64>,
    stats_portrait_gate: StableGate,
    account_started_ms: Option<u64>,
    terms_done_since_ms: Option<u64>,
    /// Layar nyasar (mis. masuk toko): poll tanpa bukti tujuan
    /// sesudah tap, dan jumlah Back pemulihan per fase.
    stray_gate: StableGate,
    stray_backs: u32,
    /// Popup susulan per tahap (lihat [`Self::close_late_popup`]).
    late_popups: u32,
    late_ok_taps: u32,
    late_ok_gate: StableGate,
    /// X panel tampil sebelum isinya: tunggu stabil dulu.
    unproven_gate: StableGate,
    /// Layar login terlihat di tengah tahap, poll beruntun.
    outside_gate: StableGate,
    outside_poll: u64,
    /// Jam tahap: jarak antar poll dan total waktu yang ditahan.
    last_poll_ms: Option<u64>,
    poll_gap_ms: u64,
    stage_held_ms: u64,
    // Cut pack 2026-12-20: error jaringan RETRY terbatas +
    // pencatatan reward popup sekali per identitas popup.
    error_retries: u32,
    error_next_retry_ms: u64,
    error_captured: bool,
    error_last_seen_ms: Option<u64>,
    popup_reward_hashes: Vec<u64>,
}

impl NewEngine {
    pub fn new(config: NewConfig) -> Self {
        Self {
            config,
            phase: Phase::Enter,
            phase_started_ms: None,
            terms: TermsSession::new(),
            terms_active: false,
            terms_absent_gate: StableGate::new(),
            terms_scrolls: 0,
            login: LoginPacer::new(),
            popup_last_close_ms: None,
            end_game_last_tap_ms: None,
            end_game_taps: 0,
            gift_congrats_taps: 0,
            tap_start_taps: 0,
            boot_heartbeat_ms: None,
            tracker: PopupTracker::new(),
            popup_taps: 0,
            popup_deadline_ms: None,
            loading_deadline_ms: None,
            idle_since_ms: None,
            dont_show_done_for: None,
            popup_started_ms: None,
            popup_absent_gate: StableGate::new(),
            dont_show_verify: None,
            lobby_gift_point: Point::new(1778, 922),
            seven_open_taps: 0,
            seven_opened_ms: None,
            seven_panel_seen: false,
            seven_claim_tapped: false,
            seven_glow_taps: 0,
            seven_get_taps: 0,
            seven_rewards_taps: 0,
            seven_close_taps: 0,
            seven_no_claim_gate: StableGate::new(),
            seven_checks: 0,
            seven_verified: false,
            seven_lobby_idle_since_ms: None,
            seven_d7_max: 0.0,
            seven_back_gate: StableGate::new(),
            seven_absent: false,
            seven_rechecked: false,
            terms_restarts: 0,
            pre_loading_popup: false,
            gift_open_taps: 0,
            gift_accept_taps: 0,
            gift_ok_taps: 0,
            gift_rewards_taps: 0,
            gift_confirmed_ok: false,
            gift_claim_evidence: false,
            gift_opened_ms: None,
            gift_accept_tapped_ms: None,
            gift_empty_gate: StableGate::new(),
            gift_leftover_gate: StableGate::new(),
            gift_free_only_gate: StableGate::new(),
            gift_btn_left_gate: StableGate::new(),
            gift_reward_gate: StableGate::new(),
            gift_inactive_gate: StableGate::new(),
            gift_unknown_gate: StableGate::new(),
            gift_started: false,
            gift_single_rounds: 0,
            login_lobby_since_ms: None,
            gift_any_accept: false,
            exit_backs: 0,
            exit_close_taps: 0,
            exit_ok_taps: 0,
            exit_lobby_gate: StableGate::new(),
            exit_stray_gate: StableGate::new(),
            polls: 0,
            loading_since_ms: None,
            loading_heartbeat_ms: None,
            stats: AccountStats::default(),
            pending_outcome: None,
            stats_step: 0,
            stats_gacha_taps: 0,
            stats_last_gacha_tap_ms: 0,
            stats_close_taps: 0,
            stats_heartbeat_ms: None,
            stats_portrait_gate: StableGate::new(),
            account_started_ms: None,
            terms_done_since_ms: None,
            stray_gate: StableGate::new(),
            stray_backs: 0,
            late_popups: 0,
            late_ok_taps: 0,
            late_ok_gate: StableGate::new(),
            unproven_gate: StableGate::new(),
            outside_gate: StableGate::new(),
            outside_poll: 0,
            last_poll_ms: None,
            poll_gap_ms: 0,
            stage_held_ms: 0,
            error_retries: 0,
            error_next_retry_ms: 0,
            error_captured: false,
            error_last_seen_ms: None,
            popup_reward_hashes: Vec::new(),
        }
    }

    fn out(&self, action: EngineAction, stage: &'static str, detail: &str, logs: Vec<EngineLog>) -> EngineOut {
        EngineOut {
            action,
            stage,
            detail: detail.to_string(),
            logs,
            terms_hold: self.terms_active,
            terminal_outcome: None,
            stats: self.stats,
        }
    }
    fn log(stage: &'static str, action: &str, result: String, evidence: String) -> EngineLog {
        EngineLog { stage, action: action.to_string(), result, evidence }
    }
    fn fail(&mut self, code: &'static str, stage: &'static str, evidence: String) -> EngineOut {
        self.phase = Phase::Finished;
        self.terms_active = false;
        self.out(
            EngineAction::Fail { code },
            stage,
            code,
            vec![Self::log(stage, "berhenti-aman", code.to_string(), evidence)],
        )
    }
    fn tap(&self, point: Point, stage: &'static str, detail: &str, logs: Vec<EngineLog>) -> EngineOut {
        self.out(EngineAction::Tap { point, wait_ms: POST_TAP_MS }, stage, detail, logs)
    }
    fn wait(&self, stage: &'static str, detail: &str) -> EngineOut {
        self.out(EngineAction::Wait { wait_ms: POLL_MS }, stage, detail, Vec::new())
    }

    pub fn poll(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        let recording = self.phase == Phase::Stats;
        let out = self.poll_phase(now_ms, frame);
        // Catat: claim sudah beres dan lobby sudah terbukti. Game
        // mati, jaringan putus, atau batas waktu di sini hanya
        // berarti angka tidak terbaca, bukan akun gagal.
        match out.action {
            EngineAction::Fail { code } if recording => self.stats_done(vec![
                Self::log("Catat", "statistik-gagal",
                    format!("Angka belum terbaca ({code}), akun tetap selesai"),
                    format!("evt=stats-gagal kode={code}"))]),
            _ => out,
        }
    }

    fn poll_phase(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        self.polls += 1;
        self.poll_gap_ms = now_ms.saturating_sub(self.last_poll_ms.unwrap_or(now_ms));
        self.last_poll_ms = Some(now_ms);
        if self.phase_started_ms.is_none() {
            self.phase_started_ms = Some(now_ms);
            self.loading_deadline_ms = Some(now_ms + LOADING_TIMEOUT_MS);
        }
        let account_started = *self.account_started_ms.get_or_insert(now_ms);
        if self.phase != Phase::Finished
            && now_ms.saturating_sub(account_started) >= ACCOUNT_CAP_MS
        {
            return self.fail("ACCOUNT_TIMEOUT", "Login",
                format!("evt=account-cap cap_ms={ACCOUNT_CAP_MS}"));
        }
        // Terms didahulukan di semua fase awal.
        if matches!(self.phase, Phase::Enter | Phase::Popup) {
            if let Some(out) = self.handle_terms(now_ms, frame) {
                return out;
            }
        }
        if !frame.is_landscape_canvas() {
            if self.phase == Phase::Stats
                && self.stats_portrait_gate.observe(true, now_ms, 5_000, 3)
            {
                return self.fail("GAME_CLOSED", "Catat", "evt=portrait-saat-catat".into());
            }
            // Portrait bukan Terms: tunggu rotasi/loading, budget fase.
            if self.phase_elapsed(now_ms) > BOOT_TIMEOUT_MS {
                return self.fail("GAME_BOOT_TIMEOUT", "Login", format!("frame={}x{} fase={:?}", frame.width, frame.height, self.phase));
            }
            return self.wait("Login", "Menunggu layar game landscape");
        }
        self.stats_portrait_gate.reset();
        if let Some(out) = self.handle_end_game_dialog(now_ms, frame) {
            return out;
        }
        if let Some(out) = self.handle_error_popup(now_ms, frame) {
            self.hold_stage();
            return out;
        }
        match self.phase {
            Phase::Enter => self.poll_enter(now_ms, frame),
            Phase::Popup => self.poll_popup(now_ms, frame),
            Phase::SevenDay => self.poll_seven_day(now_ms, frame),
            Phase::GiftBox => self.poll_gift_box(now_ms, frame),
            Phase::GiftExit => self.poll_gift_exit(now_ms, frame),
            Phase::Stats => self.poll_stats(now_ms, frame),
            Phase::Finished => self.out(
                EngineAction::Wait { wait_ms: POLL_MS }, "Selesai", "Selesai", Vec::new()),
        }
    }

    fn phase_elapsed(&self, now_ms: u64) -> u64 {
        now_ms.saturating_sub(self.phase_started_ms.unwrap_or(now_ms))
    }
    fn goto(&mut self, phase: Phase, now_ms: u64) {
        self.phase = phase;
        self.phase_started_ms = Some(now_ms);
        self.stray_gate.reset();
        self.stray_backs = 0;
        self.late_popups = 0;
        self.late_ok_taps = 0;
        self.late_ok_gate.reset();
        self.unproven_gate.reset();
    }

    /// Jam tahap berhenti sepanjang poll ini: layar terbukti sedang
    /// loading / dialog jaringan, bukan tahap yang macet. Jendela
    /// "ikon 7D tidak ada" ikut mulai dari nol.
    fn hold_stage(&mut self) {
        let gap = self.poll_gap_ms
            .min(STAGE_HOLD_MAX_MS.saturating_sub(self.stage_held_ms));
        self.stage_held_ms += gap;
        if let Some(started) = self.phase_started_ms.as_mut() {
            *started += gap;
        }
        self.seven_lobby_idle_since_ms = None;
        self.seven_d7_max = 0.0;
    }

    /// Layar di luar lobby saat 7D / Gift Box / pulang, dicek
    /// sebelum Back: login atau Tap to Start stabil = sesi terputus
    /// (shell membuka ulang game sekali); loading terbukti =
    /// tunggu tanpa Back. None = bukan keduanya.
    fn outside_lobby(
        &mut self,
        now_ms: u64,
        frame: &RgbFrame,
        stage: &'static str,
    ) -> Option<EngineOut> {
        if self.outside_poll + 1 != self.polls {
            self.outside_gate.reset();
        }
        let login = self.login_tap(frame).map(|(_, _, evidence)| evidence)
            .or_else(|| TAP_TO_START.usable(frame)
                .map(|m| format!("tap_to_start:{:.3}", m.score)));
        if let Some(evidence) = login {
            self.outside_poll = self.polls;
            return Some(if self.outside_gate.observe(true, now_ms, 1_200, 2) {
                self.fail("SESSION_DROPPED", stage,
                    format!("evt=terlempar-ke-login {evidence}"))
            } else {
                self.wait(stage, "Layar login terlihat, memastikan sesi terputus")
            });
        }
        let Some(evidence) = Self::loading_evidence(frame) else {
            self.loading_since_ms = None;
            self.loading_heartbeat_ms = None;
            return None;
        };
        self.hold_stage();
        let logs = self.note_loading(now_ms, &evidence);
        Some(self.out(EngineAction::Wait { wait_ms: LOADING_POLL_MS },
            "Loading", "Game memuat ulang, bot menunggu", logs))
    }

    /// Tutup popup susulan di atas lobby, sebelum panel 7D / Gift
    /// Box terbuka. Jeda 900 ms antar tap (HP lambat menjawab X),
    /// maks [`LATE_POPUP_MAX`] per tahap lalu gagal `code`.
    fn close_late_popup(
        &mut self,
        now_ms: u64,
        popup: Match,
        stage: &'static str,
        action: &str,
        code: &'static str,
        evidence: String,
    ) -> EngineOut {
        if self.popup_last_close_ms
            .map(|last| now_ms.saturating_sub(last) < POPUP_CLOSE_COOLDOWN_MS)
            .unwrap_or(false)
        {
            return self.wait(stage, "Popup susulan ditutup, menunggu layar berubah");
        }
        if self.late_popups >= LATE_POPUP_MAX {
            return self.fail(code, stage,
                format!("evt={action} tap={} {evidence}", self.late_popups));
        }
        self.late_popups += 1;
        self.popup_last_close_ms = Some(now_ms);
        let mut out = self.tap(Point::new(popup.center_x, popup.center_y), stage,
            "Popup susulan di lobby, menutup dulu", vec![
                Self::log(stage, action, format!("tap={}", self.late_popups), evidence)]);
        if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
            *wait_ms = 900;
        }
        out
    }

    /// Popup susulan yang hanya punya OK. Ditekan bila stabil
    /// 900 ms, maks [`LATE_OK_MAX`] per popup. Dialog ber-CANCEL
    /// adalah dialog pilihan: OK tidak pernah ditekan.
    fn close_late_ok(
        &mut self,
        now_ms: u64,
        frame: &RgbFrame,
        ok: Option<Match>,
        stage: &'static str,
        action: &str,
        code: &'static str,
    ) -> Option<EngineOut> {
        let Some(ok) = ok.filter(|_| END_GAME_CANCEL.usable(frame).is_none()) else {
            self.late_ok_taps = 0;
            self.late_ok_gate.reset();
            return None;
        };
        if self.late_ok_taps >= LATE_OK_MAX {
            return None;
        }
        if !self.late_ok_gate.observe(true, now_ms, 900, 2) {
            return Some(self.wait(stage, "Popup OK terlihat, memastikan stabil"));
        }
        let out = self.close_late_popup(now_ms, ok, stage, action, code,
            format!("popup_ok:{:.3}", ok.score));
        if matches!(out.action, EngineAction::Tap { .. }) {
            self.late_ok_taps += 1;
        }
        Some(out)
    }

    /// Titik di dalam tombol SHOP lobby (pusat terukur 1197,938).
    /// Tap tetap lama (1208,915) mendarat persis di sini bila layar
    /// sudah berpindah ke lobby: itu sebab bot kadang masuk toko.
    pub(crate) fn point_in_shop(point: Point) -> bool {
        (1105..=1290).contains(&point.x) && (840..=1035).contains(&point.y)
    }

    /// Pemulihan layar nyasar: Back aman + log, maks 2x per fase.
    /// Mengembalikan aksi Back bila waktunya, None bila belum.
    fn stray_back(
        &mut self,
        now_ms: u64,
        stage: &'static str,
        detail: &str,
    ) -> Option<EngineOut> {
        // Vonis layar nyasar berbasis waktu stabil (audit 1.0.8):
        // >=1200 ms dan >=4 poll, bukan 4 poll 120 ms saja.
        if !self.stray_gate.observe(true, now_ms, 1_200, 4)
            || self.stray_backs >= 2
        {
            return None;
        }
        self.stray_gate.reset();
        self.stray_backs += 1;
        Some(self.out(EngineAction::Back { wait_ms: POST_TAP_MS }, stage,
            "Layar tujuan tidak terbukti, kembali Back aman", vec![
                Self::log(stage, "layar-nyasar-kembali",
                    format!("back={}/2 {detail}", self.stray_backs),
                    "evt=layar-nyasar".into())]))
    }

    fn handle_terms(&mut self, now_ms: u64, frame: &RgbFrame) -> Option<EngineOut> {
        let layout = detect_terms(frame);
        let Some(layout) = layout else {
            if self.terms_active {
                // Terms hilang harus stabil >=900 ms (audit 1.0.8),
                // bukan 2 poll 120 ms saat fade-out.
                if self.terms_absent_gate.observe(true, now_ms, 900, 2) {
                    self.terms_active = false;
                    self.terms_absent_gate.reset();
                    self.terms.terms_gone();
                    return Some(self.out(
                        EngineAction::Wait { wait_ms: POLL_MS },
                        "Login",
                        "Terms selesai, overlay tampil lagi",
                        vec![Self::log("Terms", "overlay-muncul", "OK".into(), "evt=terms-overlay-muncul".into())],
                    ));
                }
            }
            return None;
        };
        self.terms_absent_gate.reset();
        let was_active = self.terms_active;
        // Log HP 2026-12-21: Terms muncul LAGI sesudah sesi pertama
        // selesai (login ditolak, Guest Login ulang). Sesi lama
        // sudah finished sehingga tiap poll "Done" dan run gagal
        // TERMS_STUCK tanpa satu tap pun. Mulai sesi baru, maks 1x.
        if !was_active && self.terms.is_finished() {
            if self.terms_restarts >= 1 {
                return Some(self.fail("TERMS_REPEATED", "Terms",
                    format!("evt=terms-muncul-lagi sesi={}", self.terms_restarts + 1)));
            }
            self.terms_restarts += 1;
            self.terms = TermsSession::new();
            self.terms_done_since_ms = None;
            self.terms_scrolls = 0;
        }
        self.terms_active = true;
        let boxes: Vec<(Point, bool)> = layout.checkboxes.iter()
            .map(|c| (c.center, c.checked)).collect();
        if layout.agree.is_none()
            && !boxes.is_empty()
            && boxes.iter().all(|(_, checked)| *checked)
            && self.terms_scrolls < 2
        {
            self.terms_scrolls += 1;
            return Some(self.out(
                EngineAction::Swipe {
                    from: Point::new(frame.width / 2, frame.height * 3 / 4),
                    to: Point::new(frame.width / 2, frame.height * 35 / 100),
                    wait_ms: SETTLE_MS,
                },
                "Terms", "Menggulir Terms mencari Agree",
                vec![Self::log("Terms", "scroll-terms",
                    format!("scroll={}", self.terms_scrolls), "evt=terms-scroll".into())],
            ));
        }
        let action = self.terms.poll(&boxes, layout.agree);
        let mut logs = Vec::new();
        if !was_active {
            logs.push(Self::log("Terms", "overlay-sembunyi", "OK".into(),
                "evt=terms-overlay-sembunyi".into()));
        }
        Some(match action {
            TermsAction::HideOverlay => {
                // Poll berikutnya langsung memutuskan tap.
                self.out(EngineAction::Wait { wait_ms: 50 }, "Terms",
                    "Overlay disembunyikan selama Terms", logs)
            }
            TermsAction::TapCheckbox { index, point } => {
                logs.push(Self::log("Terms", "centang-checkbox",
                    format!("checkbox={} titik=({},{})", index + 1, point.x, point.y),
                    "evt=terms-centang".into()));
                self.out(EngineAction::Tap { point, wait_ms: SETTLE_MS },
                    "Terms", "Mencentang Terms, menunggu verifikasi", logs)
            }
            TermsAction::VerifyWait { index } => {
                logs.push(Self::log("Terms", "tunggu-verifikasi",
                    format!("checkbox={}", index + 1), "evt=terms-verify-wait".into()));
                self.out(EngineAction::Wait { wait_ms: SETTLE_MS },
                    "Terms", "Menunggu centang terverifikasi", logs)
            }
            TermsAction::TapAgree { point } => {
                logs.push(Self::log("Terms", "tekan-agree",
                    format!("titik=({},{})", point.x, point.y),
                    "evt=terms-agree semua-terverifikasi".into()));
                self.out(EngineAction::Tap { point, wait_ms: SETTLE_MS },
                    "Terms", "Semua tercentang, menekan Agree", logs)
            }
            TermsAction::ShowOverlay | TermsAction::Done => {
                let since = *self.terms_done_since_ms.get_or_insert(now_ms);
                if now_ms.saturating_sub(since) > 6_000 {
                    return Some(self.fail("TERMS_STUCK", "Terms",
                        "evt=terms-selesai-tapi-layar-tetap".into()));
                }
                self.terms_active = false;
                self.out(EngineAction::Wait { wait_ms: POLL_MS },
                    "Login", "Terms selesai", logs)
            }
            TermsAction::Fail(code) => self.fail(code, "Terms", "evt=terms-gagal".into()),
        })
    }

    fn login_tap(&mut self, frame: &RgbFrame) -> Option<(Point, LoginScreen, String)> {
        if let Some(m) = GUEST_CONFIRM.usable(frame) {
            return Some((Point::new(1356, 812), LoginScreen::GuestConfirm,
                format!("guest_confirm:{:.3}", m.score)));
        }
        if let Some(m) = LOGIN_GUEST.usable(frame) {
            return Some((Point::new(m.center_x, m.center_y), LoginScreen::GuestButton,
                format!("login_guest:{:.3}", m.score)));
        }
        None
    }

    /// Tap Guest Login lewat [`LoginPacer`]: jeda bertambah selama
    /// layar login tidak berubah, GUEST_LOGIN_STUCK hanya sesudah
    /// ±40 dtk layar login yang sama tanpa progres.
    fn guest_login(
        &mut self,
        now_ms: u64,
        point: Point,
        screen: LoginScreen,
        evidence: String,
    ) -> EngineOut {
        match self.login.on_login_screen(now_ms, screen) {
            LoginDecision::Wait => self.wait("Login",
                "Guest Login diklik, menunggu game menjawab"),
            LoginDecision::Stuck { streak, total, since_first_ms } => self.fail(
                "GUEST_LOGIN_STUCK", "Login",
                format!("{evidence} tapBeruntun={streak} tapTotal={total} \
                    layarSamaDtk={}", since_first_ms / 1000)),
            LoginDecision::Tap { total, .. }
                if self.pre_loading_popup && total >= 3 => self.fail(
                "LOGIN_REJECTED", "Login",
                format!("evt=login-ditolak {evidence} tapTotal={total}")),
            LoginDecision::Tap { streak, total } => {
                self.idle_since_ms = None;
                let point = if streak % 2 == 0 && screen == LoginScreen::GuestButton {
                    Point::new(1170, 975)
                } else {
                    point
                };
                let mut out = self.tap(point, "Login", "Menekan Guest Login", vec![
                    Self::log("Login", "tekan-guest-login",
                        format!("percobaan={streak} total={total} jedaBerikut={}dtk",
                            LoginPacer::cooldown_ms(streak) as f64 / 1000.0),
                        evidence)]);
                if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
                    *wait_ms = 900;
                }
                out
            }
        }
    }

    /// Bukti layar loading/download (template pack lama). Loading
    /// yang terbukti berjalan memperpanjang budget dan dicatat
    /// heartbeat-nya, bukan dianggap mati diam-diam.
    fn loading_evidence(frame: &RgbFrame) -> Option<String> {
        for spec in [LOADING_USER, LOADING_DATA, LOADING_12TH] {
            if let Some(m) = spec.usable(frame) {
                return Some(format!("{}:{:.3}", spec.slug, m.score));
            }
        }
        None
    }

    fn note_loading(&mut self, now_ms: u64, evidence: &str) -> Vec<EngineLog> {
        let since = *self.loading_since_ms.get_or_insert(now_ms);
        // Budget diperpanjang selama loading terbukti.
        self.loading_deadline_ms = Some(now_ms + LOADING_TIMEOUT_MS);
        self.idle_since_ms = None;
        if self.phase == Phase::Enter {
            self.phase_started_ms = Some(now_ms.saturating_sub(BOOT_TIMEOUT_MS / 2));
        }
        let heartbeat_due = self.loading_heartbeat_ms
            .map(|last| now_ms.saturating_sub(last) >= LOADING_HEARTBEAT_MS)
            .unwrap_or(true);
        if heartbeat_due {
            self.loading_heartbeat_ms = Some(now_ms);
            return vec![Self::log("Loading", "loading-masuk-lobby",
                format!("sudah {} dtk, bot menunggu", now_ms.saturating_sub(since) / 1000),
                format!("evt=loading-heartbeat {evidence}"))];
        }
        Vec::new()
    }

    /// Tap to Start disiplin: maks 8 tap, titik bergantian pusat
    /// template dan tengah layar, tunggu lebih lama. Log HP
    /// 2026-12-15: tap titik yang sama 0,999 diulang ~50x selama
    /// 2 menit sampai POPUP_DISMISS_TIMEOUT, layar tidak berubah.
    fn tap_to_start(&mut self, m: Match) -> EngineOut {
        if self.tap_start_taps >= MAX_TAP_START_TAPS {
            return self.fail("TAP_TO_START_STUCK", "Login",
                format!("tap={} tap_to_start:{:.3}", self.tap_start_taps, m.score));
        }
        // Log HP 2026-12-21: dialog error login (popup_ok) muncul
        // sebelum loading, sesudah itu tap Tap to Start diabaikan
        // game sampai relaunch. 8 tap sia-sia; vonis cepat.
        if self.pre_loading_popup && self.tap_start_taps >= 3 {
            return self.fail("LOGIN_REJECTED", "Login",
                format!("evt=login-ditolak tap={} tap_to_start:{:.3}",
                    self.tap_start_taps, m.score));
        }
        self.tap_start_taps += 1;
        self.idle_since_ms = None;
        let point = if self.tap_start_taps % 2 == 0 {
            Point::new(1170, 540)
        } else {
            Point::new(m.center_x, m.center_y)
        };
        let mut out = self.tap(point, "Login", "Menekan Tap to Start", vec![
            Self::log("Login", "tap-to-start",
                format!("tap={}/{}", self.tap_start_taps, MAX_TAP_START_TAPS),
                format!("tap_to_start:{:.3} titik=({},{})", m.score, point.x, point.y))]);
        if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
            *wait_ms = 900;
        }
        out
    }

    /// Error popup cut pack: RETRY hanya unstable network
    /// (teks + tombol RETRY dua-duanya terbukti), maks 3 backoff
    /// 5/15/30 dtk, sesudah itu needs-review. X dialog error
    /// tidak pernah ditekan generik. Sesudah RETRY poll fase
    /// berjalan lagi dan bukti keadaan fase yang menentukan
    /// langkah berikut; tap claim lama tidak diulang otomatis
    /// karena state fase tidak di-reset.
    /// Dialog "Do you want to end the game?" (log HP 2026-12-20):
    /// Back nyasar di fase Popup memicu dialog ini, lalu OK hijau
    /// cocok popup_ok dan ditekan berulang sampai
    /// POPUP_CLOSE_FAILED. Dialog ini hanya boleh CANCEL, OK
    /// tidak pernah ditekan, di fase apa pun.
    fn handle_end_game_dialog(&mut self, now_ms: u64, frame: &RgbFrame) -> Option<EngineOut> {
        if self.phase == Phase::Finished {
            return None;
        }
        let text = END_GAME_TEXT.usable(frame)?;
        let cancel = END_GAME_CANCEL.usable(frame)?;
        if self.end_game_last_tap_ms
            .map(|last| now_ms.saturating_sub(last) < POPUP_CLOSE_COOLDOWN_MS)
            .unwrap_or(false)
        {
            return Some(self.wait("Popup",
                "Dialog keluar game, menunggu CANCEL terverifikasi"));
        }
        if self.end_game_last_tap_ms
            .map(|last| now_ms.saturating_sub(last) >= 10_000)
            .unwrap_or(true)
        {
            self.end_game_taps = 0;
        }
        if self.end_game_taps >= END_GAME_MAX_TAPS {
            return Some(self.fail("END_GAME_STUCK", "Popup",
                format!("cancel={} end_game_text:{:.3}", self.end_game_taps, text.score)));
        }
        self.end_game_taps += 1;
        self.end_game_last_tap_ms = Some(now_ms);
        // Dialog ini bukan popup antrean: reset tracker supaya
        // hitungan tutup popup sebelumnya tidak menghukum akun.
        self.tracker = PopupTracker::new();
        self.popup_last_close_ms = Some(now_ms);
        let mut out = self.tap(Point::new(cancel.center_x, cancel.center_y),
            "Popup", "Dialog keluar game, menekan CANCEL", vec![
                Self::log("Popup", "dialog-keluar-game-cancel", "OK".into(),
                    format!("evt=end-game-cancel end_game_text:{:.3} end_game_cancel:{:.3}",
                        text.score, cancel.score))]);
        if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
            *wait_ms = 900;
        }
        Some(out)
    }

    fn handle_error_popup(&mut self, now_ms: u64, frame: &RgbFrame) -> Option<EngineOut> {
        if self.phase == Phase::Finished {
            return None;
        }
        let text = ERROR_UNSTABLE_NETWORK.usable(frame)?;
        let retry = ERROR_RETRY.usable(frame)?;
        let evidence = format!(
            "error_unstable_network:{:.3} error_retry:{:.3} fase={:?}",
            text.score, retry.score, self.phase);
        // Jatah RETRY per gangguan, bukan per akun: gangguan pendek
        // yang selalu pulih tidak boleh menumpuk jadi gagal.
        if self.error_last_seen_ms
            .map(|last| now_ms.saturating_sub(last) >= ERROR_INCIDENT_GAP_MS)
            .unwrap_or(false)
        {
            self.error_retries = 0;
            self.error_next_retry_ms = 0;
            self.error_captured = false;
        }
        self.error_last_seen_ms = Some(now_ms);
        match error_action(ErrorKind::Network, self.error_retries, self.error_captured) {
            ErrorAction::Capture => {
                self.error_captured = true;
                Some(self.out(EngineAction::CaptureStats { wait_ms: POLL_MS },
                    "Error", "Error jaringan terdeteksi, mencatat screenshot", vec![
                        Self::log("Error", "error-jaringan-terdeteksi",
                            "screenshot-dicatut".into(), evidence)]))
            }
            ErrorAction::RetryAfterMs(backoff) => {
                if now_ms < self.error_next_retry_ms {
                    return Some(self.wait("Error",
                        "Menunggu backoff RETRY error jaringan"));
                }
                self.error_retries += 1;
                self.error_next_retry_ms = now_ms + backoff;
                self.error_captured = false;
                let mut out = self.tap(
                    Point::new(retry.center_x, retry.center_y),
                    "Error", "Menekan RETRY error jaringan", vec![
                        Self::log("Error", "error-retry",
                            format!("retry={}/3 backoffBerikutMs={backoff}",
                                self.error_retries), evidence)]);
                if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
                    *wait_ms = 1_500;
                }
                Some(out)
            }
            ErrorAction::NeedsReview => {
                // Backoff terakhir dulu ditunggu penuh (log HP
                // 2026-12-21: gagal 2 dtk sesudah retry 3/3).
                if now_ms < self.error_next_retry_ms {
                    return Some(self.wait("Error",
                        "Menunggu backoff terakhir error jaringan"));
                }
                Some(self.fail("ERROR_NETWORK", "Error", evidence))
            }
        }
    }

    fn poll_enter(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        if self.phase_elapsed(now_ms) > BOOT_TIMEOUT_MS {
            return self.fail("GAME_BOOT_TIMEOUT", "Login", "evt=boot-timeout".into());
        }
        if let Some((point, screen, evidence)) = self.login_tap(frame) {
            let out = self.guest_login(now_ms, point, screen, evidence);
            if matches!(out.action, EngineAction::Tap { .. }) {
                self.goto(Phase::Popup, now_ms);
            }
            return out;
        }
        self.login.on_other_screen();
        if let Some(m) = TAP_TO_START.usable(frame) {
            self.goto(Phase::Popup, now_ms);
            return self.tap_to_start(m);
        }
        // Sudah di dalam: popup/lobby terlihat.
        if TUTUP_POPUP.usable(frame).is_some()
            || POPUP_OK.usable(frame).is_some()
            || HOME_GIFTBOX.usable(frame).is_some()
        {
            self.goto(Phase::Popup, now_ms);
            return self.wait("Popup", "Sudah masuk, membersihkan popup");
        }
        if let Some(evidence) = Self::loading_evidence(frame) {
            let logs = self.note_loading(now_ms, &evidence);
            return self.out(EngineAction::Wait { wait_ms: LOADING_POLL_MS },
                "Loading", "Loading masuk lobby, bot menunggu", logs);
        }
        // Heartbeat boot dengan skor: layar tak dikenal tidak
        // boleh diam 300 dtk tanpa jejak (GAME_BOOT_TIMEOUT 2x
        // ternyata layar GUEST Login, ROI template terpotong).
        let due = self.boot_heartbeat_ms
            .map(|last| now_ms.saturating_sub(last) >= LOADING_HEARTBEAT_MS)
            .unwrap_or(true);
        if due {
            self.boot_heartbeat_ms = Some(now_ms);
            return self.out(EngineAction::Wait { wait_ms: POLL_MS },
                "Login", "Menunggu game terbuka", vec![
                    Self::log("Login", "menunggu-game",
                        format!("sudah {} dtk", self.phase_elapsed(now_ms) / 1000),
                        format!("evt=boot-heartbeat login_guest:{} tap_to_start:{}",
                            fmt_score(LOGIN_GUEST.find(frame)),
                            fmt_score(TAP_TO_START.find(frame))))]);
        }
        self.wait("Login", "Menunggu game terbuka")
    }

    fn banner_hash(frame: &RgbFrame) -> u64 {
        // Hash kasar isi banner tengah terkuantisasi: membedakan
        // popup berikutnya di posisi X yang sama. Strip checkbox
        // don't-show (y>=800) dan tombol X (y<150) sengaja di luar
        // hash: mencentang tidak boleh mengubah identitas popup
        // (bug HP 2026-12-15, klik kedua mematikan centang).
        let mut hash: u64 = 0xcbf29ce484222325;
        let mut y = 180u32;
        while y < 760 {
            let mut x = 600u32;
            while x < 1800 {
                let v = (frame.gray[(y as usize) * 2340 + x as usize] >> 5) as u64;
                hash ^= v + 0x9e3779b97f4a7c15;
                hash = hash.wrapping_mul(0x100000001b3);
                x += 53;
            }
            y += 53;
        }
        hash
    }

    /// Tanda isi kotak centang don't-show di sekitar titik klik.
    fn checkbox_signature(frame: &RgbFrame, point: Point) -> (f64, f64, f64, f64) {
        let (mut sr, mut sg, mut sb, mut bright, mut total) = (0f64, 0f64, 0f64, 0u32, 0u32);
        let x0 = point.x.saturating_sub(24);
        let y0 = point.y.saturating_sub(24);
        let mut y = y0;
        while y < y0 + 48 && y < frame.height {
            let mut x = x0;
            while x < x0 + 48 && x < frame.width {
                let (r, g, b) = frame.pixel(x, y);
                sr += r as f64;
                sg += g as f64;
                sb += b as f64;
                if r.max(g).max(b) >= 200 {
                    bright += 1;
                }
                total += 1;
                x += 3;
            }
            y += 3;
        }
        let n = total.max(1) as f64;
        (sr / n, sg / n, sb / n, bright as f64 / n)
    }

    fn checkbox_changed(
        before: (f64, f64, f64, f64),
        after: (f64, f64, f64, f64),
    ) -> bool {
        let mean_diff = (before.0 - after.0).abs()
            + (before.1 - after.1).abs()
            + (before.2 - after.2).abs();
        mean_diff >= 36.0 || (after.3 - before.3).abs() >= 0.08
    }

    fn close_popup(
        &mut self,
        now_ms: u64,
        id: &PopupId,
        slug: &str,
        popup_match: Match,
        mut logs: Vec<EngineLog>,
    ) -> EngineOut {
        // Jeda tutup: 900 ms untuk popup baru, bertambah untuk popup
        // yang sama yang belum hilang (HP lambat menjawab X).
        let cooldown = self.tracker.close_cooldown_ms(id, now_ms)
            .max(POPUP_CLOSE_COOLDOWN_MS);
        if self.popup_last_close_ms
            .map(|last| now_ms.saturating_sub(last) < cooldown)
            .unwrap_or(false)
        {
            return self.wait("Popup",
                "Popup ditutup, menunggu popup berikutnya tampil");
        }
        // Banner berganti sejak X terakhir tapi belum stabil: satu
        // poll lagi supaya popup antrean berikutnya dikenali baru,
        // bukan dihitung sebagai X ulang popup yang sama.
        if self.tracker.settle_pending(id, now_ms) {
            return self.wait("Popup",
                "Popup berikutnya tampil, menunggu banner stabil");
        }
        match self.tracker.note_close_at(id, now_ms) {
            Err(code) => self.fail(code, "Popup",
                format!("{slug}:{:.3} cleared={}", popup_match.score, self.tracker.cleared())),
            Ok(attempt) => {
                self.popup_taps += 1;
                self.popup_last_close_ms = Some(now_ms);
                // Popup benar-benar ditutup: antrean berikutnya
                // dapat budget lagi sampai batas total.
                if let (Some(started), Some(deadline)) =
                    (self.popup_started_ms, self.popup_deadline_ms)
                {
                    self.popup_deadline_ms = Some(
                        deadline
                            .max(now_ms + POPUP_EXTENSION_MS)
                            .min(started + POPUP_TOTAL_TIMEOUT_MS),
                    );
                }
                logs.push(Self::log("Popup", "tutup-popup",
                    format!("percobaan={attempt} cleared={}", self.tracker.cleared()),
                    format!("{slug}:{:.3}", popup_match.score)));
                let point = Point::new(popup_match.center_x, popup_match.center_y);
                let mut out = self.tap(point, "Popup", "Menutup popup", logs);
                if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
                    *wait_ms = 900;
                }
                out
            }
        }
    }

    fn poll_popup(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        if let Some(deadline) = self.popup_deadline_ms {
            if now_ms >= deadline {
                return self.fail("POPUP_DISMISS_TIMEOUT", "Popup",
                    format!("popupTaps={} cleared={}", self.popup_taps, self.tracker.cleared()));
            }
        } else if let Some(deadline) = self.loading_deadline_ms {
            if now_ms >= deadline {
                return self.fail("POPUP_LOADING_TIMEOUT", "Popup", "evt=loading-timeout".into());
            }
        }
        if self.popup_taps > MAX_POPUP_TAPS {
            return self.fail("POPUP_TOO_MANY", "Popup",
                format!("popupTaps={}", self.popup_taps));
        }
        // Audit 1.0.8: tutup_popup dicari tiap poll fase Popup,
        // walau ikon Gift Box lobby terlihat. Popup bisa menutupi
        // lobby sebagian dan ikon Gift Box tetap usable; melewati
        // pencarian X membuat popup tidak pernah ditutup.
        let gift = HOME_GIFTBOX.find(frame);
        let gift_usable = gift.filter(|m| m.usable(HOME_GIFTBOX.threshold));
        let ok = if gift_usable.is_none() { POPUP_OK.find(frame) } else { None };
        let ok_usable = ok.filter(|m| m.usable(POPUP_OK.threshold));
        let close = TUTUP_POPUP.find(frame);
        let close_usable = close.filter(|m| m.usable(TUTUP_POPUP.threshold));
        let popup = ok_usable.or(close_usable);

        if let Some(popup_match) = popup {
            // Popup sebelum loading apa pun = kandidat dialog error
            // login (bukan hadiah); dipakai vonis LOGIN_REJECTED.
            if self.loading_since_ms.is_none() && self.tap_start_taps > 0 {
                self.pre_loading_popup = true;
            }
            // Popup susulan sesudah lobby: jeda bersih mulai ulang.
            self.login_lobby_since_ms = None;
            // Panel Database: stamp attendance dibaca sebelum
            // popup ditutup, hanya bila banner attendance terbukti.
            if let Some(stamp) = read_attendance_stamp(frame) {
                self.stats.stamp = Some(self.stats.stamp.map(|old| old.max(stamp)).unwrap_or(stamp));
            }
            let slug = if ok_usable.is_some() { "popup_ok" } else { "tutup_popup" };
            let id = PopupId::new(
                if ok_usable.is_some() { "popup_ok" } else { "tutup_popup" },
                popup_match.center_x, popup_match.center_y, Self::banner_hash(frame));
            if self.popup_deadline_ms.is_none() {
                self.popup_deadline_ms = Some(now_ms + POPUP_TIMEOUT_MS);
                self.popup_started_ms = Some(now_ms);
            }
            // Audit 1.0.8: hash banner berubah TIDAK melepas
            // penjaga don't-show. Guard hanya lepas sesudah popup
            // hilang stabil >=900 ms di bawah; banner antrean
            // berikutnya di posisi sama ditutup tanpa centang
            // kedua yang bisa mematikan centang popup sebelumnya.
            self.popup_absent_gate.reset();
            self.idle_since_ms = None;
            let decision = self.tracker.observe(Some(id.clone()));
            if let PopupDecision::Fail(code) = decision {
                return self.fail(code, "Popup",
                    format!("{slug}:{:.3} cleared={}", popup_match.score, self.tracker.cleared()));
            }
            // Cut pack: catat reward popup sekali per identitas
            // sebelum ditutup. Tanpa OCR teks, yang dicatat hash
            // banner + slug sumber; isi tidak dijumlah dan
            // duplikat pengumuman/penerimaan ditandai di log.
            let mut reward_logs = Vec::new();
            if !self.popup_reward_hashes.contains(&id.banner_hash) {
                let dup = !self.popup_reward_hashes.is_empty();
                self.popup_reward_hashes.push(id.banner_hash);
                reward_logs.push(Self::log("Popup", "catat-reward-popup",
                    format!("sumber={slug} kemungkinanDuplikat={dup}"),
                    format!("evt=popup-reward-record hash={:016x}", id.banner_hash)));
            }
            // Verifikasi centang don't-show sebelum X boleh ditekan.
            if let Some(mut verify) = self.dont_show_verify.take() {
                if now_ms.saturating_sub(verify.tapped_at_ms) < DONT_SHOW_SETTLE_MS {
                    self.dont_show_verify = Some(verify);
                    return self.wait("Popup",
                        "Don't show diklik sekali, menunggu verifikasi centang");
                }
                let after = Self::checkbox_signature(frame, verify.point);
                if Self::checkbox_changed(verify.before, after) {
                    self.dont_show_done_for = Some(id.clone());
                    // Tercentang terverifikasi: lanjut tutup di bawah
                    // dengan log buktinya.
                    return self.close_popup(now_ms, &id, slug, popup_match, vec![
                        Self::log("Popup", "dont-show-tercentang-terverifikasi",
                            format!("klik={}", verify.taps),
                            "evt=dont-show-verified".into())]);
                }
                // Belum berubah: hitung observasi segar berjarak.
                if now_ms.saturating_sub(verify.last_verify_ms) >= 400 {
                    verify.fresh_unchecked += 1;
                    verify.last_verify_ms = now_ms;
                }
                if verify.fresh_unchecked >= 2 {
                    if verify.taps >= DONT_SHOW_MAX_TAPS {
                        return self.fail("DONT_SHOW_NOT_VERIFIED", "Popup",
                            format!("klik={} titik=({},{})",
                                verify.taps, verify.point.x, verify.point.y));
                    }
                    verify.taps += 1;
                    verify.fresh_unchecked = 0;
                    verify.tapped_at_ms = now_ms;
                    verify.last_verify_ms = now_ms;
                    let point = verify.point;
                    let taps = verify.taps;
                    self.dont_show_verify = Some(verify);
                    return self.tap(point, "Popup",
                        "Don't show belum tercentang, klik ulang terverifikasi", vec![
                            Self::log("Popup", "centang-dont-show-ulang",
                                format!("klik={taps}"),
                                "evt=dont-show-retry dua-observasi-segar".into())]);
                }
                self.dont_show_verify = Some(verify);
                return self.wait("Popup",
                    "Memverifikasi centang don't show dari frame baru");
            }
            let dont_show_pending = self.dont_show_done_for.as_ref() != Some(&id)
                && !self.tracker.dont_show_already_clicked(&id);
            if dont_show_pending {
                if let Some(chk) = CHK_DONT_SHOW.usable(frame) {
                    let point = Point::new(
                        chk.center_x.saturating_sub(CHK_DONT_SHOW.width / 2 - 40),
                        chk.center_y);
                    self.tracker.note_dont_show_clicked(&id);
                    self.dont_show_verify = Some(DontShowVerify {
                        point,
                        before: Self::checkbox_signature(frame, point),
                        tapped_at_ms: now_ms,
                        taps: 1,
                        fresh_unchecked: 0,
                        last_verify_ms: now_ms,
                    });
                    return self.tap(point, "Popup",
                        "Mencentang don't show sekali, lalu verifikasi", vec![
                            Self::log("Popup", "centang-dont-show", "klik=1".into(),
                                format!("chk_dont_show_today:{:.3} titik=({},{})",
                                    chk.score, point.x, point.y))]);
                }
                // Popup ini tidak punya don't-show terbukti: X boleh.
                self.dont_show_done_for = Some(id.clone());
            }
            return self.close_popup(now_ms, &id, slug, popup_match, reward_logs);
        }

        // Tidak ada popup penghalang: verifikasi hilang stabil
        // dulu (audit 1.0.8) sebelum guard don't-show lepas dan
        // lobby diterima. Popup yang baru ditutup tidak boleh
        // divonis hilang dari 1-2 poll fade-out. Frame kosong ini
        // tetap bukti X terakhir berhasil (1.0.11): popup berikutnya
        // di posisi sama adalah popup baru.
        self.tracker.note_absent_frame();
        if self.tracker.has_current()
            && !self.popup_absent_gate.observe(true, now_ms, 900, 2)
        {
            if let (Some(started), Some(deadline)) =
                (self.popup_started_ms, self.popup_deadline_ms)
            {
                self.popup_deadline_ms = Some(
                    deadline
                        .max(now_ms + 1_000)
                        .min(started + POPUP_TOTAL_TIMEOUT_MS),
                );
            }
            return self.wait("Popup", "Memastikan popup hilang stabil");
        }
        self.popup_absent_gate.reset();
        let mut logs = Vec::new();
        if let PopupDecision::Cleared { total_cleared } = self.tracker.observe(None) {
            self.dont_show_done_for = None;
            self.dont_show_verify = None;
            self.popup_deadline_ms = Some(
                self.popup_deadline_ms.unwrap_or(0).max(now_ms + POPUP_CLEARED_LOADING_MS));
            self.loading_deadline_ms = Some(now_ms + LOADING_TIMEOUT_MS);
            logs.push(Self::log("Popup", "popup-terverifikasi-hilang",
                format!("cleared={total_cleared}"), "evt=popup-cleared".into()));
        }
        let home7d = if gift_usable.is_none() { HOME_7D.find(frame) } else { None };
        let gacha = if gift_usable.is_none()
            && !home7d.map(|m| m.usable(HOME_7D.threshold)).unwrap_or(false)
        {
            HOME_GACHA.find(frame)
        } else {
            None
        };
        let lobby = gift_usable.is_some()
            || home7d.map(|m| m.usable(HOME_7D.threshold)).unwrap_or(false)
            || gacha.map(|m| m.usable(HOME_GACHA.threshold)).unwrap_or(false);
        if lobby {
            if self.stats.level.is_none() {
                self.stats.level = read_lobby_level(frame);
            }
            self.loading_since_ms = None;
            self.loading_heartbeat_ms = None;
            self.lobby_gift_point = gift_usable
                .map(|m| Point::new(m.center_x, m.center_y))
                .unwrap_or(Point::new(1778, 922));
            logs.push(Self::log("Lobby", "lobby-terdeteksi",
                format!("cleared={}", self.tracker.cleared()),
                format!("home_giftbox:{} home_7d:{} home_gacha:{}",
                    fmt_score(gift), fmt_score(home7d), fmt_score(gacha))));
            if self.config.login_only {
                // Pakai manual: berhenti di Lobby, James main sendiri.
                // Lobby harus bersih dari popup stabil dulu: popup
                // event sering muncul susulan beberapa detik sesudah
                // lobby, dan harus ditutup bot, bukan James.
                let since = *self.login_lobby_since_ms.get_or_insert(now_ms);
                if now_ms.saturating_sub(since) < LOGIN_ONLY_CLEAN_MS {
                    return self.out(EngineAction::Wait { wait_ms: 300 }, "Lobby",
                        "Lobby terlihat, menunggu popup susulan", logs);
                }
                self.phase = Phase::Finished;
                logs.push(Self::log("Lobby", "login-saja-selesai",
                    "outcome=login-only".into(), "evt=login-only-lobby".into()));
                let mut out = self.out(EngineAction::Done { outcome: "login-only" },
                    "Lobby", "Sudah di lobby, silakan main", logs);
                out.terminal_outcome = Some("login-only");
                return out;
            }
            if self.config.claim_7d {
                self.goto(Phase::SevenDay, now_ms);
                return self.out(EngineAction::Wait { wait_ms: 100 },
                    "7D", "Lobby terbukti, membuka 7D dulu", logs);
            }
            return self.start_gift_box(now_ms, logs);
        }
        if let Some((point, screen, evidence)) = self.login_tap(frame) {
            return self.guest_login(now_ms, point, screen, evidence);
        }
        self.login.on_other_screen();
        if let Some(m) = TAP_TO_START.usable(frame) {
            return self.tap_to_start(m);
        }
        if let Some(evidence) = Self::loading_evidence(frame) {
            let logs = self.note_loading(now_ms, &evidence);
            if let Some(deadline) = self.popup_deadline_ms {
                self.popup_deadline_ms = Some(deadline.max(now_ms + POPUP_EXTENSION_MS));
            }
            return self.out(EngineAction::Wait { wait_ms: LOADING_POLL_MS },
                "Loading", "Loading masuk lobby, bot menunggu", logs);
        }
        // Sesudah popup ditutup layar berikutnya bisa loading
        // masuk lobby. Back di fase ini DILARANG: log HP
        // 2026-12-20 Back memicu dialog "end the game" lalu OK
        // hijau ditekan sebagai popup. Tunggu lobby/loading/
        // popup berikutnya dengan heartbeat; budget idle yang
        // memvonis, bukan Back buta.
        let idle_since = *self.idle_since_ms.get_or_insert(now_ms);
        if now_ms.saturating_sub(idle_since) >= LOBBY_IDLE_TIMEOUT_MS {
            return self.fail("LOBBY_NOT_DETECTED", "Lobby",
                format!("home_giftbox:{} home_7d:{} home_gacha:{}",
                    fmt_score(gift), fmt_score(home7d), fmt_score(gacha)));
        }
        self.out(EngineAction::Wait { wait_ms: POLL_MS },
            "Popup", "Menunggu lobby / popup berikutnya", logs)
    }

    fn start_gift_box(&mut self, now_ms: u64, mut logs: Vec<EngineLog>) -> EngineOut {
        if !self.config.claim_gift_box {
            logs.push(Self::log("Gift Box", "dilewati-setting", "OK".into(),
                "evt=giftbox-off".into()));
            return self.begin_stats(now_ms, "giftbox-dilewati", logs);
        }
        self.goto(Phase::GiftBox, now_ms);
        self.gift_started = true;
        self.gift_open_taps = 1;
        self.gift_opened_ms = Some(now_ms);
        let point = self.lobby_gift_point;
        logs.push(Self::log("Gift Box", "giftbox-buka", "tap=1".into(),
            format!("titik=({},{})", point.x, point.y)));
        self.tap(point, "Gift Box", "Membuka Gift Box", logs)
    }

    fn attendance_point(frame: &RgbFrame) -> Option<Point> {
        // Slot biru jenuh = tiket bisa claim (terukur +0,25; abu -0,07).
        let mut best: Option<(f32, Point)> = None;
        for slot in 0..7u32 {
            let cx = 878 + slot * 158;
            let (mut sum, mut count) = (0f32, 0u32);
            let mut y = 876 - 40;
            while y < 876 + 40 {
                let mut x = cx - 40;
                while x < cx + 40 {
                    let (r, _, b) = frame.pixel(x, y);
                    sum += (b as f32 - r as f32) / 255.0;
                    count += 1;
                    x += 4;
                }
                y += 4;
            }
            let score = sum / count as f32;
            if score > 0.10 && best.map(|(s, _)| score > s).unwrap_or(true) {
                best = Some((score, Point::new(cx, 876)));
            }
        }
        best.map(|(_, p)| p)
    }

    fn poll_seven_day(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        if self.phase_elapsed(now_ms) > SEVEN_DAY_TIMEOUT_MS {
            let code = if self.seven_verified {
                "SEVEN_DAY_RETURN_TIMEOUT"
            } else {
                "SEVEN_DAY_UNVERIFIED"
            };
            return self.fail(code, "7D",
                format!("checks={} openTaps={}", self.seven_checks, self.seven_open_taps));
        }
        let rewards = REWARDS_OBTAINED.find(frame);
        let home7d = HOME_7D.find(frame);
        let gift = HOME_GIFTBOX.find(frame);
        let gacha = HOME_GACHA.find(frame);
        let close = TUTUP_POPUP.find(frame);
        let get = COMEBACK_GET_YELLOW.find(frame);
        let rewards_u = rewards.filter(|m| m.usable(REWARDS_OBTAINED.threshold));
        let home7d_u = home7d.filter(|m| m.usable(HOME_7D.threshold));
        let gift_u = gift.filter(|m| m.usable(HOME_GIFTBOX.threshold));
        let gacha_u = gacha.filter(|m| m.usable(HOME_GACHA.threshold));
        let close_u = close.filter(|m| m.usable(TUTUP_POPUP.threshold));
        let get_u = get.filter(|m| m.usable(COMEBACK_GET_YELLOW.threshold));
        let attendance = Self::attendance_point(frame);
        let glow = NEW_PLAYERS_GLOW.find(frame);
        let glow_u = glow.filter(|m| m.usable(NEW_PLAYERS_GLOW.threshold));
        // Header PLAYERS: bukti panel yang tidak tertutup overlay.
        // Log HP 2026-12-15: panel NEW PLAYERS Day 7 semua
        // attendance sudah centang, glow hanya 0,647 sehingga
        // panel dianggap belum terbukti dan run gagal
        // SEVEN_DAY_UNVERIFIED padahal tidak ada yang bisa claim.
        let panel_header = NEW_PLAYERS_HEADER.find(frame);
        let panel_evidence = glow_u.is_some()
            || panel_header
                .map(|m| m.usable(NEW_PLAYERS_HEADER.threshold))
                .unwrap_or(false);
        let lobby_evidence = gift_u.is_some() || gacha_u.is_some() || home7d_u.is_some();
        let gift_point = gift_u.map(|m| Point::new(m.center_x, m.center_y))
            .unwrap_or(Point::new(1778, 922));
        if attendance.is_some() || get_u.is_some() || rewards_u.is_some() {
            self.seven_no_claim_gate.reset();
        }

        if let Some(m) = rewards_u {
            self.seven_verified = true;
            if self.seven_rewards_taps < 2 {
                self.seven_rewards_taps += 1;
                return self.tap(Point::new(1210, 814), "7D",
                    "Tiket 7D sudah di-claim, menekan OK rewards", vec![
                        Self::log("7D", "tiket-sudah-di-claim",
                            format!("tap={}", self.seven_rewards_taps),
                            format!("rewards_obtained:{:.3}", m.score))]);
            }
            if let Some(c) = close_u {
                if self.seven_close_taps < 3 {
                    self.seven_close_taps += 1;
                    return self.tap(Point::new(c.center_x, c.center_y), "7D",
                        "Menutup panel 7D", vec![
                            Self::log("7D", "tutup-panel", "OK".into(),
                                format!("tutup_popup:{:.3}", c.score))]);
                }
            }
            if lobby_evidence {
                self.lobby_gift_point = gift_point;
                return self.start_gift_box(now_ms, vec![
                    Self::log("7D", "lobby-sesudah-7d", "OK".into(),
                        "evt=7d-verified".into())]);
            }
            return self.wait("7D", "Menunggu panel 7D tertutup");
        }
        // Claim attendance hanya bila panel terbukti terbuka (X ada).
        let claim_wanted = close_u.is_some() && panel_evidence && self.seven_glow_taps < 2;
        if let (true, Some(point)) = (claim_wanted, attendance) {
            self.seven_panel_seen = true;
            self.seven_claim_tapped = true;
            self.seven_glow_taps += 1;
            return self.tap(point, "7D", "Claim tiket attendance 7D", vec![
                Self::log("7D", "klaim-tiket-7d",
                    format!("tap={}", self.seven_glow_taps),
                    format!("attendance-biru:({},{})", point.x, point.y))]);
        }
        if let (Some(m), Some(_)) = (get_u, close_u) {
            if self.seven_get_taps < 3 {
                self.seven_panel_seen = true;
                self.seven_claim_tapped = true;
                self.seven_get_taps += 1;
                return self.tap(Point::new(m.center_x, m.center_y), "7D",
                    "Claim GET misi 7D", vec![
                        Self::log("7D", "klaim-get-7d",
                            format!("tap={}", self.seven_get_taps),
                            format!("comeback_get_yellow:{:.3}", m.score))]);
            }
        }
        if let Some(c) = close_u {
            // 7D belum pernah dibuka dan tidak ada bukti panel: X
            // ini popup lobby susulan (log HP 2026-12-21 Anya).
            // Tidak boleh ditandai "panel terlihat": di 1.0.25 itu
            // membuat ikon 7D tidak pernah ditekan (UNVERIFIED
            // 60 dtk). Warna biru di banner bukan bukti panel.
            if self.seven_checks == 0 && !panel_evidence
                && !self.seven_claim_tapped && get_u.is_none()
            {
                self.seven_lobby_idle_since_ms = None;
                self.seven_d7_max = 0.0;
                return self.close_late_popup(now_ms, c, "7D", "popup-susulan-7d",
                    "POPUP_DISMISS_TIMEOUT", format!("tutup_popup:{:.3}", c.score));
            }
            // Panel terbuka: tidak ada yang bisa claim stabil
            // >=1200 ms berarti sudah di-claim hari ini (audit
            // 1.0.8; fade-in attendance/GET tidak divonis cepat).
            self.seven_panel_seen = true;
            self.seven_back_gate.reset();
            if panel_evidence {
                self.unproven_gate.reset();
            }
            if attendance.is_none() && get_u.is_none() && !self.seven_verified
                && (panel_evidence || self.seven_claim_tapped) {
                if self.seven_no_claim_gate.observe(true, now_ms, 1_200, 2) {
                    self.seven_verified = true;
                    return self.tap(Point::new(c.center_x, c.center_y), "7D",
                        "Tidak ada tiket bisa claim, menutup panel 7D", vec![
                            Self::log("7D", "tiket-sudah-di-claim",
                                "tidakAdaYangBisaClaim=true".into(),
                                format!("comeback_get_yellow:{}", fmt_score(get)))]);
                }
                return self.wait("7D", "Memastikan tidak ada tiket bisa claim");
            }
            if self.seven_verified {
                if self.seven_close_taps < 3 {
                    self.seven_close_taps += 1;
                    return self.tap(Point::new(c.center_x, c.center_y), "7D",
                        "Menutup panel 7D", vec![
                            Self::log("7D", "tutup-panel", "OK".into(),
                                format!("tutup_popup:{:.3}", c.score))]);
                }
                if lobby_evidence {
                    self.lobby_gift_point = gift_point;
                    return self.start_gift_box(now_ms, Vec::new());
                }
            }
            if !self.seven_verified && attendance.is_none() && get_u.is_none()
                && !panel_evidence && !self.seven_claim_tapped
            {
                // X tanpa bukti panel (bisa banner): tutup, buka lagi
                // terbatas, jangan vonis sudah claim. Isi panel bisa
                // telat tampil, jadi harus stabil dulu.
                if !self.unproven_gate.observe(true, now_ms, 1_200, 2) {
                    return self.wait("7D", "Menunggu isi panel 7D tampil");
                }
                self.unproven_gate.reset();
                if self.seven_checks >= 3 {
                    return self.fail("SEVEN_DAY_UNVERIFIED", "7D",
                        format!("new_players_glow:{}", fmt_score(glow)));
                }
                self.seven_checks += 1;
                self.seven_panel_seen = false;
                self.seven_open_taps = 0;
                self.seven_no_claim_gate.reset();
                return self.tap(Point::new(c.center_x, c.center_y), "7D",
                    "Panel 7D belum terbukti, menutup untuk cek ulang", vec![
                        Self::log("7D", "panel-belum-terbukti",
                            format!("cek={}", self.seven_checks),
                            format!("new_players_glow:{}", fmt_score(glow)))]);
            }
            return self.wait("7D", "Menunggu bukti tiket 7D");
        }
        if self.seven_verified && lobby_evidence {
            self.lobby_gift_point = gift_point;
            return self.start_gift_box(now_ms, vec![
                Self::log("7D", "lobby-sesudah-7d", "OK".into(), "evt=7d-verified".into())]);
        }
        self.unproven_gate.reset();
        // Panel sempat terlihat, belum terverifikasi, lalu lobby
        // kembali stabil (mis. sesudah dialog jaringan): buka ulang,
        // bukan menunggu panel yang sudah tidak ada.
        if self.seven_back_gate.observe(
            lobby_evidence && self.seven_panel_seen, now_ms, ICON_RETAP_MS, 3)
        {
            if self.seven_checks >= 3 {
                return self.fail("SEVEN_DAY_UNVERIFIED", "7D",
                    format!("evt=7d-panel-terputus cek={}", self.seven_checks));
            }
            self.seven_back_gate.reset();
            self.seven_panel_seen = false;
            self.seven_open_taps = 0;
        }
        let icon_settled = self.seven_open_taps == 0
            || self.seven_opened_ms
                .map(|at| now_ms.saturating_sub(at) >= ICON_RETAP_MS)
                .unwrap_or(true);
        // Popup yang hanya punya OK, sebelum panel 7D terlihat.
        // Lobby masih terlihat = ikon 7D dicoba dulu, OK hanya bila
        // ikon tidak merespons. Lobby tertutup sesudah ikon ditekan =
        // bukan urusan popup: tombol di panel 7D (GO) tidak boleh
        // sampai dikira OK.
        let ok_allowed = !self.seven_panel_seen && !panel_evidence
            && if lobby_evidence {
                icon_settled && (home7d_u.is_none() || self.seven_open_taps > 0)
            } else {
                self.seven_open_taps == 0
            };
        let late_ok = if ok_allowed { POPUP_OK.usable(frame) } else { None };
        if let Some(out) = self.close_late_ok(now_ms, frame, late_ok, "7D",
            "popup-susulan-7d", "POPUP_DISMISS_TIMEOUT") {
            return out;
        }
        if let Some(m) = home7d_u {
            // Ikon terlihat: jendela "7D tidak ada" mulai dari nol.
            self.seven_lobby_idle_since_ms = None;
            self.seven_d7_max = 0.0;
            if !self.seven_panel_seen && icon_settled {
                if self.seven_open_taps >= 3 {
                    return self.fail("SEVEN_DAY_OPEN_FAILED", "7D",
                        format!("home_7d:{:.3}", m.score));
                }
                if self.seven_open_taps == 0 {
                    self.seven_checks += 1;
                }
                self.seven_open_taps += 1;
                self.seven_opened_ms = Some(now_ms);
                let point = if self.seven_open_taps == 2 {
                    Point::new(m.center_x, m.center_y.saturating_sub(24))
                } else {
                    Point::new(m.center_x, m.center_y)
                };
                return self.tap(point, "7D", "Membuka kalender 7D", vec![
                    Self::log("7D", "buka-7d",
                        format!("cek={} tap={}", self.seven_checks, self.seven_open_taps),
                        format!("home_7d:{:.3}", m.score))]);
            }
            return self.wait("7D", "Menunggu panel 7D terbuka");
        }
        // Berlaku juga bila ikon hilang sesudah ditekan (event habis
        // di tengah jalan): panel tidak akan pernah muncul.
        if (gift_u.is_some() || gacha_u.is_some())
            && !self.seven_panel_seen && icon_settled
        {
            // OK yang tidak hilang sesudah jatah tap = bukan popup.
            if (late_ok.is_some() && self.late_ok_taps < LATE_OK_MAX) || panel_evidence {
                self.seven_lobby_idle_since_ms = None;
                self.seven_d7_max = 0.0;
            }
            let since = *self.seven_lobby_idle_since_ms.get_or_insert(now_ms);
            self.seven_d7_max = self.seven_d7_max
                .max(home7d.map(|m| m.score).unwrap_or(0.0));
            if now_ms.saturating_sub(since) >= 9_000 {
                // Log HP 2026-12-21: Anya (Lv 86) home_7d 0,693 dan
                // Cony-4 0,483 di tiap run = event 7D sudah tidak
                // ada, bukan detektor goyah. Lobby bersih terbukti
                // (>=2 ikon), tanpa popup 9 dtk, skor 7D rendah
                // sepanjang jendela: lanjut Gift Box, bukan gagal.
                let (proven, lobby_ev) = Self::lobby_proven(frame);
                if proven && self.seven_d7_max < SEVEN_ABSENT_MAX_SCORE {
                    self.seven_absent = true;
                    self.lobby_gift_point = gift_point;
                    return self.start_gift_box(now_ms, vec![
                        Self::log("7D", "7d-tidak-ada",
                            "Ikon 7D tidak ada, lanjut Gift Box".into(),
                            format!("evt=7d-tidak-ada home7dMaks:{:.3} {lobby_ev}",
                                self.seven_d7_max))]);
                }
                return self.fail("SEVEN_DAY_NOT_FOUND", "7D",
                    format!("home_giftbox:{} home_7d:{} home7dMaks:{:.3}",
                        fmt_score(gift), fmt_score(home7d), self.seven_d7_max));
            }
        }
        if !lobby_evidence {
            if let Some(out) = self.outside_lobby(now_ms, frame, "7D") {
                return out;
            }
        }
        if self.seven_open_taps > 0 && !lobby_evidence {
            if let Some(out) = self.stray_back(now_ms, "7D",
                "sesudah tap 7D panel/lobby tidak terbukti") {
                self.seven_open_taps = 0;
                self.seven_panel_seen = false;
                return out;
            }
        }
        self.wait("7D", "Menunggu ikon/panel 7D")
    }

    fn accept_active(frame: &RgbFrame, m: Match) -> bool {
        // Tombol ACCEPT ALL aktif = piksel vivid; abu = kosong/selesai.
        let left = m.center_x.saturating_sub(GIFTBOX_ACCEPT_ALL.width / 2);
        let top = m.center_y.saturating_sub(GIFTBOX_ACCEPT_ALL.height / 2);
        let (mut total, mut vivid) = (0u32, 0u32);
        let mut y = top;
        while y < top + GIFTBOX_ACCEPT_ALL.height && y < frame.height {
            let mut x = left;
            while x < left + GIFTBOX_ACCEPT_ALL.width && x < frame.width {
                let (r, g, b) = frame.pixel(x, y);
                total += 1;
                let max = r.max(g).max(b);
                let min = r.min(g).min(b);
                if max - min >= 50 && max >= 140 {
                    vivid += 1;
                }
                x += 8;
            }
            y += 8;
        }
        total == 0 || vivid as f32 / total as f32 >= 0.15
    }

    fn gift_done(&mut self, outcome: &'static str, logs: Vec<EngineLog>) -> EngineOut {
        // Claim beres bukan akhir akun: catat level/ruby/tiket dulu.
        // now_ms tidak tersedia di sini; fase Stats memakai poll
        // pertama sebagai awal budget-nya (phase_started diisi di
        // poll_stats bila None lewat penanda step).
        self.pending_outcome = Some(outcome);
        self.enter_gift_exit();
        self.out(EngineAction::Wait { wait_ms: POLL_MS }, "Gift Box",
            "Gift Box beres, memastikan kembali ke lobby", logs)
    }
    fn tap_done(&mut self, point: Point, outcome: &'static str, detail: &str, logs: Vec<EngineLog>) -> EngineOut {
        self.pending_outcome = Some(outcome);
        self.enter_gift_exit();
        self.tap(point, "Gift Box", detail, logs)
    }

    fn enter_gift_exit(&mut self) {
        self.phase = Phase::GiftExit;
        self.phase_started_ms = None;
        self.exit_backs = 0;
        self.exit_close_taps = 0;
        self.exit_ok_taps = 0;
        self.exit_lobby_gate.reset();
        self.exit_stray_gate.reset();
    }

    /// Ikon 7D baru muncul sesudah Gift Box (lobby lambat memuat
    /// ikon): ulangi 7D lalu Gift Box sekali, karena hadiah 7D
    /// masuk Gift Box. Keadaan tahap mulai bersih, catatan akun
    /// dibawa.
    fn repeat_claims(&mut self, now_ms: u64, lobby_ev: String) -> EngineOut {
        let mut next = NewEngine::new(self.config.clone());
        next.polls = self.polls;
        next.last_poll_ms = self.last_poll_ms;
        next.stage_held_ms = self.stage_held_ms;
        next.account_started_ms = self.account_started_ms;
        next.stats = self.stats;
        next.error_retries = self.error_retries;
        next.error_next_retry_ms = self.error_next_retry_ms;
        next.error_last_seen_ms = self.error_last_seen_ms;
        next.gift_any_accept = self.pending_outcome != Some("empty");
        next.seven_rechecked = true;
        *self = next;
        self.goto(Phase::SevenDay, now_ms);
        self.out(EngineAction::Wait { wait_ms: POLL_MS }, "7D",
            "Ikon 7D muncul, 7D dan Gift Box diulang sekali", vec![
                Self::log("7D", "7d-muncul-lagi",
                    "Ikon 7D muncul sesudah Gift Box".into(),
                    format!("evt=7d-muncul-lagi {lobby_ev}"))])
    }

    /// Lobby terbukti = minimal 2 ikon lobby independen.
    fn lobby_proven(frame: &RgbFrame) -> (bool, String) {
        let gift = HOME_GIFTBOX.find(frame);
        let gacha = HOME_GACHA.find(frame);
        let d7 = HOME_7D.find(frame);
        let shop = HOME_SHOP.find(frame);
        let count = [gift.filter(|m| m.usable(HOME_GIFTBOX.threshold)).is_some(),
            gacha.filter(|m| m.usable(HOME_GACHA.threshold)).is_some(),
            d7.filter(|m| m.usable(HOME_7D.threshold)).is_some(),
            shop.filter(|m| m.usable(HOME_SHOP.threshold)).is_some()]
            .iter().filter(|b| **b).count();
        (count >= 2, format!("home_giftbox:{} home_gacha:{} home_7d:{} home_shop:{}",
            fmt_score(gift), fmt_score(gacha), fmt_score(d7), fmt_score(shop)))
    }

    /// Hasil Gift Box tanpa item tersisa: "claimed" bila pernah ada
    /// ACCEPT/Accept All ditekan, selain itu "empty".
    fn empty_or_claimed(&self) -> &'static str {
        if self.gift_any_accept || self.gift_accept_taps > 0 { "claimed" } else { "empty" }
    }

    /// Gerbang keluar Gift Box: layar -> aksi -> harapan Lobby.
    /// Tangga pemulihan: OK dialog terbukti, X panel terbukti, Back
    /// saat layar asing (mis. Shop) stabil, lalu gagal jelas.
    fn poll_gift_exit(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        if self.phase_started_ms.is_none() {
            self.phase_started_ms = Some(now_ms);
        }
        let (lobby, lobby_ev) = Self::lobby_proven(frame);
        if lobby {
            self.exit_stray_gate.reset();
            if self.exit_lobby_gate.observe(true, now_ms, 600, 2) {
                if self.seven_absent && !self.seven_rechecked
                    && HOME_7D.usable(frame).is_some()
                {
                    return self.repeat_claims(now_ms, lobby_ev);
                }
                let outcome = self.pending_outcome.unwrap_or("claimed");
                return self.begin_stats(now_ms, outcome, vec![
                    Self::log("Gift Box", "kembali-lobby-terbukti",
                        format!("outcome={outcome} back={}", self.exit_backs), lobby_ev)]);
            }
            return self.wait("Gift Box", "Memastikan lobby stabil");
        }
        self.exit_lobby_gate.reset();
        if self.phase_elapsed(now_ms) > GIFT_EXIT_TIMEOUT_MS {
            return self.fail("GIFTBOX_EXIT_LOST", "Gift Box",
                format!("back={} tutup={} {lobby_ev}", self.exit_backs, self.exit_close_taps));
        }
        if let Some(m) = POPUP_OK_REWARDS.usable(frame).or_else(|| POPUP_OK.usable(frame)) {
            if self.exit_ok_taps < 3 {
                self.exit_ok_taps += 1;
                self.exit_stray_gate.reset();
                return self.tap(Point::new(m.center_x, m.center_y), "Gift Box",
                    "Dialog masih terbuka, menekan OK", vec![
                        Self::log("Gift Box", "keluar-ok",
                            format!("tap={}", self.exit_ok_taps),
                            format!("popup_ok:{:.3}", m.score))]);
            }
        }
        if let Some(c) = TUTUP_POPUP.usable(frame) {
            if self.exit_close_taps < 3 {
                self.exit_close_taps += 1;
                self.exit_stray_gate.reset();
                let mut out = self.tap(Point::new(c.center_x, c.center_y), "Gift Box",
                    "Panel masih terbuka, menutup X", vec![
                        Self::log("Gift Box", "keluar-tutup",
                            format!("tap={}", self.exit_close_taps),
                            format!("tutup_popup:{:.3}", c.score))]);
                if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
                    *wait_ms = 700;
                }
                return out;
            }
        }
        if let Some(out) = self.outside_lobby(now_ms, frame, "Gift Box") {
            self.exit_stray_gate.reset();
            return out;
        }
        // Layar asing (Shop/menu lain) stabil: Back aman, maks 3.
        // Sesudah itu tetap menunggu: lobby yang lambat dimuat
        // punya jatah penuh GIFT_EXIT_TIMEOUT_MS.
        if self.exit_backs < 3 && self.exit_stray_gate.observe(true, now_ms, 1_200, 3) {
            self.exit_stray_gate.reset();
            self.exit_backs += 1;
            return self.out(EngineAction::Back { wait_ms: POST_TAP_MS }, "Gift Box",
                "Bukan lobby, kembali Back aman", vec![
                    Self::log("Gift Box", "layar-nyasar-kembali",
                        format!("back={}/3", self.exit_backs),
                        format!("evt=layar-nyasar {lobby_ev}"))]);
        }
        self.wait("Gift Box", "Menunggu kembali ke lobby")
    }

    fn begin_stats(&mut self, now_ms: u64, outcome: &'static str, logs: Vec<EngineLog>) -> EngineOut {
        self.pending_outcome = Some(outcome);
        self.goto(Phase::Stats, now_ms);
        self.stats_step = 0;
        self.out(EngineAction::Wait { wait_ms: POLL_MS }, "Catat",
            "Claim selesai, mencatat level/ruby/tiket", logs)
    }

    fn stats_done(&mut self, mut logs: Vec<EngineLog>) -> EngineOut {
        self.phase = Phase::Finished;
        let outcome = self.pending_outcome.take().unwrap_or("selesai");
        logs.push(Self::log("Catat", "statistik-akun",
            self.stats.summary(),
            format!("evt=stats level={} ruby={} tiket={} stamp={}",
                self.stats.level.map(|v| v.to_string()).unwrap_or_default(),
                self.stats.ruby.map(|v| v.to_string()).unwrap_or_default(),
                self.stats.ticket.map(|v| v.to_string()).unwrap_or_default(),
                self.stats.stamp.map(|v| v.to_string()).unwrap_or_default())));
        let mut out = self.out(EngineAction::Done { outcome }, "Selesai",
            "Akun selesai", logs);
        out.terminal_outcome = Some(outcome);
        out.stats = self.stats;
        out
    }

    /// Tahap sesudah claim: masuk menu gacha untuk melihat ruby +
    /// keseluruhan tiket, screenshot layar angka, keluar Back tanpa
    /// pull. Gagal membaca tidak menggagalkan akun.
    fn poll_stats(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        if self.phase_started_ms.is_none() {
            self.phase_started_ms = Some(now_ms);
        }
        if self.phase_elapsed(now_ms) > STATS_TIMEOUT_MS {
            if self.stats_step != 4 {
                self.stats_step = 4;
                return self.out(EngineAction::CaptureStats { wait_ms: POLL_MS },
                    "Catat", "Angka belum terbaca, menyimpan screenshot layar angka",
                    vec![Self::log("Catat", "statistik-gagal",
                        "Angka belum terbaca, akun tetap selesai".into(),
                        "evt=stats-timeout screenshot-angka".into())]);
            }
            return self.stats_done(Vec::new());
        }
        match self.stats_step {
            // 0: tunggu lobby, tap menu gacha.
            0 => {
                if self.stats.level.is_none() {
                    self.stats.level = read_lobby_level(frame);
                }
                // Menu gacha terbuka telat sesudah tap: baca, jangan
                // tunggu lobby sampai timeout (log HP 2026-12-21).
                if GACHA_HEADER.usable(frame).is_some() && self.stats_gacha_taps > 0 {
                    self.stats_step = 1;
                    return self.wait("Catat", "Menu gacha terbuka, membaca angka");
                }
                if let Some(m) = HOME_GACHA.usable(frame) {
                    if now_ms.saturating_sub(self.stats_last_gacha_tap_ms) < STATS_RETAP_MS
                        && self.stats_gacha_taps > 0
                    {
                        return self.wait("Catat", "Menu gacha sedang dibuka, bot menunggu");
                    }
                    if self.stats_gacha_taps >= 3 {
                        self.stats_step = 4;
                        return self.out(EngineAction::CaptureStats { wait_ms: POLL_MS },
                            "Catat", "Menu gacha tidak terbuka, menyimpan screenshot",
                            vec![Self::log("Catat", "statistik-gagal",
                                "Menu gacha tidak terbuka, akun tetap selesai".into(),
                                "evt=stats-gacha-tidak-terbuka screenshot-angka".into())]);
                    }
                    self.stats_gacha_taps += 1;
                    self.stats_last_gacha_tap_ms = now_ms;
                    self.stats_step = 1;
                    return self.tap(Point::new(m.center_x, m.center_y), "Catat",
                        "Membuka menu gacha untuk cek ruby dan tiket", vec![
                            Self::log("Catat", "buka-menu-gacha",
                                format!("tap={}", self.stats_gacha_taps),
                                format!("home_gacha:{:.3}", m.score))]);
                }
                if let Some(c) = TUTUP_POPUP.usable(frame) {
                    if self.stats_close_taps < 2 {
                        self.stats_close_taps += 1;
                        return self.tap(Point::new(c.center_x, c.center_y), "Catat",
                            "Menutup panel, kembali ke lobby", vec![
                                Self::log("Catat", "tutup-panel",
                                    format!("tap={}", self.stats_close_taps),
                                    format!("tutup_popup:{:.3}", c.score))]);
                    }
                }
                if let Some(m) = POPUP_OK.usable(frame) {
                    if self.stats_close_taps < 2 {
                        self.stats_close_taps += 1;
                        return self.tap(Point::new(m.center_x, m.center_y), "Catat",
                            "Menutup popup, kembali ke lobby", vec![
                                Self::log("Catat", "tutup-popup",
                                    format!("tap={}", self.stats_close_taps),
                                    format!("popup_ok:{:.3}", m.score))]);
                    }
                }
                // Lobby terbukti dari ikon lain tapi home_gacha di
                // bawah threshold (badge/animasi): tap titik gacha
                // geometri lobby, terbatas seperti tap template.
                // Tap geometri gacha hanya bila deretan tombol
                // lobby terbukti (SHOP + Gift Box/7D): tanpa bukti
                // itu titik tetap bisa mendarat di menu lain.
                let lobby = HOME_SHOP.usable(frame).is_some()
                    && (HOME_GIFTBOX.usable(frame).is_some()
                        || HOME_7D.usable(frame).is_some());
                if lobby && !Self::point_in_shop(Point::new(1573, 306))
                    && self.stats_gacha_taps < 3
                    && now_ms.saturating_sub(self.stats_last_gacha_tap_ms) >= STATS_RETAP_MS
                {
                    self.stats_gacha_taps += 1;
                    self.stats_last_gacha_tap_ms = now_ms;
                    self.stats_step = 1;
                    return self.tap(Point::new(1573, 306), "Catat",
                        "Membuka menu gacha untuk cek ruby dan tiket", vec![
                            Self::log("Catat", "buka-menu-gacha",
                                format!("tap={} titik-geometri", self.stats_gacha_taps),
                                format!("home_gacha:{}", fmt_score(HOME_GACHA.find(frame))))]);
                }
                // Heartbeat skor: tahap Catat tidak boleh diam
                // 120 dtk tanpa jejak (2 akun stats-timeout).
                let due = self.stats_heartbeat_ms
                    .map(|last| now_ms.saturating_sub(last) >= 5_000)
                    .unwrap_or(true);
                if due {
                    self.stats_heartbeat_ms = Some(now_ms);
                    return self.out(EngineAction::Wait { wait_ms: POLL_MS },
                        "Catat", "Menunggu lobby untuk cek ruby dan tiket", vec![
                            Self::log("Catat", "menunggu-lobby",
                                format!("sudah {} dtk", self.phase_elapsed(now_ms) / 1000),
                                format!("evt=stats-heartbeat home_gacha:{} home_giftbox:{} tutup_popup:{}",
                                    fmt_score(HOME_GACHA.find(frame)),
                                    fmt_score(HOME_GIFTBOX.find(frame)),
                                    fmt_score(TUTUP_POPUP.find(frame))))]);
                }
                self.wait("Catat", "Menunggu lobby untuk cek ruby dan tiket")
            }
            // 1: tunggu header gacha, baca angka, screenshot, Back.
            1 => {
                if let Some(m) = GACHA_HEADER.usable(frame) {
                    let gacha_stats = read_account_stats(frame);
                    self.stats.ruby = gacha_stats.ruby;
                    self.stats.ticket = gacha_stats.ticket;
                    // stamp dari popup attendance dipertahankan.
                    self.stats_step = 2;
                    return self.out(
                        EngineAction::CaptureStats { wait_ms: POLL_MS },
                        "Catat", "Menu gacha terbuka, mencatat ruby dan tiket",
                        vec![Self::log("Catat", "layar-gacha-terbukti",
                            self.stats.summary(),
                            format!("evt=stats-screenshot gacha_header:{:.3}", m.score))]);
                }
                if HOME_GACHA.usable(frame).is_some() {
                    self.stray_gate.reset();
                    // Menu gacha bisa lama terbuka; jangan tap ulang
                    // terlalu cepat (log HP: tap berulang lalu
                    // timeout). Tunggu 10 dtk sebelum mencoba lagi.
                    if now_ms.saturating_sub(self.stats_last_gacha_tap_ms) < STATS_RETAP_MS {
                        return self.wait("Catat",
                            "Menu gacha sedang dibuka, bot menunggu");
                    }
                    self.stats_step = 0;
                    return self.wait("Catat", "Menu gacha belum terbuka, mencoba lagi");
                }
                // Bukan header gacha, bukan lobby: mungkin nyasar
                // ke toko/menu lain. Back aman lalu coba lagi.
                if let Some(out) = self.stray_back(now_ms, "Catat",
                    "sesudah tap gacha layar bukan gacha/lobby") {
                    self.stats_step = 0;
                    // Sesudah Back cukup jeda 4 dtk seperti sebelumnya.
                    self.stats_last_gacha_tap_ms =
                        now_ms.saturating_sub(STATS_RETAP_MS - 4_000);
                    return out;
                }
                self.wait("Catat", "Menunggu menu gacha terbuka")
            }
            // 4: screenshot angka gagal sudah dicatut, selesai.
            4 => self.stats_done(Vec::new()),
            // 2: keluar Back tanpa pull, selesai.
            _ => {
                self.stats_step = 3;
                let mut out = self.out(
                    EngineAction::Back { wait_ms: POST_TAP_MS },
                    "Catat", "Keluar menu gacha tanpa pull",
                    vec![Self::log("Catat", "keluar-menu-gacha", "OK".into(),
                        "evt=stats-back tanpa-pull".into())]);
                // Back adalah aksi terakhir; outcome disampaikan
                // sebagai terminal sesudah shell menjalankannya.
                self.phase = Phase::Finished;
                let outcome = self.pending_outcome.take().unwrap_or("selesai");
                out.terminal_outcome = Some(outcome);
                out.stats = self.stats;
                out.logs.push(Self::log("Catat", "statistik-akun",
                    self.stats.summary(), "evt=stats".into()));
                out
            }
        }
    }

    fn poll_gift_box(&mut self, now_ms: u64, frame: &RgbFrame) -> EngineOut {
        if self.phase_elapsed(now_ms) > GIFTBOX_TIMEOUT_MS {
            let code = if self.gift_accept_taps > 0 || self.gift_confirmed_ok {
                "GIFTBOX_CLAIM_TIMEOUT"
            } else {
                "GIFTBOX_OPEN_TIMEOUT"
            };
            return self.fail(code, "Gift Box",
                format!("acceptTaps={} okTaps={}", self.gift_accept_taps, self.gift_ok_taps));
        }
        let header = GIFTBOX_HEADER.find(frame);
        let accept = GIFTBOX_ACCEPT_ALL.find(frame);
        let ok = POPUP_OK.find(frame);
        let rewards = REWARDS_OBTAINED.find(frame);
        let close = TUTUP_POPUP.find(frame);
        let header_u = header.filter(|m| m.usable(GIFTBOX_HEADER.threshold));
        // Tab FRIENDSHIP POINTS di kanan: jangkar Gift Box terbuka
        // yang tidak tertutup overlay. Log HP 2026-12-15: header
        // GIFT BOX tertutup overlay (skor 0,35-0,37) dan Accept All
        // tidak ada pada isi 0/200 dan 1/200, sehingga Gift Box
        // yang sebenarnya terbuka divonis popup menghalangi.
        let friendship = GIFT_FRIENDSHIP_TAB.find(frame);
        let friendship_u =
            friendship.filter(|m| m.usable(GIFT_FRIENDSHIP_TAB.threshold));
        let btn_accept = BTN_ACCEPT.find(frame);
        let btn_accept_u = btn_accept.filter(|m| m.usable(BTN_ACCEPT.threshold));
        let accept_u = accept.filter(|m| m.usable(GIFTBOX_ACCEPT_ALL.threshold));
        let ok_u = ok.filter(|m| m.usable(POPUP_OK.threshold));
        let rewards_u = rewards.filter(|m| m.usable(REWARDS_OBTAINED.threshold));
        let close_u = close.filter(|m| m.usable(TUTUP_POPUP.threshold));
        let counter_empty = GIFTBOX_COUNTER_EMPTY.usable(frame);
        let free_ads = GIFTBOX_FREE_ADS.usable(frame);
        // Tombol yang mau ditekan (ACCEPT satuan) tidak boleh jadi
        // satu-satunya bukti panel terbuka (bukti melingkar).
        let gift_open = header_u.is_some()
            || accept_u.is_some()
            || friendship_u.is_some();
        let accept_active = accept_u.map(|m| Self::accept_active(frame, m)).unwrap_or(false);
        let evidence = format!(
            "giftbox_header:{} giftbox_accept_all:{} gift_friendship_tab:{} btn_accept:{} popup_ok:{}",
            fmt_score(header), fmt_score(accept), fmt_score(friendship),
            fmt_score(btn_accept), fmt_score(ok))
            + &format!(" giftbox_counter_empty_0:{} giftbox_free_ads:{}",
                fmt_score(counter_empty), fmt_score(free_ads));

        // Congratulations / You got rewards sesudah claim satuan:
        // judul terbukti -> OK terbukti, verifikasi kembali Gift
        // Box di poll berikut. Layar ini tidak boleh diam
        // (laporan HP James 2026-12-20).
        if let Some(title) = TITLE_YOU_GOT_REWARDS.usable(frame) {
            self.gift_claim_evidence = true;
            if self.gift_congrats_taps < 3 {
                if let Some(okm) = POPUP_OK_REWARDS.usable(frame)
                    .or_else(|| POPUP_OK.usable(frame))
                {
                    self.gift_congrats_taps += 1;
                    self.gift_confirmed_ok = true;
                    let mut out = self.tap(
                        Point::new(okm.center_x, okm.center_y), "Gift Box",
                        "Congratulations diterima, menekan OK", vec![
                            Self::log("Gift Box", "giftbox-congratulations-ok",
                                format!("tap={}", self.gift_congrats_taps),
                                format!("title_you_got_rewards:{:.3} popup_ok:{:.3}",
                                    title.score, okm.score))]);
                    if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
                        *wait_ms = 900;
                    }
                    return out;
                }
                return self.wait("Gift Box",
                    "Congratulations terbukti, menunggu tombol OK");
            }
            return self.fail("GIFTBOX_CONGRATULATIONS_STUCK", "Gift Box", evidence);
        }
        // Layar Congratulations hilang: layar berikutnya baru.
        self.gift_congrats_taps = 0;
        if gift_open {
            self.gift_unknown_gate.reset();
        }
        if rewards_u.is_some() && (self.gift_accept_taps > 0 || self.gift_confirmed_ok) {
            self.gift_claim_evidence = true;
            if self.gift_rewards_taps < 2 {
                self.gift_rewards_taps += 1;
                return self.tap(Point::new(1210, 814), "Gift Box",
                    "Rewards diterima, menekan OK", vec![
                        Self::log("Gift Box", "giftbox-rewards",
                            format!("tap={}", self.gift_rewards_taps), evidence)]);
            }
            if let Some(c) = close_u {
                let logs = vec![Self::log("Gift Box", "giftbox-selesai",
                    "outcome=claimed".into(), evidence)];
                // Tap tutup lalu selesai di poll berikut lewat done:
                // di sini langsung terminal sesudah tap dikirim shell
                // sebagai aksi terakhir akun ini.
                return self.tap_done(Point::new(c.center_x, c.center_y),
                    "claimed", "Gift Box selesai, menutup", logs);
            }
            return self.gift_done("claimed", vec![
                Self::log("Gift Box", "giftbox-selesai", "outcome=claimed".into(), evidence)]);
        }
        if let Some(m) = ok_u {
            if self.gift_accept_taps > 0 || gift_open {
                if self.gift_ok_taps < 3 {
                    self.gift_ok_taps += 1;
                    self.gift_confirmed_ok = true;
                    return self.tap(Point::new(m.center_x, m.center_y), "Gift Box",
                        "Konfirmasi Accept All, menekan OK", vec![
                            Self::log("Gift Box", "giftbox-accept-ok",
                                format!("tap={}", self.gift_ok_taps), evidence)]);
                }
                if let Some(c) = close_u {
                    return self.tap(Point::new(c.center_x, c.center_y), "Gift Box",
                        "Menutup Gift Box", vec![
                            Self::log("Gift Box", "giftbox-tutup", "OK".into(), evidence)]);
                }
            }
        }
        let on_free = |m: Match| free_ads.map(|f| point_in_free_ads(
            Point::new(m.center_x, m.center_y),
            Point::new(f.center_x, f.center_y),
            GIFTBOX_FREE_ADS.width / 2, GIFTBOX_FREE_ADS.height / 2))
            .unwrap_or(false);
        let regular = btn_accept_u.filter(|m| !on_free(*m));
        // Sisa 1 item: tombol Accept All hilang, ACCEPT satuan masih
        // ada. Di 1.0.25 ini tercatat claimed (Sukses palsu).
        let single_left = gift_open && accept_u.is_none() && regular.is_some();
        if self.gift_confirmed_ok && self.gift_accept_taps > 0
            && (accept_active || single_left)
        {
            // Log HP 2026-12-21 (23 vonis, 0 akun selesai): sesudah
            // Accept All + OK, Accept All tetap vivid karena item FREE
            // iklan tidak ikut Accept All. Sisa = HANYA FREE iklan
            // (FREE terbukti, ACCEPT biasa tidak ada) = claim beres.
            let free_only = free_ads.is_some() && regular.is_none();
            let free_only_stable =
                self.gift_free_only_gate.observe(free_only, now_ms, 900, 2);
            let regular_stable =
                self.gift_btn_left_gate.observe(regular.is_some(), now_ms, 900, 2);
            if !self.gift_leftover_gate.observe(true, now_ms, 900, 2) {
                return self.wait("Gift Box", "Memastikan sisa Gift Box");
            }
            if free_only_stable {
                self.gift_claim_evidence = true;
                let logs = vec![Self::log("Gift Box", "giftbox-selesai",
                    "outcome=claimed sisaHanyaFreeIklan=true".into(), evidence)];
                if let Some(c) = close_u {
                    return self.tap_done(Point::new(c.center_x, c.center_y),
                        "claimed", "Sisa hanya FREE iklan, Gift Box selesai", logs);
                }
                return self.gift_done("claimed", logs);
            }
            if free_only {
                return self.wait("Gift Box", "Memastikan sisa hanya FREE iklan");
            }
            // ACCEPT biasa masih terlihat stabil sesudah Accept All:
            // coba ACCEPT satuan terbatas (bukan di FREE iklan),
            // seperti yang dilakukan manusia. Habis jatah = manual.
            if let Some(m) = regular {
                if !regular_stable {
                    return self.wait("Gift Box", "Memastikan item sisa stabil");
                }
                if self.gift_single_rounds < GIFT_SINGLE_ROUNDS {
                    self.gift_single_rounds += 1;
                    self.gift_any_accept = true;
                    self.gift_ok_taps = 0;
                    self.gift_accept_tapped_ms = Some(now_ms);
                    self.gift_leftover_gate.reset();
                    self.gift_free_only_gate.reset();
                    self.gift_btn_left_gate.reset();
                    return self.tap(Point::new(m.center_x, m.center_y), "Gift Box",
                        "Accept All menyisakan item, menekan ACCEPT satuan", vec![
                            Self::log("Gift Box", "giftbox-accept-satuan-sisa",
                                format!("ronde={} titik=({},{})", self.gift_single_rounds,
                                    m.center_x, m.center_y), evidence)]);
                }
            }
            let logs = vec![Self::log("Gift Box", "giftbox-sisa-claim-manual",
                format!("sisa-untuk-claim-manual ronde={} acceptBiasa={}",
                    self.gift_single_rounds,
                    regular.map(|m| format!("({},{})", m.center_x, m.center_y))
                        .unwrap_or_else(|| "-".into())), evidence)];
            if let Some(c) = close_u {
                return self.tap_done(Point::new(c.center_x, c.center_y),
                    "leftover-manual",
                    "Sisa Gift Box untuk claim manual, menutup", logs);
            }
            return self.gift_done("leftover-manual", logs);
        }
        if self.gift_confirmed_ok && gift_open && accept_u.is_none()
            && !self.gift_empty_gate.observe(true, now_ms, 900, 2)
        {
            return self.wait("Gift Box", "Memastikan Gift Box selesai stabil");
        }
        if self.gift_confirmed_ok && gift_open && accept_u.is_none() {
            self.gift_claim_evidence = true;
            let logs = vec![Self::log("Gift Box", "giftbox-selesai",
                "outcome=claimed".into(), evidence)];
            if let Some(c) = close_u {
                return self.tap_done(Point::new(c.center_x, c.center_y),
                    "claimed", "Gift Box selesai, menutup", logs);
            }
            return self.gift_done("claimed", logs);
        }
        if self.gift_confirmed_ok && accept_u.is_some() && !accept_active
            && !self.gift_inactive_gate.observe(true, now_ms, 900, 2)
        {
            return self.wait("Gift Box", "Memastikan Accept All abu stabil");
        }
        if self.gift_confirmed_ok && accept_u.is_some() && !accept_active {
            self.gift_claim_evidence = true;
            let logs = vec![Self::log("Gift Box", "giftbox-selesai",
                "outcome=claimed acceptAllAbu=true".into(), evidence)];
            if let Some(c) = close_u {
                return self.tap_done(Point::new(c.center_x, c.center_y),
                    "claimed", "Gift Box selesai, menutup", logs);
            }
            return self.gift_done("claimed", logs);
        }
        if let (true, Some(m)) = (accept_active, accept_u) {
            self.gift_inactive_gate.reset();
            self.gift_empty_gate.reset();
            if self.gift_accept_taps == 0
                || self.gift_accept_tapped_ms
                    .map(|at| now_ms.saturating_sub(at) >= 7_500)
                    .unwrap_or(true)
            {
                if self.gift_accept_taps >= 3 {
                    return self.fail("GIFTBOX_CLAIM_TIMEOUT", "Gift Box", evidence);
                }
                self.gift_accept_taps += 1;
                self.gift_accept_tapped_ms = Some(now_ms);
                return self.tap(Point::new(m.center_x, m.center_y), "Gift Box",
                    "Menekan Accept All", vec![
                        Self::log("Gift Box", "giftbox-accept-all",
                            format!("tap={}", self.gift_accept_taps), evidence)]);
            }
            return self.wait("Gift Box", "Menunggu dialog Accept All");
        }
        if accept_u.is_some() {
            // Abu stabil >=900 ms: kosong sebelum Accept, atau
            // claim terbukti sesudahnya. Fade-in tombol aktif
            // tidak divonis kosong dari poll pertama (audit 1.0.8).
            if !self.gift_inactive_gate.observe(true, now_ms, 900, 2) {
                return self.wait("Gift Box", "Memastikan Gift Box kosong stabil");
            }
            let outcome = self.empty_or_claimed();
            let logs = vec![Self::log("Gift Box",
                if outcome == "empty" { "giftbox-kosong-sudah-claim" } else { "giftbox-selesai" },
                format!("outcome={outcome} acceptAllAbu=true"), evidence)];
            if let Some(c) = close_u {
                return self.tap_done(Point::new(c.center_x, c.center_y),
                    outcome, "Gift Box kosong/selesai, menutup", logs);
            }
            return self.gift_done(outcome, logs);
        }
        // Cut pack terukur native: penghitung 0/200 (0,989,
        // threshold 0,93) = kosong sejati. FREE iklan yang
        // terbukti tidak mengubah vonis dan tidak di-tap.
        if gift_open && counter_empty.is_some() && btn_accept_u.is_none()
            && !accept_active
        {
            if !self.gift_empty_gate.observe(true, now_ms, 900, 2) {
                return self.wait("Gift Box", "Memastikan penghitung 0/200 stabil");
            }
            let outcome = self.empty_or_claimed();
            let logs = vec![Self::log("Gift Box", "giftbox-counter-0-200",
                format!("outcome={outcome} counter=0/200"), evidence.clone())];
            if let Some(c) = close_u {
                return self.tap_done(Point::new(c.center_x, c.center_y),
                    outcome, "Gift Box 0/200 kosong, menutup sekali", logs);
            }
            return self.gift_done(outcome, logs);
        }
        // ACCEPT satuan bila Accept All tidak ada (isi 1/200) tapi
        // panel Gift Box terbukti terbuka dari header/tab kanan.
        if gift_open && self.gift_accept_taps == 0 && !self.gift_confirmed_ok {
            if let Some(m) = btn_accept_u {
                if let Some(free) = free_ads {
                    if point_in_free_ads(Point::new(m.center_x, m.center_y),
                        Point::new(free.center_x, free.center_y),
                        GIFTBOX_FREE_ADS.width / 2, GIFTBOX_FREE_ADS.height / 2)
                    {
                        return self.wait("Gift Box",
                            "Tap ACCEPT mendarat di FREE iklan, ditahan");
                    }
                }
                if self.gift_single_rounds >= GIFT_SINGLE_ROUNDS {
                    // Item masih ada sesudah jatah ronde: serahkan
                    // manual, jangan tap terus (tahap bonus).
                    let logs = vec![Self::log("Gift Box", "giftbox-sisa-claim-manual",
                        format!("ronde={} sisa-untuk-claim-manual", self.gift_single_rounds),
                        evidence)];
                    if let Some(c) = close_u {
                        return self.tap_done(Point::new(c.center_x, c.center_y),
                            "leftover-manual", "Sisa Gift Box untuk claim manual, menutup", logs);
                    }
                    return self.gift_done("leftover-manual", logs);
                }
                self.gift_single_rounds += 1;
                self.gift_any_accept = true;
                self.gift_accept_taps += 1;
                self.gift_accept_tapped_ms = Some(now_ms);
                self.gift_reward_gate.reset();
                self.gift_empty_gate.reset();
                return self.tap(Point::new(m.center_x, m.center_y), "Gift Box",
                    "Menekan ACCEPT satuan", vec![
                        Self::log("Gift Box", "giftbox-accept-satuan",
                            format!("ronde={}", self.gift_single_rounds),
                            format!("btn_accept:{:.3}", m.score))]);
            }
            if self.gift_empty_gate.observe(true, now_ms, 1_200, 2) {
                let outcome = self.empty_or_claimed();
                let logs = vec![Self::log("Gift Box", "giftbox-kosong-sudah-claim",
                    format!("outcome={outcome} panelTerbuka=true"), evidence)];
                if let Some(c) = close_u {
                    return self.tap_done(Point::new(c.center_x, c.center_y),
                        outcome, "Gift Box kosong, menutup sekali", logs);
                }
                return self.gift_done(outcome, logs);
            }
            return self.wait("Gift Box", "Memastikan Gift Box kosong");
        }
        // Dialog reward/material box sesudah ACCEPT satuan: panel
        // Gift Box terbukti (tab kanan), tidak ada ACCEPT/OK lagi,
        // yang tampil kotak reward + Switch Material Box. Log HP
        // 2026-12-15: bot menunggu sampai GIFTBOX_CLAIM_TIMEOUT.
        // Hasil tidak terbukti dari dialog ini: tutup X lalu cek
        // ulang daftar Gift Box (item masih ada -> ronde berikut /
        // manual; kosong stabil -> claimed). Laporan HP 2026-12-20.
        if self.gift_accept_taps > 0 && gift_open && accept_u.is_none()
            && btn_accept_u.is_none() && ok_u.is_none() && rewards_u.is_none()
        {
            if self.gift_reward_gate.observe(true, now_ms, 900, 2) {
                self.gift_reward_gate.reset();
                self.gift_empty_gate.reset();
                self.gift_accept_taps = 0;
                let logs = vec![Self::log("Gift Box", "giftbox-reward-box",
                    format!("ronde={} tutup-lalu-cek-ulang", self.gift_single_rounds),
                    evidence)];
                if let Some(c) = close_u {
                    let mut out = self.tap(Point::new(c.center_x, c.center_y), "Gift Box",
                        "Dialog sesudah ACCEPT ditutup, cek ulang isi Gift Box", logs);
                    if let EngineAction::Tap { wait_ms, .. } = &mut out.action {
                        *wait_ms = 900;
                    }
                    return out;
                }
                return self.wait("Gift Box", "Cek ulang isi Gift Box");
            }
            return self.wait("Gift Box", "Menunggu dialog reward Gift Box");
        }
        let icon_settled = self.gift_opened_ms
            .map(|at| now_ms.saturating_sub(at) >= ICON_RETAP_MS)
            .unwrap_or(true);
        if !gift_open && self.gift_accept_taps == 0 && !self.gift_confirmed_ok {
            // Popup menghalangi: X dulu, lalu popup yang hanya punya
            // OK (hanya bila ikon Gift Box tidak merespons). Gift Box
            // dibuka ulang dari ikon yang terbukti di bawah, tidak
            // pernah dari koordinat selama tertutup.
            if let Some(c) = close_u {
                if !self.unproven_gate.observe(true, now_ms, 1_200, 2) {
                    return self.wait("Gift Box", "Menunggu isi Gift Box tampil");
                }
                return self.close_late_popup(now_ms, c, "Gift Box",
                    "popup-sesudah-lobby", "GIFTBOX_POPUP_BLOCKED", evidence);
            }
            self.unproven_gate.reset();
            if let Some(out) = self.close_late_ok(now_ms, frame,
                ok_u.filter(|_| icon_settled), "Gift Box",
                "popup-sesudah-lobby", "GIFTBOX_POPUP_BLOCKED") {
                return out;
            }
        }
        let (mut lobby_visible, mut icon) = (false, None);
        if !gift_open && close_u.is_none() {
            // Ikon Gift Box bisa di bawah threshold (badge NEW):
            // titik lobby terakhir dipakai hanya bila >=2 ikon lobby
            // lain terbukti.
            icon = HOME_GIFTBOX.usable(frame)
                .map(|m| (Point::new(m.center_x, m.center_y), format!("home_giftbox:{:.3}", m.score)));
            if icon.is_none() {
                let (proven, lobby_ev) = Self::lobby_proven(frame);
                if proven {
                    icon = Some((self.lobby_gift_point, lobby_ev));
                }
            }
            lobby_visible = icon.is_some()
                || HOME_SHOP.usable(frame).is_some()
                || HOME_7D.usable(frame).is_some()
                || HOME_GACHA.usable(frame).is_some();
            if !lobby_visible {
                if let Some(out) = self.outside_lobby(now_ms, frame, "Gift Box") {
                    return out;
                }
            }
        }
        if self.gift_confirmed_ok {
            // Layar tanpa bukti sesudah OK bisa cuma transisi: bukan
            // bukti claim berhasil. Panel yang kembali dinilai di
            // atas; 3 dtk tanpa panel = panel memang sudah tertutup.
            if !self.gift_unknown_gate.observe(true, now_ms, 3_000, 3) {
                return self.wait("Gift Box", "Menunggu layar sesudah OK");
            }
            let logs = vec![Self::log("Gift Box", "giftbox-selesai",
                "outcome=claimed".into(), evidence)];
            return self.gift_done("claimed", logs);
        }
        // Lobby terbukti tapi Gift Box belum terbuka (tap tidak
        // ditangkap game, popup baru ditutup, atau sesudah Back):
        // buka lagi, maks 3 tap dengan jeda supaya tidak habis
        // selagi game masih memuat.
        if !gift_open && self.gift_accept_taps == 0 {
            if let Some((point, icon_ev)) = icon {
                if self.gift_open_taps < 3 && icon_settled {
                    self.gift_open_taps += 1;
                    self.gift_opened_ms = Some(now_ms);
                    self.stray_gate.reset();
                    return self.tap(point,
                        "Gift Box", "Membuka Gift Box dari lobby", vec![
                            Self::log("Gift Box", "giftbox-buka",
                                format!("tap={}", self.gift_open_taps), icon_ev)]);
                }
            } else if !lobby_visible {
                if let Some(out) = self.stray_back(now_ms, "Gift Box",
                    "sesudah tap Gift Box panel/lobby tidak terbukti") {
                    return out;
                }
            }
        }
        self.wait("Gift Box", "Menunggu Gift Box terbuka")
    }
}

fn fmt_score(m: Option<Match>) -> String {
    m.map(|m| format!("{:.3}", m.score)).unwrap_or_else(|| "-".into())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn blank() -> RgbFrame {
        RgbFrame::new(2340, 1080, vec![24u8; 2340 * 1080 * 3]).unwrap()
    }
    fn paste(frame: &mut RgbFrame, spec: TemplateSpec, cx: u32, cy: u32) {
        // Rekonstruksi RGB dari gray template, lalu frame baru supaya
        // cache gray ikut segar.
        let mut rgb = frame.rgb.clone();
        let ox = cx - spec.width / 2;
        let oy = cy - spec.height / 2;
        for y in 0..spec.height {
            for x in 0..spec.width {
                let v = spec.gray[(y * spec.width + x) as usize];
                let i = (((oy + y) as usize) * 2340 + (ox + x) as usize) * 3;
                rgb[i] = v;
                rgb[i + 1] = v;
                rgb[i + 2] = v;
            }
        }
        *frame = RgbFrame::new(2340, 1080, rgb).unwrap();
    }
    fn engine() -> NewEngine {
        NewEngine::new(NewConfig {
            checked_accounts: vec!["Uji".into()],
            ..Default::default()
        })
    }

    #[test]
    fn replay_new_lobby_7d_claimed_giftbox_empty() {
        let mut e = engine();
        // Lobby langsung: gift + 7d terlihat.
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        paste(&mut f, HOME_7D, 2180, 500);
        let out = e.poll(0, &f);
        assert_eq!(out.stage, "Popup");
        let out = e.poll(400, &f);
        assert_eq!(out.stage, "7D", "{out:?}");
        // Buka 7D.
        let out = e.poll(800, &f);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        // Panel terbuka: X ada, tidak ada tiket biru/GET.
        let mut panel = blank();
        paste(&mut panel, TUTUP_POPUP, 1964, 76);
        paste(&mut panel, NEW_PLAYERS_GLOW, 1510, 876);
        let out = e.poll(1200, &panel);
        assert_eq!(out.stage, "7D");
        // Fade-in: poll cepat belum boleh vonis sudah claim.
        let out = e.poll(1440, &panel);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
        let out = e.poll(2400, &panel);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "tiket-sudah-di-claim"));
        // Kembali lobby -> Gift Box dibuka.
        let out = e.poll(2800, &f);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        // Gift Box kosong: header saja, 2 poll lalu selesai.
        let mut gift = blank();
        paste(&mut gift, GIFTBOX_HEADER, 750, 150);
        paste(&mut gift, TUTUP_POPUP, 1964, 76);
        e.poll(3200, &gift);
        let out = e.poll(3440, &gift);
        assert!(matches!(out.action, EngineAction::Wait { .. }),
            "Gift Box kosong belum stabil: {out:?}");
        let out = e.poll(4400, &gift);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        assert_eq!(e.phase, Phase::GiftExit);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-kosong-sudah-claim"));
        // Sesudah claim: lobby terbukti dulu, lalu menu gacha.
        let mut lobby = blank();
        paste(&mut lobby, HOME_GACHA, 1573, 306);
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        e.poll(4500, &lobby);
        let out = e.poll(5100, &lobby);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "kembali-lobby-terbukti"), "{out:?}");
        let out = e.poll(5150, &lobby);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "buka-menu-gacha"));
        let mut gacha = blank();
        paste(&mut gacha, GACHA_HEADER, 329, 72);
        let out = e.poll(5200, &gacha);
        assert!(matches!(out.action, EngineAction::CaptureStats { .. }), "{out:?}");
        let out = e.poll(5600, &gacha);
        assert!(matches!(out.action, EngineAction::Back { .. }), "{out:?}");
        assert_eq!(out.terminal_outcome, Some("empty"));
        assert!(out.stats.is_empty(), "frame sintetis tanpa angka, kosong jujur");
    }

    #[test]
    fn popup_sale_loading_satu_menit_sesudah_x_tidak_mati() {
        // Laporan HP 2026-12-21: popup Sale ditutup, lalu loading
        // ~1 menit tanpa popup/lobby. Bot dulu mati
        // POPUP_DISMISS_TIMEOUT 60 dtk sesudah clear.
        let mut e = engine();
        let mut popup = blank();
        paste(&mut popup, TUTUP_POPUP, 1964, 76);
        e.poll(0, &popup);
        let out = e.poll(400, &popup);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        let loading = blank();
        let mut t = 1_500;
        while t <= 110_000 {
            let out = e.poll(t, &loading);
            assert!(out.terminal_outcome.is_none()
                && !matches!(out.action, EngineAction::Fail { .. }),
                "tidak boleh mati saat loading t={t}: {out:?}");
            t += 1_000;
        }
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_7D, 2180, 500);
        let mut stage = String::new();
        for t in [111_000, 112_000, 113_000] {
            stage = e.poll(t, &lobby).stage.to_string();
        }
        assert_eq!(stage, "7D");
    }

    #[test]
    fn dont_show_klik_sekali_terverifikasi_lalu_x_dan_lanjut() {
        // Replay bug HP 2026-12-15: don't-show diklik 2x sampai
        // centang mati, lalu X, run gagal sebelum menu gacha.
        let mut e = engine();
        let mut popup = blank();
        paste(&mut popup, TUTUP_POPUP, 1964, 76);
        paste(&mut popup, CHK_DONT_SHOW, 700, 960);
        e.poll(0, &popup); // enter -> popup
        let out = e.poll(400, &popup);
        let EngineAction::Tap { point, .. } = out.action else {
            panic!("klik don't-show pertama: {out:?}");
        };
        assert!(out.logs.iter().any(|l| l.action == "centang-dont-show"));
        // Frame basi selama settle: tidak ada klik kedua, X belum.
        for t in [800, 1200] {
            let out = e.poll(t, &popup);
            assert!(matches!(out.action, EngineAction::Wait { .. }),
                "frame basi tidak boleh klik lagi t={t}: {out:?}");
        }
        // Frame baru: kotak centang berubah (tanda centang terang).
        let mut checked = popup.clone();
        let mut rgb = checked.rgb.clone();
        for y in point.y - 20..point.y + 20 {
            for x in point.x - 20..point.x + 20 {
                let i = ((y as usize) * 2340 + x as usize) * 3;
                rgb[i] = 240; rgb[i + 1] = 240; rgb[i + 2] = 240;
            }
        }
        checked = RgbFrame::new(2340, 1080, rgb).unwrap();
        let out = e.poll(1600, &checked);
        assert!(matches!(out.action, EngineAction::Tap { point: p, .. }
            if p.x == 1964 && p.y == 76), "X sesudah terverifikasi: {out:?}");
        assert!(out.logs.iter()
            .any(|l| l.action == "dont-show-tercentang-terverifikasi"));
        // Popup hilang, lobby terbukti: run lanjut, tidak gagal.
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_7D, 2180, 500);
        // Popup hilang harus stabil >=900 ms sebelum guard lepas.
        let out = e.poll(2000, &lobby);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
        let out = e.poll(2900, &lobby);
        assert_eq!(out.stage, "7D", "{out:?}");
        assert!(out.logs.iter()
            .any(|l| l.action == "popup-terverifikasi-hilang"));
    }

    #[test]
    fn dont_show_belum_tercentang_retry_sesudah_dua_observasi_segar() {
        let mut e = engine();
        let mut popup = blank();
        paste(&mut popup, TUTUP_POPUP, 1964, 76);
        paste(&mut popup, CHK_DONT_SHOW, 700, 960);
        e.poll(0, &popup);
        let out = e.poll(400, &popup);
        assert!(matches!(out.action, EngineAction::Tap { .. }));
        // Settle lewat, kotak tidak berubah: observasi segar 1.
        let out = e.poll(1400, &popup);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
        // Observasi segar 2: baru boleh klik ulang (maks 2).
        let out = e.poll(1800, &popup);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "centang-dont-show-ulang"));
    }

    #[test]
    fn loading_lama_melewati_budget_lama_lalu_lobby_lanjut() {
        // Laporan James 2026-12-15: loading lama masuk lobby, bot mati.
        // Budget lama: boot 90 dtk, idle lobby 75 dtk.
        let mut e = engine();
        let mut loading = blank();
        paste(&mut loading, LOADING_USER, 1207, 926);
        e.poll(0, &loading);
        let mut heartbeat = false;
        for i in 1..40u64 {
            let out = e.poll(i * 10_000, &loading);
            assert!(!matches!(out.action, EngineAction::Fail { .. }),
                "loading terbukti tidak boleh gagal di {} dtk: {out:?}", i * 10);
            heartbeat |= out.logs.iter().any(|l| l.action == "loading-masuk-lobby");
        }
        assert!(heartbeat, "heartbeat loading tercatat");
        // Lobby akhirnya muncul sesudah 400 dtk loading: lanjut 7D.
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_7D, 2180, 500);
        e.poll(410_000, &lobby);
        let out = e.poll(410_400, &lobby);
        assert_eq!(out.stage, "7D", "{out:?}");
    }

    #[test]
    fn loading_tanpa_akhir_berhenti_dengan_kode_jelas() {
        let mut e = engine();
        let f = blank();
        e.poll(0, &f);
        let out = e.poll(301_000, &f);
        assert!(matches!(out.action,
            EngineAction::Fail { code: "GAME_BOOT_TIMEOUT" }), "{out:?}");
    }

    #[test]
    fn stats_gagal_tidak_menggagalkan_akun() {
        let mut e = engine();
        e.config.claim_7d = false;
        e.config.claim_gift_box = false;
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &lobby);
        let out = e.poll(400, &lobby);
        assert_eq!(out.stage, "Catat", "{out:?}");
        // Lobby tanpa ikon gacha: timeout Catat 45 dtk (bukan
        // 117 dtk seperti log HP), screenshot angka dicatut,
        // lalu akun selesai tanpa gagal.
        let out = e.poll(400 + 46_000, &lobby);
        assert!(matches!(out.action, EngineAction::CaptureStats { .. }), "{out:?}");
        let out = e.poll(400 + 46_400, &lobby);
        assert!(matches!(out.action, EngineAction::Done { .. }), "{out:?}");
        assert_eq!(out.terminal_outcome, Some("giftbox-dilewati"));
    }

    #[test]
    fn replay_log_hp_giftbox_terbuka_tapi_header_tertutup_overlay() {
        // Log HP 2026-12-15: Gift Box 0/200 terbuka, header tertutup
        // overlay skor 0,37, Accept All tidak ada -> dulu vonis
        // GIFTBOX_POPUP_BLOCKED. Tab kanan membuktikan panel terbuka
        // dan kosong = sudah claim, selesai sekali.
        let mut e = engine();
        e.config.claim_7d = false;
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &lobby);
        let out = e.poll(400, &lobby);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        let mut gift = blank();
        paste(&mut gift, GIFT_FRIENDSHIP_TAB, 1630, 135);
        paste(&mut gift, TUTUP_POPUP, 1853, 73);
        e.poll(800, &gift);
        let out = e.poll(1040, &gift);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
        let out = e.poll(2000, &gift);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        assert_eq!(e.phase, Phase::GiftExit);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-kosong-sudah-claim"));
    }

    #[test]
    fn replay_log_hp_giftbox_satu_accept_diklaim() {
        // Isi 1/200: tidak ada Accept All, ada ACCEPT satuan hijau
        // terukur 1,000. Dulu tidak pernah ditekan karena header
        // tertutup overlay.
        let mut e = engine();
        e.config.claim_7d = false;
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &lobby);
        e.poll(400, &lobby);
        let mut gift = blank();
        paste(&mut gift, GIFT_FRIENDSHIP_TAB, 1630, 135);
        paste(&mut gift, BTN_ACCEPT, 1711, 512);
        paste(&mut gift, TUTUP_POPUP, 1853, 73);
        let out = e.poll(800, &gift);
        assert!(matches!(out.action, EngineAction::Tap { point, .. }
            if point.x == 1711 && point.y == 512), "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "giftbox-accept-satuan"));
    }

    #[test]
    fn replay_log_hp_7d_semua_sudah_claim_header_membuktikan_panel() {
        // Panel NEW PLAYERS Day 7, semua attendance centang, glow
        // 0,647 di bawah threshold. Header PLAYERS membuktikan
        // panel, tidak ada tiket biru/GET = sudah claim.
        let mut e = engine();
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_7D, 2198, 475);
        e.poll(0, &lobby);
        e.poll(400, &lobby);
        let out = e.poll(800, &lobby);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        let mut panel = blank();
        paste(&mut panel, NEW_PLAYERS_HEADER, 1360, 107);
        paste(&mut panel, TUTUP_POPUP, 1927, 78);
        e.poll(1200, &panel);
        let out = e.poll(2400, &panel);
        assert!(out.logs.iter().any(|l| l.action == "tiket-sudah-di-claim"),
            "{out:?}");
        // Kembali lobby -> Gift Box, bukan SEVEN_DAY_UNVERIFIED.
        let out = e.poll(2800, &lobby);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
    }

    #[test]
    fn antrean_popup_panjang_tidak_kehabisan_budget() {
        // Log HP: POPUP_DISMISS_TIMEOUT di tengah antrean popup.
        // Tiap popup yang ditutup memperpanjang budget sampai
        // batas total 300 dtk.
        let mut e = engine();
        let mut popup = blank();
        paste(&mut popup, TUTUP_POPUP, 1963, 76);
        e.poll(0, &popup);
        // Tutup popup berulang dengan banner berubah tiap siklus
        // (isi tengah diganti) selama 200 dtk: tidak boleh timeout
        // di 120 dtk.
        let mut t = 400u64;
        for cycle in 0..25u8 {
            let mut f = popup.clone();
            let mut rgb = f.rgb.clone();
            for y in 300..700usize {
                for x in 700..1700usize {
                    let i = (y * 2340 + x) * 3;
                    rgb[i] = cycle.wrapping_mul(37);
                    rgb[i + 1] = cycle.wrapping_mul(91);
                    rgb[i + 2] = cycle.wrapping_mul(53);
                }
            }
            f = RgbFrame::new(2340, 1080, rgb).unwrap();
            let out = e.poll(t, &f);
            assert!(!matches!(out.action, EngineAction::Fail { .. }),
                "antrean popup gagal di siklus {cycle} t={t}: {out:?}");
            t += 8_000;
        }
        assert!(t > 120_000);
    }

    #[test]
    fn popup_close_capped_and_lobby_gate() {
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, TUTUP_POPUP, 1964, 76);
        e.poll(0, &f); // enter -> popup
        let mut last = e.poll(400, &f);
        // Cooldown tutup popup 900 ms: poll rapat tidak membakar
        // jatah tutup; kegagalan hanya sesudah 3 tap berjarak.
        for i in 1..8 {
            last = e.poll(400 + i * 1_000, &f);
            if matches!(last.action, EngineAction::Fail { .. }) {
                break;
            }
        }
        assert!(matches!(last.action,
            EngineAction::Fail { code: "POPUP_CLOSE_FAILED" }), "{last:?}");
    }

    #[test]
    fn replay_dialog_keluar_game_cancel_bukan_ok() {
        // Log HP Brown-1 2026-12-20: dialog end game, OK hijau
        // ditekan sebagai popup_ok sampai POPUP_CLOSE_FAILED.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, END_GAME_TEXT, 1170, 460);
        paste(&mut f, END_GAME_CANCEL, 1100, 725);
        paste(&mut f, POPUP_OK, 1330, 725);
        let out = e.poll(0, &f);
        let EngineAction::Tap { point, .. } = out.action else {
            panic!("CANCEL harus ditekan: {out:?}");
        };
        assert!(point.x < 1250, "tap harus CANCEL kiri, bukan OK: {point:?}");
        assert!(out.logs.iter().any(|l| l.action == "dialog-keluar-game-cancel"));
        // Poll rapat berikutnya: tunggu verifikasi, bukan tap lagi.
        let out = e.poll(200, &f);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
    }

    #[test]
    fn replay_guest_login_cooldown_tidak_stuck_cepat() {
        // Log HP Anya-Qinshi-2: guest ditekan 6x dalam 2 dtk.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, LOGIN_GUEST, 1170, 960);
        let out = e.poll(0, &f);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        for t in [200, 600, 1_000] {
            let out = e.poll(t, &f);
            assert!(matches!(out.action, EngineAction::Wait { .. }),
                "cooldown guest t={t}: {out:?}");
        }
        let out = e.poll(1_600, &f);
        let EngineAction::Tap { point, .. } = out.action else {
            panic!("tap kedua sesudah cooldown: {out:?}");
        };
        assert_eq!((point.x, point.y), (1170, 975), "titik alternatif");
    }

    /// Popup dengan isi banner berbeda per `i` (bucket gray berbeda
    /// untuk `i` berurutan) di posisi X yang sama.
    fn banner(i: u32) -> RgbFrame {
        let mut f = blank();
        paste(&mut f, TUTUP_POPUP, 1964, 76);
        let v = (((i * 3 + 1) % 7) * 32 + 16) as u8;
        let mut rgb = f.rgb.clone();
        for y in 300..700usize {
            for x in 700..1700usize {
                let k = (y * 2340 + x) * 3;
                rgb[k] = v;
                rgb[k + 1] = v;
                rgb[k + 2] = v;
            }
        }
        RgbFrame::new(2340, 1080, rgb).unwrap()
    }

    #[test]
    fn replay_antrean_popup_cepat_tidak_popup_close_failed() {
        // Log HP 2026-12-20 (sebelum 1.0.11): akun baru antrean
        // 20+ popup di posisi X yang sama, popup berikutnya muncul
        // ±1 dtk sesudah X. Batas tutup hanya reset bila jeda
        // >=1500 ms, jadi popup ke-4 divonis "popup yang sama"
        // dan run mati POPUP_CLOSE_FAILED padahal tiap X berhasil.
        let mut e = engine();
        e.poll(0, &banner(0)); // enter -> popup
        let mut t = 400u64;
        for i in 0..20u32 {
            let f = banner(i);
            let mut tapped = false;
            for _ in 0..6 {
                let out = e.poll(t, &f);
                assert!(!matches!(out.action, EngineAction::Fail { .. }),
                    "popup ke-{} t={t}: {out:?}", i + 1);
                if matches!(out.action, EngineAction::Tap { .. }) {
                    tapped = true;
                    break;
                }
                t += 150;
            }
            assert!(tapped, "popup ke-{} tidak pernah ditutup", i + 1);
            t += 1_000;
        }
    }

    #[test]
    fn replay_antrean_popup_mirip_hilang_sebentar_bukan_popup_sama() {
        // Popup antrean dengan isi tengah mirip (hash sama) tetap
        // popup baru bila layar sempat bersih di antaranya.
        let mut e = engine();
        let f = banner(1);
        e.poll(0, &f);
        let mut t = 400u64;
        for i in 0..8 {
            let out = e.poll(t, &f);
            assert!(matches!(out.action, EngineAction::Tap { .. }),
                "popup ke-{} harus ditutup t={t}: {out:?}", i + 1);
            let out = e.poll(t + 500, &blank());
            assert!(!matches!(out.action, EngineAction::Fail { .. }), "{out:?}");
            t += 1_000;
        }
    }

    #[test]
    fn replay_guest_login_lambat_tidak_stuck_dalam_30_detik() {
        // Log HP 2026-12-20 (sebelum 1.0.11): sesudah Guest Login
        // server lambat, tombol masih terlihat di balik spinner.
        // Tap tiap 1,5 dtk maks 8 = vonis GUEST_LOGIN_STUCK dalam
        // ±12 dtk. Sekarang jeda tap bertambah; 30 dtk login lambat
        // bukan stuck, tapi layar yang benar-benar macet tetap
        // berhenti dengan kode jelas.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, LOGIN_GUEST, 1170, 960);
        let mut taps = 0;
        let mut t = 0u64;
        while t <= 30_000 {
            let out = e.poll(t, &f);
            assert!(!matches!(out.action, EngineAction::Fail { .. }),
                "login lambat t={t} bukan stuck: {out:?}");
            if matches!(out.action, EngineAction::Tap { .. }) {
                taps += 1;
            }
            t += 500;
        }
        assert!(taps <= 7, "tap guest terlalu rapat: {taps}");
        let mut stuck = None;
        while t <= 120_000 {
            let out = e.poll(t, &f);
            if let EngineAction::Fail { code } = out.action {
                stuck = Some(code);
                break;
            }
            t += 500;
        }
        assert_eq!(stuck, Some("GUEST_LOGIN_STUCK"), "macet sungguhan tetap divonis");
    }

    #[test]
    fn guest_login_progres_ke_confirm_tidak_menghabiskan_jatah() {
        // Guest Login -> dialog konfirmasi -> kembali layar login
        // (mis. server menolak sekali) adalah progres, bukan stuck.
        let mut e = engine();
        let mut login = blank();
        paste(&mut login, LOGIN_GUEST, 1170, 960);
        let mut confirm = blank();
        paste(&mut confirm, GUEST_CONFIRM, 1208, 654);
        let mut t = 0u64;
        for round in 0..4 {
            for f in [&login, &confirm] {
                let mut tapped = false;
                for _ in 0..30 {
                    let out = e.poll(t, f);
                    t += 500;
                    assert!(!matches!(out.action, EngineAction::Fail { .. }),
                        "putaran {round} t={t}: {out:?}");
                    if matches!(out.action, EngineAction::Tap { .. }) {
                        tapped = true;
                        break;
                    }
                }
                assert!(tapped, "putaran {round} tidak tap");
            }
        }
    }

    #[test]
    fn replay_popup_antrean_tidak_dipotong_lobby() {
        // Popup masih tampil walau ikon lobby terlihat di belakang:
        // tidak boleh vonis selesai/ganti akun sebelum popup habis.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        paste(&mut f, HOME_7D, 2180, 500);
        paste(&mut f, TUTUP_POPUP, 1964, 76);
        e.poll(0, &f);
        let out = e.poll(400, &f);
        assert_eq!(out.stage, "Popup", "{out:?}");
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
    }

    #[test]
    fn replay_giftbox_congratulations_ditutup_lanjut() {
        let mut e = engine();
        e.config.claim_7d = false;
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &lobby);
        e.poll(400, &lobby);
        let mut f = blank();
        paste(&mut f, TITLE_YOU_GOT_REWARDS, 1170, 300);
        paste(&mut f, POPUP_OK_REWARDS, 1207, 818);
        let out = e.poll(800, &f);
        let EngineAction::Tap { point, .. } = out.action else {
            panic!("OK Congratulations harus ditekan: {out:?}");
        };
        assert!((point.x as i32 - 1207).abs() <= 30, "{point:?}");
        assert!(out.logs.iter()
            .any(|l| l.action == "giftbox-congratulations-ok"));
    }

    #[test]
    fn stamp_attendance_dihitung_dari_cut_pack() {
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, BANNER_ATTENDANCE_EVENT, 1170, 110);
        paste(&mut f, TUTUP_POPUP, 1964, 76);
        for (x, y) in [(700, 450), (1000, 450), (1300, 450)] {
            paste(&mut f, STAMP_REWARD_EARNED, x, y);
        }
        e.poll(0, &f);
        let out = e.poll(400, &f);
        assert_eq!(out.stats.stamp, Some(3), "{out:?}");
    }

    #[test]
    fn seven_day_unreadable_never_skips_to_giftbox() {
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        // Tanpa home_7d: lobby lalu 7D tidak ditemukan, bukan Gift Box.
        e.poll(0, &f);
        let out = e.poll(400, &f);
        assert_eq!(out.stage, "7D");
        let mut last = out;
        for i in 1..40 {
            last = e.poll(400 + i * 400, &f);
            if matches!(last.action, EngineAction::Fail { .. }) {
                break;
            }
        }
        assert!(matches!(last.action,
            EngineAction::Fail { code: "SEVEN_DAY_NOT_FOUND" }), "{last:?}");
    }

    #[test]
    fn giftbox_leftover_is_manual_terminal() {
        let mut e = engine();
        e.config.claim_7d = false;
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &f);
        let out = e.poll(400, &f);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        // Accept All aktif (template asli vivid) + header.
        let mut gift = blank();
        paste(&mut gift, GIFTBOX_HEADER, 750, 150);
        paste(&mut gift, GIFTBOX_ACCEPT_ALL, 1650, 900);
        paste(&mut gift, TUTUP_POPUP, 1964, 76);
        // Frame asli berwarna: tombol aktif vivid, bukan abu template.
        {
            let mut rgb = gift.rgb.clone();
            for y in 857..944usize {
                for x in 1496..1804usize {
                    let i = (y * 2340 + x) * 3;
                    rgb[i] = rgb[i] / 3;
                    rgb[i + 2] = rgb[i + 2] / 3;
                }
            }
            gift = RgbFrame::new(2340, 1080, rgb).unwrap();
        }
        let out = e.poll(800, &gift);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-accept-all"), "{out:?}");
        // Dialog OK.
        let mut dialog = gift.clone();
        paste(&mut dialog, POPUP_OK, 1210, 814);
        let out = e.poll(1200, &dialog);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-accept-ok"), "{out:?}");
        // Sisa masih aktif 2 poll -> claim manual terminal.
        e.poll(1600, &gift);
        let out = e.poll(2500, &gift);
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        assert_eq!(e.phase, Phase::GiftExit);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-sisa-claim-manual"));
    }
    /// Gift Box terbuka sesudah Accept All + OK (log HP 2026-12-21):
    /// Accept All vivid, opsional FREE iklan / ACCEPT biasa.
    fn gift_after_ok(e: &mut NewEngine, free: bool, regular: bool) -> RgbFrame {
        e.config.claim_7d = false;
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &f);
        e.poll(400, &f);
        let mut gift = blank();
        paste(&mut gift, GIFTBOX_HEADER, 750, 150);
        paste(&mut gift, GIFTBOX_ACCEPT_ALL, 1650, 900);
        paste(&mut gift, TUTUP_POPUP, 1964, 76);
        if free {
            paste(&mut gift, GIFTBOX_FREE_ADS, 1730, 340);
        }
        if regular {
            paste(&mut gift, BTN_ACCEPT, 1711, 560);
        }
        let mut rgb = gift.rgb.clone();
        for y in 857..944usize {
            for x in 1496..1804usize {
                let i = (y * 2340 + x) * 3;
                rgb[i] = rgb[i] / 3;
                rgb[i + 2] = rgb[i + 2] / 3;
            }
        }
        let gift = RgbFrame::new(2340, 1080, rgb).unwrap();
        let out = e.poll(800, &gift);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-accept-all"), "{out:?}");
        let mut dialog = gift.clone();
        paste(&mut dialog, POPUP_OK, 1210, 814);
        let out = e.poll(1200, &dialog);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-accept-ok"), "{out:?}");
        gift
    }

    #[test]
    fn giftbox_sisa_hanya_free_iklan_dihitung_selesai() {
        let mut e = engine();
        let gift = gift_after_ok(&mut e, true, false);
        let mut done = None;
        for i in 0..6u64 {
            let out = e.poll(1600 + i * 450, &gift);
            assert!(!out.logs.iter().any(|l| l.action == "giftbox-sisa-claim-manual"),
                "FREE iklan saja bukan sisa manual: {out:?}");
            if out.logs.iter().any(|l| l.action == "giftbox-selesai") {
                done = Some(out);
                break;
            }
        }
        let out = done.expect("Gift Box harus selesai");
        assert!(out.logs.iter().any(|l| l.result.contains("sisaHanyaFreeIklan=true")), "{out:?}");
        assert_eq!(e.phase, Phase::GiftExit);
        assert_eq!(e.pending_outcome, Some("claimed"));
    }

    #[test]
    fn giftbox_accept_biasa_tersisa_coba_satuan_lalu_manual() {
        let mut e = engine();
        let gift = gift_after_ok(&mut e, true, true);
        let mut singles = 0;
        let mut manual = false;
        for i in 0..20u64 {
            let out = e.poll(1600 + i * 450, &gift);
            if out.logs.iter().any(|l| l.action == "giftbox-accept-satuan-sisa") {
                singles += 1;
                // Tap ACCEPT satuan mendarat di ACCEPT biasa, bukan FREE.
                assert!(matches!(out.action,
                    EngineAction::Tap { point, .. } if point.y > 450), "{out:?}");
            }
            if out.logs.iter().any(|l| l.action == "giftbox-sisa-claim-manual") {
                manual = true;
                break;
            }
            assert!(!out.logs.iter().any(|l| l.action == "giftbox-selesai"), "{out:?}");
        }
        assert_eq!(singles, GIFT_SINGLE_ROUNDS as usize);
        assert!(manual, "item biasa yang tetap ada sesudah jatah = manual");
        assert_eq!(e.pending_outcome, Some("leftover-manual"));
    }

    #[test]
    fn replay_log_hp_guest_login_roi_tidak_terpotong() {
        // Screenshot GAME_BOOT_TIMEOUT: GUEST Login pusat
        // (1132,961), skor penuh 0,802. ROI lama x=1000 memotong
        // kiri template (969) sehingga tidak pernah usable.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, LOGIN_GUEST, 1132, 961);
        let out = e.poll(0, &f);
        assert!(out.logs.iter().any(|l| l.action == "tekan-guest-login"), "{out:?}");
    }

    #[test]
    fn replay_log_hp_7d_tidak_ada_lanjut_giftbox() {
        // Anya Lv 86: lobby bersih (Gift Box + gacha), home_7d tidak ada.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        paste(&mut f, HOME_GACHA, 1573, 306);
        let mut seen = false;
        for i in 0..40u64 {
            let out = e.poll(i * 400, &f);
            assert!(!matches!(out.action, EngineAction::Fail { .. }), "{out:?}");
            if out.logs.iter().any(|l| l.action == "7d-tidak-ada") {
                seen = true;
                assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
                break;
            }
        }
        assert!(seen, "7D tidak ada harus lanjut Gift Box");
        assert_eq!(e.phase, Phase::GiftBox);
    }

    #[test]
    fn replay_log_hp_error_jaringan_tunggu_backoff_terakhir() {
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, ERROR_UNSTABLE_NETWORK, 1200, 450);
        paste(&mut f, ERROR_RETRY, 1250, 750);
        let mut last_retry = 0u64;
        let mut failed = None;
        for i in 0..400u64 {
            let now = i * 500;
            let out = e.poll(now, &f);
            if out.logs.iter().any(|l| l.action == "error-retry") {
                last_retry = now;
            }
            if let EngineAction::Fail { code } = out.action {
                failed = Some((code, now));
                break;
            }
        }
        let (code, at) = failed.expect("harus gagal sesudah retry habis");
        assert_eq!(code, "ERROR_NETWORK");
        assert!(at >= last_retry + 30_000, "backoff terakhir ditunggu: {at} vs {last_retry}");
    }

    #[test]
    fn replay_log_hp_dialog_login_lalu_tap_to_start_ditolak_cepat() {
        let mut e = engine();
        let mut start = blank();
        paste(&mut start, TAP_TO_START, 1131, 1004);
        let out = e.poll(0, &start);
        assert!(out.logs.iter().any(|l| l.action == "tap-to-start"), "{out:?}");
        let mut dialog = blank();
        paste(&mut dialog, POPUP_OK, 1210, 814);
        let mut tapped = false;
        for i in 1..8u64 {
            let out = e.poll(i * 1000, &dialog);
            if matches!(out.action, EngineAction::Tap { .. }) { tapped = true; break; }
        }
        assert!(tapped, "dialog OK ditekan");
        let mut out = e.poll(9_000, &start);
        for i in 1..12u64 {
            if matches!(out.action, EngineAction::Fail { .. }) { break; }
            out = e.poll(9_000 + i * 2000, &start);
        }
        assert!(matches!(out.action,
            EngineAction::Fail { code: "LOGIN_REJECTED" }), "{out:?}");
        assert!(e.tap_start_taps <= 3, "tidak 8 tap sia-sia: {}", e.tap_start_taps);
    }

    #[test]
    fn replay_log_hp_tap_to_start_tidak_loop_50x() {
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, TAP_TO_START, 1131, 1004);
        let mut out = e.poll(0, &f);
        for i in 1..12u64 {
            out = e.poll(i * 2000, &f);
            if matches!(out.action, EngineAction::Fail { .. }) { break; }
        }
        assert!(matches!(out.action,
            EngineAction::Fail { code: "TAP_TO_START_STUCK" }), "{out:?}");
        assert_eq!(e.tap_start_taps, MAX_TAP_START_TAPS);
    }

    #[test]
    fn replay_log_hp_giftbox_material_box_selesai_claimed() {
        let mut e = engine();
        e.config.claim_7d = false;
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &f);
        e.poll(400, &f);
        // ACCEPT satuan ditekan.
        let mut gift = blank();
        paste(&mut gift, GIFT_FRIENDSHIP_TAB, 1554, 135);
        paste(&mut gift, BTN_ACCEPT, 1650, 500);
        paste(&mut gift, TUTUP_POPUP, 1777, 73);
        let out = e.poll(800, &gift);
        assert!(out.logs.iter().any(|l| l.action == "giftbox-accept-satuan"), "{out:?}");
        // Dialog material box: tab + X saja, tanpa ACCEPT/OK.
        let mut box_dialog = blank();
        paste(&mut box_dialog, GIFT_FRIENDSHIP_TAB, 1554, 135);
        paste(&mut box_dialog, TUTUP_POPUP, 1777, 73);
        e.poll(1200, &box_dialog);
        e.poll(1600, &box_dialog);
        let out = e.poll(2100, &box_dialog);
        // Dialog ditutup lalu isi dicek ulang, bukan langsung Catat.
        assert_eq!(out.stage, "Gift Box", "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "giftbox-reward-box"), "{out:?}");
        // Daftar kosong stabil -> claimed -> tutup -> lobby -> Catat.
        let mut empty = blank();
        paste(&mut empty, GIFT_FRIENDSHIP_TAB, 1554, 135);
        paste(&mut empty, TUTUP_POPUP, 1777, 73);
        let mut out = e.poll(2600, &empty);
        for t in [3100, 3600, 4100] {
            if out.stage != "Gift Box" || out.logs.iter().any(|l| l.action == "giftbox-kosong-sudah-claim") { break; }
            out = e.poll(t, &empty);
        }
        assert!(out.logs.iter().any(|l| l.action == "giftbox-kosong-sudah-claim"
            && l.result.contains("claimed")), "{out:?}");
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_SHOP, 1197, 938);
        e.poll(5000, &lobby);
        let out = e.poll(5700, &lobby);
        assert_eq!(out.stage, "Catat", "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "kembali-lobby-terbukti"), "{out:?}");
    }

    /// Laporan HP 2026-12-20: tanpa Accept All, ACCEPT satuan ->
    /// dialog -> item masih ada. Bot tidak boleh ganti tahap; ronde
    /// kedua lalu sisa manual, dan Catat hanya sesudah lobby terbukti.
    #[test]
    fn replay_hp_20des_accept_satuan_item_masih_ada_tidak_lompat() {
        let mut e = engine();
        e.config.claim_7d = false;
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &f);
        e.poll(400, &f);
        let mut gift = blank();
        paste(&mut gift, GIFT_FRIENDSHIP_TAB, 1554, 135);
        paste(&mut gift, BTN_ACCEPT, 1650, 500);
        paste(&mut gift, TUTUP_POPUP, 1777, 73);
        let mut box_dialog = blank();
        paste(&mut box_dialog, GIFT_FRIENDSHIP_TAB, 1554, 135);
        paste(&mut box_dialog, TUTUP_POPUP, 1777, 73);
        let mut t = 800;
        let mut accepts = 0;
        let mut leftover = false;
        for _ in 0..3 {
            let out = e.poll(t, &gift); t += 400;
            if out.logs.iter().any(|l| l.action == "giftbox-accept-satuan") { accepts += 1; }
            if out.logs.iter().any(|l| l.action == "giftbox-sisa-claim-manual") { leftover = true; break; }
            for _ in 0..3 {
                let out = e.poll(t, &box_dialog); t += 500;
                assert_ne!(out.stage, "Catat", "lompat ke Catat dari dialog: {out:?}");
            }
        }
        assert_eq!(accepts, 2);
        assert!(leftover);
        // Sesudah X malah nyasar (layar asing): Back, bukan Catat.
        let shop = blank();
        let mut out = e.poll(t, &shop);
        for _ in 0..4 { t += 400; out = e.poll(t, &shop); if matches!(out.action, EngineAction::Back { .. }) { break; } }
        assert!(matches!(out.action, EngineAction::Back { .. }), "{out:?}");
        assert_eq!(out.stage, "Gift Box");
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_GACHA, 1573, 306);
        e.poll(t + 400, &lobby);
        let out = e.poll(t + 1100, &lobby);
        assert_eq!(out.stage, "Catat", "{out:?}");
        assert!(out.logs.iter().any(|l| l.result.contains("leftover-manual")), "{out:?}");
    }

    #[test]
    fn gift_exit_tidak_pernah_catat_tanpa_lobby() {
        let mut e = engine();
        e.config.claim_7d = false;
        e.pending_outcome = Some("claimed");
        e.enter_gift_exit();
        let shop = blank();
        let mut t = 0;
        let mut backs = 0;
        loop {
            let out = e.poll(t, &shop);
            assert_ne!(out.stage, "Catat", "{out:?}");
            if matches!(out.action, EngineAction::Back { .. }) { backs += 1; }
            if out.terminal_outcome.is_some() || matches!(out.action, EngineAction::Fail { .. }) || t > 60_000 {
                assert!(out.logs.iter().any(|l| l.result.contains("GIFTBOX_EXIT_LOST")
                    || l.evidence.contains("GIFTBOX_EXIT_LOST")) || format!("{out:?}").contains("GIFTBOX_EXIT_LOST"), "{out:?}");
                break;
            }
            t += 400;
        }
        assert_eq!(backs, 3);
    }
    #[test]
    fn replay_nyasar_ke_toko_kembali_back_lalu_lanjut() {
        // Sesudah claim, tap gacha malah masuk toko: layar bukan
        // header gacha dan bukan lobby. Bot Back aman, bukan
        // meneruskan tugas di layar salah, lalu coba lagi dari lobby.
        let mut e = engine();
        e.config.claim_7d = false;
        e.config.claim_gift_box = false;
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_SHOP, 1197, 938);
        paste(&mut lobby, HOME_GACHA, 1573, 306);
        e.poll(0, &lobby);
        let out = e.poll(400, &lobby);
        assert_eq!(out.stage, "Catat", "{out:?}");
        let out = e.poll(800, &lobby);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
        // Layar toko tak dikenal: 4 poll lalu Back + log nyasar.
        let shop = blank();
        let mut out = e.poll(1200, &shop);
        for t in [1600, 2000, 2400] {
            out = e.poll(t, &shop);
        }
        assert!(matches!(out.action, EngineAction::Back { .. }), "{out:?}");
        assert!(out.logs.iter().any(|l| l.action == "layar-nyasar-kembali"), "{out:?}");
        // Kembali lobby: tap gacha lagi sesudah jeda.
        let out = e.poll(11_000, &lobby);
        assert!(matches!(out.action, EngineAction::Tap { .. }), "{out:?}");
    }

    #[test]
    fn login_only_berhenti_di_lobby_tanpa_7d_giftbox() {
        let mut e = NewEngine::new(NewConfig {
            checked_accounts: vec!["Uji".into()],
            login_only: true,
            ..Default::default()
        });
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        paste(&mut lobby, HOME_7D, 1660, 922);
        let mut out = e.poll(0, &lobby);
        let mut t = 0;
        while out.terminal_outcome.is_none() && t < 10_000 {
            t += 400;
            out = e.poll(t, &lobby);
        }
        assert_eq!(out.terminal_outcome, Some("login-only"), "{out:?}");
        assert!(t >= 4_000, "harus menunggu popup susulan, selesai di {t}");
        assert!(matches!(out.action, EngineAction::Done { outcome: "login-only" }), "{out:?}");
        assert!(!out.logs.iter().any(|l| l.stage == "7D" || l.stage == "Gift Box"), "{out:?}");
        // Sesudah selesai tidak ada tap lagi.
        let out = e.poll(t + 400, &lobby);
        assert!(matches!(out.action, EngineAction::Wait { .. }), "{out:?}");
    }

    #[test]
    fn login_only_popup_susulan_ditutup_dulu() {
        let mut e = NewEngine::new(NewConfig {
            checked_accounts: vec!["Uji".into()],
            login_only: true,
            ..Default::default()
        });
        let mut lobby = blank();
        paste(&mut lobby, HOME_GIFTBOX, 1778, 922);
        e.poll(0, &lobby);
        e.poll(400, &lobby);
        e.poll(1200, &lobby);
        // Popup event muncul susulan: bot menutupnya, belum selesai.
        let mut popup = blank();
        paste(&mut popup, TUTUP_POPUP, 1964, 76);
        let mut tapped = false;
        let mut t = 1600;
        for _ in 0..6 {
            let out = e.poll(t, &popup);
            t += 400;
            assert!(out.terminal_outcome.is_none(), "{out:?}");
            if matches!(out.action, EngineAction::Tap { .. }) { tapped = true; break; }
        }
        assert!(tapped, "popup susulan harus ditutup bot");
        let mut out = e.poll(t, &lobby);
        let start = t;
        while out.terminal_outcome.is_none() && t < start + 20_000 {
            t += 400;
            out = e.poll(t, &lobby);
        }
        assert_eq!(out.terminal_outcome, Some("login-only"), "{out:?}");
        assert!(t - start >= 4_000, "jeda bersih dihitung ulang sesudah popup");
    }

    #[test]
    fn titik_shop_dan_attendance_butuh_bukti_panel() {
        assert!(NewEngine::point_in_shop(Point::new(1208, 920)));
        assert!(NewEngine::point_in_shop(Point::new(1197, 938)));
        assert!(!NewEngine::point_in_shop(Point::new(1778, 922)));
        assert!(!NewEngine::point_in_shop(Point::new(1573, 306)));
    }
    #[test]
    fn popup_tutup_ditemukan_walau_ikon_giftbox_terlihat() {
        // Audit 1.0.8: popup menutupi lobby sebagian, ikon Gift
        // Box tetap usable. Fase Popup tetap mencari tutup_popup
        // dan menutupnya, bukan langsung vonis lobby/7D.
        let mut e = engine();
        let mut f = blank();
        paste(&mut f, HOME_GIFTBOX, 1778, 922);
        paste(&mut f, TUTUP_POPUP, 1964, 76);
        e.poll(0, &f); // enter -> popup
        let out = e.poll(400, &f);
        assert!(matches!(out.action, EngineAction::Tap { point, .. }
            if point.x == 1964 && point.y == 76),
            "X popup harus ditekan walau Gift Box terlihat: {out:?}");
        assert!(out.logs.iter().any(|l| l.action == "tutup-popup"));
    }
}
