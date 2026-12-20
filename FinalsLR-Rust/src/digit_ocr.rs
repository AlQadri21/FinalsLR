//! Pembaca digit ringan murni Rust, siap kalibrasi dari screenshot HP.
//!
//! Cara kerja: ROI angka di-threshold (Otsu), polaritas tinta
//! ditentukan dari sudut gambar yang berlatar (jadi digit
//! gelap-di-terang dan terang-di-gelap sama-sama jalan), kolom
//! tinta disegmentasi per digit, tiap digit
//! dinormalisasi ke ukuran template lalu dinilai NCC lawan template
//! 0-9. Skor rendah atau ambigu (dua template nyaris sama) ditolak:
//! hasilnya kosong jujur, tidak pernah angka karangan.
//!
//! TERKALIBRASI DARI ELERGames (2026-12-15, commit 1f2d994):
//! template digit dirender dari font resmi game
//! `game_resources/fonts/linebold.ttf`, ROI dari bbox PaddleOCR
//! `bbox_2340` state Lobby/Gacha Menu di `goal_workflow.json`.
//! Terukur di kartu compare ELERGames: ruby 140 (skor digit
//! 0,83/0,72/0,74), tiket 9 (0,66), F 0 (0,78) pada skala kecil
//! kartu; level 28 terlihat di lobby yang sama. Itu bukti dari
//! bahan yang sama dengan kalibrasi, BUKAN bukti independen:
//! gerbangnya tetap run HP James. Bacaan skor rendah/ambigu
//! tetap ditolak kosong, tidak pernah angka karangan.
//! Template 5x7 ([`DigitTemplates::synthetic`]) tetap HANYA test.

use crate::stats::AccountStats;
use crate::vision::{GrayImage, RgbFrame};

/// ROI satu angka di kanvas 2340x1080 beserta aturan bacanya.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct DigitRoi {
    pub x: u32,
    pub y: u32,
    pub w: u32,
    pub h: u32,
    /// Jumlah digit maksimum yang diterima; segmen lebih dari ini
    /// ditolak seluruhnya (kemungkinan ROI salah/ada ikon).
    pub max_digits: usize,
    /// Skor NCC minimum per digit (0..=1) supaya diterima.
    pub threshold: f64,
    /// Selisih minimum skor terbaik vs kedua; di bawah ini ambigu
    /// dan ditolak.
    pub min_margin: f64,
    /// Celah kolom kosong maksimum (px) yang masih dianggap satu
    /// digit yang sama (digit terputus). Celah antar-digit harus
    /// lebih besar dari ini.
    pub merge_gap_px: u32,
}

impl DigitRoi {
    /// ROI dengan ambang awal: threshold 0,80, margin 0,05,
    /// merge gap 1px. Nilai awal ini ikut dikalibrasi nanti.
    pub fn new(x: u32, y: u32, w: u32, h: u32, max_digits: usize) -> Self {
        Self {
            x,
            y,
            w,
            h,
            max_digits,
            threshold: 0.80,
            min_margin: 0.05,
            merge_gap_px: 1,
        }
    }
}

/// Asal template digit. Penanda ini yang membedakan template hasil
/// ukur screenshot HP dari font sintetis test.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TemplateSource {
    /// Crop digit asli game dari screenshot HP (kalibrasi James).
    Calibrated,
    /// Render font resmi game linebold.ttf dari ELERGames.
    GameFont,
    /// Font 5x7 bawaan. HANYA test/sintetis, bukan digit game.
    SyntheticTestOnly,
}

/// Template grayscale digit 0-9, indeks = nilai digit. Bisa diganti
/// per digit dari hasil kalibrasi lewat [`DigitTemplates::set_digit`].
#[derive(Clone, Debug)]
pub struct DigitTemplates {
    digits: [GrayImage; 10],
    pub source: TemplateSource,
}

impl DigitTemplates {
    /// Template hasil kalibrasi screenshot HP.
    pub fn new(digits: [GrayImage; 10]) -> Self {
        Self { digits, source: TemplateSource::Calibrated }
    }

    pub fn with_source(digits: [GrayImage; 10], source: TemplateSource) -> Self {
        Self { digits, source }
    }

    /// Font 5x7 sintetis untuk test. BUKAN template game: jangan
    /// dipakai membaca layar asli.
    pub fn synthetic() -> Self {
        Self {
            digits: std::array::from_fn(|d| synthetic_digit_template(d as u8).unwrap()),
            source: TemplateSource::SyntheticTestOnly,
        }
    }

    /// Template digit font resmi game dari ELERGames.
    pub fn linebold() -> Self {
        let digits = std::array::from_fn(|d| {
            let rows = LINEBOLD_DIGITS[d];
            let (w, h) = (rows[0].len() as u32, rows.len() as u32);
            let mut pixels = vec![255u8; (w * h) as usize];
            for (y, row) in rows.iter().enumerate() {
                for (x, c) in row.bytes().enumerate() {
                    if c == b'#' {
                        pixels[y * w as usize + x] = 0;
                    }
                }
            }
            GrayImage::new(w, h, pixels).expect("bitmap digit linebold valid")
        });
        Self { digits, source: TemplateSource::GameFont }
    }

