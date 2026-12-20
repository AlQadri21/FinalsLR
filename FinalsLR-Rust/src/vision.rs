//! Visi inti: template matching NCC grayscale (setara TM_CCOEFF_NORMED)
//! murni Rust, tanpa OpenCV. Dinilai ulang dari FinalsLR-CLI: algoritma
//! dipertahankan, tapi ditulis sebagai modul core tanpa PNG/ADB/file.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Rect {
    pub x: u32,
    pub y: u32,
    pub w: u32,
    pub h: u32,
}

#[derive(Clone, Debug)]
pub struct GrayImage {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

impl GrayImage {
    pub fn new(width: u32, height: u32, pixels: Vec<u8>) -> Option<Self> {
        if pixels.len() == (width as usize) * (height as usize) {
            Some(Self { width, height, pixels })
        } else {
            None
        }
    }
    fn at(&self, x: u32, y: u32) -> f64 {
        self.pixels[(y as usize) * (self.width as usize) + (x as usize)] as f64
    }
}

#[derive(Clone, Copy, Debug)]
pub struct Match {
    pub score: f64,
    pub center_x: u32,
    pub center_y: u32,
}

impl Match {
    pub fn usable(&self, threshold: f64) -> bool {
        self.score >= threshold
    }
}

/// Cari template di dalam ROI, kembalikan skor NCC terbaik dan titik tengahnya.
/// Match yang tertutup overlay ditolak shell lewat ROI oklusi, bukan di sini.
pub fn find_template(frame: &GrayImage, template: &GrayImage, roi: Rect) -> Option<Match> {
    if template.width == 0 || template.height == 0
        || template.width > frame.width || template.height > frame.height
    {
        return None;
    }
    let x0 = roi.x.min(frame.width - template.width);
    let y0 = roi.y.min(frame.height - template.height);
    let x1 = (roi.x + roi.w).min(frame.width - template.width + 1).max(x0 + 1);
    let y1 = (roi.y + roi.h).min(frame.height - template.height + 1).max(y0 + 1);

    let n = (template.width * template.height) as f64;
    let t_mean: f64 = template.pixels.iter().map(|p| *p as f64).sum::<f64>() / n;
    let t_var: f64 = template.pixels.iter()
        .map(|p| (*p as f64 - t_mean).powi(2)).sum();

    let mut best = Match { score: -1.0, center_x: 0, center_y: 0 };
    for oy in y0..y1 {
        for ox in x0..x1 {
            let mut f_sum = 0.0;
            for ty in 0..template.height {
                for tx in 0..template.width {
                    f_sum += frame.at(ox + tx, oy + ty);
                }
            }
            let f_mean = f_sum / n;
            let (mut num, mut f_var) = (0.0, 0.0);
            for ty in 0..template.height {
                for tx in 0..template.width {
                    let f = frame.at(ox + tx, oy + ty) - f_mean;
                    let t = template.at(tx, ty) - t_mean;
                    num += f * t;
                    f_var += f * f;
                }
            }
            let denom = (f_var * t_var).sqrt();
            let score = if denom == 0.0 { 0.0 } else { num / denom };
            if score > best.score {
                best = Match {
                    score,
                    center_x: ox + template.width / 2,
                    center_y: oy + template.height / 2,
                };
            }
        }
    }
    Some(best)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn img(w: u32, h: u32, fill: u8) -> GrayImage {
        GrayImage::new(w, h, vec![fill; (w * h) as usize]).unwrap()
    }

    #[test]
    fn ncc_finds_exact_template_and_rejects_absent() {
        let mut frame = img(40, 30, 20);
        let mut tpl = img(6, 5, 0);
        for y in 0..5 {
            for x in 0..6 {
                let v = ((x * 37 + y * 61) % 255) as u8;
                tpl.pixels[(y * 6 + x) as usize] = v;
                frame.pixels[((10 + y) * 40 + (12 + x)) as usize] = v;
            }
        }
        let roi = Rect { x: 0, y: 0, w: 40, h: 30 };
        let m = find_template(&frame, &tpl, roi).unwrap();
        assert!(m.score > 0.99, "skor {}", m.score);
        assert_eq!((m.center_x, m.center_y), (15, 12));
        let absent = find_template(&img(40, 30, 20), &tpl, roi).unwrap();
        assert!(!absent.usable(0.85));
    }
}

/// Template dengan alpha-mask, untuk sprite RGBA ELERGames
/// (1.122 sprite RGBA, 1.102 bertransparansi). Cropped template
/// ELERGames sendiri RGB tanpa alpha, jadi mask hanya membuka
/// sprite atlas; skala sprite di layar belum terkalibrasi.
#[derive(Clone, Debug)]
pub struct MaskedTemplate {
    pub gray: GrayImage,
    /// Alpha per piksel, ukuran sama dengan gray. Piksel alpha
    /// di bawah 128 diabaikan penuh dalam NCC.
    pub alpha: Vec<u8>,
}

impl MaskedTemplate {
    pub fn new(gray: GrayImage, alpha: Vec<u8>) -> Option<Self> {
        if alpha.len() == gray.pixels.len() {
            Some(Self { gray, alpha })
        } else {
            None
        }
    }
}

/// NCC hanya pada piksel template yang tidak transparan.
/// Latar frame di bawah bagian transparan tidak memengaruhi skor,
/// jadi sprite yang sama di atas latar berbeda tetap ketemu.
pub fn find_template_masked(frame: &GrayImage, tpl: &MaskedTemplate, roi: Rect) -> Option<Match> {
    let t = &tpl.gray;
    if t.width == 0 || t.height == 0 || t.width > frame.width || t.height > frame.height {
        return None;
    }
    let active: Vec<usize> = tpl.alpha.iter().enumerate()
        .filter(|(_, a)| **a >= 128).map(|(i, _)| i).collect();
    if active.len() < 16 {
        return None;
    }
    let n = active.len() as f64;
    let t_mean: f64 = active.iter().map(|i| t.pixels[*i] as f64).sum::<f64>() / n;
    let t_var: f64 = active.iter()
        .map(|i| (t.pixels[*i] as f64 - t_mean).powi(2)).sum();
    if t_var == 0.0 {
        return None;
    }
    let x0 = roi.x.min(frame.width - t.width);
    let y0 = roi.y.min(frame.height - t.height);
    let x1 = (roi.x + roi.w).min(frame.width - t.width + 1).max(x0 + 1);
    let y1 = (roi.y + roi.h).min(frame.height - t.height + 1).max(y0 + 1);
    let tw = t.width as usize;
    let mut best = Match { score: -1.0, center_x: 0, center_y: 0 };
    for oy in y0..y1 {
        for ox in x0..x1 {
            let f_mean: f64 = active.iter()
                .map(|i| frame.at(ox + (i % tw) as u32, oy + (i / tw) as u32))
                .sum::<f64>() / n;
            let (mut num, mut f_var) = (0.0, 0.0);
            for i in &active {
                let f = frame.at(ox + (i % tw) as u32, oy + (i / tw) as u32) - f_mean;
                let tv = t.pixels[*i] as f64 - t_mean;
                num += f * tv;
                f_var += f * f;
            }
            let denom = (f_var * t_var).sqrt();
            let score = if denom == 0.0 { 0.0 } else { num / denom };
            if score > best.score {
                best = Match { score, center_x: ox + t.width / 2, center_y: oy + t.height / 2 };
            }
        }
    }
    Some(best)
}

#[cfg(test)]
mod masked_tests {
    use super::*;

