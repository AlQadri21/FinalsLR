//! Peta layar dan transisi sah, disusun dari data ELERGames
//! (github.com/AlQadri21/ELERGames commit 1f2d994: 9 goal by_goal,
//! 273 states, 266 transisi, 50 tipe layar) ditambah layar yang
//! terbukti di FinalsLR tapi tidak terekam ELERGames (Terms, Guest
//! Login, panel 7D). Bot memakai peta ini untuk menolak transisi
//! yang tidak masuk akal: layar yang berubah ke tujuan ilegal
//! berarti deteksi salah atau popup tak dikenal, bukan lanjut klik.
//!
//! Kejujuran cakupan ELERGames: 120/266 aksi transisi generik,
//! 03 Special dan 06 PVP belum ada battle, awal reroll
//! (login/terms/nickname) dan kalender 7D tidak terekam. Karena itu
//! transisi di sini hanya yang teramati berulang atau terbukti di
//! aplikasi lama; sisanya bahan tahap MID/PROGRES, belum terkalibrasi.

/// Layar yang dikenal bot. Nama ELERGames dipetakan lewat
/// [`Screen::from_eler_name`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub enum Screen {
    // Terbukti di FinalsLR, tidak terekam ELERGames.
    Terms,
    GuestLogin,
    Panel7dNew,
    Panel7dComeback,
    // Dari ELERGames goal 00/01/08 (jalur NEW/REROLL sekarang).
    Lobby,
    PopupAttendance,
    PopupLoginBonus,
    PopupEventBanner,
    PopupNews,
    PopupReceivedRewards,
    PopupGiftBox,
    PopupGiftBoxConfirm,
    PopupUnclaimedGift,
    PopupComebackMission,
    QuickMenu,
    Loading,
    TutorialDialog,
    GachaMenu,
    GachaConfirm,
    GachaResult,
    GachaSummon,
    // Dari ELERGames goal 02-07 (bahan MID/PROGRES, belum terkalibrasi).
    StageMap,
    StageTeamSetup,
    StageFriendSupport,
    BattleHud,
    BattleClear,
    BattleClearBonus,
    GuildLobby,
    GuildRaidReward,
    PvpLeague,
    PvpRankerInfo,
    FriendBattleList,
    Unknown,
}

impl Screen {
    /// Petakan nama screen_type ELERGames ke layar core.
    /// Nama tak dikenal menjadi Unknown, tidak pernah ditebak.
    pub fn from_eler_name(name: &str) -> Screen {
        match name {
            "Lobby / Home Screen" => Screen::Lobby,
            "Popup: Attendance Event" => Screen::PopupAttendance,
            "Popup: Login / Event Bonus" => Screen::PopupLoginBonus,
            "Popup: Event Notice Banner" => Screen::PopupEventBanner,
            "Popup: In-Game News / Notice Board" => Screen::PopupNews,
            "Popup: Received Rewards" => Screen::PopupReceivedRewards,
            "Popup: Gift Box" => Screen::PopupGiftBox,
            "Popup: Gift Box Confirm (Accept All?)" => Screen::PopupGiftBoxConfirm,
            "Popup: Unclaimed Gift Alert" => Screen::PopupUnclaimedGift,
            "Popup: Comeback / Event Mission" => Screen::PopupComebackMission,
            "Overlay: Quick Menu Dropdown" => Screen::QuickMenu,
            "Loading Overlay" => Screen::Loading,
            "Tutorial / NPC Dialog" => Screen::TutorialDialog,
            "Gacha Menu" | "Gacha Menu (Gear)" | "Gacha Menu (Normal / Friendship)"
            | "Gacha Menu (Normal Gear)" => Screen::GachaMenu,
            "Popup: Gacha Confirm (Play Gacha?)" => Screen::GachaConfirm,
            "Gacha: Result / Obtained Ranger & Gear" => Screen::GachaResult,
            "Gacha: Summon Animation" => Screen::GachaSummon,
            "Main Stage Map" | "Special Stage Map" | "Advent Stage Map" => Screen::StageMap,
            "Stage: Team & Item Setup" | "Friend Battle: Team & Item Setup" => {
                Screen::StageTeamSetup
            }
            "Stage: Select Friend Support" | "Advent Stage: Select Friend Support" => {
                Screen::StageFriendSupport
            }
            "Battle Gameplay HUD" => Screen::BattleHud,
            "Battle Clear / Victory" | "Guild Raid: Battle Result (RAID COMPLETE)"
            | "PVP / Friend Battle Result (WIN)" => Screen::BattleClear,
            "Battle Clear Bonus (Roulette)" | "Battle Clear Bonus: Reward Obtained" => {
                Screen::BattleClearBonus
            }
            "Guild Raid / Guild Lobby" => Screen::GuildLobby,
            "Guild Raid: Reward & Team Select" => Screen::GuildRaidReward,
            "PVP: League Rank / Intro" => Screen::PvpLeague,
            "PVP Arena: Ranker Info" => Screen::PvpRankerInfo,
            "Friend Battle: Opponent List" => Screen::FriendBattleList,
            _ => Screen::Unknown,
        }
    }