    pub fn get(&self, digit: u8) -> Option<&GrayImage> {
        self.digits.get(digit as usize)
    }

    /// Ganti satu template digit, mis. sesudah crop kalibrasi baru.
    /// False bila digit di luar 0..=9.
    pub fn set_digit(&mut self, digit: u8, template: GrayImage) -> bool {
        match self.digits.get_mut(digit as usize) {
            Some(slot) => {
                *slot = template;
                true
            }
            None => false,
        }
    }
}

/// Kalibrasi pembaca statistik: ROI per angka + template digit.
/// ROI None = angka itu belum dikalibrasi, dibiarkan kosong.
/// Template None = belum ada template game, semua kosong.
#[derive(Clone, Debug, Default)]
pub struct DigitCalibration {
    pub level: Option<DigitRoi>,
    pub ruby: Option<DigitRoi>,
    pub ticket: Option<DigitRoi>,
    pub templates: Option<DigitTemplates>,
}

impl DigitCalibration {
    /// Config bawaan: belum terkalibrasi sama sekali.
    pub fn uncalibrated() -> Self {
        Self::default()
    }

    pub fn is_calibrated(&self) -> bool {
        self.templates.is_some()
            && (self.level.is_some() || self.ruby.is_some() || self.ticket.is_some())
    }

    /// True hanya bila template berasal dari screenshot HP, bukan
    /// font sintetis test.
    pub fn has_game_templates(&self) -> bool {
        matches!(
            self.templates.as_ref().map(|t| t.source),
            Some(TemplateSource::Calibrated) | Some(TemplateSource::GameFont)
        )
    }

    /// Kalibrasi ELERGames: ROI 2340x1080 dari bbox OCR Lobby
    /// (level 28 di x208..281,y130..183; ruby lobby kanan tetap
    /// x~1895) dan Gacha Menu (ruby 130/140 x1258..1319,y39..74;
    /// tiket biru 9 di kanan ruby, sebelum M 1.040 x1764..1841).
    /// ROI ruby/tiket untuk frame menu gacha, ROI level untuk
    /// frame lobby. Threshold 0,60: skor terukur kartu compare
    /// berskala kecil 0,66-0,83, margin antar-template >0,29.
    pub fn elergames() -> Self {
        let roi = |x, y, w, h, max_digits| {
            let mut r = DigitRoi::new(x, y, w, h, max_digits);
            r.threshold = 0.60;
            r.min_margin = 0.08;
            Some(r)
        };
        Self {
            level: roi(198, 124, 96, 66, 3),
            // ROI dipersempit dari screenshot HP James 2026-12-15:
            // ROI lama ikut menangkap ikon ruby/tombol + dan ikon
            // tiket sehingga ruby tidak terbaca dan tiket 0 terbaca
            // 01. ROI baru terukur membaca ruby 6 (skor 0,80) dan
            // tiket 0 (skor 0,87) di menu gacha HP asli.
            ruby: roi(1230, 35, 100, 40, 5),
            ticket: roi(1505, 38, 105, 36, 5),
            templates: Some(DigitTemplates::linebold()),
        }
    }
}

/// Hasil baca satu angka beserta skor per digit, untuk diagnostik
/// kalibrasi. `text` mempertahankan nol di depan.
#[derive(Clone, Debug, PartialEq)]
pub struct DigitRead {
    pub value: u32,
    pub text: String,
    pub scores: Vec<f64>,
}

/// Baca statistik akun memakai kalibrasi yang diberikan. Angka yang
/// ROI/template-nya belum ada atau bacaannya ditolak tetap None.
pub fn read_stats_with_calibration(
    frame: &RgbFrame,
    calibration: &DigitCalibration,
) -> AccountStats {
    let Some(templates) = &calibration.templates else {
        return AccountStats::default();
    };
    let read = |roi: &Option<DigitRoi>| {
        roi.and_then(|roi| read_number(frame, &roi, templates))
    };
    AccountStats {
        level: read(&calibration.level),
        ruby: read(&calibration.ruby),
        ticket: read(&calibration.ticket),
        stamp: None,
    }
}

/// Baca satu angka dari frame RGB. None = tidak terbaca jujur
/// (kosong, kontras rendah, segmen tidak masuk akal, skor rendah,
/// atau ambigu); tidak pernah menebak.
pub fn read_number(frame: &RgbFrame, roi: &DigitRoi, templates: &DigitTemplates) -> Option<u32> {
    read_number_detailed(frame, roi, templates).map(|r| r.value)
}

pub fn read_number_detailed(
    frame: &RgbFrame,
    roi: &DigitRoi,
    templates: &DigitTemplates,
) -> Option<DigitRead> {
    read_inner(frame.width, frame.height, &|x, y| {
        frame.gray[(y as usize) * (frame.width as usize) + x as usize]
    }, roi, templates)
}

/// Sama seperti [`read_number`] untuk gambar grayscale langsung.
pub fn read_number_gray(
    image: &GrayImage,
    roi: &DigitRoi,
    templates: &DigitTemplates,
) -> Option<u32> {
    read_number_gray_detailed(image, roi, templates).map(|r| r.value)
}

