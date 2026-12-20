//! Registry template NEW + REROLL: pack terbukti aplikasi lama v0.7.25
//! (2340x1080) + kandidat ELERGames. ROI dan threshold persis
//! patokan lama; template .gray di-include supaya tidak butuh
//! decoder PNG/OpenCV. Skor HP lama dicatat di catatan.

use crate::vision::{find_all_prepared, find_prepared, GrayImage, Match, PreparedTemplate, Rect, RgbFrame};
use std::cell::RefCell;
use std::collections::HashMap;
use std::rc::Rc;

#[derive(Clone, Copy, Debug)]
pub struct TemplateSpec {
    pub slug: &'static str,
    pub width: u32,
    pub height: u32,
    pub gray: &'static [u8],
    pub roi: Rect,
    pub threshold: f64,
    pub source_note: &'static str,
}

impl TemplateSpec {
    pub fn image(&self) -> GrayImage {
        GrayImage::new(self.width, self.height, self.gray.to_vec())
            .expect("template registry ukuran cocok")
    }
    pub fn find(&self, frame: &RgbFrame) -> Option<Match> {
        if !frame.is_landscape_canvas() {
            return None;
        }
        // Titik sampling disiapkan sekali per template lalu
        // di-cache: poll berikutnya tidak menyalin gray template
        // dan tidak membangun ulang titik sampling.
        thread_local! {
            static CACHE: RefCell<HashMap<&'static str, Rc<PreparedTemplate>>> =
                RefCell::new(HashMap::new());
        }
        let prepared = CACHE.with(|cache| {
            let mut cache = cache.borrow_mut();
            cache.entry(self.slug)
                .or_insert_with(|| Rc::new(
                    PreparedTemplate::new(&self.image())
                        .expect("template registry bisa disiapkan")))
                .clone()
        });
        find_prepared(frame, &prepared, self.roi)
    }
    pub fn usable(&self, frame: &RgbFrame) -> Option<Match> {
        self.find(frame).filter(|m| m.usable(self.threshold))
    }
    /// Semua kemunculan di atas threshold (hitung stempel).
    pub fn find_all(&self, frame: &RgbFrame, max_results: usize) -> Vec<Match> {
        if !frame.is_landscape_canvas() {
            return Vec::new();
        }
        thread_local! {
            static CACHE: RefCell<HashMap<&'static str, Rc<PreparedTemplate>>> =
                RefCell::new(HashMap::new());
        }
        let prepared = CACHE.with(|cache| {
            let mut cache = cache.borrow_mut();
            cache.entry(self.slug)
                .or_insert_with(|| Rc::new(
                    PreparedTemplate::new(&self.image())
                        .expect("template registry bisa disiapkan")))
                .clone()
        });
        find_all_prepared(frame, &prepared, self.roi, self.threshold, max_results)
    }
}

macro_rules! spec {
    ($slug:literal, $w:expr, $h:expr, $file:literal, $x:expr, $y:expr, $rw:expr, $rh:expr, $th:expr, $note:literal) => {
        TemplateSpec {
            slug: $slug,
            width: $w,
            height: $h,
            gray: include_bytes!(concat!("../assets/templates/new/", $file)),
            roi: Rect { x: $x, y: $y, w: $rw, h: $rh },
            threshold: $th,
            source_note: $note,
        }
    };
}

pub const TAP_TO_START: TemplateSpec = spec!(
    "tap_to_start", 375, 75, "tap_to_start.gray", 512, 520, 1316, 540, 0.78,
    "Pack lama, threshold 0,78");
pub const TUTUP_POPUP: TemplateSpec = spec!(
    "tutup_popup", 81, 81, "tutup_popup.gray", 1219, 0, 1121, 520, 0.80,
    "Pack lama, terukur HP 0,967-0,987");
pub const POPUP_OK: TemplateSpec = spec!(
    "popup_ok", 140, 104, "popup_ok.gray", 415, 340, 1511, 710, 0.84,
    "Pack lama, terukur HP 0,889-0,908");