    /// Transisi sah dari layar ini. Layar yang sama selalu sah
    /// (banner berikutnya, tab berganti, animasi) — ELERGames
    /// mencatatnya paling banyak, mis. Gacha Menu ke dirinya 28x.
    pub fn legal_next(self) -> &'static [Screen] {
        use Screen::*;
        match self {
            Terms => &[Terms, GuestLogin, Loading, Lobby, PopupEventBanner],
            GuestLogin => &[GuestLogin, Terms, Loading, Lobby, PopupAttendance],
            Lobby => &[
                Lobby, PopupAttendance, PopupLoginBonus, PopupEventBanner, PopupNews,
                PopupGiftBox, PopupUnclaimedGift, PopupComebackMission, Panel7dNew,
                Panel7dComeback, QuickMenu, Loading, GachaMenu, StageMap, GuildLobby,
                PvpLeague, FriendBattleList, TutorialDialog,
            ],
            PopupAttendance | PopupLoginBonus | PopupEventBanner | PopupNews => &[
                PopupAttendance, PopupLoginBonus, PopupEventBanner, PopupNews,
                PopupReceivedRewards, PopupComebackMission, Lobby, Loading,
            ],
            PopupReceivedRewards => &[
                PopupReceivedRewards, PopupEventBanner, PopupComebackMission,
                PopupGiftBox, Panel7dNew, Panel7dComeback, Lobby,
            ],
            PopupGiftBox => &[PopupGiftBox, PopupGiftBoxConfirm, PopupReceivedRewards, Lobby],
            PopupGiftBoxConfirm => &[PopupGiftBoxConfirm, PopupGiftBox, PopupReceivedRewards, Lobby],
            PopupUnclaimedGift => &[PopupUnclaimedGift, PopupGiftBox, Lobby],
            PopupComebackMission => &[
                PopupComebackMission, PopupReceivedRewards, PopupGiftBox, Lobby,
            ],
            Panel7dNew | Panel7dComeback => &[
                Panel7dNew, Panel7dComeback, PopupReceivedRewards, PopupGiftBox, Lobby,
            ],
            QuickMenu => &[QuickMenu, Lobby, GachaMenu, StageMap, GuildLobby, PvpLeague],
            Loading => &[
                Loading, Lobby, GuestLogin, Terms, PopupEventBanner, GachaMenu,
                StageMap, BattleHud, TutorialDialog,
            ],
            TutorialDialog => &[TutorialDialog, Lobby, StageMap, BattleHud, Loading],
            GachaMenu => &[GachaMenu, GachaConfirm, Lobby, PopupGiftBox, QuickMenu],
            GachaConfirm => &[GachaConfirm, GachaSummon, GachaResult, GachaMenu],
            GachaSummon => &[GachaSummon, GachaResult, Loading],
            GachaResult => &[GachaResult, GachaConfirm, GachaMenu, StageTeamSetup, Lobby],
            StageMap => &[StageMap, StageTeamSetup, BattleHud, Lobby, TutorialDialog],
            StageTeamSetup => &[StageTeamSetup, StageFriendSupport, BattleHud, StageMap],
            StageFriendSupport => &[StageFriendSupport, BattleHud, StageTeamSetup],
            BattleHud => &[BattleHud, BattleClear, Loading],
            BattleClear => &[BattleClear, BattleClearBonus, StageMap, Lobby, GuildLobby, PvpLeague],
            BattleClearBonus => &[BattleClearBonus, PopupReceivedRewards, StageMap, Lobby],
            GuildLobby => &[GuildLobby, GuildRaidReward, BattleHud, Lobby],
            GuildRaidReward => &[GuildRaidReward, GuildLobby, BattleHud, Lobby],
            PvpLeague => &[PvpLeague, PvpRankerInfo, FriendBattleList, Lobby],
            PvpRankerInfo => &[PvpRankerInfo, FriendBattleList, PvpLeague, Lobby],
            FriendBattleList => &[FriendBattleList, StageTeamSetup, PvpLeague, Lobby],
            Unknown => &[Unknown],
        }
    }

    pub fn is_legal_transition(self, to: Screen) -> bool {
        self == to || self.legal_next().contains(&to)
    }
}

/// Status bukti sebuah template kandidat ELERGames.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TemplateEvidence {
    /// Skor NCC terukur di screenshot HP James 2340x1080 dan lolos
    /// threshold. Catatan: sebagian screenshot James berasal dari
    /// keyframe ELERGames yang sama, jadi skor 1,000 bukan bukti
    /// independen penuh — gerbang HP tetap wajib.
    MeasuredOnHpScreenshot,
    /// Layarnya tidak ada di screenshot yang tersedia; skor rendah
    /// karena layar salah, bukan karena template buruk.
    ScreenAbsent,
}

