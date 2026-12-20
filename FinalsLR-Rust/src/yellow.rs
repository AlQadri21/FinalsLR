//! Klasifikasi akun KUNING / BUKAN_KUNING / TIDAK_DIKENAL, siap
//! kalibrasi dari screenshot HP.
//!
//! Akun kuning hanya aman untuk claim NEW; REROLL atas akun kuning
//! dilarang, dan yang tidak dikenal tidak boleh ditebak — skip aman.
//!
//! BELUM TERKALIBRASI: ROI indikator kuning dan ambang warnanya
//! belum diukur dari screenshot lobby kuning vs bukan kuning.
//! Config bawaan [`YellowConfig::uncalibrated`] selalu menghasilkan
//! [`YellowClass::TidakDikenal`], dan [`gate_decision`] dengan
//! `calibrated = false` selalu [`YellowGateDecision::LanjutSepertiSekarang`]
//! — perilaku bot sekarang tidak berubah sedikit pun sampai James
//! mengkalibrasi ROI + ambang dari screenshot HP asli.

use crate::gate::Feature;
use crate::vision::{Rect, RgbFrame};

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum YellowClass {
    Kuning,
    BukanKuning,
    /// Belum terkalibrasi, ROI tidak valid, atau warna ambigu.
    /// Tidak pernah ditebak jadi kuning/bukan.
    TidakDikenal,
}

impl YellowClass {
    pub fn label_id(self) -> &'static str {
        match self {
            YellowClass::Kuning => "Kuning",
            YellowClass::BukanKuning => "Bukan kuning",
            YellowClass::TidakDikenal => "Tidak dikenal",
        }
    }

    /// Kode stabil untuk log.
    pub fn code(self) -> &'static str {
        match self {
            YellowClass::Kuning => "KUNING",
            YellowClass::BukanKuning => "BUKAN_KUNING",
            YellowClass::TidakDikenal => "TIDAK_DIKENAL",
        }
    }
}

/// Config indikator kuning: ROI + ambang warna. Semua ambang bisa
/// diatur saat kalibrasi; nilai bawaan di bawah hanya titik awal
/// masuk akal untuk warna kuning, BUKAN hasil ukur layar game.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct YellowConfig {
    /// ROI indikator kuning di kanvas 2340x1080. None = belum diukur.
    pub roi: Option<Rect>,
    /// Hanya true sesudah ROI + ambang diukur dari screenshot HP
    /// lobby kuning dan bukan kuning. Selama false, klasifikasi
    /// selalu TidakDikenal apa pun isi frame-nya.
    pub calibrated: bool,
    /// Rentang hue kuning dalam derajat (0..360).
    pub hue_min_deg: f32,
    pub hue_max_deg: f32,
    /// Saturasi HSV minimum (0..=1); di bawah ini warna terlalu pudar.
    pub min_saturation: f32,
    /// Value HSV minimum (0..=1); di bawah ini terlalu gelap.
    pub min_value: f32,
    /// Dominansi RGB minimum: `min(R,G) - B` harus >= nilai ini.
    /// Kuning sejati R dan G tinggi, B rendah.
    pub min_dominance: i16,
    /// Rasio piksel kuning di ROI minimum untuk vonis Kuning.
    pub kuning_ratio_min: f64,
    /// Rasio piksel kuning maksimum untuk vonis BukanKuning.
    /// Di antara kedua rasio ini: ambigu, TidakDikenal.
    pub bukan_ratio_max: f64,
}

impl Default for YellowConfig {
    fn default() -> Self {
        Self::uncalibrated()
    }
}

impl YellowConfig {
    /// Config bawaan belum terkalibrasi: tanpa ROI, calibrated
    /// false. Ambang di sini titik awal kalibrasi, bukan hasil ukur.
    pub fn uncalibrated() -> Self {
        Self {
            roi: None,
            calibrated: false,
            hue_min_deg: 35.0,
            hue_max_deg: 70.0,
            min_saturation: 0.35,
            min_value: 0.35,
            min_dominance: 40,
            kuning_ratio_min: 0.55,
            bukan_ratio_max: 0.20,
        }
    }