pub const HOME_GIFTBOX: TemplateSpec = spec!(
    "home_giftbox", 150, 135, "home_giftbox.gray", 1560, 800, 609, 280, 0.80,
    "Pack lama, bisa 0,7417 saat badge NEW menutupi ikon");
pub const GIFTBOX_ACCEPT_ALL: TemplateSpec = spec!(
    "giftbox_accept_all", 308, 87, "giftbox_accept_all.gray", 1316, 740, 829, 320, 0.80,
    "Pack lama, terukur HP 0,9848 di dialog");
pub const LOGIN_GUEST: TemplateSpec = spec!(
    "login_guest", 326, 84, "login_guest.gray", 900, 880, 620, 160, 0.75,
    "Pack lama; ROI diperlebar 2026-12-15: ROI lama x=1000 memotong template (kiri asli 969, pusat 1132,961) sehingga layar GUEST Login skor penuh 0,802 tidak pernah usable dan 2 akun GAME_BOOT_TIMEOUT; di layar lain <=0,516");
pub const GUEST_CONFIRM: TemplateSpec = spec!(
    "guest_confirm", 495, 78, "guest_confirm.gray", 921, 575, 575, 158, 0.85,
    "Pack lama, terukur HP 0,9696; tap titik tetap (1356,812)");
pub const HOME_7D: TemplateSpec = spec!(
    "home_7d", 84, 70, "home_7d.gray", 2080, 180, 207, 560, 0.85,
    "Pack lama, terukur HP 0,955-0,980");
pub const HOME_GACHA: TemplateSpec = spec!(
    "home_gacha", 180, 69, "home_gacha.gray", 1456, 258, 234, 97, 0.85,
    "Pack lama, terukur HP 0,984");
pub const HOME_SHOP: TemplateSpec = spec!(
    "home_shop", 180, 87, "home_shop.gray", 1104, 878, 234, 119, 0.85,
    "Crop screenshot lobby HP James 2026-12-15: tombol SHOP pusat (1197,938) di deretan MY TEAM/UPGRADE/COLLECT/SHOP/FRIENDS/MISSION/GIFTBOX; penanda lobby + gerbang tap nyasar ke toko");
pub const NEW_PLAYERS_GLOW: TemplateSpec = spec!(
    "new_players_glow", 108, 108, "new_players_glow.gray", 780, 760, 1200, 230, 0.85,
    "Pack lama; tidak membedakan glow/abu, warna slot yang menentukan");
pub const REWARDS_OBTAINED: TemplateSpec = spec!(
    "rewards_obtained", 630, 142, "rewards_obtained.gray", 853, 298, 710, 222, 0.85,
    "Pack lama; OK rewards di titik tetap (1210,814)");
pub const GIFTBOX_HEADER: TemplateSpec = spec!(
    "giftbox_header", 338, 82, "giftbox_header.gray", 400, 40, 700, 220, 0.80,
    "Pack lama, terukur HP 0,976-0,987");
pub const COMEBACK_GET_YELLOW: TemplateSpec = spec!(
    "comeback_get_yellow", 204, 70, "comeback_get_yellow.gray", 1200, 380, 450, 420, 0.85,
    "Crop screenshot James, terukur 1,0 COMEBACK dan <=0,52 di NEW");
pub const CHK_DONT_SHOW: TemplateSpec = spec!(
    "chk_dont_show_today", 517, 79, "chk_dont_show_today.gray", 300, 820, 900, 260, 0.80,
    "ELERGames cropped, belum terukur di popup HP asli; hanya bukti tambahan, tap kotak kiri");
pub const BTN_ACCEPT: TemplateSpec = spec!(
    "btn_accept", 218, 76, "btn_accept.gray", 1400, 380, 700, 300, 0.85,
    "ELERGames terukur 1,000 keyframe sama; ACCEPT satuan Gift Box");
