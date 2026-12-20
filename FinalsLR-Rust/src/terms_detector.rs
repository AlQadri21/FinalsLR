//! Detektor layar Terms dari piksel, port patokan aplikasi lama
//! (TermsOfUseDetector.kt): header hijau LINE, latar terang, pil
//! "Full text" teal, checkbox di atas pil, tombol Agree hijau.
//! Tanpa OCR: bentuk dan warna yang terbukti di HP yang menentukan.

use crate::vision::RgbFrame;
use crate::Point;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct TermsCheckbox {
    pub center: Point,
    pub checked: bool,
}

#[derive(Clone, Debug, PartialEq)]
pub struct TermsLayout {
    pub checkboxes: Vec<TermsCheckbox>,
    pub agree: Option<Point>,
}

fn is_header_green(r: u8, g: u8, b: u8) -> bool {
    g >= 145 && (g as i32 - r as i32) >= 80 && (g as i32 - b as i32) >= 65 && r <= 70
}
fn is_teal(r: u8, g: u8, b: u8) -> bool {
    (150..=238).contains(&g)
        && (g as i32 - r as i32) >= 50
        && (b as i32 - r as i32) >= 20
        && g >= b
        && (30..=145).contains(&r)
}
fn is_light_neutral(r: u8, g: u8, b: u8) -> bool {
    let max = r.max(g).max(b);
    let min = r.min(g).min(b);
    min >= 215 && max - min <= 20
}
fn is_checked_mark(r: u8, g: u8, b: u8) -> bool {
    let max = r.max(g).max(b);
    let min = r.min(g).min(b);
    max - min >= 25 || min < 205
}

#[derive(Clone, Copy)]
struct Box2 {
    left: u32,
    top: u32,
    right: u32,
    bottom: u32,
}
impl Box2 {
    fn width(&self) -> u32 { self.right + 1 - self.left }
    fn height(&self) -> u32 { self.bottom + 1 - self.top }
    fn center(&self) -> Point {
        Point::new((self.left + self.right) / 2, (self.top + self.bottom) / 2)
    }
}

fn find_header(frame: &RgbFrame) -> Option<Box2> {
    let (w, h) = (frame.width, frame.height);
    let max_y = (h as f32 * 0.22) as u32;
    let min_h = ((h as f32 * 0.024) as u32).max(14);
    let max_h = ((h as f32 * 0.16) as u32).max(min_h);
    let step_x = (w / 120).max(1);
    let (mut start, mut end): (Option<u32>, u32) = (None, 0);
    for y in 0..max_y {
        let (mut samples, mut green) = (0u32, 0u32);
        let mut x = 0;
        while x < w {
            samples += 1;
            let (r, g, b) = frame.pixel(x, y);
            if is_header_green(r, g, b) {
                green += 1;
            }
            x += step_x;
        }
        if samples > 0 && green * 100 >= samples * 65 {
            if start.is_none() {
                start = Some(y);
            }
            end = y;
        } else if let Some(s) = start {
            if (min_h..=max_h).contains(&(end + 1 - s)) {
                return Some(Box2 { left: 0, top: s, right: w - 1, bottom: end });
            }
            start = None;
        }
    }
    if let Some(s) = start {
        if (min_h..=max_h).contains(&(end + 1 - s)) {
            return Some(Box2 { left: 0, top: s, right: w - 1, bottom: end });
        }
    }
    None
}

fn has_light_background(frame: &RgbFrame, header_bottom: u32) -> bool {
    let (w, h) = (frame.width, frame.height);
    let start_y = (header_bottom + 8).min(h - 1);
    let end_y = (h as f32 * 0.88) as u32;
    if end_y <= start_y {
        return false;
    }
    let start_x = (w as f32 * 0.05) as u32;
    let end_x = (w as f32 * 0.95) as u32;
    let step_x = (w / 45).max(1);
    let step_y = (h / 60).max(1);
    let (mut total, mut light) = (0u32, 0u32);
    let mut y = start_y;
    while y < end_y {
        let mut x = start_x;
        while x < end_x {
            total += 1;
            let (r, g, b) = frame.pixel(x, y);
            if is_light_neutral(r, g, b) {
                light += 1;
            }
            x += step_x;
        }
        y += step_y;
    }
    total > 0 && light * 100 >= total * 55
}

