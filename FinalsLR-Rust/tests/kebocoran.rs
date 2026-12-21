//! Replay kebocoran alur NEW (docs/AUDIT-2026-12-21-KEBOCORAN.md, A1-A15).
//! Mesin asli diberi layar tiruan dari template asli. Tiap skenario gagal di
//! 1.0.25 dan harus lulus sejak 1.0.26.

use finalslr_core::config::NewConfig;
use finalslr_core::new_engine::{EngineAction, NewEngine};
use finalslr_core::templates::*;
use finalslr_core::vision::RgbFrame;
use finalslr_core::Point;

type Item = (TemplateSpec, u32, u32);

fn frame(items: &[Item]) -> RgbFrame {
    let mut rgb = vec![24u8; 2340 * 1080 * 3];
    for (spec, cx, cy) in items {
        let (ox, oy) = (cx - spec.width / 2, cy - spec.height / 2);
        for y in 0..spec.height {
            for x in 0..spec.width {
                let i = (((oy + y) * 2340 + ox + x) * 3) as usize;
                rgb[i..i + 3].fill(spec.gray[(y * spec.width + x) as usize]);
            }
        }
    }
    RgbFrame::new(2340, 1080, rgb).unwrap()
}
/// Template di tengah ROI-nya sendiri.
fn at(spec: TemplateSpec) -> Item {
    (spec, spec.roi.x + spec.roi.w / 2, spec.roi.y + spec.roi.h / 2)
}
fn blank() -> RgbFrame {
    frame(&[])
}
fn portrait() -> RgbFrame {
    RgbFrame::new(1080, 2340, vec![24u8; 1080 * 2340 * 3]).unwrap()
}
const X: Item = (TUTUP_POPUP, 1964, 76);
const GIFT_ICON: Item = (HOME_GIFTBOX, 1778, 922);
const GIFT_PANEL: Item = (GIFTBOX_HEADER, 750, 150);
fn lobby() -> RgbFrame {
    frame(&[GIFT_ICON, (HOME_7D, 2180, 500), (HOME_GACHA, 1573, 306)])
}
fn lobby_with(item: Item) -> RgbFrame {
    frame(&[GIFT_ICON, (HOME_7D, 2180, 500), (HOME_GACHA, 1573, 306), item])
}
fn lobby_no7d() -> RgbFrame {
    frame(&[GIFT_ICON, (HOME_GACHA, 1573, 306)])
}
fn panel7d() -> RgbFrame {
    frame(&[X, (NEW_PLAYERS_GLOW, 1510, 876)])
}
fn gift_empty() -> RgbFrame {
    frame(&[GIFT_PANEL, X])
}
fn gacha() -> RgbFrame {
    frame(&[(GACHA_HEADER, 329, 72)])
}
fn loading() -> RgbFrame {
    frame(&[(LOADING_USER, 1207, 926)])
}
fn login() -> RgbFrame {
    frame(&[(LOGIN_GUEST, 1132, 961)])
}
fn network() -> RgbFrame {
    frame(&[at(ERROR_UNSTABLE_NETWORK), at(ERROR_RETRY)])
}
fn popup_ok() -> RgbFrame {
    frame(&[at(POPUP_OK)])
}
/// Panel Gift Box dengan Accept All berwarna (aktif) + item lain.
fn gift_full(items: &[Item]) -> RgbFrame {
    let mut all = vec![GIFT_PANEL, X, at(GIFTBOX_ACCEPT_ALL)];
    all.extend_from_slice(items);
    let mut rgb = frame(&all).rgb.clone();
    let (s, (_, cx, cy)) = (GIFTBOX_ACCEPT_ALL, at(GIFTBOX_ACCEPT_ALL));
    for y in cy - s.height / 2..cy + s.height / 2 {
        for x in cx - s.width / 2..cx + s.width / 2 {
            let i = ((y * 2340 + x) * 3) as usize;
            rgb[i] /= 3;
            rgb[i + 2] /= 3;
        }
    }
    RgbFrame::new(2340, 1080, rgb).unwrap()
}