    #[test]
    fn alpha_mask_ignores_transparent_background() {
        // Template 8x8: lingkaran piksel aktif di tengah, sudut transparan.
        let mut tpl = GrayImage::new(8, 8, vec![0u8; 64]).unwrap();
        let mut alpha = vec![0u8; 64];
        for y in 0..8usize {
            for x in 0..8usize {
                let v = ((x * 31 + y * 57) % 255) as u8;
                tpl.pixels[y * 8 + x] = v;
                if (2..6).contains(&x) && (2..6).contains(&y) {
                    alpha[y * 8 + x] = 255;
                }
            }
        }
        let masked = MaskedTemplate::new(tpl.clone(), alpha).unwrap();
        // Frame: bagian aktif sama persis, latar di bawah transparan acak.
        let mut frame = GrayImage::new(30, 24, vec![200u8; 30 * 24]).unwrap();
        for y in 0..8usize {
            for x in 0..8usize {
                let v = if (2..6).contains(&x) && (2..6).contains(&y) {
                    tpl.pixels[y * 8 + x]
                } else {
                    ((x * 91 + y * 13) % 255) as u8
                };
                frame.pixels[(7 + y) * 30 + (9 + x)] = v;
            }
        }
        let roi = Rect { x: 0, y: 0, w: 30, h: 24 };
        let m = find_template_masked(&frame, &masked, roi).unwrap();
        assert!(m.score > 0.999, "skor masked {}", m.score);
        assert_eq!((m.center_x, m.center_y), (13, 11));
        // Tanpa mask, latar acak merusak skor template yang sama.
        let plain = find_template(&frame, &tpl, roi).unwrap();
        assert!(plain.score < m.score - 0.2, "plain {} masked {}", plain.score, m.score);
    }
}

/// Frame layar RGB mentah dari shell (3 byte per piksel). Core yang
/// memutuskan; shell hanya mengambil screenshot dan mengetuk.
#[derive(Clone, Debug)]
pub struct RgbFrame {
    pub width: u32,
    pub height: u32,
    pub rgb: Vec<u8>,
    /// Cache grayscale luma, dihitung sekali per frame.
    pub gray: Vec<u8>,
}

impl RgbFrame {
    pub fn new(width: u32, height: u32, rgb: Vec<u8>) -> Option<Self> {
        if rgb.len() == (width as usize) * (height as usize) * 3 {
            // Luma integer: tanpa float per piksel (2,5 jt px/poll).
            let gray = rgb
                .chunks_exact(3)
                .map(|c| ((77 * c[0] as u32 + 150 * c[1] as u32 + 29 * c[2] as u32) >> 8) as u8)
                .collect();
            Some(Self { width, height, rgb, gray })
        } else {
            None
        }
    }
    /// Frame dari screencap raw RGBA shell: satu lintasan menjadi
    /// rgb+gray di Rust, shell tidak lagi decode PNG dan mengonversi
    /// 2,5 jt piksel satu-satu di Java tiap poll (laporan HP
    /// 2026-12-15: respons klik lama).
    pub fn from_rgba(width: u32, height: u32, rgba: Vec<u8>) -> Option<Self> {
        if rgba.len() != (width as usize) * (height as usize) * 4 {
            return None;
        }
        let mut rgb = Vec::with_capacity(rgba.len() / 4 * 3);
        let mut gray = Vec::with_capacity(rgba.len() / 4);
        for c in rgba.chunks_exact(4) {
            rgb.extend_from_slice(&c[..3]);
            gray.push(((77 * c[0] as u32 + 150 * c[1] as u32 + 29 * c[2] as u32) >> 8) as u8);
        }
        Some(Self { width, height, rgb, gray })
    }
    /// Terima RGB (test/host) atau RGBA (screencap raw shell).
    pub fn from_bytes(width: u32, height: u32, bytes: Vec<u8>) -> Option<Self> {
        if bytes.len() == (width as usize) * (height as usize) * 4 {
            Self::from_rgba(width, height, bytes)
        } else {
            Self::new(width, height, bytes)
        }
    }
    pub fn pixel(&self, x: u32, y: u32) -> (u8, u8, u8) {
        let i = ((y as usize) * (self.width as usize) + x as usize) * 3;
        (self.rgb[i], self.rgb[i + 1], self.rgb[i + 2])
    }
    pub fn gray_at(&self, x: u32, y: u32) -> f64 {
        self.gray[(y as usize) * (self.width as usize) + x as usize] as f64
    }
    pub fn is_landscape_canvas(&self) -> bool {
        (self.width, self.height) == crate::CANVAS_LANDSCAPE
    }
    pub fn is_portrait_canvas(&self) -> bool {
        (self.width, self.height) == crate::CANVAS_PORTRAIT
    }
}

/// Titik sampling template yang disiapkan sekali lalu di-cache
/// registry (templates.rs). Sebelumnya tiap find menyalin gray
/// template dan membangun Vec titik dari nol, di tiap poll.
#[derive(Clone, Debug)]
pub struct PreparedTemplate {
    pub width: u32,
    pub height: u32,
    /// Tiga tingkat: kasar (maks 384 titik), sedang (900), halus (1600).
    levels: [SampleLevel; 3],
}

#[derive(Clone, Debug)]
struct SampleLevel {
    /// (offset piksel relatif frame 2340 lebar dihitung ulang per
    /// frame, nilai template terpusat) disimpan sebagai (tx, ty, tc).
    points: Vec<(u32, u32, f32)>,
    t_var: f32,
}

fn sample_level(template: &GrayImage, cap: usize) -> SampleLevel {
    let total = (template.width * template.height) as usize;
    let stride = ((total as f64 / cap as f64).sqrt().ceil() as u32).max(1);
    let mut raw: Vec<(u32, u32, f64)> = Vec::new();
    let mut ty = 0;
    while ty < template.height {
        let mut tx = 0;
        while tx < template.width {
            raw.push((tx, ty, template.at(tx, ty)));
            tx += stride;
        }
        ty += stride;
    }
    let n = raw.len() as f64;
    let mean: f64 = raw.iter().map(|p| p.2).sum::<f64>() / n;
    let t_var: f64 = raw.iter().map(|p| (p.2 - mean).powi(2)).sum();
    SampleLevel {
        points: raw.iter().map(|(x, y, v)| (*x, *y, (v - mean) as f32)).collect(),
        t_var: t_var as f32,
    }
}

impl PreparedTemplate {
    pub fn new(template: &GrayImage) -> Option<Self> {
        if template.width == 0 || template.height == 0 {
            return None;
        }
        let levels = [
            sample_level(template, 384),
            sample_level(template, 900),
            sample_level(template, 1600),
        ];
        if levels.iter().any(|l| l.points.len() < 16 || l.t_var == 0.0) {
            return None;
        }
        Some(Self { width: template.width, height: template.height, levels })
    }
}

/// NCC cepat bertingkat untuk frame 2340x1080 (perbaikan respons
/// klik 2026-12-15). Cara lama menyapu seluruh ROI langkah 4
/// dengan maks 1600 titik template di semua posisi: popup_ok
/// (ROI 1511x710) 91 ms dan stage_satu (ROI 2160x855) 205 ms per
/// find di host cepat, di HP jauh lebih lambat, dan satu poll
/// menjalankan banyak find. Sekarang: tingkat kasar langkah 8
/// dengan maks 384 titik menemukan daerah puncak, lalu tingkat
/// sedang/halus hanya memeriksa lingkungan kecil di sekitar
/// top-K puncak kasar (audit 1.0.8, bukan 1 puncak saja).
/// Skor akhir tetap dihitung tingkat halus yang sama seperti lama.
pub fn find_prepared(frame: &RgbFrame, tpl: &PreparedTemplate, roi: Rect) -> Option<Match> {
    if tpl.width > frame.width || tpl.height > frame.height {
        return None;
    }
    let fw = frame.width as usize;
    let gray = &frame.gray;
    // Offset per tingkat dihitung sekali per find (bukan per posisi).
    let offsets: [Vec<(usize, f32)>; 3] = std::array::from_fn(|i| {
        tpl.levels[i].points.iter()
            .map(|(tx, ty, tc)| ((*ty as usize) * fw + *tx as usize, *tc))
            .collect()
    });
    let score_at = |level: usize, ox: u32, oy: u32| -> f64 {
        let sampled = &offsets[level];
        let base = (oy as usize) * fw + ox as usize;
        let (mut f_sum, mut f_sq, mut num) = (0f32, 0f32, 0f32);
        for (offset, tc) in sampled {
            let f = gray[base + offset] as f32;
            f_sum += f;
            f_sq += f * f;
            num += f * tc;
        }
        let nf = sampled.len() as f32;
        let f_var = f_sq - f_sum * f_sum / nf;
        if f_var <= 0.0 {
            return 0.0;
        }
        (num / (f_var * tpl.levels[level].t_var).sqrt()) as f64
    };
    let x0 = roi.x.min(frame.width - tpl.width);
    let y0 = roi.y.min(frame.height - tpl.height);
    let x1 = (roi.x + roi.w).min(frame.width - tpl.width + 1).max(x0 + 1);
    let y1 = (roi.y + roi.h).min(frame.height - tpl.height + 1).max(y0 + 1);
    // Tingkat kasar: langkah 8, tapi ROI kecil tetap langkah 4
    // supaya template kecil tidak terlewat.
    let coarse_step = if (x1 - x0) * (y1 - y0) > 120_000 { 8 } else { 4 };
    // Audit 1.0.8: refine hanya 1 puncak kasar bisa melewatkan
    // template yang hadir tapi tidak selaras grid kasar (mis.
    // stage_satu skor kasar 0,09 pada offset 4,4, kalah dari
    // puncak palsu). Simpan top-K puncak kasar dengan non-max
    // suppression (jarak Chebyshev > langkah kasar), refine
    // semuanya, ambil skor halus terbaik. K=16 menambah biaya
    // refine belasan kali lingkungan kecil saja; sapuan kasar
    // tetap dominan dan jauh di bawah cara 1.0.6.
    const TOP_K: usize = 16;
    let mut coarse: Vec<(f64, u32, u32)> = Vec::new();
    // Dua grid kasar bergeser (4,4) untuk ROI besar: template
    // yang tidak selaras grid pertama (offset 4,4) selaras grid
    // kedua. Biaya kasar 2x, bukan 4x langkah 4 penuh.
    let row_step = if coarse_step == 8 { 4 } else { coarse_step };
    let mut oy = y0;
    let mut row = 0u32;
    while oy < y1 {
        let mut ox = if coarse_step == 8 && row % 2 == 1 {
            x0 + 4
        } else {
            x0
        };
        while ox < x1 {
            coarse.push((score_at(0, ox, oy), ox, oy));
            ox += coarse_step;
        }
        oy += row_step;
        row += 1;
    }
    coarse.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
    let mut peaks: Vec<(u32, u32)> = Vec::new();
    for (_, ox, oy) in coarse {
        if peaks.len() >= TOP_K {
            break;
        }
        let suppressed = peaks.iter().any(|(px, py)| {
            ox.abs_diff(*px) <= coarse_step && oy.abs_diff(*py) <= coarse_step
        });
        if !suppressed {
            peaks.push((ox, oy));
        }
    }
    if peaks.is_empty() {
        peaks.push((x0, y0));
    }
    // Sedang: lingkungan +-langkah kasar langkah 2; halus: +-2
    // langkah 1. Skor akhir dari tingkat halus, sama seperti lama.
    let mut best = Match { score: -1.0, center_x: 0, center_y: 0 };
    let mut best_pos = peaks[0];
    for peak in peaks {
        let mut pos = peak;
        let mut score = -1.0f64;
        for (level, radius, step) in [(1usize, coarse_step, 2u32), (2, 2, 1)] {
            let rx0 = pos.0.saturating_sub(radius).max(x0);
            let ry0 = pos.1.saturating_sub(radius).max(y0);
            let rx1 = (pos.0 + radius + 1).min(x1);
            let ry1 = (pos.1 + radius + 1).min(y1);
            let mut level_best = -1.0f64;
            let mut level_pos = pos;
            let mut oy = ry0;
            while oy < ry1 {
                let mut ox = rx0;
                while ox < rx1 {
                    let s = score_at(level, ox, oy);
                    if s > level_best {
                        level_best = s;
                        level_pos = (ox, oy);
                    }
                    ox += step;
                }
                oy += step;
            }
            score = level_best;
            pos = level_pos;
        }
        if score > best.score {
            best.score = score;
            best_pos = pos;
            if score >= 0.999 {
                break;
            }
        }
    }
    best.center_x = best_pos.0 + tpl.width / 2;
    best.center_y = best_pos.1 + tpl.height / 2;
    Some(best)
}

/// Semua puncak template di atas threshold dengan non-max
/// suppression (untuk menghitung stempel REWARD EARNED yang
/// muncul banyak di popup attendance). Refine top-K puncak
/// kasar seperti find_prepared, lalu saring threshold dan
/// jarak antar pusat.
pub fn find_all_prepared(
    frame: &RgbFrame,
    tpl: &PreparedTemplate,
    roi: Rect,
    threshold: f64,
    max_results: usize,
) -> Vec<Match> {
    if tpl.width > frame.width || tpl.height > frame.height {
        return Vec::new();
    }
    let fw = frame.width as usize;
    let gray = &frame.gray;
    let offsets: Vec<(usize, f32)> = tpl.levels[0].points.iter()
        .map(|(tx, ty, tc)| ((*ty as usize) * fw + *tx as usize, *tc))
        .collect();
    let score_at = |ox: u32, oy: u32| -> f64 {
        let base = (oy as usize) * fw + ox as usize;
        let (mut f_sum, mut f_sq, mut num) = (0f32, 0f32, 0f32);
        for (offset, tc) in &offsets {
            let f = gray[base + offset] as f32;
            f_sum += f;
            f_sq += f * f;
            num += f * tc;
        }
        let nf = offsets.len() as f32;
        let f_var = f_sq - f_sum * f_sum / nf;
        if f_var <= 0.0 {
            return 0.0;
        }
        (num / (f_var * tpl.levels[0].t_var).sqrt()) as f64
    };
    let x0 = roi.x.min(frame.width - tpl.width);
    let y0 = roi.y.min(frame.height - tpl.height);
    let x1 = (roi.x + roi.w).min(frame.width - tpl.width + 1).max(x0 + 1);
    let y1 = (roi.y + roi.h).min(frame.height - tpl.height + 1).max(y0 + 1);
    // Sapuan langkah 4: stempel berjarak >100 px antar slot,
    // puncak kasar cukup untuk refine lokal find_prepared.
    let mut coarse: Vec<(f64, u32, u32)> = Vec::new();
    let mut oy = y0;
    while oy < y1 {
        let mut ox = x0;
        while ox < x1 {
            let score = score_at(ox, oy);
            if score >= threshold - 0.15 {
                coarse.push((score, ox, oy));
            }
            ox += 4;
        }
        oy += 4;
    }
    coarse.sort_by(|a, b| b.0.partial_cmp(&a.0).unwrap_or(std::cmp::Ordering::Equal));
    let min_dist = (tpl.width.min(tpl.height) / 2).max(40);
    let mut results: Vec<Match> = Vec::new();
    for (_, ox, oy) in coarse {
        if results.len() >= max_results {
            break;
        }
        let cx = ox + tpl.width / 2;
        let cy = oy + tpl.height / 2;
        if results.iter().any(|m: &Match| {
            cx.abs_diff(m.center_x) <= min_dist
                && cy.abs_diff(m.center_y) <= min_dist
        }) {
            continue;
        }
        // Refine lokal dengan find_prepared di ROI kecil.
        let local = Rect {
            x: ox.saturating_sub(8),
            y: oy.saturating_sub(8),
            w: tpl.width + 16,
            h: tpl.height + 16,
        };
        if let Some(m) = find_prepared(frame, tpl, local) {
            if m.score >= threshold
                && !results.iter().any(|r: &Match| {
                    m.center_x.abs_diff(r.center_x) <= min_dist
                        && m.center_y.abs_diff(r.center_y) <= min_dist
                })
            {
                results.push(m);
            }
        }
    }
    results
}

pub fn find_template_fast(
    frame: &RgbFrame,
    template: &GrayImage,
    roi: Rect,
) -> Option<Match> {
    let prepared = PreparedTemplate::new(template)?;
    find_prepared(frame, &prepared, roi)
}

#[cfg(test)]
mod fast_tests {
    use super::*;