    /// Config terkalibrasi dengan ROI hasil ukur screenshot HP dan
    /// ambang bawaan sebagai titik awal penyesuaian.
    pub fn calibrated_with_roi(roi: Rect) -> Self {
        Self { roi: Some(roi), calibrated: true, ..Self::uncalibrated() }
    }

    /// ROI badge LEVEL terukur dari screenshot HP James
    /// 2026-12-15: badge emas LEVEL 3, rasio piksel kuning di
    /// ROI x200..330,y40..160 adalah 0,739. Badge ELERGames
    /// LEVEL 28 berwarna biru gelap dengan digit cyan.
    ///
    /// SENGAJA calibrated = false: badge emas ini belum terbukti
    /// indikator akun kuning. Semua akun baru James level 3
    /// badge-nya emas, termasuk akun hasil reroll, jadi warna
    /// badge lebih mungkin tingkatan level (emas level rendah,
    /// biru level lebih tinggi) daripada penanda akun kuning.
    /// Mengaktifkan gerbang dari bahan ini akan memblokir REROLL
    /// akun baru yang normal. Gerbang baru boleh aktif sesudah
    /// James mengirim screenshot lobby akun yang dia tahu kuning
    /// dan akun bukan kuning pada level yang sama.
    pub fn gold_badge_measured() -> Self {
        Self {
            roi: Some(Rect { x: 200, y: 40, w: 130, h: 120 }),
            calibrated: false,
            ..Self::uncalibrated()
        }
    }

    fn thresholds_valid(&self) -> bool {
        (0.0..=360.0).contains(&self.hue_min_deg)
            && (0.0..=360.0).contains(&self.hue_max_deg)
            && self.hue_min_deg <= self.hue_max_deg
            && (0.0..=1.0).contains(&self.min_saturation)
            && (0.0..=1.0).contains(&self.min_value)
            && (0.0..=1.0).contains(&self.kuning_ratio_min)
            && (0.0..=1.0).contains(&self.bukan_ratio_max)
            && self.bukan_ratio_max < self.kuning_ratio_min
    }
}

/// Hasil klasifikasi beserta angka mentahnya, untuk kalibrasi.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct YellowReading {
    pub class: YellowClass,
    /// Rasio piksel yang cocok kuning di ROI; None bila tidak
    /// terkalibrasi/ROI tidak valid sehingga tidak dihitung.
    pub yellow_ratio: Option<f64>,
    pub sampled_pixels: usize,
    pub calibrated: bool,
}

/// Apakah satu piksel cocok kuning menurut ambang config.
/// Mengabaikan flag calibrated/ROI: ini alat ukur untuk kalibrasi,
/// vonis akun tetap lewat [`classify_yellow`].
pub fn pixel_matches_yellow(rgb: (u8, u8, u8), config: &YellowConfig) -> bool {
    let (r, g, b) = (rgb.0 as i16, rgb.1 as i16, rgb.2 as i16);
    if r.min(g) - b < config.min_dominance {
        return false;
    }
    let (hue, saturation, value) = rgb_to_hsv(rgb);
    (config.hue_min_deg..=config.hue_max_deg).contains(&hue)
        && saturation >= config.min_saturation
        && value >= config.min_value
}

fn rgb_to_hsv((r, g, b): (u8, u8, u8)) -> (f32, f32, f32) {
    let (r, g, b) = (r as f32 / 255.0, g as f32 / 255.0, b as f32 / 255.0);
    let max = r.max(g).max(b);
    let min = r.min(g).min(b);
    let delta = max - min;
    let hue = if delta == 0.0 {
        0.0
    } else if max == r {
        60.0 * (((g - b) / delta) % 6.0)
    } else if max == g {
        60.0 * ((b - r) / delta + 2.0)
    } else {
        60.0 * ((r - g) / delta + 4.0)
    };
    let hue = if hue < 0.0 { hue + 360.0 } else { hue };
    let saturation = if max == 0.0 { 0.0 } else { delta / max };
    (hue, saturation, max)
}

/// Klasifikasi akun dari frame. Belum terkalibrasi, ROI hilang/
/// meluber, atau ambang tidak masuk akal -> TidakDikenal.
pub fn classify_yellow(frame: &RgbFrame, config: &YellowConfig) -> YellowClass {
    classify_yellow_detailed(frame, config).class
}

