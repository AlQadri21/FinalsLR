//! Statistik akun: level, ruby, tiket.
//!
//! Angka hanya dicatat bila benar-benar terbaca. Kalibrasi dari
//! ELERGames (font linebold + ROI bbox OCR, lihat
//! [`crate::digit_ocr`]): level dibaca di frame lobby, ruby/tiket
//! di frame menu gacha. Bukti kalibrasi dari bahan yang sama,
//! gerbang HP tetap; bacaan ditolak = kosong jujur, shell tetap
//! menyimpan screenshot layar angka terikat akun. Tidak ada
//! angka karangan, tidak ada ML Kit/OpenCV.

use crate::digit_ocr::{
    read_number_gray_detailed, read_stats_with_calibration, DigitCalibration, DigitRoi,
    DigitTemplates,
};
use crate::vision::{GrayImage, RgbFrame};

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct AccountStats {
    pub level: Option<u32>,
    pub ruby: Option<u32>,
    pub ticket: Option<u32>,
    /// Stamp REWARD EARNED banner attendance event terbaca.
    pub stamp: Option<u32>,
}

impl AccountStats {
    pub fn is_empty(&self) -> bool {
        self.level.is_none() && self.ruby.is_none() && self.ticket.is_none()
            && self.stamp.is_none()
    }
    /// Baris manusia untuk log/hasil run; kosong disebut apa adanya.
    pub fn summary(&self) -> String {
        fn fmt(v: Option<u32>) -> String {
            v.map(|n| n.to_string()).unwrap_or_else(|| "belum terbaca".into())
        }
        format!("Level {} | Ruby {} | Tiket {} | Stamp {}",
            fmt(self.level), fmt(self.ruby), fmt(self.ticket), fmt(self.stamp))
    }
    /// Format jembatan shell: level,ruby,tiket,stamp (kosong = belum terbaca).
    pub fn to_bridge(&self) -> String {
        fn fmt(v: Option<u32>) -> String {
            v.map(|n| n.to_string()).unwrap_or_default()
        }
        format!("{},{},{},{}", fmt(self.level), fmt(self.ruby),
            fmt(self.ticket), fmt(self.stamp))
    }
    pub fn from_bridge(text: &str) -> Self {
        let mut parts = text.split(',');
        let mut next = || parts.next()
            .and_then(|p| p.trim().parse::<u32>().ok());
        Self { level: next(), ruby: next(), ticket: next(), stamp: next() }
    }
}

/// Baca ruby+tiket dari frame menu gacha (kalibrasi ELERGames).
/// Level tidak ada di layar gacha, jadi selalu None di sini;
/// pakai [`read_lobby_level`] pada frame lobby.
pub fn read_account_stats(frame: &RgbFrame) -> AccountStats {
    let mut cal = DigitCalibration::elergames();
    cal.level = None;
    read_stats_with_calibration(frame, &cal)
}

/// Hitung stamp REWARD EARNED di popup ATTENDANCE EVENT.
/// Hanya bila banner attendance terbukti; stempel dihitung
/// find_all template cut pack. Bukan popup attendance = None
/// (belum terbaca), bukan 0 karangan. Popup attendance tanpa
/// stempel terbukti = Some(0).
pub fn read_attendance_stamp(frame: &RgbFrame) -> Option<u32> {
    if !frame.is_landscape_canvas() {
        return None;
    }
    crate::templates::BANNER_ATTENDANCE_EVENT.usable(frame)?;
    let stamps = crate::templates::STAMP_REWARD_EARNED.find_all(frame, 28);
    Some(stamps.len() as u32)
}