pub const GIFT_FRIENDSHIP_TAB: TemplateSpec = spec!(
    "gift_friendship_tab", 260, 80, "gift_friendship_tab.gray", 1350, 50, 700, 220, 0.85,
    "Crop screenshot error HP James 2026-12-15: tab FRIENDSHIP POINTS, terukur 1,000 di dua Gift Box terbuka dan <=0,33 di lobby/gacha/popup/7D; jangkar kanan yang tidak tertutup overlay");
pub const NEW_PLAYERS_HEADER: TemplateSpec = spec!(
    "new_players_header", 420, 105, "new_players_header.gray", 900, 0, 900, 260, 0.85,
    "Crop screenshot error HP James 2026-12-15: header PLAYERS panel 7D, terukur 1,000 di panel NEW PLAYERS dan <=0,24 di layar lain; tidak tertutup overlay");

pub const GIFTBOX_COUNTER_EMPTY: TemplateSpec = spec!(
    "giftbox_counter_empty_0", 156, 81, "giftbox_counter_empty_0.gray", 1050, 850, 340, 230, 0.93,
    "Cut pack James 2026-12-20 skala 1,5x; terukur native 0,989 di Gift Box 0/200 dan 0,870 di 1/200, threshold 0,93 wajib supaya 1/200 tidak divonis kosong");
pub const GIFTBOX_FREE_ADS: TemplateSpec = spec!(
    "giftbox_free_ads", 225, 93, "giftbox_free_ads.gray", 1500, 220, 460, 240, 0.85,
    "Cut pack James 2026-12-20; FREE ungu iklan Gift Box, terukur native 0,987 di dua Gift Box, absent maks 0,563; guard jangan tap");
pub const ATTENDANCE_CLAIMED_CHECK: TemplateSpec = spec!(
    "attendance_claimed_check", 105, 134, "attendance_claimed_check.gray", 760, 800, 1240, 240, 0.90,
    "Cut pack James 2026-12-20; centang oranye attendance sudah claim, terukur native 0,993 panel 7D, absent maks 0,468; bukti pendukung, perilaku 7D tidak diubah");
pub const ERROR_RETRY: TemplateSpec = spec!(
    "error_retry", 285, 106, "error_retry.gray", 1000, 600, 500, 300, 0.85,
    "Cut pack James 2026-12-20; RETRY dialog unstable network, belum positif native, absent maks 0,576 di 7 frame native; hanya dipakai berpasangan ERROR_UNSTABLE_NETWORK");
pub const ERROR_UNSTABLE_NETWORK: TemplateSpec = spec!(
    "error_unstable_network", 597, 171, "error_unstable_network.gray", 750, 280, 900, 340, 0.85,
    "Cut pack James 2026-12-20; teks unstable network, belum positif native, absent maks 0,313; pasangan wajib ERROR_RETRY");

pub const END_GAME_TEXT: TemplateSpec = spec!(
    "end_game_text", 560, 140, "end_game_text.gray", 800, 320, 760, 300, 0.85,
    "Crop screenshot error HP James 2026-12-20: dialog Do you want to end the game sesudah Back nyasar di fase Popup; pasangan wajib END_GAME_CANCEL, OK tidak pernah ditekan");
pub const END_GAME_CANCEL: TemplateSpec = spec!(
    "end_game_cancel", 290, 110, "end_game_cancel.gray", 860, 600, 480, 260, 0.85,
    "Crop screenshot error HP James 2026-12-20: tombol CANCEL dialog keluar game, satu-satunya tap yang diizinkan di dialog itu");
pub const BANNER_ATTENDANCE_EVENT: TemplateSpec = spec!(
    "banner_attendance_event", 700, 180, "banner_attendance_event.gray", 650, 0, 1100, 300, 0.80,
    "Cut pack James 2026-12-20 skala 1,5x: banner ATTENDANCE EVENT 28 hari, gerbang hitung stamp");