fn find_pills(frame: &RgbFrame, header_bottom: u32) -> Vec<Box2> {
    let (w, h) = (frame.width, frame.height);
    let start_y = (header_bottom + 4).min(h - 1);
    let end_y = (h as f32 * 0.94) as u32;
    let start_x = (w as f32 * 0.56) as u32;
    let landscape = w > h;
    let min_row_teal = if landscape {
        ((h as f32 * 0.015) as u32).max(10)
    } else {
        ((w as f32 * 0.055) as u32).max(10)
    };
    let min_pill_h = ((h as f32 * 0.012) as u32).max(8);
    let max_pill_h = ((h as f32 * 0.08) as u32).max(min_pill_h);
    let min_pill_w = if landscape {
        ((h as f32 * 0.03) as u32).max(16)
    } else {
        ((w as f32 * 0.07) as u32).max(16)
    };
    let max_pill_w = ((w as f32 * 0.35) as u32).max(min_pill_w);
    let mut pills = Vec::new();
    let mut active: Option<(u32, u32, u32, u32)> = None; // top,bottom,left,right
    let flush = |active: &mut Option<(u32, u32, u32, u32)>, pills: &mut Vec<Box2>| {
        if let Some((top, bottom, left, right)) = active.take() {
            let bh = bottom + 1 - top;
            let bw = right + 1 - left;
            if (min_pill_h..=max_pill_h).contains(&bh)
                && (min_pill_w..=max_pill_w).contains(&bw)
            {
                pills.push(Box2 { left, top, right, bottom });
            }
        }
    };
    for y in start_y..end_y {
        let (mut cnt, mut min_x, mut max_x) = (0u32, w, 0u32);
        for x in start_x..w {
            let (r, g, b) = frame.pixel(x, y);
            if is_teal(r, g, b) {
                cnt += 1;
                min_x = min_x.min(x);
                max_x = max_x.max(x);
            }
        }
        if cnt >= min_row_teal {
            match &mut active {
                None => active = Some((y, y, min_x, max_x)),
                Some((_, bottom, left, right)) if y <= *bottom + 2 => {
                    *bottom = y;
                    *left = (*left).min(min_x);
                    *right = (*right).max(max_x);
                }
                Some(_) => {
                    flush(&mut active, &mut pills);
                    active = Some((y, y, min_x, max_x));
                }
            }
        } else if active.map(|(_, bottom, _, _)| y - bottom > 1).unwrap_or(false) {
            flush(&mut active, &mut pills);
        }
    }
    flush(&mut active, &mut pills);
    pills
}

fn find_checkbox_box(
    frame: &RgbFrame,
    roi_left: u32,
    roi_right: u32,
    roi_top: u32,
    roi_bottom: u32,
    ph: u32,
) -> Option<Box2> {
    if roi_left > roi_right || roi_top > roi_bottom {
        return None;
    }
    let (mut min_x, mut max_x, mut min_y, mut max_y) =
        (frame.width, 0u32, frame.height, 0u32);
    let mut found = false;
    for y in roi_top..=roi_bottom {
        for x in roi_left..=roi_right {
            let (r, g, b) = frame.pixel(x, y);
            if r < 232 || g < 232 || b < 232 {
                found = true;
                min_x = min_x.min(x);
                max_x = max_x.max(x);
                min_y = min_y.min(y);
                max_y = max_y.max(y);
            }
        }
    }
    if !found {
        return None;
    }
    let min_dim = ((ph as f32 * 0.45) as u32).max(8);
    let max_dim = ((ph as f32 * 1.55) as u32).max(min_dim);
    let dw = max_x + 1 - min_x;
    let dh = max_y + 1 - min_y;
    if (min_dim..=max_dim).contains(&dw) && (min_dim..=max_dim).contains(&dh) {
        Some(Box2 { left: min_x, top: min_y, right: max_x, bottom: max_y })
    } else {
        None
    }
}