/// Template kandidat dari ELERGames yang terdaftar di core.
/// Hanya yang terukur masuk aset; sisanya dicatat skornya di
/// docs/ARSITEKTUR-REBUILD.md dan tidak dipaksa masuk.
#[derive(Clone, Copy, Debug)]
pub struct CandidateTemplate {
    pub slug: &'static str,
    pub goal: &'static str,
    pub asset_path: &'static str,
    pub center_2340: (u32, u32),
    pub ocr_confidence: f64,
    pub measured_ncc: f64,
    pub threshold: f64,
    pub evidence: TemplateEvidence,
    /// Untuk apa template ini boleh dipakai. Deteksi saja tidak
    /// berarti boleh ditekan: btn_go di panel 7D tidak pernah
    /// ditekan bot (aturan terbukti aplikasi lama).
    pub use_note: &'static str,
}

/// Terukur 2026-12-15 pada 7 screenshot HP James 2340x1080
/// (tools/measure_eler_templates.py, rumus NCC sama dengan vision.rs).
pub const ELER_CANDIDATES: &[CandidateTemplate] = &[
    CandidateTemplate {
        slug: "btn_cancel",
        goal: "00_common_lobby_and_popups",
        asset_path: "assets/templates/eler/btn_cancel.png",
        center_2340: (1058, 813),
        ocr_confidence: 0.853,
        measured_ncc: 0.996,
        threshold: 0.85,
        evidence: TemplateEvidence::MeasuredOnHpScreenshot,
        use_note: "Baru: tombol CANCEL dialog konfirmasi, belum ada padanannya di template aktif",
    },
    CandidateTemplate {
        slug: "btn_ok_eler",
        goal: "00_common_lobby_and_popups",
        asset_path: "assets/templates/eler/btn_ok_eler.png",
        center_2340: (864, 877),
        ocr_confidence: 0.647,
        measured_ncc: 0.956,
        threshold: 0.85,
        evidence: TemplateEvidence::MeasuredOnHpScreenshot,
        use_note: "Kandidat pengganti popup_ok aktif (terukur 0,891 di screenshot yang sama)",
    },
    CandidateTemplate {
        slug: "btn_accept",
        goal: "01_giftbox_and_missions",
        asset_path: "assets/templates/eler/btn_accept.png",
        center_2340: (1711, 512),
        ocr_confidence: 0.848,
        measured_ncc: 1.000,
        threshold: 0.85,
        evidence: TemplateEvidence::MeasuredOnHpScreenshot,
        use_note: "Baru: ACCEPT satuan di Gift Box; skor 1,000 dari keyframe sumber yang sama",
    },
    CandidateTemplate {
        slug: "btn_go",
        goal: "01_giftbox_and_missions",
        asset_path: "assets/templates/eler/btn_go.png",
        center_2340: (1425, 786),
        ocr_confidence: 0.607,
        measured_ncc: 1.000,
        threshold: 0.85,
        evidence: TemplateEvidence::MeasuredOnHpScreenshot,
        use_note: "Deteksi saja: penanda misi belum selesai; tidak pernah ditekan di panel 7D",
    },
];

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn eler_names_map_and_unknown_never_guessed() {
        assert_eq!(Screen::from_eler_name("Lobby / Home Screen"), Screen::Lobby);
        assert_eq!(Screen::from_eler_name("Popup: Gift Box"), Screen::PopupGiftBox);
        assert_eq!(Screen::from_eler_name("Gacha Menu (Gear)"), Screen::GachaMenu);
        assert_eq!(Screen::from_eler_name("Layar Entah"), Screen::Unknown);
    }

    #[test]
    fn legal_flow_new_and_illegal_jump_rejected() {
        // Alur NEW terbukti: lobby -> 7D -> rewards -> gift box -> lobby.
        assert!(Screen::Lobby.is_legal_transition(Screen::Panel7dNew));
        assert!(Screen::Panel7dNew.is_legal_transition(Screen::PopupReceivedRewards));
        assert!(Screen::PopupReceivedRewards.is_legal_transition(Screen::PopupGiftBox));
        assert!(Screen::PopupGiftBox.is_legal_transition(Screen::Lobby));
        // Lompatan ilegal: Gift Box tidak bisa langsung jadi hasil gacha,
        // Terms tidak bisa langsung jadi battle.
        assert!(!Screen::PopupGiftBox.is_legal_transition(Screen::GachaResult));
        assert!(!Screen::Terms.is_legal_transition(Screen::BattleHud));
        assert!(!Screen::Unknown.is_legal_transition(Screen::Lobby));
    }

    #[test]
    fn candidates_all_measured_above_threshold() {
        for c in ELER_CANDIDATES {
            assert_eq!(c.evidence, TemplateEvidence::MeasuredOnHpScreenshot);
            assert!(c.measured_ncc >= c.threshold, "{} {}", c.slug, c.measured_ncc);
        }
    }
}
