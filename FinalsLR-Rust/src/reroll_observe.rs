//! Observasi REROLL: satu frame 2340x1080 menjadi
//! [`RerollObservation`] untuk `reroll_engine.rs`.
//!
//! Aturan lubang REGISTRY.md ditegakkan di sini:
//! - Tap tetap hanya dikeluarkan sesudah template buktinya match.
//! - Banner target gacha tidak punya template: pull hanya bila
//!   James mengonfirmasi banner target di Setting REROLL
//!   (`banner_confirmed`) DAN layar gacha terbukti `gacha_header`.
//!   Belum terkonfirmasi = titik pull kosong, bot menunggu/berhenti
//!   aman, tiket/ruby tidak disentuh.
//! - TEAM: tidak ada OCR ringan tanpa ML Kit/OpenCV di shell ini,
//!   jadi kandidat selalu kosong sesudah layar TEAM terbukti
//!   `team_header`. Engine mengubahnya jadi needs-review dan
//!   mengarsip akun; nama Ranger tidak pernah dikarang dan akun
//!   tidak pernah divonis zonk dari OCR kosong.
//! - Download/loading hanya penanda tunggu, tidak ada tap buta.

use crate::cutpack_rules::point_in_free_ads;
use crate::reroll_engine::{RerollObservation, RerollPhase};
use crate::templates::*;
use crate::terms_detector::detect_terms;
use crate::vision::RgbFrame;
use crate::{Point, StableGate};

const POINT_THROTTLE_MS: u64 = 1_200;
/// Batas aman pull rubi per attempt bila tombol tiket tidak pernah
/// terbukti: sesudah ini observasi menyatakan pull habis dan engine
/// cek ulang 7D terbatas, bukan pull tanpa akhir.
const MAX_RUBY_PULLS: u32 = 6;

#[derive(Default)]
struct SevenState {
    opened: bool,
    panel_seen: bool,
    claim_tapped: bool,
    no_claim_gate: StableGate,
    close_ready: bool,
}

#[derive(Default)]
struct GiftState {
    opened: bool,
    empty_gate: StableGate,
    inactive_gate: StableGate,
    accept_tapped: bool,
    close_ready: bool,
}

pub struct RerollObserver {
    banner_confirmed: bool,
    ruby_pulls_done: u32,
    ticket_pulled: bool,
    seven: SevenState,
    gift: GiftState,
    last_point_label: &'static str,
    last_point_ms: u64,
    pub last_evidence: String,
}

impl RerollObserver {
    pub fn new(banner_confirmed: bool) -> Self {
        Self {
            banner_confirmed,
            ruby_pulls_done: 0,
            ticket_pulled: false,
            seven: SevenState::default(),
            gift: GiftState::default(),
            last_point_label: "",
            last_point_ms: 0,
            last_evidence: String::new(),
        }
    }

    /// Attempt baru (reset sesi / launch): state 7D/Gift/pull bersih.
    pub fn note_attempt_reset(&mut self) {
        self.ruby_pulls_done = 0;
        self.ticket_pulled = false;
        self.seven = SevenState::default();
        self.gift = GiftState::default();
        self.last_point_label = "";
        self.last_point_ms = 0;
    }

    /// Cek ulang 7D di tengah attempt (audit 1.0.8): hanya state
    /// 7D/Gift yang bersih. Hitungan pull rubi/tiket TIDAK boleh
    /// ikut tereset, kalau tidak urutan pull mulai lagi dari rubi
    /// tanpa akhir / tiket tidak pernah tercapai.
    pub fn note_recheck_seven_day(&mut self) {
        self.seven = SevenState::default();
        self.gift = GiftState::default();
        self.last_point_label = "";
        self.last_point_ms = 0;
    }

    /// Sinkronkan hitungan pull dari engine sesudah restore/poll
    /// (audit 1.0.8): engine adalah sumber kebenaran anti-loss,
    /// observer tidak mengarang hitungan sendiri sesudah restart.
    pub fn sync_pull_state(&mut self, ruby_pulls: u32, ticket_pulled: bool) {
        self.ruby_pulls_done = ruby_pulls;
        self.ticket_pulled = ticket_pulled;
    }

