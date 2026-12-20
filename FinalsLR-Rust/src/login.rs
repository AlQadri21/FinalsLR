//! Pengatur tap Guest Login (1.0.11).
//!
//! Log HP 2026-12-20: sesudah Guest Login ditekan, server lambat
//! dan tombol masih terlihat di balik spinner. Aturan lama "tap
//! tiap 1,5 dtk, maks 8 total" memvonis GUEST_LOGIN_STUCK dalam
//! ±12 dtk walau game sedang memproses.
//!
//! Sekarang:
//! - Jeda tap pada layar login yang sama bertambah: 1,5 / 3 /
//!   4,5 / 6 dtk (plafon 6 dtk). Game diberi waktu menjawab.
//! - `streak` = tap beruntun tanpa progres. Progres = layar login
//!   hilang (loading/popup/lobby) atau berganti jenis (tombol
//!   Guest -> dialog konfirmasi). Progres me-reset streak.
//! - Stuck hanya bila streak mencapai [`MAX_STREAK`] (±33 dtk
//!   layar login yang sama tanpa perubahan) atau total tap satu
//!   akun mencapai [`MAX_TOTAL`] (pagar putaran login tanpa akhir).

/// Jenis layar login yang terbukti.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LoginScreen {
    GuestButton,
    GuestConfirm,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LoginDecision {
    /// Tap sekarang. `streak` dimulai dari 1.
    Tap { streak: u32, total: u32 },
    /// Masih dalam jeda: game diberi waktu menjawab.
    Wait,
    /// Layar login tidak berubah walau sudah ditekan berkali-kali.
    Stuck { streak: u32, total: u32, since_first_ms: u64 },
}

pub const BASE_COOLDOWN_MS: u64 = 1_500;
pub const MAX_COOLDOWN_MS: u64 = 6_000;
pub const MAX_STREAK: u32 = 8;
pub const MAX_TOTAL: u32 = 20;

#[derive(Clone, Debug, Default)]
pub struct LoginPacer {
    streak: u32,
    total: u32,
    last_tap_ms: Option<u64>,
    last_screen: Option<LoginScreen>,
    streak_started_ms: Option<u64>,
}

impl LoginPacer {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn total(&self) -> u32 {
        self.total
    }

    /// Jeda minimum sebelum tap berikutnya sesudah `streak` tap
    /// beruntun tanpa progres.
    pub fn cooldown_ms(streak: u32) -> u64 {
        (BASE_COOLDOWN_MS * streak.max(1) as u64).min(MAX_COOLDOWN_MS)
    }

    /// Frame ini menunjukkan layar login `screen`.
    pub fn on_login_screen(&mut self, now_ms: u64, screen: LoginScreen) -> LoginDecision {
        if self.last_screen.is_some() && self.last_screen != Some(screen) {
            // Tombol Guest -> dialog konfirmasi (atau sebaliknya):
            // tap sebelumnya berhasil, mulai hitung baru.
            self.streak = 0;
            self.streak_started_ms = None;
        }
        self.last_screen = Some(screen);
        if let Some(last) = self.last_tap_ms {
            if now_ms.saturating_sub(last) < Self::cooldown_ms(self.streak) {
                return LoginDecision::Wait;
            }
        }
        if self.streak >= MAX_STREAK || self.total >= MAX_TOTAL {
            return LoginDecision::Stuck {
                streak: self.streak,
                total: self.total,
                since_first_ms: self.streak_started_ms
                    .map(|s| now_ms.saturating_sub(s))
                    .unwrap_or(0),
            };
        }
        self.streak += 1;
        self.total += 1;
        self.last_tap_ms = Some(now_ms);
        self.streak_started_ms.get_or_insert(now_ms);
        LoginDecision::Tap { streak: self.streak, total: self.total }
    }

    /// Frame ini tidak menunjukkan layar login: progres, streak
    /// mulai dari nol bila layar login muncul lagi. Total tetap.
    pub fn on_other_screen(&mut self) {
        self.streak = 0;
        self.streak_started_ms = None;
        self.last_screen = None;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn run_until_stuck(p: &mut LoginPacer, start: u64, step: u64) -> (u64, u32) {
        let mut t = start;
        let mut taps = 0;
        loop {
            match p.on_login_screen(t, LoginScreen::GuestButton) {
                LoginDecision::Tap { .. } => taps += 1,
                LoginDecision::Wait => {}
                LoginDecision::Stuck { .. } => return (t, taps),
            }
            t += step;
            assert!(t < start + 600_000, "tidak pernah stuck");
        }
    }

    #[test]
    fn jeda_bertambah_lalu_stuck_sesudah_sekitar_setengah_menit() {
        let mut p = LoginPacer::new();
        let (t, taps) = run_until_stuck(&mut p, 0, 100);
        assert_eq!(taps, MAX_STREAK);
        // 1,5 + 3 + 4,5 + 6*5 = 39 dtk sebelum vonis.
        assert!((35_000..=45_000).contains(&t), "vonis di {t} ms");
    }

    #[test]
    fn jeda_tap_beruntun() {
        let mut p = LoginPacer::new();
        assert!(matches!(p.on_login_screen(0, LoginScreen::GuestButton),
            LoginDecision::Tap { streak: 1, .. }));
        assert_eq!(p.on_login_screen(1_400, LoginScreen::GuestButton), LoginDecision::Wait);
        assert!(matches!(p.on_login_screen(1_500, LoginScreen::GuestButton),
            LoginDecision::Tap { streak: 2, .. }));
        assert_eq!(p.on_login_screen(4_400, LoginScreen::GuestButton), LoginDecision::Wait);
        assert!(matches!(p.on_login_screen(4_500, LoginScreen::GuestButton),
            LoginDecision::Tap { streak: 3, .. }));
    }

    #[test]
    fn progres_reset_streak_tapi_total_tetap_dipagari() {
        let mut p = LoginPacer::new();
        let mut t = 0;
        // Layar login muncul-hilang terus (loop login server):
        // tiap kemunculan 1 tap, total dipagari MAX_TOTAL.
        let mut stuck = false;
        for _ in 0..(MAX_TOTAL + 5) {
            match p.on_login_screen(t, LoginScreen::GuestButton) {
                LoginDecision::Stuck { total, .. } => {
                    assert_eq!(total, MAX_TOTAL);
                    stuck = true;
                    break;
                }
                LoginDecision::Tap { streak, .. } => assert_eq!(streak, 1),
                LoginDecision::Wait => panic!("jeda dasar sudah lewat"),
            }
            p.on_other_screen();
            t += 2_000;
        }
        assert!(stuck);
    }

    #[test]
    fn ganti_ke_dialog_konfirmasi_adalah_progres() {
        let mut p = LoginPacer::new();
        let mut t = 0;
        for _ in 0..5 {
            assert!(matches!(p.on_login_screen(t, LoginScreen::GuestButton),
                LoginDecision::Tap { .. }));
            t += 7_000;
        }
        // Dialog konfirmasi muncul: streak mulai dari 1 dengan
        // jeda dasar, bukan jeda 6 dtk milik tombol Guest.
        assert!(matches!(p.on_login_screen(t + 1_500, LoginScreen::GuestConfirm),
            LoginDecision::Tap { streak: 1, total: 6 }));
    }
}
