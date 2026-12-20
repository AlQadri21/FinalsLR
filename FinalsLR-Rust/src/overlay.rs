//! State overlay: keputusan tampil/sembunyi dan isi status hidup di core,
//! shell Android hanya menggambar. Aturan dari aplikasi lama yang dijaga:
//! status mode terbaca 2 detik, Stop selalu tersedia saat bot jalan,
//! overlay bisa disembunyikan tanpa mematikan aplikasi, anti-kedip
//! (render hanya bila kunci render berubah), dan overlay ditahan
//! sembunyi sepanjang sesi Terms (session hold), bukan kedip per tap.

use crate::gate::Feature;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum OverlayPhase {
    Idle,
    Running,
    Stopped,
    Failed,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OverlayState {
    mode: Option<Feature>,
    phase: OverlayPhase,
    stage: String,
    detail: String,
    user_visible: bool,
    terms_holds: u32,
    stop_enabled: bool,
    last_render_key: Option<String>,
}

impl Default for OverlayState {
    fn default() -> Self {
        Self {
            mode: None,
            phase: OverlayPhase::Idle,
            stage: "Siap".into(),
            detail: "Bot belum jalan".into(),
            user_visible: true,
            terms_holds: 0,
            stop_enabled: true,
            last_render_key: None,
        }
    }
}

/// Hasil keputusan render untuk shell. `changed == false` berarti shell
/// tidak boleh menyentuh view sama sekali (anti-kedip).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct OverlayRender {
    pub visible: bool,
    pub title: String,
    pub detail: String,
    pub stop_enabled: bool,
    pub changed: bool,
    pub render_key: String,
}

impl OverlayState {
    pub fn new() -> Self {
        Self::default()
    }

    pub fn start(&mut self, mode: Feature, stage: &str) {
        self.mode = Some(mode);
        self.phase = OverlayPhase::Running;
        self.stage = stage.trim().to_string();
        self.detail = "Bot berjalan".into();
        self.stop_enabled = true;
    }

    /// Swap profil tidak boleh dihentikan di tengah: profil bisa
    /// setengah terpasang. Selama fase itu Stop dimatikan dengan alasan
    /// yang terbaca, bukan tombol yang diam-diam tidak bekerja.
    pub fn set_stop_enabled(&mut self, enabled: bool) {
        self.stop_enabled = enabled;
    }

    pub fn set_stage(&mut self, stage: &str, detail: &str) {
        if self.phase == OverlayPhase::Running {
            self.stage = stage.trim().to_string();
            self.detail = detail.trim().to_string();
        }
    }

    /// Stop benar-benar mengakhiri aktivitas: fase keluar dari Running
    /// dan kegagalan tidak terhapus jadi "Selesai". Tombol Stop tetap
    /// bisa dipencet sesudahnya (idempotent): tes HP 2026-12-15
    /// membuktikan tombol yang terlihat tapi mati membingungkan James,
    /// sedangkan Stop notifikasi yang selalu hidup terasa bekerja.
    /// Satu-satunya pengecualian adalah swap profil berjalan.
    pub fn stop(&mut self, failed: bool, detail: &str) {
        self.stop_enabled = true;
        self.phase = if failed {
            OverlayPhase::Failed
        } else {
            OverlayPhase::Stopped
        };
        self.stage = if failed { "Gagal".into() } else { "Berhenti".into() };
        self.detail = detail.trim().to_string();
    }

    pub fn is_running(&self) -> bool {
        self.phase == OverlayPhase::Running
    }

    /// Sembunyi/muncul pilihan James. Tidak mematikan bot/aplikasi.
    pub fn set_user_visible(&mut self, visible: bool) {
        self.user_visible = visible;
    }

    pub fn user_visible(&self) -> bool {
        self.user_visible
    }

    /// Tahan overlay sembunyi selama Terms. Hold bertumpuk aman:
    /// overlay baru muncul lagi sesudah hold terakhir dilepas.
    pub fn acquire_terms_hold(&mut self) {
        self.terms_holds = self.terms_holds.saturating_add(1);
    }

    pub fn release_terms_hold(&mut self) {
        self.terms_holds = self.terms_holds.saturating_sub(1);
    }

    pub fn terms_hold_active(&self) -> bool {
        self.terms_holds > 0
    }

    pub fn is_visible(&self) -> bool {
        self.user_visible && !self.terms_hold_active()
    }

    fn title(&self) -> String {
        match (self.mode, self.phase) {
            (Some(mode), OverlayPhase::Running) => {
                format!("{} | {}", mode.label(), self.stage)
            }
            (Some(mode), OverlayPhase::Failed) => format!("{} | Gagal", mode.label()),
            (Some(mode), OverlayPhase::Stopped) => format!("{} | Berhenti", mode.label()),
            _ => "FinalsLR | Siap".into(),
        }
    }