pub fn read_number_gray_detailed(
    image: &GrayImage,
    roi: &DigitRoi,
    templates: &DigitTemplates,
) -> Option<DigitRead> {
    read_inner(image.width, image.height, &|x, y| {
        image.pixels[(y as usize) * (image.width as usize) + x as usize]
    }, roi, templates)
}

fn read_inner(
    frame_w: u32,
    frame_h: u32,
    gray_at: &dyn Fn(u32, u32) -> u8,
    roi: &DigitRoi,
    templates: &DigitTemplates,
) -> Option<DigitRead> {
    // ROI harus utuh di dalam frame; ROI meluber = kalibrasi salah.
    if roi.w == 0 || roi.h == 0 || roi.max_digits == 0 || roi.max_digits > 10 {
        return None;
    }
    if roi.x.checked_add(roi.w)? > frame_w || roi.y.checked_add(roi.h)? > frame_h {
        return None;
    }
    let canonical: Vec<Canonical> = templates
        .digits
        .iter()
        .map(canonical_template)
        .collect::<Option<Vec<_>>>()?;

    // Piksel ROI + threshold Otsu. Kontras nyaris nol = kosong.
    let (rw, rh) = (roi.w as usize, roi.h as usize);
    let mut pixels = vec![0u8; rw * rh];
    let (mut lo, mut hi) = (255u8, 0u8);
    for dy in 0..roi.h {
        for dx in 0..roi.w {
            let v = gray_at(roi.x + dx, roi.y + dy);
            pixels[(dy as usize) * rw + dx as usize] = v;
            lo = lo.min(v);
            hi = hi.max(v);
        }
    }
    if hi - lo < 24 {
        return None;
    }
    let (threshold, ink_is_dark) = otsu_ink(&pixels, rw, rh)?;
    let ink: Vec<bool> = pixels
        .iter()
        .map(|p| if ink_is_dark { *p <= threshold } else { *p > threshold })
        .collect();
    let ink_count = ink.iter().filter(|i| **i).count();
    let ink_ratio = ink_count as f64 / ink.len() as f64;
    if !(0.005..=0.65).contains(&ink_ratio) {
        return None;
    }

    let segments = segment_columns(&ink, rw, rh, roi.merge_gap_px as usize);
    // Buang bintik (<=2px tinta) dan pemisah ribuan/titik desimal:
    // segmen yang tingginya < 1/3 segmen tertinggi.
    let mut boxes: Vec<SegBox> = segments
        .into_iter()
        .filter_map(|(x0, x1)| seg_box(&ink, rw, rh, x0, x1))
        .filter(|b| b.ink >= 3)
        .collect();
    let max_h = boxes.iter().map(|b| b.y1 - b.y0).max()?;
    boxes.retain(|b| (b.y1 - b.y0) * 3 >= max_h);
    if boxes.is_empty() || boxes.len() > roi.max_digits {
        return None;
    }

    let mut text = String::new();
    let mut scores = Vec::new();
    for b in &boxes {
        let aspect = (b.x1 - b.x0) as f64 / (b.y1 - b.y0) as f64;
        let mut ranked: Vec<(f64, u8)> = canonical
            .iter()
            .enumerate()
            .map(|(d, tpl)| {
                let candidate = resample(&pixels, rw, b, ink_is_dark, tpl.w, tpl.h);
                let ncc = ncc(&candidate, &tpl.pixels);
                // Rasio aspek ikut dinilai: kotak tinta yang melebar
                // (ikon/dua digit menyatu) tidak boleh lolos hanya
                // karena bentuknya mirip sesudah diregangkan.
                let ratio = (aspect.min(tpl.aspect) / aspect.max(tpl.aspect)).sqrt();
                // Invarian polaritas: crop template ketat bisa
                // membalik suara sudut Otsu (digit 2 linebold skor
                // eksaknya -1,0). Bentuk digit yang dinilai, bukan
                // terang/gelapnya; segmentasi tinta sudah terpisah.
                let score = ncc.abs() * ratio;
                (score, d as u8)
            })
            .collect();
        ranked.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
        let (best_score, best_digit) = ranked[0];
        let second_score = ranked[1].0;
        if best_score < roi.threshold || best_score - second_score < roi.min_margin {
            return None;
        }
        text.push((b'0' + best_digit) as char);
        scores.push(best_score);
    }
    let value: u32 = text.parse().ok()?;
    Some(DigitRead { value, text, scores })
}

#[derive(Clone, Copy)]
struct SegBox {
    x0: usize,
    x1: usize, // eksklusif
    y0: usize,
    y1: usize, // eksklusif
    ink: usize,
}

/// Kotak tinta ketat di dalam rentang kolom x0..x1 (kedua sumbu
/// dipangkas ke tinta terluar).
fn seg_box(ink: &[bool], rw: usize, rh: usize, x0: usize, x1: usize) -> Option<SegBox> {
    let (mut bx0, mut bx1) = (x1, x0);
    let (mut y0, mut y1, mut count) = (rh, 0usize, 0usize);
    for y in 0..rh {
        for x in x0..x1 {
            if ink[y * rw + x] {
                bx0 = bx0.min(x);
                bx1 = bx1.max(x + 1);
                y0 = y0.min(y);
                y1 = y1.max(y + 1);
                count += 1;
            }
        }
    }
    if count == 0 {
        None
    } else {
        Some(SegBox { x0: bx0, x1: bx1, y0, y1, ink: count })
    }
}