pub const STAMP_REWARD_EARNED: TemplateSpec = spec!(
    "stamp_reward_earned", 141, 135, "stamp_reward_earned.gray", 350, 220, 1700, 780, 0.82,
    "Cut pack James 2026-12-20 skala 1,5x: stempel REWARD EARNED slot attendance, dihitung find_all di popup attendance");
pub const TITLE_YOU_GOT_REWARDS: TemplateSpec = spec!(
    "title_you_got_rewards", 572, 114, "title_you_got_rewards.gray", 750, 120, 900, 420, 0.82,
    "Cut pack James 2026-12-20: judul You got rewards layar Congratulations sesudah claim satuan Gift Box");
pub const POPUP_OK_REWARDS: TemplateSpec = spec!(
    "popup_ok_rewards", 285, 104, "popup_ok_rewards.gray", 850, 620, 700, 360, 0.84,
    "Cut pack James 2026-12-20: OK hijau popup Rewards obtained/Congratulations");

pub const ALL_NEW_TEMPLATES: &[TemplateSpec] = &[
    TAP_TO_START, TUTUP_POPUP, POPUP_OK, HOME_GIFTBOX, GIFTBOX_ACCEPT_ALL,
    LOGIN_GUEST, GUEST_CONFIRM, HOME_7D, HOME_GACHA, HOME_SHOP, NEW_PLAYERS_GLOW,
    REWARDS_OBTAINED, GIFTBOX_HEADER, COMEBACK_GET_YELLOW, CHK_DONT_SHOW,
    BTN_ACCEPT, GIFT_FRIENDSHIP_TAB, NEW_PLAYERS_HEADER,
    GIFTBOX_COUNTER_EMPTY, GIFTBOX_FREE_ADS, ATTENDANCE_CLAIMED_CHECK,
    ERROR_RETRY, ERROR_UNSTABLE_NETWORK,
    END_GAME_TEXT, END_GAME_CANCEL, BANNER_ATTENDANCE_EVENT,
    STAMP_REWARD_EARNED, TITLE_YOU_GOT_REWARDS, POPUP_OK_REWARDS,
];

// --- REROLL: 38 template khusus, .gray total 1047970 byte ---
// ROI/threshold/titik tap persis assets/templates/reroll/REGISTRY.md.
// Skor HP per template belum terukur ulang di Rust; cari hanya
// konteks-gated per fase (reroll_observe.rs), bukan semua tiap frame.
macro_rules! spec_reroll {
    ($slug:literal, $w:expr, $h:expr, $file:literal, $x:expr, $y:expr, $rw:expr, $rh:expr, $th:expr, $note:literal) => {
        TemplateSpec {
            slug: $slug,
            width: $w,
            height: $h,
            gray: include_bytes!(concat!("../assets/templates/reroll/", $file)),
            roi: Rect { x: $x, y: $y, w: $rw, h: $rh },
            threshold: $th,
            source_note: $note,
        }
    };
}