fn checkbox_above_pill(frame: &RgbFrame, header_bottom: u32, pill: Box2) -> TermsCheckbox {
    let (w, h) = (frame.width, frame.height);
    let ph = pill.height().max(8);
    let roi_top = pill.top.saturating_sub((ph as f32 * 1.65) as u32).max(header_bottom + 1);
    let roi_bottom = (pill.top.saturating_sub((ph as f32 * 0.15) as u32))
        .clamp(roi_top, h - 1);
    let roi_left = pill.right.saturating_sub((ph as f32 * 1.25) as u32);
    let roi_right = (pill.right + (ph as f32 * 0.35) as u32).min(w - 1);
    let box2 = find_checkbox_box(frame, roi_left, roi_right, roi_top, roi_bottom, ph)
        .or_else(|| {
            if w > h {
                find_checkbox_box(
                    frame,
                    ((w as f32 * 0.93) as u32).min(w - 1),
                    ((w as f32 * 0.99) as u32).min(w - 1),
                    roi_top,
                    roi_bottom,
                    ph,
                )
            } else {
                None
            }
        })
        .unwrap_or_else(|| {
            let cx = if w > h {
                ((w as f32 * 0.963) as u32).min(w - 1)
            } else {
                pill.right.saturating_sub((ph as f32 * 0.30) as u32)
            };
            let cy = pill.top.saturating_sub((ph as f32 * 0.86) as u32)
                .clamp((header_bottom + 1).min(h - 1), h - 1);
            let half = ((ph as f32 * 0.45) as u32).max(4);
            Box2 {
                left: cx.saturating_sub(half),
                top: cy.saturating_sub(half),
                right: (cx + half).min(w - 1),
                bottom: (cy + half).min(h - 1),
            }
        });
    let inner_left = (box2.left + (box2.width() as f32 * 0.25) as u32).min(w - 1);
    let inner_right = box2.right.saturating_sub((box2.width() as f32 * 0.25) as u32)
        .max(inner_left);
    let inner_top = (box2.top + (box2.height() as f32 * 0.25) as u32).min(h - 1);
    let inner_bottom = box2.bottom.saturating_sub((box2.height() as f32 * 0.25) as u32)
        .max(inner_top);
    let (mut total, mut marked) = (0u32, 0u32);
    for y in inner_top..=inner_bottom {
        for x in inner_left..=inner_right {
            total += 1;
            let (r, g, b) = frame.pixel(x, y);
            if is_checked_mark(r, g, b) {
                marked += 1;
            }
        }
    }
    TermsCheckbox {
        center: box2.center(),
        checked: total > 0 && marked * 100 >= total * 6,
    }
}

fn find_agree(frame: &RgbFrame, last_pill_bottom: u32) -> Option<Point> {
    let (w, h) = (frame.width, frame.height);
    let start_y = (last_pill_bottom + 4).min(h - 1);
    if start_y >= h {
        return None;
    }
    let search_right = ((w as f32 * 0.70) as u32).max(1);
    let short_side = w.min(h);
    let min_row_green = ((short_side as f32 * 0.08) as u32).max(16);
    let min_btn_h = ((h as f32 * 0.018) as u32).max(10);
    let max_btn_h = ((h as f32 * 0.12) as u32).max(min_btn_h);
    let (mut band, mut active): (Option<(u32, u32)>, Option<(u32, u32)>) = (None, None);
    for y in start_y..h {
        let mut green = 0u32;
        for x in 0..search_right {
            let (r, g, b) = frame.pixel(x, y);
            if is_header_green(r, g, b) {
                green += 1;
            }
        }
        if green >= min_row_green {
            match &mut active {
                None => active = Some((y, y)),
                Some((_, bottom)) => *bottom = y,
            }
        } else if let Some((top, bottom)) = active.take() {
            if (min_btn_h..=max_btn_h).contains(&(bottom + 1 - top)) {
                band = Some((top, bottom));
                break;
            }
        }
    }
    if band.is_none() {
        if let Some((top, bottom)) = active {
            if (min_btn_h..=max_btn_h).contains(&(bottom + 1 - top)) {
                band = Some((top, bottom));
            }
        }
    }
    let (band_top, band_bottom) = band?;
    let bh = band_bottom + 1 - band_top;
    let (mut best, mut run): (Option<(u32, u32)>, Option<(u32, u32)>) = (None, None);
    let flush = |run: &mut Option<(u32, u32)>, best: &mut Option<(u32, u32)>| {
        if let Some((l, r)) = run.take() {
            if best.map(|(bl, br)| r - l > br - bl).unwrap_or(true) {
                *best = Some((l, r));
            }
        }
    };
    for x in 0..search_right {
        let mut col_green = 0u32;
        for y in band_top..=band_bottom {
            let (r, g, b) = frame.pixel(x, y);
            if is_header_green(r, g, b) {
                col_green += 1;
            }
        }
        if col_green * 100 >= bh * 45 {
            match &mut run {
                None => run = Some((x, x)),
                Some((_, right)) => *right = x,
            }
        } else {
            flush(&mut run, &mut best);
        }
    }
    flush(&mut run, &mut best);
    let (left, right) = best?;
    let min_run_w = ((short_side as f32 * 0.09) as u32).max(20);
    if right + 1 - left < min_run_w {
        return None;
    }
    Some(Box2 { left, top: band_top, right, bottom: band_bottom }.center())
}

