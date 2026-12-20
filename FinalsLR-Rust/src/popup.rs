//! Popup tracker: identitas popup = template + posisi kasar + hash
//! isi banner yang stabil (area tengah terkuantisasi, tanpa strip
//! checkbox don't-show di bawah dan tanpa tombol X di atas).
//!
//! Bug HP 2026-12-15: hash lama mencakup area checkbox, jadi
//! sesudah don't-show diklik identitas popup berubah, bot
//! menganggap popup baru dan mengklik don't-show kedua yang
//! mematikan centang. Lalu hitungan tutup tracker (yang naik tiap
//! observasi, termasuk observasi klik don't-show) mencapai batas
//! 3 dan run gagal POPUP_CLOSE_FAILED sebelum lobby/menu gacha.
//!
//! Sekarang: observasi tidak menghitung tutup. Tutup hanya
//! dihitung saat engine benar-benar menekan X/OK lewat
//! [`PopupTracker::note_close`], maks 3x per posisi popup yang
//! sama. Don't-show hanya sekali per popup yang belum
//! terverifikasi hilang stabil; hash banner berubah karena
//! animasi/centang/antrean tidak membuka klik kedua dan tidak
//! mereset batas tutup selama popup belum hilang stabil
//! (audit 1.0.8). Pengecualian antrean: hash berubah sesudah
//! jeda >=1500 ms sejak tutup terakhir dianggap banner antrean
//! berikutnya untuk batas tutup saja (antrean 20+ popup di HP
//! tidak boleh mati di popup ke-4), penjaga don't-show tetap
//! tidak lepas sampai popup hilang stabil.
//!
//! 1.0.11 (log HP 2026-12-20, POPUP_CLOSE_FAILED di antrean): popup
//! berikutnya sering muncul ±1 dtk sesudah X, sebelum jeda 1500 ms,
//! jadi popup ke-4 antrean dianggap "popup yang sama" dan run mati
//! padahal tiap X berhasil. Bukti popup baru sekarang juga:
//! - hash banner beda dari saat tutup terakhir DAN sama di >=2
//!   observasi beruntun (banner statis baru, bukan animasi), atau
//! - layar sempat tanpa popup sejak tutup terakhir.
//!
//! Engine menunggu satu poll bila hash baru belum stabil
//! ([`PopupTracker::settle_pending`]). Popup yang benar-benar beku
//! (hash sama) diberi jeda tutup bertambah 0,9 / 1,8 / 2,7 dtk
//! ([`PopupTracker::close_cooldown_ms`]) sebelum POPUP_CLOSE_FAILED,
//! karena HP kadang lambat menjawab X.

#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct PopupId {
    pub template: &'static str,
    pub coarse_x: u32,
    pub coarse_y: u32,
    pub banner_hash: u64,
}

impl PopupId {
    pub fn new(template: &'static str, x: u32, y: u32, banner_hash: u64) -> Self {
        Self { template, coarse_x: x / 64, coarse_y: y / 64, banner_hash }
    }
    /// Kunci posisi saja: popup di tombol tutup yang sama yang
    /// belum pernah terverifikasi hilang adalah popup yang sama
    /// untuk urusan don't-show, apa pun hash banner-nya.
    pub fn position_key(&self) -> (&'static str, u32, u32) {
        (self.template, self.coarse_x, self.coarse_y)
    }
}