    /// Keputusan render berikutnya. Panggilan berulang dengan state sama
    /// menghasilkan `changed == false` supaya shell tidak menggambar ulang.
    /// Lihat render berikutnya tanpa menandai sudah digambar. UI shell
    /// memakai ini; hanya overlay yang boleh mengonsumsi perubahan,
    /// kalau tidak anti-kedip justru menelan update overlay.
    pub fn render_peek(&self) -> OverlayRender {
        let visible = self.is_visible();
        let title = self.title();
        // Stop selalu bisa dipencet kecuali swap berjalan. Dulu Stop
        // ikut mati saat fase bukan Running dan flag swap tidak pernah
        // dihidupkan lagi, jadi sesudah swap tombolnya mati total.
        let stop_enabled = self.stop_enabled;
        let render_key = format!("{visible}|{title}|{}|{stop_enabled}", self.detail);
        let changed = self.last_render_key.as_deref() != Some(render_key.as_str());
        OverlayRender {
            visible,
            title,
            detail: self.detail.clone(),
            stop_enabled,
            changed,
            render_key,
        }
    }

    pub fn render(&mut self) -> OverlayRender {
        let render = self.render_peek();
        if render.changed {
            self.last_render_key = Some(render.render_key.clone());
        }
        render
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn mode_status_and_stop() {
        let mut overlay = OverlayState::new();
        overlay.start(Feature::New, "Login");
        let render = overlay.render();
        assert!(render.visible);
        assert_eq!(render.title, "NEW | Login");
        assert!(render.stop_enabled);
        overlay.stop(false, "Dihentikan James");
        let render = overlay.render();
        assert_eq!(render.title, "NEW | Berhenti");
        // Stop tetap bisa dipencet sesudah berhenti, sama seperti
        // Stop notifikasi yang terbukti bekerja di HP James.
        assert!(render.stop_enabled);
    }

    #[test]
    fn stop_pressable_idle_and_after_swap() {
        // Urutan tes HP James: overlay tampil sebelum bot jalan, lalu
        // swap profil (Stop dimatikan), swap selesai, Stop overlay
        // harus hidup lagi tanpa menunggu run berikutnya.
        let mut overlay = OverlayState::new();
        assert!(overlay.render().stop_enabled, "idle: Stop bisa dipencet");
        overlay.start(Feature::New, "Swap profil");
        overlay.set_stop_enabled(false);
        assert!(!overlay.render().stop_enabled, "swap: Stop ditahan");
        overlay.stop(false, "Akun aktif sekarang: Cony");
        let render = overlay.render();
        assert_eq!(render.title, "NEW | Berhenti");
        assert!(render.stop_enabled, "sesudah swap Stop hidup lagi");
        // Run berikutnya juga selalu mulai dengan Stop hidup.
        overlay.start(Feature::New, "Login");
        assert!(overlay.render().stop_enabled);
    }

    #[test]
    fn anti_flicker_render_only_on_change() {
        let mut overlay = OverlayState::new();
        overlay.start(Feature::Reroll, "Gacha");
        assert!(overlay.render().changed);
        // Polling berulang dengan state sama tidak menggambar ulang.
        assert!(!overlay.render().changed);
        assert!(!overlay.render().changed);
        overlay.set_stage("TEAM", "Memeriksa target");
        assert!(overlay.render().changed);
        assert!(!overlay.render().changed);
    }

    #[test]
    fn peek_does_not_consume_change() {
        let mut overlay = OverlayState::new();
        overlay.start(Feature::New, "Login");
        assert!(overlay.render_peek().changed);
        assert!(overlay.render_peek().changed, "peek tidak mengonsumsi");
        assert!(overlay.render().changed);
        assert!(!overlay.render().changed);
    }

    #[test]
    fn terms_hold_hides_until_last_release() {
        let mut overlay = OverlayState::new();
        overlay.start(Feature::New, "Terms");
        overlay.acquire_terms_hold();
        overlay.acquire_terms_hold();
        assert!(!overlay.render().visible);
        overlay.release_terms_hold();
        assert!(!overlay.is_visible(), "hold kedua masih menahan");
        overlay.release_terms_hold();
        assert!(overlay.render().visible);
        // Release berlebih tidak membuat hitungan negatif.
        overlay.release_terms_hold();
        assert!(overlay.is_visible());
    }

    #[test]
    fn stop_disabled_during_swap() {
        let mut overlay = OverlayState::new();
        overlay.start(Feature::New, "Swap profil");
        overlay.set_stop_enabled(false);
        assert!(!overlay.render().stop_enabled);
        assert!(overlay.is_running());
    }

    #[test]
    fn user_hide_does_not_stop_bot_and_failure_stays_visible() {
        let mut overlay = OverlayState::new();
        overlay.start(Feature::New, "Gift Box");
        overlay.set_user_visible(false);
        assert!(!overlay.render().visible);
        assert!(overlay.is_running(), "sembunyi bukan berhenti");
        overlay.set_user_visible(true);
        overlay.stop(true, "1 akun gagal: Cony-3");
        let render = overlay.render();
        assert_eq!(render.title, "NEW | Gagal");
        assert!(render.detail.contains("Cony-3"));
    }
}