    pub fn ruby_pulls_done(&self) -> u32 {
        self.ruby_pulls_done
    }

    pub fn note_ruby_pull(&mut self) {
        self.ruby_pulls_done += 1;
    }

    pub fn note_ticket_pull(&mut self) {
        self.ticket_pulled = true;
    }

    fn throttle(&mut self, label: &'static str, point: Point, now_ms: u64) -> Option<Point> {
        if label == self.last_point_label
            && now_ms.saturating_sub(self.last_point_ms) < POINT_THROTTLE_MS
        {
            return None;
        }
        self.last_point_label = label;
        self.last_point_ms = now_ms;
        Some(point)
    }

    fn center(spec: TemplateSpec, frame: &RgbFrame) -> Option<Point> {
        spec.usable(frame).map(|m| Point::new(m.center_x, m.center_y))
    }

    fn lobby_proven(frame: &RgbFrame) -> bool {
        // Urutan murah dan berhenti saat ketemu: deretan tombol
        // bawah (Gift Box/SHOP) adalah bukti lobby terkuat.
        HOME_GIFTBOX.usable(frame).is_some()
            || HOME_SHOP.usable(frame).is_some()
            || HOME_7D.usable(frame).is_some()
            || HOME_GACHA.usable(frame).is_some()
    }

    /// Tap tetap lama di (1208,810/915/920) mendarat di tombol
    /// SHOP lobby (pusat 1197,938) bila layar sudah berpindah:
    /// itu sebab bot kadang masuk toko. Bila deretan tombol lobby
    /// terbukti, tap tetap itu tidak dikeluarkan.
    fn shop_guard(frame: &RgbFrame) -> bool {
        HOME_SHOP.usable(frame).is_some()
    }