pub const ARROW_UP: TemplateSpec = spec_reroll!("arrow_up", 117, 126, "arrow_up.gray", 128, 135, 2160, 390, 0.80, "Pack lama REROLL, tutorial, tap sasaran di atas panah");
pub const BATTLE_HUD: TemplateSpec = spec_reroll!("battle_hud", 57, 57, "battle_hud.gray", 2130, 20, 137, 137, 0.90, "Pack lama REROLL, stage 1 deteksi battle");
pub const BATTLE_SKIP: TemplateSpec = spec_reroll!("battle_skip", 114, 48, "battle_skip.gray", 1819, 0, 194, 118, 0.85, "Pack lama REROLL, stage 1 skip battle");
pub const BEGINNER_BONUS: TemplateSpec = spec_reroll!("beginner_bonus", 570, 90, "beginner_bonus.gray", 883, 395, 650, 170, 0.85, "Pack lama REROLL, lobby, tap tetap (1208,810) sesudah match");
pub const CLEAR_BONUS: TemplateSpec = spec_reroll!("clear_bonus", 420, 75, "clear_bonus.gray", 942, 140, 532, 180, 0.85, "Pack lama REROLL, stage 1, tap tetap (1208,920) sesudah match");
pub const GACHA_CONFIRM: TemplateSpec = spec_reroll!("gacha_confirm", 450, 72, "gacha_confirm.gray", 923, 265, 570, 100, 0.85, "Pack lama REROLL, dialog konfirmasi pull, tap tetap (1356,812)");
pub const GACHA_HEADER: TemplateSpec = spec_reroll!("gacha_header", 210, 69, "gacha_header.gray", 193, 24, 272, 97, 0.85, "Pack lama REROLL, bukti layar gacha terbuka");
pub const GACHA_SKIP: TemplateSpec = spec_reroll!("gacha_skip", 200, 78, "gacha_skip.gray", 1985, 910, 280, 158, 0.78, "Pack lama REROLL, lewati animasi pull");
pub const GACHA_TICKET_COST: TemplateSpec = spec_reroll!("gacha_ticket_cost", 74, 65, "gacha_ticket_cost.gray", 549, 388, 102, 91, 0.92, "Pack lama REROLL, deteksi biaya tiket pull");
pub const GO_TO_TEAM: TemplateSpec = spec_reroll!("go_to_team", 300, 66, "go_to_team.gray", 1349, 820, 384, 195, 0.85, "Pack lama REROLL, tombol menuju TEAM sesudah pull");
pub const HOME_LEVEL_3: TemplateSpec = spec_reroll!("home_level_3", 98, 98, "home_level_3.gray", 134, 27, 178, 178, 0.94, "Pack lama REROLL, deteksi lobby level 3");
pub const HOME_MYTEAM: TemplateSpec = spec_reroll!("home_myteam", 180, 87, "home_myteam.gray", 504, 878, 234, 119, 0.85, "Pack lama REROLL, lobby menuju TEAM, tap geometri (621,938)");
pub const HOME_QUEST_2_3: TemplateSpec = spec_reroll!("home_quest_2_3", 75, 42, "home_quest_2_3.gray", 1979, 275, 155, 122, 0.95, "Pack lama REROLL, deteksi quest lobby");
pub const ITEM_FREE: TemplateSpec = spec_reroll!("item_free", 174, 66, "item_free.gray", 451, 722, 254, 146, 0.85, "Pack lama REROLL, stage 1 item gratis");
pub const IZIN_NOTIFIKASI: TemplateSpec = spec_reroll!("izin_notifikasi", 766, 74, "izin_notifikasi.gray", 560, 260, 1280, 420, 0.85, "Pack lama REROLL, dialog izin notifikasi, tap tetap (1207,772)");
pub const LEVEL_UP: TemplateSpec = spec_reroll!("level_up", 480, 105, "level_up.gray", 905, 55, 606, 141, 0.85, "Pack lama REROLL, stage 1, tap tetap (1208,915) sesudah match");
pub const LOADING_12TH: TemplateSpec = spec_reroll!("loading_12th", 180, 176, "loading_12th.gray", 1091, 0, 234, 230, 0.85, "Pack lama REROLL, penanda tunggu download");
pub const LOADING_DATA: TemplateSpec = spec_reroll!("loading_data", 312, 56, "loading_data.gray", 1000, 880, 450, 100, 0.85, "Pack lama REROLL, penanda tunggu download");
pub const LOADING_LINE_GAME: TemplateSpec = spec_reroll!("loading_line_game", 975, 172, "loading_line_game.gray", 681, 215, 1055, 252, 0.85, "Pack lama REROLL, penanda tunggu download, .gray terbesar");
pub const LOADING_USER: TemplateSpec = spec_reroll!("loading_user", 495, 66, "loading_user.gray", 920, 853, 575, 146, 0.85, "Pack lama REROLL, penanda tunggu download");
pub const NICKNAME_INPUT: TemplateSpec = spec_reroll!("nickname_input", 510, 66, "nickname_input.gray", 913, 332, 590, 146, 0.85, "Pack lama REROLL, nickname, tap tetap (1210,816) sesudah match");
pub const QUEST_1_3: TemplateSpec = spec_reroll!("quest_1_3", 72, 42, "quest_1_3.gray", 1994, 170, 152, 122, 0.95, "Pack lama REROLL, deteksi quest stage 1");
pub const QUEST_2_3: TemplateSpec = spec_reroll!("quest_2_3", 72, 42, "quest_2_3.gray", 1994, 170, 152, 122, 0.95, "Pack lama REROLL, deteksi quest");
pub const RESTART_CHECK: TemplateSpec = spec_reroll!("restart_check", 510, 105, "restart_check.gray", 881, 339, 644, 141, 0.85, "Pack lama REROLL, login, tap tetap (1204,722) sesudah match");
pub const SELECT_LANGUAGE: TemplateSpec = spec_reroll!("select_language", 495, 72, "select_language.gray", 891, 171, 625, 100, 0.85, "Pack lama REROLL, login, tap tetap (1397,429) sesudah match");
pub const SET_NICKNAME: TemplateSpec = spec_reroll!("set_nickname", 390, 69, "set_nickname.gray", 960, 190, 494, 97, 0.85, "Pack lama REROLL, nickname, tap tetap (1356,812) sesudah match");
pub const SETUP_COMPLETE: TemplateSpec = spec_reroll!("setup_complete", 510, 75, "setup_complete.gray", 886, 324, 644, 105, 0.85, "Pack lama REROLL, nickname, tap tetap (1208,723) sesudah match");
pub const SKIP_TUTORIAL: TemplateSpec = spec_reroll!("skip_tutorial", 510, 96, "skip_tutorial.gray", 886, 371, 644, 130, 0.85, "Pack lama REROLL, tutorial, tap tetap (1356,722) sesudah match");
pub const STAGE_SATU: TemplateSpec = spec_reroll!("stage_satu", 66, 66, "stage_satu.gray", 128, 105, 2160, 855, 0.78, "Pack lama REROLL, node stage 1");
pub const STAGE_START: TemplateSpec = spec_reroll!("stage_start", 285, 84, "stage_start.gray", 1025, 869, 365, 164, 0.85, "Pack lama REROLL, mulai stage 1");
pub const TEAM_ADD_HINT: TemplateSpec = spec_reroll!("team_add_hint", 698, 63, "team_add_hint.gray", 1108, 53, 778, 143, 0.85, "Pack lama REROLL, petunjuk TEAM");
pub const TEAM_DRAG_HINT: TemplateSpec = spec_reroll!("team_drag_hint", 390, 69, "team_drag_hint.gray", 1498, 29, 470, 149, 0.85, "Pack lama REROLL, petunjuk seret TEAM");
pub const TEAM_HEADER: TemplateSpec = spec_reroll!("team_header", 165, 66, "team_header.gray", 231, 14, 215, 92, 0.85, "Pack lama REROLL, bukti layar TEAM");
pub const TEAM_LEONARD: TemplateSpec = spec_reroll!("team_leonard", 210, 150, "team_leonard.gray", 427, 0, 290, 228, 0.88, "Pack lama REROLL, TEAM tutorial, tap tetap (1208,600) sesudah match");
pub const TERMS_PAGE: TemplateSpec = spec_reroll!("terms_page", 278, 60, "terms_page.gray", 0, 230, 420, 130, 0.85, "Pack lama REROLL, bukti halaman Terms");
pub const TOUCH_SCREEN: TemplateSpec = spec_reroll!("touch_screen", 345, 57, "touch_screen.gray", 996, 900, 425, 137, 0.85, "Pack lama REROLL, tutorial, tap tetap (1208,600) sesudah match");
pub const TOUCH_SCREEN_BAWAH: TemplateSpec = spec_reroll!("touch_screen_bawah", 412, 45, "touch_screen_bawah.gray", 958, 972, 492, 108, 0.72, "Pack lama REROLL, tutorial, tap tetap (1208,1035) sesudah match");
pub const TUTORIAL_ARROW: TemplateSpec = spec_reroll!("tutorial_arrow", 138, 135, "tutorial_arrow.gray", 128, 460, 2160, 430, 0.80, "Pack lama REROLL, panah tutorial, tap sasaran 338px di bawah panah");