    #[test]
    fn fast_ncc_exact_and_absent() {
        let mut rgb = vec![30u8; 300 * 200 * 3];
        let mut tpl = GrayImage::new(60, 40, vec![0u8; 60 * 40]).unwrap();
        for y in 0..40usize {
            for x in 0..60usize {
                let v = (40 + (x / 10) * 25 + (y / 8) * 18 + x / 3 + y / 2) as u8;
                tpl.pixels[y * 60 + x] = v;
                let i = ((50 + y) * 300 + (70 + x)) * 3;
                rgb[i] = v;
                rgb[i + 1] = v;
                rgb[i + 2] = v;
            }
        }
        let frame = RgbFrame::new(300, 200, rgb).unwrap();
        let roi = Rect { x: 0, y: 0, w: 300, h: 200 };
        let m = find_template_fast(&frame, &tpl, roi).unwrap();
        assert!(m.score > 0.99, "skor {}", m.score);
        assert_eq!((m.center_x, m.center_y), (100, 70));
        let empty = RgbFrame::new(300, 200, vec![30u8; 300 * 200 * 3]).unwrap();
        assert!(!find_template_fast(&empty, &tpl, roi).unwrap().usable(0.8));
    }
    #[test]
    fn fast_ncc_semua_alignment_grid_kasar() {
        // Template kritis asli: offset 0..7 terhadap grid kasar
        // langkah 8 tidak boleh membuat template hadir terlewat
        // (audit 1.0.8: stage_satu skor kasar 0,09 @offset 4,4).
        use crate::templates::{
            CHK_DONT_SHOW, HOME_7D, HOME_GIFTBOX, POPUP_OK, STAGE_SATU,
            TUTUP_POPUP,
        };
        for spec in [STAGE_SATU, TUTUP_POPUP, POPUP_OK, HOME_GIFTBOX,
                     HOME_7D, CHK_DONT_SHOW] {
            for offset in 0..8u32 {
                for (ox, oy) in [(offset, offset), (offset, 0), (0, offset)] {
                    let mut rgb = vec![24u8; 2340 * 1080 * 3];
                    let px = spec.roi.x + 16 + ox;
                    let py = spec.roi.y + 16 + oy;
                    if px + spec.width > 2340 || py + spec.height > 1080 {
                        continue;
                    }
                    for y in 0..spec.height {
                        for x in 0..spec.width {
                            let v = spec.gray[(y * spec.width + x) as usize];
                            let i = (((py + y) as usize) * 2340
                                + (px + x) as usize) * 3;
                            rgb[i] = v;
                            rgb[i + 1] = v;
                            rgb[i + 2] = v;
                        }
                    }
                    let frame = RgbFrame::new(2340, 1080, rgb).unwrap();
                    let m = spec.find(&frame).unwrap();
                    assert!(m.score > 0.99,
                        "{} offset ({ox},{oy}) skor {}", spec.slug, m.score);
                    assert_eq!((m.center_x, m.center_y),
                        (px + spec.width / 2, py + spec.height / 2),
                        "{} offset ({ox},{oy})", spec.slug);
                }
            }
        }
    }

}