/// Run kolom bertinta, digabung bila celahnya <= merge_gap.
fn segment_columns(ink: &[bool], rw: usize, rh: usize, merge_gap: usize) -> Vec<(usize, usize)> {
    let mut runs: Vec<(usize, usize)> = Vec::new();
    let mut x = 0;
    while x < rw {
        if (0..rh).any(|y| ink[y * rw + x]) {
            let start = x;
            while x < rw && (0..rh).any(|y| ink[y * rw + x]) {
                x += 1;
            }
            match runs.last_mut() {
                Some(last) if start - last.1 <= merge_gap => last.1 = x,
                _ => runs.push((start, x)),
            }
        } else {
            x += 1;
        }
    }
    runs
}

/// Threshold Otsu + sisi mana yang tinta. Dua sinyal digabung:
/// bila satu sisi jelas minoritas (<40% piksel) sisi itu tinta
/// (kasus ROI angka dengan latar/spasi); bila dekat seimbang
/// (crop template digit ketat, tinta 0/8 bisa mayoritas) suara
/// empat sudut yang berlatar yang menentukan, dan suara seri
/// (digit 5/7/2 menyentuh dua sudut) jatuh ke minoritas.
/// None bila gambar satu warna atau benar-benar ambigu.
fn otsu_ink(pixels: &[u8], w: usize, h: usize) -> Option<(u8, bool)> {
    let mut hist = [0usize; 256];
    for p in pixels {
        hist[*p as usize] += 1;
    }
    let total = pixels.len() as f64;
    let sum: f64 = hist.iter().enumerate().map(|(v, c)| v as f64 * *c as f64).sum();
    let (mut best_t, mut best_var) = (None, -1.0f64);
    let (mut w0, mut sum0) = (0usize, 0f64);
    for t in 0..255usize {
        w0 += hist[t];
        sum0 += t as f64 * hist[t] as f64;
        let w1 = pixels.len() - w0;
        if w0 == 0 || w1 == 0 {
            continue;
        }
        let (m0, m1) = (sum0 / w0 as f64, (sum - sum0) / w1 as f64);
        let var = (w0 as f64 / total) * (w1 as f64 / total) * (m0 - m1).powi(2);
        if var > best_var {
            best_var = var;
            best_t = Some(t as u8);
        }
    }
    let threshold = best_t?;
    let dark = pixels.iter().filter(|p| **p <= threshold).count();
    let bright = pixels.len() - dark;
    if dark == 0 || bright == 0 {
        return None;
    }
    // Suara sudut: blok kecil di tiap sudut, rata-ratanya memilih
    // sisi latar. Latar gelap berarti tinta terang, dan sebaliknya.
    let (bw, bh) = ((w / 10).max(1), (h / 10).max(1));
    let corner_mean = |x0: usize, y0: usize| -> f64 {
        let mut sum = 0f64;
        for y in y0..(y0 + bh).min(h) {
            for x in x0..(x0 + bw).min(w) {
                sum += pixels[y * w + x] as f64;
            }
        }
        sum / (bw * bh) as f64
    };
    let corners = [
        corner_mean(0, 0),
        corner_mean(w.saturating_sub(bw), 0),
        corner_mean(0, h.saturating_sub(bh)),
        corner_mean(w.saturating_sub(bw), h.saturating_sub(bh)),
    ];
    let dark_corners = corners.iter().filter(|m| **m <= threshold as f64).count();
    let minority_ratio = dark.min(bright) as f64 / pixels.len() as f64;
    if minority_ratio < 0.40 {
        return Some((threshold, dark < bright));
    }
    let ink_is_dark = match dark_corners.cmp(&(4 - dark_corners)) {
        // Sudut mayoritas terang = latar terang = tinta gelap.
        std::cmp::Ordering::Less => true,
        // Sudut mayoritas gelap = latar gelap = tinta terang.
        std::cmp::Ordering::Greater => false,
        // Seri: tinta adalah sisi minoritas.
        std::cmp::Ordering::Equal => {
            if dark == bright {
                return None;
            }
            dark < bright
        }
    };
    Some((threshold, ink_is_dark))
}

struct Canonical {
    w: usize,
    h: usize,
    /// Grayscale terpotong ke kotak tinta, polaritas dinormalisasi:
    /// tinta selalu gelap di latar terang.
    pixels: Vec<f64>,
    aspect: f64,
}