/// Kapan layar tiruan pindah ke langkah berikut.
enum Until {
    /// Mesin menulis log dengan awalan ini.
    Log(&'static str),
    /// Sekian ms sejak langkah ini pertama tampil.
    Ms(u64),
    /// Layar terakhir, tampil terus.
    End,
}
use Until::{End, Log, Ms};

struct Run {
    end: String,
    ms: u64,
    log: Vec<(u64, String)>,
    taps: Vec<(u64, Point)>,
    backs: u32,
}
impl Run {
    fn count(&self, action: &str) -> usize {
        self.log.iter().filter(|(_, a)| a == action).count()
    }
    fn at(&self, action: &str) -> u64 {
        self.log.iter().find(|(_, a)| a == action)
            .unwrap_or_else(|| panic!("log {action} tidak ada: {:?}", self.log)).0
    }
}

/// Jalankan mesin dengan urutan layar tiruan sampai terminal atau `max` ms.
fn play_from(e: &mut NewEngine, start: u64, step: u64, max: u64,
             script: &[(&RgbFrame, Until)]) -> Run {
    let mut run = Run { end: "belum selesai".into(), ms: 0, log: vec![], taps: vec![], backs: 0 };
    let (mut now, mut at, mut shown) = (start, 0usize, None);
    while now - start <= max {
        let since = *shown.get_or_insert(now);
        if matches!(script[at].1, Ms(ms) if now - since >= ms) {
            at += 1;
            shown = Some(now);
        }
        let out = e.poll(now, script[at].0);
        run.ms = now - start;
        run.log.extend(out.logs.iter().map(|l| (now - start, l.action.clone())));
        match out.action {
            EngineAction::Fail { code } => {
                run.end = format!("GAGAL {code}");
                return run;
            }
            EngineAction::Tap { point, .. } => run.taps.push((now - start, point)),
            EngineAction::Back { .. } => run.backs += 1,
            _ => {}
        }
        if let Some(outcome) = out.terminal_outcome {
            run.end = format!("SELESAI {outcome}");
            return run;
        }
        if let Log(prefix) = script[at].1 {
            if out.logs.iter().any(|l| l.action.starts_with(prefix)) {
                at += 1;
                shown = None;
            }
        }
        now += step;
    }
    run
}
fn play(script: &[(&RgbFrame, Until)]) -> Run {
    play_from(&mut engine(true), 0, 400, 200_000, script)
}
fn engine(claim_7d: bool) -> NewEngine {
    NewEngine::new(NewConfig {
        checked_accounts: vec!["Uji".into()],
        claim_7d,
        ..Default::default()
    })
}
/// Akun tanpa 7D: lobby langsung membuka Gift Box.
fn play_gift(script: &[(&RgbFrame, Until)]) -> Run {
    play_from(&mut engine(false), 0, 400, 200_000, script)
}

// ---- 7D ----

#[test]
fn a1_popup_x_susulan_lalu_7d_tetap_dibuka() {
    let (l, x, p, g, k) = (lobby(), frame(&[X]), panel7d(), gift_empty(), gacha());
    let r = play(&[(&l, Log("lobby-terdeteksi")), (&x, Log("popup-susulan-7d")),
        (&l, Log("buka-7d")), (&p, Log("tiket-sudah-di-claim")), (&l, Log("giftbox-buka")),
        (&g, Log("giftbox-kosong")), (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert_eq!(r.count("buka-7d"), 1);
}

#[test]
fn a1_popup_biru_susulan_bukan_panel_7d() {
    // Banner biru di area slot attendance: tetap popup, bukan panel 7D.
    let mut rgb = frame(&[X]).rgb.clone();
    for y in 800..940usize {
        for x in 700..1700usize {
            let i = (y * 2340 + x) * 3;
            rgb[i..i + 3].copy_from_slice(&[20, 90, 230]);
        }
    }
    let biru = RgbFrame::new(2340, 1080, rgb).unwrap();
    let l = lobby();
    let r = play_from(&mut engine(true), 0, 400, 20_000, &[(&l, Log("lobby-terdeteksi")),
        (&biru, Log("popup-susulan-7d")), (&l, End)]);
    assert!(r.count("buka-7d") >= 1, "{} {:?}", r.end, r.log);
}

#[test]
fn a1_popup_susulan_lambat_tertutup_tidak_gagal() {
    // HP lambat: popup baru hilang 4 dtk sesudah X pertama.
    let (l, x) = (lobby(), frame(&[X]));
    let r = play_from(&mut engine(true), 0, 400, 15_000, &[(&l, Log("lobby-terdeteksi")),
        (&x, Ms(4_400)), (&l, End)]);
    assert!(r.count("buka-7d") >= 1, "{} {:?}", r.end, r.log);
}

#[test]
fn a2_popup_ok_saja_sebelum_7d_ditekan() {
    let (l, ok) = (lobby(), popup_ok());
    let r = play_from(&mut engine(true), 0, 400, 20_000, &[(&l, Log("lobby-terdeteksi")),
        (&ok, Log("popup-susulan-7d")), (&l, End)]);
    assert!(r.count("buka-7d") >= 1, "{} {:?}", r.end, r.log);
}

#[test]
fn a2_popup_ok_di_atas_lobby_ditekan_bila_ikon_7d_tidak_merespons() {
    // Lobby redup di belakang popup: ikon 7D terbaca tapi tidak bisa ditekan.
    let (l, ok, p, g, k) = (lobby(), lobby_with(at(POPUP_OK)), panel7d(), gift_empty(), gacha());
    let r = play(&[(&ok, Log("popup-susulan-7d")), (&l, Log("buka-7d")),
        (&p, Log("tiket-sudah-di-claim")), (&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert!(r.at("buka-7d") < r.at("popup-susulan-7d"), "{:?}", r.log);
}

#[test]
fn a2_benda_mirip_ok_di_lobby_tidak_ditekan_selama_ikon_merespons() {
    let mirip = (POPUP_OK, 900, 700);
    let (l, p, g, k) = (lobby_with(mirip), panel7d(), gift_empty(), gacha());
    let r = play(&[(&l, Log("buka-7d")), (&l, Ms(800)), (&p, Log("tiket-sudah-di-claim")),
        (&l, Log("giftbox-buka")), (&l, Ms(800)), (&g, Log("giftbox-kosong")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert_eq!(r.count("popup-susulan-7d") + r.count("popup-sesudah-lobby"), 0, "{:?}", r.log);
}

#[test]
fn a2_benda_mirip_ok_tidak_menghalangi_vonis_7d_tidak_ada() {
    let l = frame(&[GIFT_ICON, (HOME_GACHA, 1573, 306), (POPUP_OK, 900, 700)]);
    let r = play_from(&mut engine(true), 0, 400, 30_000, &[(&l, End)]);
    assert_eq!(r.count("7d-tidak-ada"), 1, "{} {:?}", r.end, r.log);
    assert!(r.count("popup-susulan-7d") <= 3, "{:?}", r.log);
}

#[test]
fn a2_dialog_ber_cancel_tidak_pernah_di_ok() {
    // Dialog pilihan (posisi tombol dari dialog keluar game di HP).
    let ok = (POPUP_OK, 1330, 725);
    let (l, dialog) = (lobby(), frame(&[ok, (END_GAME_CANCEL, 1100, 725)]));
    for r in [
        play_from(&mut engine(true), 0, 400, 30_000,
            &[(&l, Log("lobby-terdeteksi")), (&dialog, End)]),
        play_from(&mut engine(false), 0, 400, 30_000,
            &[(&l, Log("giftbox-buka")), (&dialog, End)]),
    ] {
        assert!(!r.taps.iter().any(|(_, p)| p.x.abs_diff(ok.1) < 70 && p.y.abs_diff(ok.2) < 52),
            "OK ditekan di dialog pilihan: {:?}", r.log);
    }
}

#[test]
fn a3_ikon_7d_hilang_sesudah_ditekan_lanjut_gift_box() {
    let (l, n, g, k) = (lobby(), lobby_no7d(), gift_empty(), gacha());
    let r = play(&[(&l, Log("buka-7d")), (&n, Log("giftbox-buka")), (&g, Log("giftbox-kosong")),
        (&n, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert_eq!(r.count("7d-tidak-ada"), 1);
    assert!(r.ms < 30_000, "{} ms", r.ms);
}

#[test]
fn a3_ikon_7d_berkedip_tidak_divonis_hilang() {
    // Ikon muncul lagi di tengah jendela 9 dtk: 7D dibuka, bukan dilewati.
    let (l, n) = (lobby(), lobby_no7d());
    let r = play_from(&mut engine(true), 0, 400, 14_000, &[(&l, Log("buka-7d")),
        (&n, Ms(7_000)), (&l, Ms(400)), (&n, End)]);
    assert_eq!(r.count("7d-tidak-ada"), 0, "{:?}", r.log);
}

#[test]
fn a4_panel_7d_terputus_dibuka_ulang() {
    // Panel sempat terlihat, dialog jaringan, lalu game balik ke lobby.
    let (l, p, n, g, k) = (lobby(), panel7d(), network(), gift_empty(), gacha());
    let r = play(&[(&l, Log("buka-7d")), (&p, Ms(400)), (&n, Log("error-retry")),
        (&l, Log("buka-7d")), (&p, Log("tiket-sudah-di-claim")), (&l, Log("giftbox-buka")),
        (&g, Log("giftbox-kosong")), (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
}

#[test]
fn a7_ikon_7d_muncul_sesudah_gift_box_dikerjakan() {
    let (l, n, p, g, k) = (lobby(), lobby_no7d(), panel7d(), gift_empty(), gacha());
    let r = play(&[(&n, Log("giftbox-buka")), (&g, Log("giftbox-kosong")), (&l, Log("buka-7d")),
        (&p, Log("tiket-sudah-di-claim")), (&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert_eq!(r.count("7d-muncul-lagi"), 1);
    assert_eq!(r.count("tiket-sudah-di-claim"), 1);
}

#[test]
fn a7_claim_pertama_tetap_tercatat_claimed() {
    // Gift Box pertama ada isinya, sesudah 7D susulan kosong: hasil tetap claimed.
    let (l, n, p, g, k) = (lobby(), lobby_no7d(), panel7d(), gift_empty(), gacha());
    let isi = frame(&[GIFT_PANEL, X, at(BTN_ACCEPT)]);
    let r = play(&[(&n, Log("giftbox-buka")), (&isi, Log("giftbox-accept-satuan")),
        (&g, Log("giftbox-kosong")), (&l, Log("buka-7d")), (&p, Log("tiket-sudah-di-claim")),
        (&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")), (&l, Log("buka-menu-gacha")),
        (&k, End)]);
    assert_eq!(r.end, "SELESAI claimed", "{:?}", r.log);
}

#[test]
fn a16_isi_panel_telat_tampil_tidak_ditutup() {
    // X panel tampil 1 dtk lebih dulu daripada isinya, tiap kali dibuka.
    let (l, x, p, g, k) = (lobby(), frame(&[X]), panel7d(), gift_empty(), gacha());
    let r = play(&[(&l, Log("buka-7d")), (&x, Ms(1_000)), (&p, Log("tiket-sudah-di-claim")),
        (&l, Log("giftbox-buka")), (&x, Ms(1_000)), (&g, Log("giftbox-kosong")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert_eq!((r.count("panel-belum-terbukti"), r.count("popup-sesudah-lobby")), (0, 0),
        "{:?}", r.log);
}

// ---- Terlempar keluar lobby, loading, jaringan ----

#[test]
fn a5_terlempar_ke_login_dikenali_tanpa_back() {
    for layar in [login(), frame(&[at(TAP_TO_START)])] {
        let (l, g) = (lobby(), gift_empty());
        // Saat 7D.
        let r = play(&[(&l, Log("buka-7d")), (&layar, End)]);
        assert_eq!((r.end.as_str(), r.backs), ("GAGAL SESSION_DROPPED", 0), "{:?}", r.log);
        // Saat membuka Gift Box.
        let r = play_gift(&[(&l, Log("giftbox-buka")), (&layar, End)]);
        assert_eq!((r.end.as_str(), r.backs), ("GAGAL SESSION_DROPPED", 0), "{:?}", r.log);
        // Saat pulang dari Gift Box.
        let r = play_gift(&[(&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")), (&layar, End)]);
        assert_eq!((r.end.as_str(), r.backs), ("GAGAL SESSION_DROPPED", 0), "{:?}", r.log);
    }
}

#[test]
fn a6_loading_menghentikan_jam_tahap() {
    let (l, g, m, k) = (lobby(), gift_empty(), loading(), gacha());
    // Loading 40 dtk saat membuka Gift Box (jatah 30 dtk) dan saat pulang (25 dtk).
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&m, Ms(40_000)), (&g, Log("giftbox-kosong")),
        (&m, Ms(40_000)), (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!((r.end.as_str(), r.backs), ("SELESAI empty", 1), "{:?}", r.log);
}

#[test]
fn a6_loading_tanpa_akhir_tetap_berhenti() {
    let (l, m) = (lobby(), loading());
    let r = play_from(&mut engine(true), 0, 2_000, 600_000, &[(&l, Log("buka-7d")), (&m, End)]);
    assert_eq!(r.end, "GAGAL SEVEN_DAY_UNVERIFIED");
    assert!((200_000..=230_000).contains(&r.ms), "{} ms", r.ms);
}

#[test]
fn a6_dialog_jaringan_tidak_memakan_jatah_tahap() {
    let (l, n, g, p, k) = (lobby(), network(), gift_empty(), panel7d(), gacha());
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&n, Ms(35_000)), (&g, Log("giftbox-kosong")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    // 7D: lobby 25 dtk, dialog 45 dtk, lalu panel muncul (jatah 60 dtk).
    let r = play(&[(&l, Log("buka-7d")), (&n, Ms(45_000)), (&blank(), Ms(800)), (&p, Ms(200)),
        (&p, Log("tiket-sudah-di-claim")), (&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
}

#[test]
fn a14_gangguan_jaringan_pendek_yang_pulih_tidak_menghabiskan_jatah() {
    // 3 dtk putus tiap 40 dtk, selalu pulih, selama masuk game.
    let (n, b) = (network(), blank());
    let mut script = Vec::new();
    for _ in 0..6 {
        script.push((&n, Ms(3_000)));
        script.push((&b, Ms(37_000)));
    }
    script.push((&b, End));
    let r = play_from(&mut engine(true), 0, 500, 239_000, &script);
    assert_eq!(r.end, "belum selesai", "{:?}", r.log);
    assert_eq!(r.count("error-retry"), 6);
}

#[test]
fn a15_dialog_keluar_game_macet_tidak_ditekan_ratusan_kali() {
    let (l, d) = (lobby(), frame(&[at(END_GAME_TEXT), at(END_GAME_CANCEL)]));
    let r = play_from(&mut engine(true), 0, 1_000, 60_000,
        &[(&l, Log("lobby-terdeteksi")), (&d, End)]);
    assert_eq!(r.end, "GAGAL END_GAME_STUCK", "{} tap", r.taps.len());
    assert_eq!(r.count("dialog-keluar-game-cancel"), 8);
}

// ---- Gift Box ----

#[test]
fn a2_popup_ok_saja_sebelum_gift_box_terbuka_ditekan() {
    let (l, ok, g, k) = (lobby(), popup_ok(), gift_empty(), gacha());
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&ok, Log("popup-sesudah-lobby")),
        (&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")), (&l, Log("buka-menu-gacha")),
        (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
}

#[test]
fn a9_popup_menutupi_gift_box_tidak_ditembus_tap_buta() {
    // Popup lambat tertutup (4 dtk): tidak ada tap di titik ikon selama tertutup.
    let (l, x, g, k) = (lobby(), frame(&[X]), gift_empty(), gacha());
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&x, Ms(4_400)), (&l, Log("giftbox-buka")),
        (&g, Log("giftbox-kosong")), (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    let (buka, lagi) = (r.at("giftbox-buka"), r.log.iter().filter(|(_, a)| a == "giftbox-buka")
        .nth(1).expect("dibuka ulang dari ikon").0);
    assert!(!r.taps.iter().any(|(t, p)| *t > buka && *t < lagi && p.x.abs_diff(1778) < 60
        && p.y > 860), "tap buta di ikon tertutup: {:?}", r.taps);
}

#[test]
fn a10_satu_item_sisa_sesudah_accept_all_diklaim_satuan() {
    let (l, k) = (lobby(), gacha());
    let isi = gift_full(&[]);
    let ok = frame(&[GIFT_PANEL, at(POPUP_OK)]);
    let sisa = frame(&[GIFT_PANEL, X, at(BTN_ACCEPT)]);
    // Item sisa hilang sesudah ACCEPT satuan: claimed.
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&isi, Log("giftbox-accept-all")),
        (&ok, Log("giftbox-accept-ok")), (&sisa, Log("giftbox-accept-satuan-sisa")),
        (&gift_empty(), Log("giftbox-selesai")), (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI claimed", "{:?}", r.log);
    assert_eq!(r.count("giftbox-accept-satuan-sisa"), 1);
    // Item tidak mau hilang: sisa claim manual, bukan Sukses.
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&isi, Log("giftbox-accept-all")),
        (&ok, Log("giftbox-accept-ok")), (&sisa, Log("giftbox-sisa-claim-manual")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI leftover-manual", "{:?}", r.log);
}

#[test]
fn a11_layar_kosong_sesudah_ok_bukan_bukti_claim() {
    // Claim gagal di server: OK, 1,5 dtk kosong, lalu item masih penuh.
    let (l, k, b) = (lobby(), gacha(), blank());
    let isi = gift_full(&[at(BTN_ACCEPT)]);
    let ok = frame(&[GIFT_PANEL, at(POPUP_OK)]);
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&isi, Log("giftbox-accept-all")),
        (&ok, Log("giftbox-accept-ok")), (&b, Ms(1_600)), (&isi, Log("giftbox-sisa-claim-manual")),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI leftover-manual", "{:?}", r.log);
}

#[test]
fn a12_dua_layar_congratulations_lambat_tidak_macet() {
    // Tiap layar butuh 2 tap OK sebelum tertutup.
    let (l, k) = (lobby(), gacha());
    let isi = gift_full(&[]);
    let ok = frame(&[GIFT_PANEL, at(POPUP_OK)]);
    let sisa = frame(&[GIFT_PANEL, X, at(BTN_ACCEPT)]);
    let selamat = frame(&[at(TITLE_YOU_GOT_REWARDS), at(POPUP_OK_REWARDS)]);
    let r = play_from(&mut engine(false), 0, 900, 200_000, &[(&l, Log("giftbox-buka")),
        (&isi, Log("giftbox-accept-all")), (&ok, Log("giftbox-accept-ok")),
        (&selamat, Ms(1_800)), (&sisa, Log("giftbox-accept-satuan-sisa")), (&selamat, Ms(1_800)),
        (&gift_empty(), Log("giftbox-selesai")), (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI claimed", "{:?}", r.log);
    assert_eq!(r.count("giftbox-congratulations-ok"), 4);
}

// ---- Pulang ke lobby dan Catat ----

#[test]
fn a8_pulang_lambat_ditunggu_sampai_jatah_habis() {
    let (l, g, b, k) = (lobby(), gift_empty(), blank(), gacha());
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")), (&b, Ms(18_000)),
        (&l, Log("buka-menu-gacha")), (&k, End)]);
    assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
    assert!(r.backs <= 4, "3 Back pulang + 1 keluar gacha, dapat {}", r.backs);
    // Lobby tidak pernah kembali: tetap gagal jelas di 25 dtk.
    let r = play_gift(&[(&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")), (&b, End)]);
    assert_eq!(r.end, "GAGAL GIFTBOX_EXIT_LOST");
    assert!(r.ms - r.at("giftbox-kosong-sudah-claim") <= 27_000, "{} ms", r.ms);
}

#[test]
fn a13_catat_tidak_pernah_menggagalkan_akun() {
    let (l, g, h, n) = (lobby(), gift_empty(), portrait(), network());
    // Game mati atau jaringan putus sesudah claim beres.
    for (layar, batas) in [(&h, 12_000u64), (&n, 60_000)] {
        let r = play_gift(&[(&l, Log("giftbox-buka")), (&g, Log("giftbox-kosong")),
            (&l, Log("kembali-lobby-terbukti")), (layar, End)]);
        assert_eq!(r.end, "SELESAI empty", "{:?}", r.log);
        assert!(r.ms - r.at("kembali-lobby-terbukti") <= batas, "{} ms", r.ms);
    }
}
