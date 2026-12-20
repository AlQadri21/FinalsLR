//! Aturan cut UI master pack James (2026-12-20): pencatatan reward
//! popup, guard FREE iklan, verifikasi COST gacha, error popup,
//! dan vonis Gift Box dari penghitung. Murni keputusan, teruji host.
//! Keputusan banner/pola pull/batas scroll tetap milik James.

use crate::Point;

/// Record reward popup: judul sumber + isi mentah. Total TIDAK
/// pernah dihitung; pengumuman dan penerimaan reward yang sama
/// dicatat dua-duanya, yang belakangan ditandai kemungkinan
/// duplikat (contoh pack: Surprise "Tomura x1 + Ticket x20" lalu
/// Received "Tomura(+1) Ticket(+20)").
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PopupRewardRecord {
    pub source_title: String,
    pub raw_text: String,
    pub possible_duplicate_of: Option<usize>,
}

#[derive(Debug, Default)]
pub struct PopupRewardLog {
    records: Vec<PopupRewardRecord>,
}

fn normalize_reward(text: &str) -> String {
    // Kunci dedup: huruf+angka saja, "x1"/"(+1)" jadi sama.
    text.to_lowercase()
        .chars()
        .filter(|c| c.is_alphanumeric())
        .collect::<String>()
        .replace("x", "")
}

impl PopupRewardLog {
    pub fn new() -> Self {
        Self::default()
    }
    pub fn records(&self) -> &[PopupRewardRecord] {
        &self.records
    }
    /// Catat satu reward. Mengembalikan indeks record; duplikat
    /// ditandai, tidak digabung dan tidak dijumlah.
    pub fn record(&mut self, source_title: &str, raw_text: &str) -> usize {
        let key = normalize_reward(raw_text);
        let dup = if key.is_empty() {
            None
        } else {
            self.records
                .iter()
                .position(|r| normalize_reward(&r.raw_text) == key)
        };
        self.records.push(PopupRewardRecord {
            source_title: source_title.to_string(),
            raw_text: raw_text.to_string(),
            possible_duplicate_of: dup,
        });
        self.records.len() - 1
    }
}