fn canonical_template(template: &GrayImage) -> Option<Canonical> {
    if template.width == 0 || template.height == 0 {
        return None;
    }
    let (tw, th) = (template.width as usize, template.height as usize);
    let (threshold, ink_is_dark) = otsu_ink(&template.pixels, tw, th)?;
    let ink: Vec<bool> = template
        .pixels
        .iter()
        .map(|p| if ink_is_dark { *p <= threshold } else { *p > threshold })
        .collect();
    let b = seg_box(&ink, tw, th, 0, tw)?;
    if b.ink < 3 {
        return None;
    }
    let mut pixels = Vec::with_capacity((b.x1 - b.x0) * (b.y1 - b.y0));
    for y in b.y0..b.y1 {
        for x in b.x0..b.x1 {
            let v = template.pixels[y * tw + x] as f64;
            pixels.push(if ink_is_dark { v } else { 255.0 - v });
        }
    }
    Some(Canonical {
        w: b.x1 - b.x0,
        h: b.y1 - b.y0,
        pixels,
        aspect: (b.x1 - b.x0) as f64 / (b.y1 - b.y0) as f64,
    })
}

/// Resample kotak segmen ke ukuran template (rata-rata area),
/// polaritas dinormalisasi sama seperti template: tinta gelap.
fn resample(
    pixels: &[u8],
    rw: usize,
    b: &SegBox,
    ink_is_dark: bool,
    out_w: usize,
    out_h: usize,
) -> Vec<f64> {
    let (sw, sh) = ((b.x1 - b.x0) as f64, (b.y1 - b.y0) as f64);
    let mut out = Vec::with_capacity(out_w * out_h);
    for dy in 0..out_h {
        let (sy0, sy1) = (
            b.y0 as f64 + dy as f64 * sh / out_h as f64,
            b.y0 as f64 + (dy + 1) as f64 * sh / out_h as f64,
        );
        for dx in 0..out_w {
            let (sx0, sx1) = (
                b.x0 as f64 + dx as f64 * sw / out_w as f64,
                b.x0 as f64 + (dx + 1) as f64 * sw / out_w as f64,
            );
            let (mut acc, mut weight) = (0.0f64, 0.0f64);
            let mut sy = sy0.floor() as usize;
            while (sy as f64) < sy1 {
                let wy = (sy1.min(sy as f64 + 1.0) - sy0.max(sy as f64)).max(0.0);
                let mut sx = sx0.floor() as usize;
                while (sx as f64) < sx1 {
                    let wx = (sx1.min(sx as f64 + 1.0) - sx0.max(sx as f64)).max(0.0);
                    let v = pixels[sy * rw + sx] as f64;
                    let v = if ink_is_dark { v } else { 255.0 - v };
                    acc += v * wx * wy;
                    weight += wx * wy;
                    sx += 1;
                }
                sy += 1;
            }
            out.push(if weight > 0.0 { acc / weight } else { 255.0 });
        }
    }
    out
}

fn ncc(a: &[f64], b: &[f64]) -> f64 {
    if a.len() != b.len() || a.is_empty() {
        return -1.0;
    }
    let n = a.len() as f64;
    let (ma, mb) = (a.iter().sum::<f64>() / n, b.iter().sum::<f64>() / n);
    let (mut num, mut va, mut vb) = (0.0, 0.0, 0.0);
    for (x, y) in a.iter().zip(b) {
        num += (x - ma) * (y - mb);
        va += (x - ma).powi(2);
        vb += (y - mb).powi(2);
    }
    let denom = (va * vb).sqrt();
    if denom == 0.0 {
        0.0
    } else {
        num / denom
    }
}