pub const MAX_CLOSE_PER_POPUP: u32 = 3;
pub const MAX_POPUP_TAPS: u32 = 40;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PopupDecision {
    /// Popup baru: centang don't-show (sekali, terverifikasi) lalu tutup.
    TickDontShowThenClose,
    /// Popup yang sama masih ada sesudah tutup: jangan centang ulang.
    CloseAgain { attempt: u32 },
    /// Popup terverifikasi hilang.
    Cleared { total_cleared: u32 },
    /// Tidak ada popup dan tidak ada yang baru hilang.
    None,
    Fail(&'static str),
}

#[derive(Debug, Default)]
pub struct PopupTracker {
    current: Option<PopupId>,
    closes: u32,
    total_taps: u32,
    cleared: u32,
    /// Posisi popup yang don't-show-nya sudah diklik dan belum
    /// terverifikasi hilang. Hash berubah tidak menghapus ini.
    dont_show_position: Option<(&'static str, u32, u32)>,
    last_close_ms: Option<u64>,
    last_close_hash: Option<u64>,
    /// Hash observasi terakhir dan berapa kali beruntun terlihat.
    last_obs_hash: Option<u64>,
    obs_streak: u32,
    /// Ada frame tanpa popup sejak tutup terakhir.
    absent_since_close: bool,
}

pub const CLOSE_COOLDOWN_MS: u64 = 900;
/// Jeda tutup dianggap banner antrean berikutnya (audit 1.0.8).
pub const QUEUE_SETTLE_MS: u64 = 1_500;

impl PopupTracker {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn cleared(&self) -> u32 {
        self.cleared
    }

    /// Apakah don't-show untuk posisi ini sudah pernah diklik
    /// sejak popup terakhir terverifikasi hilang.
    pub fn dont_show_already_clicked(&self, id: &PopupId) -> bool {
        self.dont_show_position == Some(id.position_key())
    }

    pub fn note_dont_show_clicked(&mut self, id: &PopupId) {
        self.dont_show_position = Some(id.position_key());
    }

    /// Penjaga don't-show hanya lepas saat popup terverifikasi
    /// hilang stabil (engine memanggil observe(None) sesudah
    /// StableGate). Hash berubah saja tidak pernah melepasnya
    /// (audit 1.0.8); fungsi ini dipertahankan untuk pemanggil
    /// lama tapi tidak lagi dipakai engine dari hash.
    pub fn clear_dont_show(&mut self) {
        self.dont_show_position = None;
    }

    pub fn has_current(&self) -> bool {
        self.current.is_some() || self.dont_show_position.is_some()
    }

    fn same_position(&self, id: &PopupId) -> bool {
        self.current
            .as_ref()
            .map(|c| c.position_key() == id.position_key())
            .unwrap_or(false)
    }

    /// Bukti `id` adalah popup baru di posisi yang sama dengan
    /// popup yang terakhir ditutup.
    fn is_new_popup(&self, id: &PopupId, now_ms: u64) -> bool {
        if self.closes == 0 {
            return false;
        }
        if self.absent_since_close {
            return true;
        }
        if self.last_close_hash == Some(id.banner_hash) {
            return false;
        }
        let stable = self.last_obs_hash == Some(id.banner_hash) && self.obs_streak >= 2;
        let settled = self.last_close_ms
            .map(|last| now_ms.saturating_sub(last) >= QUEUE_SETTLE_MS)
            .unwrap_or(false);
        stable || settled
    }

    /// Hash banner sudah berganti sejak tutup terakhir tapi belum
    /// stabil: tunggu satu poll lagi sebelum menutup, supaya popup
    /// antrean berikutnya dikenali sebagai popup baru.
    pub fn settle_pending(&self, id: &PopupId, now_ms: u64) -> bool {
        self.same_position(id)
            && self.closes > 0
            && self.last_close_hash != Some(id.banner_hash)
            && !self.is_new_popup(id, now_ms)
    }

    /// Jeda minimum sejak tutup terakhir sebelum X/OK boleh ditekan
    /// lagi. Popup baru: 900 ms. Popup yang sama: 900 ms x jumlah
    /// tutup sebelumnya (HP lambat menjawab X).
    pub fn close_cooldown_ms(&self, id: &PopupId, now_ms: u64) -> u64 {
        if self.same_position(id) && self.closes > 0 && !self.is_new_popup(id, now_ms) {
            CLOSE_COOLDOWN_MS * self.closes as u64
        } else {
            CLOSE_COOLDOWN_MS
        }
    }

    /// Frame tanpa popup (belum tentu stabil). Bukti tutup terakhir
    /// berhasil; penjaga don't-show tetap menunggu hilang stabil.
    pub fn note_absent_frame(&mut self) {
        if self.last_close_ms.is_some() {
            self.absent_since_close = true;
        }
        self.last_obs_hash = None;
        self.obs_streak = 0;
    }

    /// Catat satu tekanan X/OK sungguhan. Err = batas tutup popup
    /// yang sama tercapai, gagal tertutup dengan bukti.
    pub fn note_close(&mut self, id: &PopupId) -> Result<u32, &'static str> {
        self.note_close_at(id, 0)
    }

    pub fn note_close_at(
        &mut self,
        id: &PopupId,
        now_ms: u64,
    ) -> Result<u32, &'static str> {
        if self.total_taps >= MAX_POPUP_TAPS {
            return Err("POPUP_DISMISS_TIMEOUT");
        }
        // Batas tutup dikunci ke posisi (audit 1.0.8). Popup baru
        // di posisi yang sama (lihat is_new_popup) mereset hitungan;
        // animasi popup yang sama tidak.
        if !self.same_position(id) || self.is_new_popup(id, now_ms) {
            self.closes = 0;
        }
        self.current = Some(id.clone());
        if self.closes >= MAX_CLOSE_PER_POPUP {
            return Err("POPUP_CLOSE_FAILED");
        }
        self.closes += 1;
        self.total_taps += 1;
        self.last_close_ms = Some(now_ms);
        self.last_close_hash = Some(id.banner_hash);
        self.absent_since_close = false;
        Ok(self.closes)
    }

    pub fn observe(&mut self, popup: Option<PopupId>) -> PopupDecision {
        match popup {
            None => {
                self.dont_show_position = None;
                self.last_close_ms = None;
                self.last_close_hash = None;
                self.last_obs_hash = None;
                self.obs_streak = 0;
                self.absent_since_close = false;
                if self.current.take().is_some() {
                    self.closes = 0;
                    self.cleared += 1;
                    PopupDecision::Cleared { total_cleared: self.cleared }
                } else {
                    PopupDecision::None
                }
            }
            Some(id) => {
                if self.last_obs_hash == Some(id.banner_hash) {
                    self.obs_streak += 1;
                } else {
                    self.last_obs_hash = Some(id.banner_hash);
                    self.obs_streak = 1;
                }
                let same_position = self
                    .current
                    .as_ref()
                    .map(|c| c.position_key() == id.position_key())
                    .unwrap_or(false);
                if same_position {
                    // Hash berubah tidak mereset apa pun di sini
                    // (audit 1.0.8); reset batas tutup antrean
                    // hanya di note_close_at sesudah jeda settle.
                    self.current = Some(id);
                    PopupDecision::CloseAgain { attempt: self.closes + 1 }
                } else {
                    self.current = Some(id);
                    self.closes = 0;
                    PopupDecision::TickDontShowThenClose
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn dont_show_once_per_popup_then_verified_cleared() {
        let mut t = PopupTracker::new();
        let a = PopupId::new("tutup_popup", 1964, 76, 111);
        let b = PopupId::new("tutup_popup", 1964, 76, 222); // banner berikutnya
        assert_eq!(t.observe(Some(a.clone())), PopupDecision::TickDontShowThenClose);
        t.note_dont_show_clicked(&a);
        assert!(t.dont_show_already_clicked(&b));
        // Hash berubah sesudah centang: bukan popup baru.
        assert_eq!(t.observe(Some(b.clone())), PopupDecision::CloseAgain { attempt: 1 });
        assert_eq!(t.note_close(&b), Ok(1));
        assert_eq!(t.observe(None), PopupDecision::Cleared { total_cleared: 1 });
        // Sesudah terverifikasi hilang, banner berikutnya boleh centang lagi.
        assert!(!t.dont_show_already_clicked(&b));
        assert_eq!(t.observe(Some(b)), PopupDecision::TickDontShowThenClose);
    }

    #[test]
    fn observasi_tidak_menghitung_tutup() {
        // Bug lama: observasi klik don't-show ikut menghitung
        // tutup sampai batas 3 dan run gagal sebelum lobby.
        let mut t = PopupTracker::new();
        let a = PopupId::new("tutup_popup", 1964, 76, 111);
        for _ in 0..10 {
            t.observe(Some(a.clone()));
        }
        assert_eq!(t.note_close(&a), Ok(1));
        assert_eq!(t.note_close(&a), Ok(2));
        assert_eq!(t.note_close(&a), Ok(3));
        assert_eq!(t.note_close(&a), Err("POPUP_CLOSE_FAILED"));
    }
    #[test]
    fn antrean_cepat_banner_stabil_reset_batas_tutup() {
        // Log HP 2026-12-20: popup berikutnya muncul 1 dtk sesudah
        // X (< 1500 ms). Banner baru yang stabil 2 observasi adalah
        // popup baru, bukan popup yang sama.
        let mut t = PopupTracker::new();
        let mut now = 0u64;
        for i in 0..10u64 {
            let id = PopupId::new("tutup_popup", 1964, 76, 100 + i);
            t.observe(Some(id.clone()));
            if i > 0 {
                assert!(t.settle_pending(&id, now), "banner {i} belum stabil");
                now += 120;
                t.observe(Some(id.clone()));
                assert!(!t.settle_pending(&id, now));
            }
            assert_eq!(t.close_cooldown_ms(&id, now), CLOSE_COOLDOWN_MS);
            assert_eq!(t.note_close_at(&id, now), Ok(1), "banner {i}");
            now += 1_000;
        }
    }

    #[test]
    fn layar_bersih_sesaat_berarti_popup_baru() {
        let mut t = PopupTracker::new();
        let a = PopupId::new("tutup_popup", 1964, 76, 111);
        for i in 0..6u64 {
            t.observe(Some(a.clone()));
            assert_eq!(t.note_close_at(&a, i * 1_000), Ok(1));
            t.note_absent_frame();
        }
        // Guard don't-show tidak lepas oleh frame kosong sesaat.
        t.note_dont_show_clicked(&a);
        t.note_absent_frame();
        assert!(t.dont_show_already_clicked(&a));
    }

    #[test]
    fn popup_beku_jeda_bertambah_lalu_gagal() {
        let mut t = PopupTracker::new();
        let a = PopupId::new("tutup_popup", 1964, 76, 111);
        t.observe(Some(a.clone()));
        assert_eq!(t.close_cooldown_ms(&a, 0), CLOSE_COOLDOWN_MS);
        assert_eq!(t.note_close_at(&a, 0), Ok(1));
        t.observe(Some(a.clone()));
        assert_eq!(t.close_cooldown_ms(&a, 900), 900);
        assert_eq!(t.note_close_at(&a, 900), Ok(2));
        t.observe(Some(a.clone()));
        assert_eq!(t.close_cooldown_ms(&a, 2_700), 1_800);
        assert_eq!(t.note_close_at(&a, 2_700), Ok(3));
        t.observe(Some(a.clone()));
        assert_eq!(t.close_cooldown_ms(&a, 5_400), 2_700);
        assert_eq!(t.note_close_at(&a, 5_400), Err("POPUP_CLOSE_FAILED"));
    }

    #[test]
    fn hash_berubah_tidak_melepas_guard_dan_batas_tutup() {
        // Audit 1.0.8: hash berubah (animasi/antrean tanpa jeda
        // hilang stabil) tidak melepas don't-show dan tidak
        // mereset batas tutup posisi yang sama.
        let mut t = PopupTracker::new();
        let a = PopupId::new("tutup_popup", 1964, 76, 111);
        t.observe(Some(a.clone()));
        t.note_dont_show_clicked(&a);
        assert_eq!(t.note_close_at(&a, 1_000), Ok(1));
        for (i, hash) in [222u64, 333, 444].iter().enumerate() {
            let b = PopupId::new("tutup_popup", 1964, 76, *hash);
            assert!(t.dont_show_already_clicked(&b),
                "hash {hash} tidak boleh melepas guard");
            t.observe(Some(b.clone()));
            let now = 1_200 + i as u64 * 200;
            if i < 2 {
                assert_eq!(t.note_close_at(&b, now), Ok(2 + i as u32));
            } else {
                assert_eq!(t.note_close_at(&b, now),
                    Err("POPUP_CLOSE_FAILED"));
            }
        }
        // Antrean sungguhan: hash beda sesudah jeda >=1500 ms
        // sejak tutup terakhir mereset batas tutup, tapi guard
        // don't-show tetap terkunci sampai hilang stabil.
        let mut t = PopupTracker::new();
        t.observe(Some(a.clone()));
        t.note_dont_show_clicked(&a);
        assert_eq!(t.note_close_at(&a, 1_000), Ok(1));
        let b = PopupId::new("tutup_popup", 1964, 76, 999);
        t.observe(Some(b.clone()));
        assert_eq!(t.note_close_at(&b, 3_000), Ok(1));
        assert!(t.dont_show_already_clicked(&b));
        // Hilang stabil (engine StableGate) baru melepas guard.
        assert!(matches!(t.observe(None), PopupDecision::Cleared { .. }));
        assert!(!t.dont_show_already_clicked(&b));
    }
}