    /// Slot attendance biru jenuh = tiket bisa claim (patokan NEW:
    /// terukur +0,25; abu -0,07).
    fn attendance_point(frame: &RgbFrame) -> Option<Point> {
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

    /// Tombol ACCEPT ALL aktif = piksel vivid; abu = kosong/selesai.
    fn accept_active(frame: &RgbFrame) -> bool {
        let Some(m) = GIFTBOX_ACCEPT_ALL.usable(frame) else {
            return false;
        };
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

    /// Ikon tiket biru di tombol pull kiri (ROI geometri lama
    /// 766,862,120,82; min 338 px biru) atau template biaya tiket.
    fn ticket_pull_proven(frame: &RgbFrame) -> bool {
        if GACHA_TICKET_COST.usable(frame).is_some() {
            return true;
        }
        let mut blue = 0u32;
        for y in 862..862 + 82 {
            for x in 766..766 + 120 {
                let (r, g, b) = frame.pixel(x, y);
                if b >= 140 && (b as i32 - r as i32) >= 50 && (b as i32 - g as i32) >= 10 {
                    blue += 1;
                }
            }
        }
        blue >= 338
    }

    fn tutorial_point(&mut self, frame: &RgbFrame, now_ms: u64) -> Option<Point> {
        // Urutan: dialog yang menghalangi dulu, baru skip/panah.
        let fixed: [(TemplateSpec, Point, &'static str); 9] = [
            (IZIN_NOTIFIKASI, Point::new(1207, 772), "izin-notifikasi"),
            (SELECT_LANGUAGE, Point::new(1397, 429), "select-language"),
            (RESTART_CHECK, Point::new(1204, 722), "restart-check"),
            (SKIP_TUTORIAL, Point::new(1356, 722), "skip-tutorial"),
            (SETUP_COMPLETE, Point::new(1208, 723), "setup-complete"),
            (SET_NICKNAME, Point::new(1356, 812), "set-nickname"),
            (NICKNAME_INPUT, Point::new(1210, 816), "nickname-input"),
            (TOUCH_SCREEN, Point::new(1208, 600), "touch-screen"),
            (TOUCH_SCREEN_BAWAH, Point::new(1208, 1035), "touch-screen-bawah"),
        ];
        for (spec, point, label) in fixed {
            if spec.usable(frame).is_some() {
                self.last_evidence = format!("{} terbukti", spec.slug);
                return self.throttle(label, point, now_ms);
            }
        }
        if let Some(m) = TUTORIAL_ARROW.usable(frame) {
            self.last_evidence = format!("tutorial_arrow:{:.3}", m.score);
            let point = Point::new(m.center_x, (m.center_y + 338).min(1040));
            return self.throttle("tutorial-arrow", point, now_ms);
        }
        if let Some(m) = ARROW_UP.usable(frame) {
            self.last_evidence = format!("arrow_up:{:.3}", m.score);
            let point = Point::new(m.center_x, m.center_y.saturating_sub(338).max(40));
            return self.throttle("arrow-up", point, now_ms);
        }
        None
    }

    fn stage_point(&mut self, frame: &RgbFrame, now_ms: u64) -> Option<Point> {
        let fixed: [(TemplateSpec, Point, &'static str); 2] = [
            (CLEAR_BONUS, Point::new(1208, 920), "clear-bonus"),
            (LEVEL_UP, Point::new(1208, 915), "level-up"),
        ];
        for (spec, point, label) in fixed {
            if spec.usable(frame).is_some() {
                if Self::shop_guard(frame) {
                    self.last_evidence =
                        "layar lobby terbukti, tap tetap dekat SHOP ditahan".into();
                    return None;
                }
                self.last_evidence = format!("{} terbukti", spec.slug);
                return self.throttle(label, point, now_ms);
            }
        }
        for (spec, label) in [
            (BATTLE_SKIP, "battle-skip"),
            (ITEM_FREE, "item-free"),
            (STAGE_START, "stage-start"),
            (STAGE_SATU, "stage-satu"),
        ] {
            if let Some(point) = Self::center(spec, frame) {
                self.last_evidence = format!("{} terbukti", spec.slug);
                return self.throttle(label, point, now_ms);
            }
        }
        None
    }

    fn seven_observation(
        &mut self,
        frame: &RgbFrame,
        now_ms: u64,
        obs: &mut RerollObservation,
    ) {
        let lobby = Self::lobby_proven(frame);
        let close = Self::center(TUTUP_POPUP, frame);
        if REWARDS_OBTAINED.usable(frame).is_some() {
            self.seven.claim_tapped = true;
            self.seven.panel_seen = true;
            self.last_evidence = "rewards_obtained terbukti".into();
            obs.seven_day_point = self.throttle("7d-rewards-ok", Point::new(1210, 814), now_ms);
            return;
        }
        if let Some(close_point) = close {
            if let Some(point) = Self::attendance_point(frame) {
                self.seven.panel_seen = true;
                self.seven.claim_tapped = true;
                self.last_evidence = "attendance biru terbukti".into();
                obs.seven_day_point = self.throttle("7d-attendance", point, now_ms);
                return;
            }
            if NEW_PLAYERS_GLOW.usable(frame).is_some() && !self.seven.claim_tapped {
                self.seven.panel_seen = true;
                // Sudah-claim stabil >=1200 ms (audit 1.0.8).
                if self.seven.no_claim_gate.observe(true, now_ms, 1_200, 2) {
                    self.seven.close_ready = true;
                    self.last_evidence = "panel 7D tanpa claim terbukti".into();
                    obs.seven_day_point = self.throttle("7d-tutup", close_point, now_ms);
                }
                return;
            }
            if self.seven.claim_tapped || self.seven.close_ready {
                self.seven.close_ready = true;
                obs.seven_day_point = self.throttle("7d-tutup", close_point, now_ms);
                return;
            }
            // X tanpa bukti panel: jangan vonis, tunggu bukti lain.
            return;
        }
        if lobby && (self.seven.close_ready || self.seven.claim_tapped) {
            obs.seven_day_verified = true;
            self.last_evidence = "7D terverifikasi, kembali lobby".into();
            return;
        }
        if let Some(point) = Self::center(HOME_7D, frame) {
            if !self.seven.panel_seen {
                self.seven.opened = true;
                self.last_evidence = "home_7d terbukti".into();
                obs.seven_day_point = self.throttle("7d-buka", point, now_ms);
            }
        }
    }

    fn gift_observation(
        &mut self,
        frame: &RgbFrame,
        now_ms: u64,
        obs: &mut RerollObservation,
    ) {
        let lobby = Self::lobby_proven(frame);
        let header = GIFTBOX_HEADER.usable(frame).is_some()
            || GIFT_FRIENDSHIP_TAB.usable(frame).is_some()
            || GIFTBOX_COUNTER_EMPTY.usable(frame).is_some();
        let counter_empty = GIFTBOX_COUNTER_EMPTY.usable(frame).is_some();
        let free_ads = GIFTBOX_FREE_ADS.usable(frame);
        if TITLE_YOU_GOT_REWARDS.usable(frame).is_some() {
            self.gift.accept_tapped = true;
            self.last_evidence = "title_you_got_rewards terbukti".into();
            if let Some(point) = Self::center(POPUP_OK_REWARDS, frame)
                .or_else(|| Self::center(POPUP_OK, frame))
            {
                obs.gift_box_point =
                    self.throttle("gift-congratulations-ok", point, now_ms);
            }
            return;
        }
        if REWARDS_OBTAINED.usable(frame).is_some() {
            self.gift.accept_tapped = true;
            self.last_evidence = "rewards_obtained terbukti".into();
            obs.gift_box_point =
                self.throttle("gift-rewards-ok", Point::new(1210, 814), now_ms);
            return;
        }
        if header {
            if GIFTBOX_ACCEPT_ALL.usable(frame).is_some() {
                if Self::accept_active(frame) {
                    self.gift.inactive_gate.reset();
                    self.gift.empty_gate.reset();
                    self.gift.accept_tapped = true;
                    self.last_evidence = "giftbox_accept_all aktif".into();
                    // accept_active sudah memastikan template terbukti; tanpa
                    // titik, tidak ada tap yang dikirim (bukan panic).
                    let Some(point) = Self::center(GIFTBOX_ACCEPT_ALL, frame) else {
                        return;
                    };
                    obs.gift_box_point = self.throttle("gift-accept-all", point, now_ms);
                } else if self.gift.inactive_gate.observe(true, now_ms, 900, 2) {
                    // Kosong stabil = sudah di-claim: tutup sekali,
                    // jangan buka-tutup berulang. Fade-in tombol
                    // aktif tidak divonis kosong (audit 1.0.8).
                    self.gift.close_ready = true;
                    self.last_evidence = "Gift Box kosong terbukti".into();
                    obs.gift_box_point =
                        self.throttle("gift-tutup", Point::new(1846, 108), now_ms);
                } else {
                    self.last_evidence =
                        "Gift Box abu, memastikan kosong stabil".into();
                }
                return;
            }
            if counter_empty && !self.gift.accept_tapped {
                // Cut pack terukur native: 0/200 = kosong sejati.
                if self.gift.empty_gate.observe(true, now_ms, 900, 2) {
                    self.gift.close_ready = true;
                    self.last_evidence = "Gift Box penghitung 0/200 terbukti".into();
                    obs.gift_box_point =
                        self.throttle("gift-tutup", Point::new(1846, 108), now_ms);
                }
                return;
            }
            if let Some(point) = Self::center(BTN_ACCEPT, frame) {
                if let Some(free) = free_ads {
                    if point_in_free_ads(point,
                        Point::new(free.center_x, free.center_y),
                        GIFTBOX_FREE_ADS.width / 2, GIFTBOX_FREE_ADS.height / 2)
                    {
                        self.last_evidence =
                            "tap ACCEPT mendarat di FREE iklan, ditahan".into();
                        return;
                    }
                }
                self.gift.accept_tapped = true;
                self.last_evidence = "btn_accept terbukti".into();
                obs.gift_box_point = self.throttle("gift-accept", point, now_ms);
                return;
            }
            if let Some(point) = Self::center(POPUP_OK, frame) {
                self.last_evidence = "dialog Gift Box popup_ok terbukti".into();
                obs.gift_box_point = self.throttle("gift-ok", point, now_ms);
                return;
            }
            if self.gift.empty_gate.observe(true, now_ms, 1_200, 2) {
                self.gift.close_ready = true;
                self.last_evidence = "panel Gift Box tanpa isi terbukti".into();
                obs.gift_box_point =
                    self.throttle("gift-tutup", Point::new(1846, 108), now_ms);
            }
            return;
        }
        self.gift.empty_gate.reset();
        self.gift.inactive_gate.reset();
        if lobby && (self.gift.close_ready || self.gift.accept_tapped) {
            obs.gift_box_done = true;
            self.last_evidence = "Gift Box selesai, kembali lobby".into();
            return;
        }
        if let Some(point) = Self::center(HOME_GIFTBOX, frame) {
            self.gift.opened = true;
            self.last_evidence = "home_giftbox terbukti".into();
            obs.gift_box_point = self.throttle("gift-buka", point, now_ms);
        }
    }

    pub fn observe(
        &mut self,
        phase: RerollPhase,
        frame: &RgbFrame,
        now_ms: u64,
    ) -> RerollObservation {
        let mut obs = RerollObservation::default();
        self.last_evidence.clear();

        // Terms bisa muncul portrait/landscape di fase awal.
        if matches!(
            phase,
            RerollPhase::GuestLogin | RerollPhase::Terms | RerollPhase::TutorialSkip
        ) {
            if let Some(layout) = detect_terms(frame) {
                obs.terms_checkboxes = Some(
                    layout.checkboxes.iter().map(|c| (c.center, c.checked)).collect(),
                );
                obs.terms_agree_point = layout.agree;
                self.last_evidence = "layar Terms terbukti".into();
                return obs;
            }
        }
        if !frame.is_landscape_canvas() {
            self.last_evidence = format!("frame {}x{} bukan landscape", frame.width, frame.height);
            return obs;
        }
        // Dialog keluar game: hanya CANCEL, OK tidak pernah.
        if END_GAME_TEXT.usable(frame).is_some() {
            if let Some(point) = Self::center(END_GAME_CANCEL, frame) {
                self.last_evidence = "dialog keluar game, CANCEL".into();
                obs.popup_close_point =
                    self.throttle("end-game-cancel", point, now_ms);
                return obs;
            }
        }

        // Bukti lobby/stage hanya dicari di fase yang memakainya:
        // sebelumnya tiap observe membayar 5-8 find template.
        let lobby = matches!(phase,
            RerollPhase::TutorialSkip | RerollPhase::StageOne
            | RerollPhase::Lobby | RerollPhase::SevenDay
            | RerollPhase::GiftBox | RerollPhase::GachaBanner)
            && Self::lobby_proven(frame);
        obs.lobby = lobby;
        obs.stage_one_done = matches!(phase,
            RerollPhase::TutorialSkip | RerollPhase::StageOne)
            && (HOME_LEVEL_3.usable(frame).is_some()
                || HOME_QUEST_2_3.usable(frame).is_some()
                || (lobby && BEGINNER_BONUS.usable(frame).is_some()));

        match phase {
            RerollPhase::GuestLogin => {
                if GUEST_CONFIRM.usable(frame).is_some() {
                    self.last_evidence = "guest_confirm terbukti".into();
                    obs.guest_login_point =
                        self.throttle("guest-confirm", Point::new(1356, 812), now_ms);
                } else if let Some(point) = Self::center(LOGIN_GUEST, frame) {
                    self.last_evidence = "login_guest terbukti".into();
                    obs.guest_login_point = self.throttle("guest-login", point, now_ms);
                } else if let Some(point) = Self::center(TAP_TO_START, frame) {
                    self.last_evidence = "tap_to_start terbukti".into();
                    obs.tap_to_start_point = self.throttle("tap-to-start", point, now_ms);
                } else {
                    obs.tutorial_skip_point = self.tutorial_point(frame, now_ms);
                }
            }
            RerollPhase::Terms => {
                obs.tutorial_skip_point = self.tutorial_point(frame, now_ms);
            }
            RerollPhase::TutorialSkip => {
                obs.tutorial_skip_point = self.tutorial_point(frame, now_ms);
                if obs.tutorial_skip_point.is_none() {
                    obs.stage_one_point = self.stage_point(frame, now_ms);
                }
                if BEGINNER_BONUS.usable(frame).is_some() {
                    obs.tutorial_skip_point =
                        self.throttle("beginner-bonus", Point::new(1208, 810), now_ms);
                }
            }
            RerollPhase::StageOne => {
                obs.stage_one_point = self.stage_point(frame, now_ms);
                if obs.stage_one_point.is_none() && BATTLE_HUD.usable(frame).is_some() {
                    self.last_evidence = "battle_hud terbukti, menunggu battle".into();
                }
            }
            RerollPhase::Lobby => {
                if BEGINNER_BONUS.usable(frame).is_some() {
                    obs.popup_close_point =
                        self.throttle("beginner-bonus", Point::new(1208, 810), now_ms);
                }
            }
            RerollPhase::SevenDay => self.seven_observation(frame, now_ms, &mut obs),
            RerollPhase::GiftBox => self.gift_observation(frame, now_ms, &mut obs),
            RerollPhase::GachaBanner => {
                obs.gacha_open = GACHA_HEADER.usable(frame).is_some();
                if !obs.gacha_open {
                    if let Some(point) = Self::center(HOME_GACHA, frame) {
                        self.last_evidence = "home_gacha terbukti".into();
                        obs.gacha_banner_point =
                            self.throttle("gacha-banner", point, now_ms);
                    }
                }
            }
            RerollPhase::Gacha => {
                obs.gacha_open = GACHA_HEADER.usable(frame).is_some();
                if obs.gacha_open && self.banner_confirmed {
                    // Urutan pull (audit 1.0.8): rubi dulu sampai
                    // batas pull rubi, baru tiket. Tombol tiket
                    // yang terbukti sejak awal tidak mendahului.
                    if self.ruby_pulls_done < MAX_RUBY_PULLS {
                        obs.pull_multi_point = Some(Point::new(1073, 900));
                        obs.pull_single_point = Some(Point::new(713, 900));
                        self.last_evidence = "gacha_header + banner terkonfirmasi James, pull rubi dulu".into();
                    } else {
                        obs.pulls_exhausted = true;
                        if Self::ticket_pull_proven(frame) {
                            self.last_evidence = "pull rubi selesai, tombol pull tiket terbukti".into();
                            obs.ticket_pull_point = Some(Point::new(713, 900));
                        } else {
                            self.last_evidence = "batas pull rubi, tiket belum terbukti".into();
                        }
                    }
                } else if obs.gacha_open {
                    self.last_evidence =
                        "banner target belum dikonfirmasi James, pull ditahan".into();
                }
                obs.back_point = Some(Point::new(196, 57));
                obs.team_point = Self::center(GO_TO_TEAM, frame);
            }
            RerollPhase::PullReveal => {
                obs.gacha_open = GACHA_HEADER.usable(frame).is_some();
                if GACHA_CONFIRM.usable(frame).is_some() {
                    // Cut pack: dialog COST pull tiket wajib bukti
                    // mata uang tiket; tanpa itu CANCEL, jangan OK
                    // membayar mata uang yang salah.
                    if self.ticket_pulled
                        && GACHA_TICKET_COST.usable(frame).is_none()
                    {
                        self.last_evidence =
                            "COST tiket tidak terbukti, CANCEL anomali mata uang".into();
                        obs.reveal_point =
                            self.throttle("gacha-cost-cancel", Point::new(1056, 818), now_ms);
                    } else {
                        self.last_evidence = "gacha_confirm terbukti".into();
                        obs.reveal_point =
                            self.throttle("gacha-confirm", Point::new(1356, 812), now_ms);
                    }
                } else if let Some(point) = Self::center(GACHA_SKIP, frame) {
                    self.last_evidence = "gacha_skip terbukti".into();
                    obs.reveal_point = self.throttle("gacha-skip", point, now_ms);
                } else if self.ticket_pulled {
                    if let Some(point) = Self::center(GO_TO_TEAM, frame) {
                        self.last_evidence = "go_to_team terbukti".into();
                        obs.reveal_point = self.throttle("go-to-team", point, now_ms);
                    }
                } else if let Some(point) = Self::center(POPUP_OK, frame) {
                    self.last_evidence = "popup_ok hasil pull terbukti".into();
                    obs.reveal_point = self.throttle("pull-ok", point, now_ms);
                }
                obs.team_point = Self::center(GO_TO_TEAM, frame);
                obs.back_point = Some(Point::new(196, 57));
            }
            RerollPhase::TeamCheck => {
                if TEAM_HEADER.usable(frame).is_some() {
                    // Layar TEAM terbukti, OCR tidak tersedia:
                    // kandidat kosong -> needs-review, bukan zonk.
                    obs.team_ocr_candidates = Some(Vec::new());
                    self.last_evidence =
                        "team_header terbukti, OCR TEAM belum tersedia".into();
                } else if TEAM_LEONARD.usable(frame).is_some() {
                    self.last_evidence = "team_leonard terbukti".into();
                    obs.team_point =
                        self.throttle("team-leonard", Point::new(1208, 600), now_ms);
                } else if let Some(point) = Self::center(GO_TO_TEAM, frame) {
                    obs.team_point = self.throttle("go-to-team", point, now_ms);
                } else if HOME_MYTEAM.usable(frame).is_some() {
                    self.last_evidence = "home_myteam terbukti".into();
                    obs.team_point =
                        self.throttle("home-myteam", Point::new(621, 938), now_ms);
                }
                obs.back_point = Some(Point::new(196, 57));
            }
            _ => {}
        }

        // Popup penghalang hanya di fase awal; fase 7D/Gift/Gacha/
        // TEAM menangani dialognya sendiri di atas.
        if matches!(
            phase,
            RerollPhase::GuestLogin
                | RerollPhase::TutorialSkip
                | RerollPhase::StageOne
                | RerollPhase::Lobby
                | RerollPhase::GachaBanner
        ) && obs.popup_close_point.is_none()
            && obs.terms_checkboxes.is_none()
        {
            if let Some(point) = Self::center(POPUP_OK, frame) {
                obs.popup_close_point = self.throttle("popup-ok", point, now_ms);
            } else if let Some(point) = Self::center(TUTUP_POPUP, frame) {
                obs.popup_close_point = self.throttle("tutup-popup", point, now_ms);
            }
        }
        obs
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn frame_with(spec: TemplateSpec, cx: u32, cy: u32) -> RgbFrame {
        let mut rgb = vec![24u8; 2340 * 1080 * 3];
        let ox = cx - spec.width / 2;
        let oy = cy - spec.height / 2;
        for y in 0..spec.height {
            for x in 0..spec.width {
                let v = spec.gray[(y * spec.width + x) as usize];
                let i = (((oy + y) * 2340 + ox + x) * 3) as usize;
                rgb[i] = v;
                rgb[i + 1] = v;
                rgb[i + 2] = v;
            }
        }
        RgbFrame::new(2340, 1080, rgb).unwrap()
    }

    fn empty_frame() -> RgbFrame {
        RgbFrame::new(2340, 1080, vec![24u8; 2340 * 1080 * 3]).unwrap()
    }

    #[test]
    fn empty_frame_never_taps_or_pulls() {
        let mut observer = RerollObserver::new(true);
        for phase in [
            RerollPhase::GuestLogin,
            RerollPhase::TutorialSkip,
            RerollPhase::StageOne,
            RerollPhase::SevenDay,
            RerollPhase::GiftBox,
            RerollPhase::GachaBanner,
            RerollPhase::Gacha,
            RerollPhase::TeamCheck,
        ] {
            let obs = observer.observe(phase, &empty_frame(), 10_000);
            assert!(obs.guest_login_point.is_none(), "{phase:?}");
            assert!(obs.pull_multi_point.is_none(), "{phase:?}");
            assert!(obs.ticket_pull_point.is_none(), "{phase:?}");
            assert!(obs.team_ocr_candidates.is_none(), "{phase:?}");
            assert!(!obs.seven_day_verified && !obs.gift_box_done, "{phase:?}");
        }
    }

    #[test]
    fn pull_only_with_gacha_header_and_banner_confirmation() {
        // gacha_header di tengah ROI-nya (193,24,272,97).
        let frame = frame_with(GACHA_HEADER, 329, 72);
        let mut unconfirmed = RerollObserver::new(false);
        let obs = unconfirmed.observe(RerollPhase::Gacha, &frame, 0);
        assert!(obs.gacha_open);
        assert!(obs.pull_multi_point.is_none(), "banner belum terbukti, jangan pull");
        assert!(obs.ticket_pull_point.is_none());

        let mut confirmed = RerollObserver::new(true);
        let obs = confirmed.observe(RerollPhase::Gacha, &frame, 0);
        assert_eq!(obs.pull_multi_point, Some(Point::new(1073, 900)));
        assert_eq!(obs.pull_single_point, Some(Point::new(713, 900)));
    }

    #[test]
    fn team_header_without_ocr_is_empty_candidates_needs_review() {
        let frame = frame_with(TEAM_HEADER, 338, 60);
        let mut observer = RerollObserver::new(true);
        let obs = observer.observe(RerollPhase::TeamCheck, &frame, 0);
        assert_eq!(obs.team_ocr_candidates, Some(Vec::new()));
    }

    #[test]
    fn ticket_blue_icon_proves_ticket_pull() {
        let mut frame = frame_with(GACHA_HEADER, 329, 72);
        for y in 862..862 + 82 {
            for x in 766..766 + 120 {
                let i = ((y * 2340 + x) * 3) as usize;
                frame.rgb[i] = 30;
                frame.rgb[i + 1] = 120;
                frame.rgb[i + 2] = 230;
            }
        }
        let frame = RgbFrame::new(2340, 1080, frame.rgb).unwrap();
        let mut observer = RerollObserver::new(true);
        // Tiket terbukti sejak awal tetap sesudah rubi (audit 1.0.8).
        let obs = observer.observe(RerollPhase::Gacha, &frame, 0);
        assert_eq!(obs.pull_multi_point, Some(Point::new(1073, 900)));
        assert!(obs.ticket_pull_point.is_none());
        for _ in 0..MAX_RUBY_PULLS {
            observer.note_ruby_pull();
        }
        let obs = observer.observe(RerollPhase::Gacha, &frame, 1_000);
        assert!(obs.pulls_exhausted);
        assert_eq!(obs.ticket_pull_point, Some(Point::new(713, 900)));
    }

    #[test]
    fn recheck_7d_tidak_mereset_hitungan_pull() {
        let mut observer = RerollObserver::new(true);
        observer.note_ruby_pull();
        observer.note_ruby_pull();
        observer.note_recheck_seven_day();
        assert_eq!(observer.ruby_pulls_done(), 2);
        // Restore: hitungan dari engine, bukan dari nol.
        observer.sync_pull_state(5, false);
        assert_eq!(observer.ruby_pulls_done(), 5);
        observer.note_attempt_reset();
        assert_eq!(observer.ruby_pulls_done(), 0);
    }
    #[test]
    fn tap_tetap_dekat_shop_ditahan_saat_lobby_terbukti() {
        // CLEAR_BONUS terbukti tapi deretan tombol lobby (SHOP)
        // juga terbukti: layar sudah lobby, tap (1208,920) akan
        // masuk toko, jadi tidak dikeluarkan.
        let mut frame = frame_with(CLEAR_BONUS, 1208, 225);
        let mut rgb = frame.rgb.clone();
        let (cx, cy) = (1197usize, 938usize);
        for y in 0..HOME_SHOP.height as usize {
            for x in 0..HOME_SHOP.width as usize {
                let v = HOME_SHOP.gray[y * HOME_SHOP.width as usize + x];
                let i = ((cy - 43 + y) * 2340 + cx - 90 + x) * 3;
                rgb[i] = v; rgb[i + 1] = v; rgb[i + 2] = v;
            }
        }
        frame = RgbFrame::new(2340, 1080, rgb).unwrap();
        let mut observer = RerollObserver::new(true);
        let obs = observer.observe(RerollPhase::StageOne, &frame, 10_000);
        assert!(obs.stage_one_point.is_none(), "{:?}", obs.stage_one_point);
        assert!(observer.last_evidence.contains("SHOP"), "{}", observer.last_evidence);
    }
}