/// Bitmap digit font resmi game `linebold.ttf` (ELERGames
/// `game_resources/fonts/`, commit 1f2d994), dirender offline
/// ukuran 32 dan dibinerkan. Bukan crop screenshot HP:
/// terukur membaca 140/9/0 di kartu compare ELERGames
/// (skor 0,66-0,83 pada skala kecil), gerbang HP tetap.
const LINEBOLD_DIGITS: [&[&str]; 10] = [
    // 0
    &[
        "......#######......",
        "....###########....",
        "...#############...",
        "..###############..",
        ".#################.",
        ".######.....######.",
        ".#####......######.",
        "######.......######",
        "######.......######",
        "######.......######",
        "######.......######",
        "#####.........#####",
        "######.......######",
        "######.......######",
        "######.......######",
        "######.......######",
        ".#####......######.",
        ".######.....######.",
        ".#################.",
        "..###############..",
        "...#############...",
        "....###########....",
        "......#######......",
    ],
    // 1
    &[
        ".#########",
        "##########",
        "##########",
        "##########",
        "..########",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        ".....#####",
        "......###.",
    ],
    // 2
    &[
        "....########.....",
        "..###########....",
        ".##############..",
        "###############..",
        "################.",
        "######....######.",
        "#####.....######.",
        "..##......######.",
        "..........######.",
        ".........#######.",
        "........#######..",
        "......#########..",
        ".....#########...",
        "....#########....",
        "...#########.....",
        "..########.......",
        ".########........",
        "########.........",
        "###############..",
        "#################",
        "#################",
        "#################",
        ".###############.",
    ],
    // 3
    &[
        "..##############..",
        ".################.",
        ".################.",
        ".################.",
        "...#############..",
        "........########..",
        ".......#######....",
        "......#######.....",
        ".....##########...",
        ".....###########..",
        ".....############.",
        ".....############.",
        "......############",
        "............######",
        "............######",
        ".............#####",
        "............######",
        "...........#######",
        ".################.",
        "#################.",
        "################..",
        ".##############...",
        "..###########.....",
    ],
    // 4
    &[
        "..........#####.....",
        ".........#######....",
        "........########....",
        "........########....",
        ".......#########....",
        "......##########....",
        ".....###########....",
        ".....###########....",
        "....############....",
        "...######..#####....",
        "...######..#####....",
        "..######...#####....",
        ".######....#####....",
        ".######....#####....",
        "###################.",
        "####################",
        "####################",
        ".###################",
        "..#################.",
        "...........#####....",
        "...........#####....",
        "...........#####....",
        "...........####.....",
    ],
    // 5
    &[
        "..##############.",
        ".###############.",
        ".################",
        ".###############.",
        ".##############..",
        ".#####...........",
        ".#####...........",
        ".##########......",
        ".#############...",
        ".##############..",
        ".###############.",
        ".################",
        "..#####...#######",
        "...........######",
        "...........######",
        "............#####",
        "...........######",
        "..##.......######",
        ".###############.",
        "################.",
        "###############..",
        ".#############...",
        "...#########.....",
    ],
    // 6
    &[
        "......#########...",
        ".....###########..",
        "...##############.",
        "..###############.",
        "..##############..",
        ".#######..........",
        ".######...........",
        "######..####......",
        "###############...",
        "################..",
        "#################.",
        "#################.",
        "#######....#######",
        "######......######",
        "######......######",
        "######......######",
        "######......######",
        ".######.....######",
        ".################.",
        "..###############.",
        "..##############..",
        "...############...",
        ".....########.....",
    ],
    // 7
    &[
        ".###############.",
        "#################",
        "#################",
        "#################",
        ".################",
        "..........######.",
        "..........######.",
        ".........######..",
        ".........######..",
        "........######...",
        "........######...",
        ".......######....",
        ".......######....",
        "......#######....",
        "......######.....",
        ".....#######.....",
        ".....######......",
        "....#######......",
        "....######.......",
        "....######.......",
        "...######........",
        "....#####........",
        ".....###.........",
    ],
    // 8
    &[
        ".....#########....",
        "...#############..",
        "..###############.",
        ".################.",
        ".#################",
        ".######.....######",
        ".#####......######",
        ".######.....######",
        ".#################",
        "..###############.",
        "...#############..",
        "..##############..",
        ".################.",
        "#######....#######",
        "######......######",
        "######.......#####",
        "######.......#####",
        "######......######",
        "##################",
        ".################.",
        "..###############.",
        "...############...",
        ".....########.....",
    ],
    // 9
    &[
        ".....########.....",
        "...############...",
        "..##############..",
        ".###############..",
        ".################.",
        "######.....######.",
        "######......######",
        "######......######",
        "######......######",
        "######......######",
        "#######....#######",
        ".#################",
        ".#################",
        "..################",
        "...###############",
        "......####..######",
        "...........######.",
        "..........#######.",
        "..##############..",
        ".###############..",
        ".##############...",
        "..############....",
        "...#########......",
    ],
];

/// Pola font sintetis 5x7, bit 4 = kolom kiri. HANYA untuk
/// test/sintetis — ini bukan bentuk digit LINE Rangers.
const SYNTHETIC_5X7: [[u8; 7]; 10] = [
    [0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110], // 0
    [0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110], // 1
    [0b01110, 0b10001, 0b00001, 0b00010, 0b00100, 0b01000, 0b11111], // 2
    [0b01110, 0b10001, 0b00001, 0b00110, 0b00001, 0b10001, 0b01110], // 3
    [0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010], // 4
    [0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110], // 5
    [0b00110, 0b01000, 0b10000, 0b11110, 0b10001, 0b10001, 0b01110], // 6
    [0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000], // 7
    [0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110], // 8
    [0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00010, 0b01100], // 9
];

/// Template satu digit font sintetis 5x7 (tinta 0, latar 255).
/// HANYA test/sintetis, bukan template game.
pub fn synthetic_digit_template(digit: u8) -> Option<GrayImage> {
    let rows = SYNTHETIC_5X7.get(digit as usize)?;
    let mut pixels = vec![255u8; 5 * 7];
    for (y, row) in rows.iter().enumerate() {
        for x in 0..5 {
            if row & (1 << (4 - x)) != 0 {
                pixels[y * 5 + x] = 0;
            }
        }
    }
    GrayImage::new(5, 7, pixels)
}