pub fn classify_yellow_detailed(frame: &RgbFrame, config: &YellowConfig) -> YellowReading {
    let unknown = YellowReading {
        class: YellowClass::TidakDikenal,
        yellow_ratio: None,
        sampled_pixels: 0,
        calibrated: config.calibrated,
    };
    if !config.calibrated || !config.thresholds_valid() {
        return unknown;
    }
    let Some(roi) = config.roi else {
        return unknown;
    };
    if roi.w == 0
        || roi.h == 0
        || roi.x.checked_add(roi.w).map_or(true, |end| end > frame.width)
        || roi.y.checked_add(roi.h).map_or(true, |end| end > frame.height)
    {
        return unknown;
    }
    let mut yellow = 0usize;
    for y in roi.y..roi.y + roi.h {
        for x in roi.x..roi.x + roi.w {
            if pixel_matches_yellow(frame.pixel(x, y), config) {
                yellow += 1;
            }
        }
    }
    let sampled = (roi.w * roi.h) as usize;
    let ratio = yellow as f64 / sampled as f64;
    let class = if ratio >= config.kuning_ratio_min {
        YellowClass::Kuning
    } else if ratio <= config.bukan_ratio_max {
        YellowClass::BukanKuning
    } else {
        YellowClass::TidakDikenal
    };
    YellowReading {
        class,
        yellow_ratio: Some(ratio),
        sampled_pixels: sampled,
        calibrated: true,
    }
}

/// Keputusan gerbang kuning untuk satu mode bot.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum YellowGateDecision {
    /// Belum terkalibrasi, atau terkalibrasi bukan kuning: jalan
    /// persis seperti perilaku bot sekarang.
    LanjutSepertiSekarang,
    /// Terkalibrasi kuning + NEW: hanya claim NEW yang aman.
    ClaimAmanNew,
    /// Terkalibrasi kuning + REROLL: dilarang, akun kuning tidak
    /// pernah di-reroll/di-reset.
    RerollDilarangKuning,
    /// Terkalibrasi tapi tidak dikenal/ambigu: skip aman, jangan
    /// tebak, jangan reset.
    SkipTidakDikenal,
}

impl YellowGateDecision {
    pub fn label_id(self) -> &'static str {
        match self {
            YellowGateDecision::LanjutSepertiSekarang => "Lanjut seperti sekarang",
            YellowGateDecision::ClaimAmanNew => "Akun kuning, hanya claim NEW yang aman",
            YellowGateDecision::RerollDilarangKuning => {
                "Akun kuning, REROLL dilarang"
            }
            YellowGateDecision::SkipTidakDikenal => {
                "Kuning tidak dikenal, skip aman jangan tebak"
            }
        }
    }

    /// Kode stabil untuk log.
    pub fn code(self) -> &'static str {
        match self {
            YellowGateDecision::LanjutSepertiSekarang => "LANJUT_SEPERTI_SEKARANG",
            YellowGateDecision::ClaimAmanNew => "NEW_CLAIM_AMAN",
            YellowGateDecision::RerollDilarangKuning => "REROLL_DILARANG_KUNING",
            YellowGateDecision::SkipTidakDikenal => "SKIP_TIDAK_DIKENAL",
        }
    }

    /// True bila keputusan ini menghentikan mode yang diminta
    /// (REROLL atas kuning, atau skip karena tidak dikenal).
    pub fn menghentikan(self) -> bool {
        matches!(
            self,
            YellowGateDecision::RerollDilarangKuning
                | YellowGateDecision::SkipTidakDikenal
        )
    }
}

