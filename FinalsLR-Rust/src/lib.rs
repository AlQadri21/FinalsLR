//! FinalsLR core (Rust) — hasil susun ulang dari aplikasi Kotlin v0.7.25.
//!
//! Prinsip: inti ini murni keputusan. Ia tidak menyentuh layar, file,
//! jaringan, atau Android. Shell Android tipis yang nanti membungkusnya
//! hanya bertugas: ambil screenshot, jalankan tap/root, tampilkan overlay,
//! jadwal, notifikasi, OCR. Semua aturan bot hidup di sini dan teruji
//! di host tanpa HP.

pub mod backup_vault;
pub mod config;
pub mod cutpack_rules;
pub mod digit_ocr;
pub mod gate;
pub mod inventory;
pub mod log;
pub mod login;
pub mod new_bot;
pub mod new_engine;
pub mod ota;
pub mod overlay;
pub mod popup;
pub mod profile;
pub mod reroll;
pub mod reroll_engine;
pub mod reroll_observe;
pub mod review;
pub mod rewards;
pub mod schedule;
pub mod root;
pub mod screen_map;
pub mod stats;
pub mod sha256;
pub mod swap;
pub mod templates;
pub mod terms;
pub mod terms_detector;
pub mod vision;
pub mod yellow;

/// Versi core, dicatat di log supaya run bisa dilacak ke susunan ini.
pub const CORE_VERSION: &str = "1.0.11-rust";

/// Kanvas kanonik HP James. Satu-satunya profil yang didukung rebuild ini.
pub const CANVAS_LANDSCAPE: (u32, u32) = (2340, 1080);
pub const CANVAS_PORTRAIT: (u32, u32) = (1080, 2340);

/// Titik tap dalam koordinat kanvas.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Point {
    pub x: u32,
    pub y: u32,
}

impl Point {
    pub const fn new(x: u32, y: u32) -> Self {
        Self { x, y }
    }
}

/// Debounce berbasis waktu stabil (audit 1.0.8): poll dipersingkat
/// ke 120 ms di 1.0.7, jadi vonis "sudah claim/kosong/hilang/nyasar"
/// tidak boleh lagi hanya menghitung N poll (2 poll = 240 ms,
/// fade-in panel bisa belum selesai). Syarat: kondisi bertahan
/// >= min_ms DAN terlihat >= min_polls. Kondisi putus = reset.
#[derive(Clone, Copy, Debug, Default)]
pub struct StableGate {
    since_ms: Option<u64>,
    polls: u32,
}

impl StableGate {
    pub fn new() -> Self {
        Self::default()
    }
    pub fn reset(&mut self) {
        self.since_ms = None;
        self.polls = 0;
    }
    /// Catat satu observasi kondisi. True hanya bila sudah stabil
    /// selama min_ms dengan minimal min_polls observasi.
    pub fn observe(&mut self, condition: bool, now_ms: u64, min_ms: u64, min_polls: u32) -> bool {
        if !condition {
            self.reset();
            return false;
        }
        let since = *self.since_ms.get_or_insert(now_ms);
        self.polls += 1;
        self.polls >= min_polls && now_ms.saturating_sub(since) >= min_ms
    }
    pub fn polls(&self) -> u32 {
        self.polls
    }
}

#[cfg(test)]
mod stable_gate_tests {
    use super::StableGate;

    #[test]
    fn fade_in_poll_cepat_tidak_menvonis() {
        // Poll 120 ms: 2-3 poll hanya 240-360 ms, belum vonis.
        let mut gate = StableGate::new();
        assert!(!gate.observe(true, 0, 900, 2));
        assert!(!gate.observe(true, 120, 900, 2));
        assert!(!gate.observe(true, 240, 900, 2));
        assert!(!gate.observe(true, 899, 900, 2));
        assert!(gate.observe(true, 900, 900, 2));
        // Kondisi putus di tengah fade: mulai lagi dari nol.
        gate.reset();
        assert!(!gate.observe(true, 1_000, 900, 2));
        assert!(!gate.observe(false, 1_500, 900, 2));
        assert!(!gate.observe(true, 1_600, 900, 2));
        assert!(gate.observe(true, 2_500, 900, 2));
        // Min poll tetap berlaku walau waktu sudah lewat.
        let mut gate = StableGate::new();
        assert!(!gate.observe(true, 0, 900, 4));
        assert!(gate.observe(true, 5_000, 900, 4) == false);
    }
}