/// Render angka memakai font sintetis 5x7, untuk test dan pratinjau
/// kalibrasi. HANYA sintetis: hasil render ini bukan screenshot game.
pub fn render_synthetic_number(
    text: &str,
    scale: u32,
    spacing: u32,
    ink: u8,
    bg: u8,
) -> Option<GrayImage> {
    if text.is_empty() || scale == 0 || !text.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let n = text.len() as u32;
    let width = n * 5 * scale + (n - 1) * spacing;
    let height = 7 * scale;
    let mut pixels = vec![bg; (width * height) as usize];
    for (i, byte) in text.bytes().enumerate() {
        let rows = &SYNTHETIC_5X7[(byte - b'0') as usize];
        let ox = i as u32 * (5 * scale + spacing);
        for (y, row) in rows.iter().enumerate() {
            for x in 0..5u32 {
                if row & (1 << (4 - x)) == 0 {
                    continue;
                }
                for dy in 0..scale {
                    for dx in 0..scale {
                        let px = ox + x * scale + dx;
                        let py = y as u32 * scale + dy;
                        pixels[(py * width + px) as usize] = ink;
                    }
                }
            }
        }
    }
    GrayImage::new(width, height, pixels)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn frame_from_gray(img: &GrayImage) -> RgbFrame {
        let mut rgb = Vec::with_capacity(img.pixels.len() * 3);
        for p in &img.pixels {
            rgb.extend_from_slice(&[*p, *p, *p]);
        }
        RgbFrame::new(img.width, img.height, rgb).unwrap()
    }

    /// Tempel angka sintetis ke frame lebih besar di offset tertentu.
    fn frame_with_number(text: &str, scale: u32, ink: u8, bg: u8) -> (RgbFrame, DigitRoi) {
        let number = render_synthetic_number(text, scale, 2 * scale, ink, bg).unwrap();
        let (fw, fh) = (number.width + 40, number.height + 30);
        let mut img = GrayImage::new(fw, fh, vec![bg; (fw * fh) as usize]).unwrap();
        for y in 0..number.height {
            for x in 0..number.width {
                img.pixels[((y + 15) * fw + (x + 20)) as usize] =
                    number.pixels[(y * number.width + x) as usize];
            }
        }
        let roi = DigitRoi::new(20, 15, number.width, number.height, 10);
        (frame_from_gray(&img), roi)
    }

    #[test]
    fn sintetis_1400_dan_lainnya_terbaca_benar() {
        let templates = DigitTemplates::synthetic();
        assert_eq!(templates.source, TemplateSource::SyntheticTestOnly);
        for (text, value) in
            [
                ("1400", 1400),
                ("0", 0),
                ("7", 7),
                ("35", 35),
                ("123456", 123456),
                ("908", 908),
                // Semua digit sekaligus: 0/8/6/9 tinta-nya mayoritas
                // di crop ketat, polaritas tidak boleh terbalik.
                ("0123456789", 123456789),
                ("8008", 8008),
            ]
        {
            // Digit gelap di latar terang, skala 3.
            let (frame, roi) = frame_with_number(text, 3, 20, 235);
            let read = read_number_detailed(&frame, &roi, &templates)
                .unwrap_or_else(|| panic!("{text} tidak terbaca"));
            assert_eq!(read.value, value, "{text}");
            assert_eq!(read.text, text);
            assert!(read.scores.iter().all(|s| *s > 0.95), "{text} {:?}", read.scores);
            // Polaritas terbalik (terang di gelap) juga terbaca.
            let (frame, roi) = frame_with_number(text, 3, 240, 25);
            assert_eq!(read_number(&frame, &roi, &templates), Some(value), "{text} terbalik");
        }
        // Nol di depan dipertahankan di text.
        let (frame, roi) = frame_with_number("007", 2, 0, 255);
        let read = read_number_detailed(&frame, &roi, &templates).unwrap();
        assert_eq!((read.value, read.text.as_str()), (7, "007"));
    }

    #[test]
    fn frame_kosong_dan_acak_ditolak() {
        let templates = DigitTemplates::synthetic();
        let roi = DigitRoi::new(0, 0, 120, 40, 6);
        // Kosong rata.
        let empty = frame_from_gray(&GrayImage::new(120, 40, vec![200u8; 120 * 40]).unwrap());
        assert_eq!(read_number(&empty, &roi, &templates), None);
        // Kontras sangat rendah.
        let faint = frame_from_gray(&GrayImage::new(120, 40, vec![200u8; 120 * 40]).unwrap());
        assert_eq!(read_number(&faint, &roi, &templates), None);
        // Acak deterministik (LCG): bukan digit, harus ditolak.
        let mut seed = 0x1234_5678u32;
        let noise: Vec<u8> = (0..120 * 40)
            .map(|_| {
                seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                (seed >> 24) as u8
            })
            .collect();
        let noisy = frame_from_gray(&GrayImage::new(120, 40, noise).unwrap());
        assert_eq!(read_number(&noisy, &roi, &templates), None);
        // Blob kotak penuh bukan digit.
        let mut blob = GrayImage::new(120, 40, vec![240u8; 120 * 40]).unwrap();
        for y in 5..35 {
            for x in 40..80 {
                blob.pixels[y * 120 + x] = 10;
            }
        }
        assert_eq!(read_number(&frame_from_gray(&blob), &roi, &templates), None);
    }

    #[test]
    fn roi_salah_dan_digit_berlebih_ditolak() {
        let templates = DigitTemplates::synthetic();
        let (frame, roi) = frame_with_number("1400", 3, 0, 255);
        // ROI meluber keluar frame.
        let mut bad = roi;
        bad.x = frame.width - 5;
        assert_eq!(read_number(&frame, &bad, &templates), None);
        // ROI kosong.
        let mut bad = roi;
        bad.w = 0;
        assert_eq!(read_number(&frame, &bad, &templates), None);
        // Digit lebih banyak dari max_digits.
        let mut bad = roi;
        bad.max_digits = 3;
        assert_eq!(read_number(&frame, &bad, &templates), None);
        // Threshold mustahil: skor sempurna pun ditolak, tidak ditebak.
        let mut bad = roi;
        bad.threshold = 1.01;
        assert_eq!(read_number(&frame, &bad, &templates), None);
    }

    #[test]
    fn template_ambigu_ditolak() {
        // Dua template identik untuk digit berbeda: bacaan ambigu.
        let mut templates = DigitTemplates::synthetic();
        let eight = synthetic_digit_template(8).unwrap();
        assert!(templates.set_digit(9, eight));
        assert!(!templates.set_digit(10, synthetic_digit_template(1).unwrap()));
        let (frame, roi) = frame_with_number("8", 3, 0, 255);
        assert_eq!(read_number(&frame, &roi, &templates), None);
    }

    #[test]
    fn belum_terkalibrasi_stats_kosong() {
        let calibration = DigitCalibration::uncalibrated();
        assert!(!calibration.is_calibrated());
        assert!(!calibration.has_game_templates());
        // Bahkan frame berisi angka sintetis jelas tetap kosong:
        // config bawaan tidak punya ROI/template game.
        let (frame, _roi) = frame_with_number("1400", 3, 0, 255);
        assert_eq!(
            read_stats_with_calibration(&frame, &calibration),
            AccountStats::default()
        );
        // read_account_stats kini terkalibrasi ELERGames; frame
        // sintetis kecil ini bukan frame gacha 2340, tetap kosong.
        assert!(crate::stats::read_account_stats(&frame).is_empty());
    }

    #[test]
    fn kalibrasi_sintetis_baca_level_ruby_tiket() {
        // Simulasi kalibrasi: tiga ROI di satu frame, template
        // sintetis dipasang eksplisit (di produksi harus crop HP).
        let (mut frame, ruby_roi) = frame_with_number("1400", 3, 10, 240);
        // Tempel level "12" dan tiket "35" di baris bawah frame yang sama
        // dengan memperbesar frame.
        let level = render_synthetic_number("12", 3, 6, 10, 240).unwrap();
        let ticket = render_synthetic_number("35", 3, 6, 10, 240).unwrap();
        let (fw, fh) = (frame.width.max(180), frame.height + 60);
        let mut img = GrayImage::new(fw, fh, vec![240u8; (fw * fh) as usize]).unwrap();
        for y in 0..frame.height {
            for x in 0..frame.width {
                img.pixels[(y * fw + x) as usize] =
                    frame.gray[(y * frame.width + x) as usize];
            }
        }
        let paste = |img: &mut GrayImage, src: &GrayImage, ox: u32, oy: u32| {
            for y in 0..src.height {
                for x in 0..src.width {
                    img.pixels[((oy + y) * fw + (ox + x)) as usize] =
                        src.pixels[(y * src.width + x) as usize];
                }
            }
        };
        let level_y = frame.height + 5;
        paste(&mut img, &level, 20, level_y);
        paste(&mut img, &ticket, 120, level_y);
        frame = frame_from_gray(&img);

        let calibration = DigitCalibration {
            level: Some(DigitRoi::new(20, level_y, level.width, level.height, 3)),
            ruby: Some(ruby_roi),
            ticket: Some(DigitRoi::new(120, level_y, ticket.width, ticket.height, 4)),
            templates: Some(DigitTemplates::synthetic()),
        };
        assert!(calibration.is_calibrated());
        assert!(!calibration.has_game_templates()); // sintetis, bukan game
        let stats = read_stats_with_calibration(&frame, &calibration);
        assert_eq!(
            stats,
            AccountStats { level: Some(12), ruby: Some(1400), ticket: Some(35), stamp: None }
        );

        // ROI tanpa template tetap kosong.
        let no_templates = DigitCalibration { templates: None, ..calibration.clone() };
        assert!(read_stats_with_calibration(&frame, &no_templates).is_empty());
        // Angka yang ROI-nya belum dikalibrasi kosong sendiri-sendiri.
        let partial = DigitCalibration { ticket: None, ..calibration };
        let stats = read_stats_with_calibration(&frame, &partial);
        assert_eq!(stats.ticket, None);
        assert_eq!(stats.ruby, Some(1400));
    }

    #[test]
    fn pemisah_ribuan_dilewati() {
        // "1,400": koma kecil di baseline tidak jadi digit.
        let number = render_synthetic_number("1400", 3, 12, 0, 255).unwrap();
        let mut img = number.clone();
        // Koma sesudah digit pertama: blok 3x6 di bawah baseline area gap.
        for y in (number.height - 6)..number.height {
            for x in 17..20 {
                img.pixels[(y * img.width + x) as usize] = 0;
            }
        }
        let roi = DigitRoi::new(0, 0, img.width, img.height, 6);
        assert_eq!(
            read_number_gray(&img, &roi, &DigitTemplates::synthetic()),
            Some(1400)
        );
    }
}