/// Baca level dari frame lobby (badge LEVEL kiri atas).
///
/// Screenshot HP James 2026-12-15: badge emas LEVEL 3, digit
/// cokelat di atas emas bergradasi. Otsu grayscale gagal karena
/// bayangan badge ikut jadi tinta dan menyambung ke digit
/// (skor terbaik 0,56). Mask warna cokelat digit memisahkannya:
/// terukur membaca 3 dengan skor 0,52 di screenshot HP asli,
/// jadi threshold level 0,50 + margin 0,03, bacaan ambigu tetap
/// ditolak kosong. ROI x195..305,y100..142 menghindari teks
/// LEVEL di atas dan bayangan badge di bawah.
pub fn read_lobby_level(frame: &RgbFrame) -> Option<u32> {
    if !frame.is_landscape_canvas() {
        return None;
    }
    let (x, y, w, h) = (195u32, 100u32, 110u32, 42u32);
    let mut pixels = vec![255u8; (w * h) as usize];
    for dy in 0..h {
        for dx in 0..w {
            let (r, g, b) = frame.pixel(x + dx, y + dy);
            let (r, g, b) = (r as i32, g as i32, b as i32);
            if r > 60 && r < 185 && g > 25 && g < 125 && b < 75 && r - g > 25 {
                pixels[(dy * w + dx) as usize] = 0;
            }
        }
    }
    let img = GrayImage::new(w, h, pixels)?;
    let mut roi = DigitRoi::new(0, 0, w, h, 3);
    roi.threshold = 0.50;
    roi.min_margin = 0.03;
    read_number_gray_detailed(&img, &roi, &DigitTemplates::linebold())
        .map(|read| read.value)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stats_kosong_jujur_dan_format_bridge() {
        let empty = AccountStats::default();
        assert!(empty.is_empty());
        assert!(empty.summary().contains("belum terbaca"));
        assert_eq!(empty.to_bridge(), ",,,");
        let stats = AccountStats { level: Some(12), ruby: Some(1400), ticket: Some(35), stamp: Some(7) };
        assert_eq!(AccountStats::from_bridge(&stats.to_bridge()), stats);
        assert_eq!(stats.summary(), "Level 12 | Ruby 1400 | Tiket 35 | Stamp 7");
        // Bridge lama 3 kolom tetap terbaca, stamp kosong.
        assert_eq!(AccountStats::from_bridge("3,6,22").stamp, None);
        // Input rusak tidak mengarang angka.
        assert_eq!(AccountStats::from_bridge("abc,,x"), AccountStats::default());
    }
    #[test]
    fn kalibrasi_elergames_baca_level_ruby_tiket() {
        // Frame 2340x1080 gelap, angka digambar dari template
        // linebold di ROI kalibrasi: level 28 lobby, ruby 140 +
        // tiket 9 menu gacha (angka yang terlihat di ELERGames).
        use crate::digit_ocr::DigitTemplates;
        let templates = DigitTemplates::linebold();
        assert_eq!(templates.source,
            crate::digit_ocr::TemplateSource::GameFont);
        let draw = |rgb: &mut Vec<u8>, text: &str, right: u32, top: u32, scale: u32| {
            let mut x = right;
            for byte in text.bytes().rev() {
                let tpl = templates.get(byte - b'0').unwrap();
                x -= tpl.width * scale + 4;
                for ty in 0..tpl.height {
                    for tx in 0..tpl.width {
                        if tpl.pixels[(ty * tpl.width + tx) as usize] > 80 {
                            continue;
                        }
                        for dy in 0..scale {
                            for dx in 0..scale {
                                let px = x + tx * scale + dx;
                                let py = top + ty * scale + dy;
                                let i = ((py as usize) * 2340 + px as usize) * 3;
                                rgb[i] = 245; rgb[i + 1] = 245; rgb[i + 2] = 245;
                            }
                        }
                    }
                }
            }
        };
        // Level: digit cokelat di badge emas seperti HP James
        // (LEVEL 3 terukur skor 0,52). Gambar "28" cokelat di
        // ROI mask x195..305,y100..142.
        let mut rgb = vec![24u8; 2340 * 1080 * 3];
        for yy in 100..142usize {
            for xx in 195..305usize {
                let i = (yy * 2340 + xx) * 3;
                rgb[i] = 245; rgb[i + 1] = 200; rgb[i + 2] = 40;
            }
        }
        // Gambar ulang digit dengan tinta cokelat: pakai draw
        // putih lalu ubah piksel terang di ROI jadi cokelat.
        draw(&mut rgb, "28", 282, 104, 1);
        for yy in 100..142usize {
            for xx in 195..305usize {
                let i = (yy * 2340 + xx) * 3;
                if rgb[i] == 245 && rgb[i + 1] == 245 {
                    rgb[i] = 120; rgb[i + 1] = 70; rgb[i + 2] = 20;
                }
            }
        }
        let lobby = RgbFrame::new(2340, 1080, rgb).unwrap();
        assert_eq!(read_lobby_level(&lobby), Some(28));
        let mut rgb = vec![24u8; 2340 * 1080 * 3];
        draw(&mut rgb, "140", 1315, 42, 1);
        draw(&mut rgb, "9", 1600, 42, 1);
        let gacha = RgbFrame::new(2340, 1080, rgb).unwrap();
        let stats = read_account_stats(&gacha);
        assert_eq!(stats.ruby, Some(140), "{stats:?}");
        assert_eq!(stats.ticket, Some(9), "{stats:?}");
        assert_eq!(stats.level, None);
        // Frame kosong tetap kosong jujur.
        let empty = RgbFrame::new(2340, 1080, vec![24u8; 2340 * 1080 * 3]).unwrap();
        assert!(read_account_stats(&empty).is_empty());
        assert_eq!(read_lobby_level(&empty), None);
    }
}