/// Gerbang kuning. Selama belum terkalibrasi keputusan selalu
/// LanjutSepertiSekarang untuk mode dan kelas apa pun, jadi
/// memasang gerbang ini sekarang tidak mengubah perilaku bot.
/// Sesudah terkalibrasi: kuning hanya claim aman di NEW dan
/// dilarang di REROLL; tidak dikenal selalu skip aman; bukan
/// kuning lanjut normal di kedua mode.
pub fn gate_decision(
    mode: Feature,
    class: YellowClass,
    calibrated: bool,
) -> YellowGateDecision {
    if !calibrated {
        return YellowGateDecision::LanjutSepertiSekarang;
    }
    match (mode, class) {
        (_, YellowClass::BukanKuning) => YellowGateDecision::LanjutSepertiSekarang,
        (Feature::New, YellowClass::Kuning) => YellowGateDecision::ClaimAmanNew,
        (Feature::Reroll, YellowClass::Kuning) => {
            YellowGateDecision::RerollDilarangKuning
        }
        (_, YellowClass::TidakDikenal) => YellowGateDecision::SkipTidakDikenal,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const ROI: Rect = Rect { x: 10, y: 10, w: 40, h: 20 };

    /// Frame 100x60 latar abu, ROI diisi warna per kolom: kolom
    /// x < split kuning, sisanya warna lain.
    fn frame_roi_split(split: u32, other: (u8, u8, u8)) -> RgbFrame {
        let (w, h) = (100u32, 60u32);
        let mut rgb = vec![0u8; (w * h * 3) as usize];
        for y in 0..h {
            for x in 0..w {
                let color = if (ROI.x..ROI.x + ROI.w).contains(&x)
                    && (ROI.y..ROI.y + ROI.h).contains(&y)
                {
                    if x < ROI.x + split {
                        (245, 200, 40) // kuning sintetis
                    } else {
                        other
                    }
                } else {
                    (90, 90, 90)
                };
                let i = ((y * w + x) * 3) as usize;
                rgb[i..i + 3].copy_from_slice(&[color.0, color.1, color.2]);
            }
        }
        RgbFrame::new(w, h, rgb).unwrap()
    }

    #[test]
    fn piksel_kuning_bukan_dan_ambigu() {
        let config = YellowConfig::uncalibrated();
        // Kuning jenuh: cocok.
        assert!(pixel_matches_yellow((245, 200, 40), &config));
        assert!(pixel_matches_yellow((255, 215, 0), &config));
        // Biru, abu, putih, merah, hijau: bukan kuning.
        assert!(!pixel_matches_yellow((40, 90, 220), &config));
        assert!(!pixel_matches_yellow((128, 128, 128), &config));
        assert!(!pixel_matches_yellow((250, 250, 245), &config));
        assert!(!pixel_matches_yellow((220, 40, 40), &config));
        assert!(!pixel_matches_yellow((40, 200, 80), &config));
        // Kuning pudar/gelap: di bawah ambang saturasi/value/dominansi.
        assert!(!pixel_matches_yellow((200, 190, 150), &config));
        assert!(!pixel_matches_yellow((60, 50, 10), &config));
    }

    #[test]
    fn klasifikasi_sintetis_kuning_bukan_ambigu() {
        let config = YellowConfig::calibrated_with_roi(ROI);
        // ROI kuning penuh.
        let frame = frame_roi_split(ROI.w, (40, 90, 220));
        let reading = classify_yellow_detailed(&frame, &config);
        assert_eq!(reading.class, YellowClass::Kuning);
        assert_eq!(reading.yellow_ratio, Some(1.0));
        assert_eq!(reading.sampled_pixels, (ROI.w * ROI.h) as usize);
        // ROI biru penuh: bukan kuning.
        let frame = frame_roi_split(0, (40, 90, 220));
        assert_eq!(classify_yellow(&frame, &config), YellowClass::BukanKuning);
        // Setengah kuning: di antara kedua rasio, ambigu.
        let frame = frame_roi_split(ROI.w / 2, (40, 90, 220));
        let reading = classify_yellow_detailed(&frame, &config);
        assert_eq!(reading.class, YellowClass::TidakDikenal);
        assert_eq!(reading.yellow_ratio, Some(0.5));
        // Label/kode stabil.
        assert_eq!(YellowClass::Kuning.code(), "KUNING");
        assert_eq!(YellowClass::BukanKuning.code(), "BUKAN_KUNING");
        assert_eq!(YellowClass::TidakDikenal.code(), "TIDAK_DIKENAL");
        assert_eq!(YellowClass::TidakDikenal.label_id(), "Tidak dikenal");
    }

    #[test]
    fn belum_terkalibrasi_selalu_tidak_dikenal() {
        // Frame kuning penuh pun tidak divonis sebelum kalibrasi.
        let frame = frame_roi_split(ROI.w, (40, 90, 220));
        assert_eq!(
            classify_yellow(&frame, &YellowConfig::uncalibrated()),
            YellowClass::TidakDikenal
        );
        // ROI ada tapi flag calibrated false: tetap tidak dikenal.
        let mut config = YellowConfig::uncalibrated();
        config.roi = Some(ROI);
        let reading = classify_yellow_detailed(&frame, &config);
        assert_eq!(reading.class, YellowClass::TidakDikenal);
        assert_eq!(reading.yellow_ratio, None);
        // Calibrated tapi ROI hilang/meluber/ambang rusak: tidak dikenal.
        let mut config = YellowConfig::calibrated_with_roi(ROI);
        config.roi = None;
        assert_eq!(classify_yellow(&frame, &config), YellowClass::TidakDikenal);
        let config = YellowConfig::calibrated_with_roi(Rect { x: 90, y: 10, w: 40, h: 20 });
        assert_eq!(classify_yellow(&frame, &config), YellowClass::TidakDikenal);
        let mut config = YellowConfig::calibrated_with_roi(ROI);
        config.bukan_ratio_max = 0.9; // tumpang tindih kuning_ratio_min
        assert_eq!(classify_yellow(&frame, &config), YellowClass::TidakDikenal);
    }

    #[test]
    fn badge_emas_terukur_tapi_gerbang_tetap_mati() {
        // ROI badge LEVEL dari screenshot HP James: rasio kuning
        // badge emas 0,739. Config terukur tetap calibrated=false
        // karena badge emas belum terbukti akun kuning.
        let config = YellowConfig::gold_badge_measured();
        assert!(!config.calibrated);
        assert_eq!(config.roi, Some(Rect { x: 200, y: 40, w: 130, h: 120 }));
        let frame = frame_roi_split(ROI.w, (40, 90, 220));
        assert_eq!(classify_yellow(&frame, &config), YellowClass::TidakDikenal);
        assert_eq!(
            gate_decision(Feature::Reroll, YellowClass::Kuning, config.calibrated),
            YellowGateDecision::LanjutSepertiSekarang
        );
    }

    #[test]
    fn replay_gerbang_semua_kombinasi() {
        use Feature::{New, Reroll};
        use YellowClass::{BukanKuning, Kuning, TidakDikenal};
        use YellowGateDecision::*;
        // Belum terkalibrasi: perilaku sekarang tidak berubah,
        // mode dan kelas apa pun lanjut.
        for mode in [New, Reroll] {
            for class in [Kuning, BukanKuning, TidakDikenal] {
                assert_eq!(gate_decision(mode, class, false), LanjutSepertiSekarang);
            }
        }
        // Terkalibrasi: kuning hanya claim aman NEW, REROLL dilarang;
        // tidak dikenal skip aman; bukan kuning lanjut normal.
        assert_eq!(gate_decision(New, Kuning, true), ClaimAmanNew);
        assert_eq!(gate_decision(Reroll, Kuning, true), RerollDilarangKuning);
        assert_eq!(gate_decision(New, TidakDikenal, true), SkipTidakDikenal);
        assert_eq!(gate_decision(Reroll, TidakDikenal, true), SkipTidakDikenal);
        assert_eq!(gate_decision(New, BukanKuning, true), LanjutSepertiSekarang);
        assert_eq!(gate_decision(Reroll, BukanKuning, true), LanjutSepertiSekarang);
        // Kode/label/menghentikan konsisten.
        assert_eq!(ClaimAmanNew.code(), "NEW_CLAIM_AMAN");
        assert_eq!(RerollDilarangKuning.code(), "REROLL_DILARANG_KUNING");
        assert_eq!(SkipTidakDikenal.code(), "SKIP_TIDAK_DIKENAL");
        assert!(RerollDilarangKuning.menghentikan());
        assert!(SkipTidakDikenal.menghentikan());
        assert!(!ClaimAmanNew.menghentikan());
        assert!(!LanjutSepertiSekarang.menghentikan());
        for decision in
            [LanjutSepertiSekarang, ClaimAmanNew, RerollDilarangKuning, SkipTidakDikenal]
        {
            assert!(!decision.label_id().is_empty());
        }
    }
}