pub fn detect_terms(frame: &RgbFrame) -> Option<TermsLayout> {
    if frame.width < 120 || frame.height < 180 {
        return None;
    }
    let header = find_header(frame)?;
    if !has_light_background(frame, header.bottom) {
        return None;
    }
    let pills = find_pills(frame, header.bottom);
    if pills.is_empty() {
        return None;
    }
    let checkboxes = pills.iter()
        .map(|pill| checkbox_above_pill(frame, header.bottom, *pill))
        .collect();
    let agree = find_agree(frame, pills.last().unwrap().bottom);
    Some(TermsLayout { checkboxes, agree })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn paint(rgb: &mut [u8], w: usize, x0: usize, y0: usize, x1: usize, y1: usize, c: (u8, u8, u8)) {
        for y in y0..y1 {
            for x in x0..x1 {
                let i = (y * w + x) * 3;
                rgb[i] = c.0;
                rgb[i + 1] = c.1;
                rgb[i + 2] = c.2;
            }
        }
    }

    #[test]
    fn synthetic_terms_portrait_detected() {
        // Canvas portrait: header hijau, latar terang, 3 pil teal,
        // checkbox kosong di atas pil, Agree hijau.
        let (w, h) = (1080usize, 2340usize);
        let mut rgb = vec![245u8; w * h * 3];
        paint(&mut rgb, w, 0, 0, w, 110, (0, 185, 60));
        for (i, pill_y) in [520usize, 920, 1320].iter().enumerate() {
            // Pil teal kanan.
            paint(&mut rgb, w, 820, *pill_y, 1010, pill_y + 64, (60, 190, 175));
            // Kotak checkbox garis gelap di atas pil kanan.
            let cy = pill_y - 90;
            paint(&mut rgb, w, 950, cy, 1010, cy + 8, (40, 40, 40));
            paint(&mut rgb, w, 950, cy + 52, 1010, cy + 60, (40, 40, 40));
            paint(&mut rgb, w, 950, cy, 958, cy + 60, (40, 40, 40));
            paint(&mut rgb, w, 1002, cy, 1010, cy + 60, (40, 40, 40));
            if i == 0 {
                // Centang: isi tengah berwarna.
                paint(&mut rgb, w, 965, cy + 15, 995, cy + 45, (0, 170, 80));
            }
        }
        paint(&mut rgb, w, 120, 1650, 620, 1780, (0, 185, 60));
        let frame = RgbFrame::new(w as u32, h as u32, rgb).unwrap();
        let layout = detect_terms(&frame).expect("Terms terdeteksi");
        assert_eq!(layout.checkboxes.len(), 3, "{layout:?}");
        assert!(layout.checkboxes[0].checked, "{layout:?}");
        assert!(!layout.checkboxes[1].checked, "{layout:?}");
        assert!(layout.agree.is_some(), "{layout:?}");
        // Layar gelap biasa bukan Terms.
        let dark = RgbFrame::new(1080, 2340, vec![20u8; 1080 * 2340 * 3]).unwrap();
        assert!(detect_terms(&dark).is_none());
    }
}
