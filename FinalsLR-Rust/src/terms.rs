//! Disiplin Terms of Use (perbaikan v0.7.20, dipertahankan persis):
//! satu tap per checkbox, tunggu settle, verifikasi dari frame segar,
//! Agree hanya bila semua terverifikasi tercentang. Overlay disembunyikan
//! shell selama sesi ini (keputusan itu dicatat di sini sebagai aksi).

use crate::Point;

pub const SETTLE_MS: u64 = 900;
pub const SETTLE_MIN_MS: u64 = 600;
pub const SETTLE_MAX_MS: u64 = 2_000;
pub const MAX_TAPS_PER_CHECKBOX: u32 = 2;
pub const MAX_AGREE_TAPS: u32 = 2;

/// Config lama tidak boleh mempercepat settle di bawah lantai.
pub fn clamp_settle_ms(requested: u64) -> u64 {
    requested.clamp(SETTLE_MIN_MS, SETTLE_MAX_MS)
}

#[derive(Clone, Debug, PartialEq)]
pub enum TermsAction {
    /// Sembunyikan overlay, sesi Terms mulai.
    HideOverlay,
    TapCheckbox { index: usize, point: Point },
    /// Satu pengamatan "belum tercentang" sesudah tap = bacaan basi, tunggu.
    VerifyWait { index: usize },
    TapAgree { point: Point },
    /// Sesi selesai/gagal, overlay muncul lagi.
    ShowOverlay,
    Done,
    Fail(&'static str),
}

#[derive(Debug, Default)]
pub struct TermsSession {
    overlay_hidden: bool,
    taps: Vec<u32>,
    stale_observations: Vec<u32>,
    verified: Vec<bool>,
    agree_taps: u32,
    finished: bool,
}

impl TermsSession {
    pub fn new() -> Self {
        Self::default()
    }

    /// Satu poll: shell memberi daftar checkbox terdeteksi (titik, tercentang)
    /// dan titik Agree bila terlihat. Core memutuskan satu aksi.
    pub fn poll(
        &mut self,
        checkboxes: &[(Point, bool)],
        agree: Option<Point>,
    ) -> TermsAction {
        if self.finished {
            return TermsAction::Done;
        }
        if !self.overlay_hidden {
            self.overlay_hidden = true;
            return TermsAction::HideOverlay;
        }
        if checkboxes.is_empty() {
            return self.fail("TERMS_CHECKBOX_NOT_FOUND");
        }
        if self.taps.len() < checkboxes.len() {
            self.taps.resize(checkboxes.len(), 0);
            self.stale_observations.resize(checkboxes.len(), 0);
            self.verified.resize(checkboxes.len(), false);
        }

        for (i, (point, checked)) in checkboxes.iter().enumerate() {
            if *checked {
                self.verified[i] = true;
                continue;
            }
            if self.verified[i] {
                // Pernah terverifikasi lalu terbaca kosong: jangan toggle ulang.
                continue;
            }
            if self.taps[i] == 0 {
                self.taps[i] += 1;
                return TermsAction::TapCheckbox { index: i, point: *point };
            }
            // Sudah ditap tapi frame segar masih kosong. Pengamatan pertama
            // dianggap basi; tap ulang hanya sesudah dua pengamatan segar.
            self.stale_observations[i] += 1;
            if self.stale_observations[i] < 2 {
                return TermsAction::VerifyWait { index: i };
            }
            if self.taps[i] >= MAX_TAPS_PER_CHECKBOX {
                return self.fail("TERMS_CHECKBOX_NOT_VERIFIED");
            }
            self.taps[i] += 1;
            self.stale_observations[i] = 0;
            return TermsAction::TapCheckbox { index: i, point: *point };
        }

        // Semua checkbox tercentang/terverifikasi.
        match agree {
            Some(point) => {
                if self.agree_taps >= MAX_AGREE_TAPS {
                    return self.fail("TERMS_AGREE_NOT_CONFIRMED");
                }
                self.agree_taps += 1;
                TermsAction::TapAgree { point }
            }
            None => self.fail("TERMS_AGREE_NOT_FOUND"),
        }
    }

    pub fn is_finished(&self) -> bool {
        self.finished
    }

    /// Shell memanggil ini saat layar Terms sudah tidak terlihat.
    pub fn terms_gone(&mut self) -> TermsAction {
        self.finished = true;
        if self.overlay_hidden {
            self.overlay_hidden = false;
            TermsAction::ShowOverlay
        } else {
            TermsAction::Done
        }
    }

    fn fail(&mut self, code: &'static str) -> TermsAction {
        self.finished = true;
        self.overlay_hidden = false;
        TermsAction::Fail(code)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn boxes(states: &[bool]) -> Vec<(Point, bool)> {
        states
            .iter()
            .enumerate()
            .map(|(i, c)| (Point::new(1002, 414 + i as u32 * 300), *c))
            .collect()
    }

    #[test]
    fn replay_hp_double_tap_is_impossible() {
        // Replay pola log HP 2026-12-12: frame basi masih "belum tercentang"
        // sesudah tap. Core harus menunggu, bukan mengetuk lagi (toggle-off).
        let mut s = TermsSession::new();
        let agree = Some(Point::new(415, 1189));
        assert_eq!(s.poll(&boxes(&[false, false, false]), agree), TermsAction::HideOverlay);
        assert!(matches!(s.poll(&boxes(&[false, false, false]), agree),
            TermsAction::TapCheckbox { index: 0, .. }));
        // Frame basi: masih kosong.
        assert_eq!(s.poll(&boxes(&[false, false, false]), agree),
            TermsAction::VerifyWait { index: 0 });
        // Frame segar: tercentang. Lanjut checkbox berikutnya, bukan tap ulang.
        assert!(matches!(s.poll(&boxes(&[true, false, false]), agree),
            TermsAction::TapCheckbox { index: 1, .. }));
        assert!(matches!(s.poll(&boxes(&[true, true, false]), agree),
            TermsAction::TapCheckbox { index: 2, .. }));
        assert!(matches!(s.poll(&boxes(&[true, true, true]), agree),
            TermsAction::TapAgree { .. }));
        assert_eq!(s.terms_gone(), TermsAction::ShowOverlay);
    }

    #[test]
    fn agree_never_before_all_verified_and_caps_hold() {
        let mut s = TermsSession::new();
        let agree = Some(Point::new(415, 1189));
        s.poll(&boxes(&[false]), agree);
        s.poll(&boxes(&[false]), agree); // tap 1
        s.poll(&boxes(&[false]), agree); // basi 1 -> wait
        s.poll(&boxes(&[false]), agree); // basi 2 -> tap 2
        s.poll(&boxes(&[false]), agree); // wait
        assert_eq!(s.poll(&boxes(&[false]), agree),
            TermsAction::Fail("TERMS_CHECKBOX_NOT_VERIFIED"));
        assert_eq!(clamp_settle_ms(150), SETTLE_MIN_MS);
    }
}
