//! 7D dan Gift Box. Perilaku terbukti dipertahankan persis:
//! 7D dibuka dulu, tiket di-claim bila bisa; Gift Box kosong = sudah
//! di-claim = selesai sekali jalan; sisa isi sesudah claim = claim manual,
//! bot lanjut, tidak keluar-masuk.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SevenDayPanel {
    NewPlayers,
    ComebackPlayers,
    Unknown,
}

pub fn classify_panel(ocr_text: Option<&str>) -> SevenDayPanel {
    let Some(text) = ocr_text else { return SevenDayPanel::Unknown };
    let t = text.to_uppercase();
    if t.contains("COMEBACK") || t.contains("LOGIN STREAK") {
        SevenDayPanel::ComebackPlayers
    } else if t.contains("NEW PLAYERS") || t.contains("ATTENDANCE") {
        SevenDayPanel::NewPlayers
    } else {
        SevenDayPanel::Unknown
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum TicketStatus {
    Claimable,
    AlreadyClaimed,
    NotYetClaimable,
    Unreadable,
}

#[derive(Clone, Copy, Debug, Default)]
pub struct TicketEvidence {
    /// Slot attendance biru menyala (NEW) terdeteksi warna.
    pub attendance_glow: bool,
    /// GET kuning misi selesai (COMEBACK) terdeteksi template.
    pub comeback_get_yellow: bool,
    /// Popup rewards obtained terlihat.
    pub rewards_popup: bool,
    /// OCR menyebut terkunci/besok.
    pub ocr_locked: bool,
    /// OCR menyebut claimed/sudah diambil.
    pub ocr_claimed: bool,
    /// Panel terbukti terbuka tapi tidak ada yang bisa di-claim (2 poll).
    pub panel_open_no_claimable: bool,
}

pub fn classify_ticket(ev: &TicketEvidence) -> TicketStatus {
    if ev.attendance_glow || ev.comeback_get_yellow {
        TicketStatus::Claimable
    } else if ev.rewards_popup || ev.ocr_claimed || ev.panel_open_no_claimable {
        TicketStatus::AlreadyClaimed
    } else if ev.ocr_locked {
        TicketStatus::NotYetClaimable
    } else {
        TicketStatus::Unreadable
    }
}

/// Gift Box hanya boleh dibuka sesudah status 7D terverifikasi,
/// kecuali claim 7D dimatikan James di Setting NEW.
pub fn gift_box_gate_open(claim_7d_enabled: bool, status: Option<TicketStatus>) -> bool {
    if !claim_7d_enabled {
        return true;
    }
    matches!(
        status,
        Some(TicketStatus::AlreadyClaimed) | Some(TicketStatus::NotYetClaimable)
    )
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum GiftBoxOutcome {
    /// Kosong: sudah di-claim. Terminal, selesai, jangan dibuka lagi.
    EmptyAlreadyClaimed,
    /// Accept All + OK terverifikasi, tidak ada sisa.
    ClaimedVerified,
    /// Masih ada sisa sesudah claim terverifikasi: James claim sendiri.
    LeftoverManualClaim,
    /// Belum terminal, masih ada langkah sah berikutnya.
    Pending,
    /// Ambigu: berhenti aman, jangan tandai selesai.
    NeedsReview,
}

#[derive(Clone, Copy, Debug, Default)]
pub struct GiftBoxEvidence {
    pub header_open: bool,
    pub accept_all_visible: bool,
    pub accept_all_grey: bool,
    pub counter_zero: bool,
    pub confirm_dialog: bool,
    pub all_accepted_dialog: bool,
    pub claim_taps_done: bool,
    pub leftover_visible: bool,
}

pub fn classify_gift_box(ev: &GiftBoxEvidence) -> GiftBoxOutcome {
    if !ev.header_open {
        return GiftBoxOutcome::Pending;
    }
    if ev.claim_taps_done && ev.leftover_visible {
        return GiftBoxOutcome::LeftoverManualClaim;
    }
    if ev.all_accepted_dialog {
        return GiftBoxOutcome::ClaimedVerified;
    }
    if ev.counter_zero || ev.accept_all_grey || !ev.accept_all_visible {
        // Header terbuka tapi tidak ada yang bisa di-accept: kosong.
        if ev.confirm_dialog {
            return GiftBoxOutcome::Pending;
        }
        return GiftBoxOutcome::EmptyAlreadyClaimed;
    }
    GiftBoxOutcome::Pending
}

impl GiftBoxOutcome {
    pub fn is_terminal_success(self) -> bool {
        matches!(
            self,
            GiftBoxOutcome::EmptyAlreadyClaimed
                | GiftBoxOutcome::ClaimedVerified
                | GiftBoxOutcome::LeftoverManualClaim
        )
    }
    pub fn log_action(self) -> &'static str {
        match self {
            GiftBoxOutcome::EmptyAlreadyClaimed => "giftbox-kosong-sudah-claim",
            GiftBoxOutcome::ClaimedVerified => "giftbox-selesai",
            GiftBoxOutcome::LeftoverManualClaim => "giftbox-sisa-claim-manual",
            GiftBoxOutcome::Pending => "giftbox-pending",
            GiftBoxOutcome::NeedsReview => "giftbox-perlu-review",
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn seven_day_gate_and_panels() {
        assert_eq!(classify_panel(Some("NEW PLAYERS Attendance Day 5")),
            SevenDayPanel::NewPlayers);
        assert_eq!(classify_panel(Some("COMEBACK PLAYERS Login streak")),
            SevenDayPanel::ComebackPlayers);
        assert!(!gift_box_gate_open(true, Some(TicketStatus::Claimable)));
        assert!(!gift_box_gate_open(true, Some(TicketStatus::Unreadable)));
        assert!(gift_box_gate_open(true, Some(TicketStatus::AlreadyClaimed)));
        assert!(gift_box_gate_open(false, None));
    }

    #[test]
    fn gift_box_empty_and_leftover_are_terminal() {
        let empty = GiftBoxEvidence { header_open: true, ..Default::default() };
        assert_eq!(classify_gift_box(&empty), GiftBoxOutcome::EmptyAlreadyClaimed);
        let leftover = GiftBoxEvidence {
            header_open: true,
            accept_all_visible: true,
            claim_taps_done: true,
            leftover_visible: true,
            ..Default::default()
        };
        let out = classify_gift_box(&leftover);
        assert_eq!(out, GiftBoxOutcome::LeftoverManualClaim);
        assert!(out.is_terminal_success());
    }
}