pub const ALL_REROLL_TEMPLATES: &[TemplateSpec] = &[
    ARROW_UP, BATTLE_HUD, BATTLE_SKIP, BEGINNER_BONUS, CLEAR_BONUS,
    GACHA_CONFIRM, GACHA_HEADER, GACHA_SKIP, GACHA_TICKET_COST, GO_TO_TEAM,
    HOME_LEVEL_3, HOME_MYTEAM, HOME_QUEST_2_3, ITEM_FREE, IZIN_NOTIFIKASI,
    LEVEL_UP, LOADING_12TH, LOADING_DATA, LOADING_LINE_GAME, LOADING_USER,
    NICKNAME_INPUT, QUEST_1_3, QUEST_2_3, RESTART_CHECK, SELECT_LANGUAGE,
    SET_NICKNAME, SETUP_COMPLETE, SKIP_TUTORIAL, STAGE_SATU, STAGE_START,
    TEAM_ADD_HINT, TEAM_DRAG_HINT, TEAM_HEADER, TEAM_LEONARD, TERMS_PAGE,
    TOUCH_SCREEN, TOUCH_SCREEN_BAWAH, TUTORIAL_ARROW,
];

/// Total byte .gray ter-include, dicatat supaya ukuran APK bisa diaudit.
pub const NEW_TEMPLATE_GRAY_BYTES: usize = 991_788;
pub const REROLL_TEMPLATE_GRAY_BYTES: usize = 1_047_970;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn registry_sizes_match_bytes() {
        assert_eq!(ALL_REROLL_TEMPLATES.len(), 38);
        let reroll_bytes: usize = ALL_REROLL_TEMPLATES.iter().map(|s| s.gray.len()).sum();
        assert_eq!(reroll_bytes, REROLL_TEMPLATE_GRAY_BYTES);
        let new_bytes: usize = ALL_NEW_TEMPLATES.iter().map(|s| s.gray.len()).sum();
        assert_eq!(new_bytes, NEW_TEMPLATE_GRAY_BYTES);
        for spec in ALL_NEW_TEMPLATES.iter().chain(ALL_REROLL_TEMPLATES.iter()) {
            assert_eq!(spec.gray.len(), (spec.width * spec.height) as usize, "{}", spec.slug);
            assert!(spec.roi.x + spec.roi.w <= 2340, "{}", spec.slug);
            assert!(spec.roi.y + spec.roi.h <= 1080, "{}", spec.slug);
        }
    }

    #[test]
    fn real_template_found_at_known_position() {
        // Tempel popup_ok persis di frame kosong 2340x1080 pada
        // posisi tengah terukur HP (1210,848).
        let spec = POPUP_OK;
        let mut rgb = vec![24u8; 2340 * 1080 * 3];
        let ox = 1210 - spec.width as usize / 2;
        let oy = 848 - spec.height as usize / 2;
        for y in 0..spec.height as usize {
            for x in 0..spec.width as usize {
                let v = spec.gray[y * spec.width as usize + x];
                let i = ((oy + y) * 2340 + ox + x) * 3;
                rgb[i] = v;
                rgb[i + 1] = v;
                rgb[i + 2] = v;
            }
        }
        let frame = RgbFrame::new(2340, 1080, rgb).unwrap();
        let started = std::time::Instant::now();
        let m = spec.find(&frame).unwrap();
        eprintln!("popup_ok ROI lebar: {:?} skor {:.3}", started.elapsed(), m.score);
        assert!(m.score > 0.99, "skor {}", m.score);
        assert_eq!((m.center_x, m.center_y), (1210, 848));
    }
}