/// Guard FREE iklan: titik tap di dalam bbox tombol FREE yang
/// diperlebar tidak boleh dikeluarkan. ITEM_FREE Stage 1 REROLL
/// bukan iklan dan di-whitelist pemanggilnya secara eksplisit.
pub fn point_in_free_ads(point: Point, free_center: Point, half_w: u32, half_h: u32) -> bool {
    point.x.abs_diff(free_center.x) <= half_w + 24
        && point.y.abs_diff(free_center.y) <= half_h + 24
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GachaCurrency {
    Ruby,
    BlueTicket,
    EventTicket,
    Unknown,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum CostVerdict {
    /// Mata uang + angka cocok rencana: OK sekali.
    Confirm,
    /// Mata uang/angka tidak cocok: CANCEL, catat anomali.
    CancelMismatch,
    /// Bukti belum terbaca: jangan OK, jangan tebak.
    Unverified,
}

/// Verifikasi dialog COST sebelum pull dikonfirmasi. Rencana
/// tiket tidak boleh dibayar ruby dan sebaliknya; tiket event
/// dan tiket biru jangan tertukar.
pub fn verify_cost(
    planned: GachaCurrency,
    planned_amount: u32,
    seen: GachaCurrency,
    seen_amount: Option<u32>,
) -> CostVerdict {
    if seen == GachaCurrency::Unknown || seen_amount.is_none() {
        return CostVerdict::Unverified;
    }
    if seen == planned && seen_amount == Some(planned_amount) {
        CostVerdict::Confirm
    } else {
        CostVerdict::CancelMismatch
    }
}

/// Amount owned tiket event: 0/kurang/tidak terbaca = berhenti,
/// tidak pindah mata uang sendiri.
pub fn event_pull_allowed(amount_owned: Option<u32>, cost: u32) -> bool {
    matches!(amount_owned, Some(a) if a >= cost && cost > 0)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ErrorKind {
    Network,
    Unknown,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ErrorAction {
    /// Screenshot + catat dulu sebelum tap apa pun.
    Capture,
    /// RETRY jaringan, tunggu backoff ini dulu.
    RetryAfterMs(u64),
    /// Bukan jaringan / RETRY habis: berhenti needs-review,
    /// jangan tap X lalu lanjut seolah tidak terjadi apa-apa.
    NeedsReview,
}

pub const ERROR_RETRY_BACKOFF_MS: [u64; 3] = [5_000, 15_000, 30_000];

/// Kebijakan error popup: RETRY hanya jaringan, maks 3 backoff
/// naik. Sesudah RETRY, pemanggil wajib verifikasi keadaan fase
/// sebelum tap claim/pull berikutnya (operasi bisa sudah
/// diproses server sebelum koneksi putus).
pub fn error_action(kind: ErrorKind, retries_done: u32, captured: bool) -> ErrorAction {
    if !captured {
        return ErrorAction::Capture;
    }
    match kind {
        ErrorKind::Network if (retries_done as usize) < ERROR_RETRY_BACKOFF_MS.len() => {
            ErrorAction::RetryAfterMs(ERROR_RETRY_BACKOFF_MS[retries_done as usize])
        }
        _ => ErrorAction::NeedsReview,
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GiftCounterVerdict {
    /// 0/200 terbukti: kosong = sudah claim, tutup sekali.
    EmptyProven,
    /// Isi >0 tapi tidak ada ACCEPT terbukti: BUKAN kosong,
    /// sisa claim manual / needs-review.
    LeftoverNotEmpty,
    /// Penghitung tidak terbaca: perilaku lama dipertahankan.
    Unreadable,
}

pub fn gift_counter_verdict(counter: Option<u32>, accept_proven: bool) -> GiftCounterVerdict {
    match counter {
        Some(0) => GiftCounterVerdict::EmptyProven,
        Some(_) if !accept_proven => GiftCounterVerdict::LeftoverNotEmpty,
        Some(_) => GiftCounterVerdict::Unreadable,
        None => GiftCounterVerdict::Unreadable,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reward_duplikat_ditandai_tidak_dijumlah() {
        let mut log = PopupRewardLog::new();
        log.record("Surprise Login Bonuses", "Tomura x1 Gacha Ticket x20");
        let second = log.record("Received rewards", "Tomura(+1) Gacha Ticket(+20)");
        assert_eq!(log.records().len(), 2);
        assert_eq!(log.records()[second].possible_duplicate_of, Some(0));
        let third = log.record("Maintenance Completion", "Gacha Ticket x5");
        assert_eq!(log.records()[third].possible_duplicate_of, None);
    }

    #[test]
    fn free_ads_guard_menahan_tap_di_bbox() {
        let free = Point::new(1713, 334);
        assert!(point_in_free_ads(Point::new(1713, 334), free, 112, 46));
        assert!(point_in_free_ads(Point::new(1600, 380), free, 112, 46));
        assert!(!point_in_free_ads(Point::new(1210, 814), free, 112, 46));
    }

    #[test]
    fn cost_mata_uang_salah_cancel() {
        assert_eq!(
            verify_cost(GachaCurrency::BlueTicket, 5, GachaCurrency::BlueTicket, Some(5)),
            CostVerdict::Confirm);
        assert_eq!(
            verify_cost(GachaCurrency::BlueTicket, 5, GachaCurrency::Ruby, Some(50)),
            CostVerdict::CancelMismatch);
        assert_eq!(
            verify_cost(GachaCurrency::EventTicket, 1, GachaCurrency::BlueTicket, Some(1)),
            CostVerdict::CancelMismatch);
        assert_eq!(
            verify_cost(GachaCurrency::EventTicket, 10, GachaCurrency::EventTicket, Some(10)),
            CostVerdict::Confirm);
        assert_eq!(
            verify_cost(GachaCurrency::BlueTicket, 5, GachaCurrency::Unknown, None),
            CostVerdict::Unverified);
        assert!(!event_pull_allowed(Some(0), 1));
        assert!(!event_pull_allowed(None, 1));
        assert!(event_pull_allowed(Some(5), 1));
    }

    #[test]
    fn error_retry_hanya_jaringan_maks_tiga() {
        assert_eq!(error_action(ErrorKind::Network, 0, false), ErrorAction::Capture);
        assert_eq!(error_action(ErrorKind::Network, 0, true), ErrorAction::RetryAfterMs(5_000));
        assert_eq!(error_action(ErrorKind::Network, 2, true), ErrorAction::RetryAfterMs(30_000));
        assert_eq!(error_action(ErrorKind::Network, 3, true), ErrorAction::NeedsReview);
        assert_eq!(error_action(ErrorKind::Unknown, 0, true), ErrorAction::NeedsReview);
    }

    #[test]
    fn gift_counter_satu_bukan_kosong() {
        assert_eq!(gift_counter_verdict(Some(0), false), GiftCounterVerdict::EmptyProven);
        assert_eq!(gift_counter_verdict(Some(1), false), GiftCounterVerdict::LeftoverNotEmpty);
        assert_eq!(gift_counter_verdict(None, false), GiftCounterVerdict::Unreadable);
    }
}
