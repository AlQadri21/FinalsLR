//! State machine NEW: login -> popup -> lobby -> 7D -> tiket ->
//! gift-box -> claim -> ganti akun. Checklist tidak bisa melompat:
//! tahap hanya selesai dengan bukti, kegagalan berhenti dengan kode.

use crate::config::NewConfig;
use crate::rewards::{gift_box_gate_open, GiftBoxOutcome, TicketStatus};

#[derive(Clone, Copy, Debug, PartialEq, Eq, PartialOrd, Ord)]
pub enum NewStage {
    Login,
    Popup,
    Lobby,
    SevenDay,
    Ticket,
    GiftBox,
    Claim,
    SwitchAccount,
}

impl NewStage {
    pub fn label(self) -> &'static str {
        match self {
            NewStage::Login => "Login",
            NewStage::Popup => "Popup",
            NewStage::Lobby => "Lobby",
            NewStage::SevenDay => "7D",
            NewStage::Ticket => "Tiket",
            NewStage::GiftBox => "Gift Box",
            NewStage::Claim => "Klaim",
            NewStage::SwitchAccount => "Ganti Akun",
        }
    }
    pub const ALL: [NewStage; 8] = [
        NewStage::Login, NewStage::Popup, NewStage::Lobby, NewStage::SevenDay,
        NewStage::Ticket, NewStage::GiftBox, NewStage::Claim, NewStage::SwitchAccount,
    ];
}

#[derive(Clone, Debug, PartialEq)]
pub enum NewEvent {
    GuestLoginDone,
    PopupsCleared,
    LobbyVerified,
    SevenDayOpened,
    Ticket(TicketStatus),
    GiftBox(GiftBoxOutcome),
    Fail(&'static str),
}

#[derive(Clone, Debug, PartialEq)]
pub enum NewAction {
    Work(NewStage),
    AccountDone { gift_box: GiftBoxOutcome },
    Fail(&'static str),
}

#[derive(Debug)]
pub struct NewRun {
    config: NewConfig,
    stage_idx: usize,
    ticket: Option<TicketStatus>,
    seven_day_checks: u32,
}

pub const MAX_SEVEN_DAY_CHECKS: u32 = 3;

impl NewRun {
    pub fn new(config: NewConfig) -> Self {
        Self { config, stage_idx: 0, ticket: None, seven_day_checks: 0 }
    }

    pub fn stage(&self) -> NewStage {
        NewStage::ALL[self.stage_idx.min(NewStage::ALL.len() - 1)]
    }

    pub fn pending(&self) -> Vec<&'static str> {
        NewStage::ALL[self.stage_idx..].iter().map(|s| s.label()).collect()
    }

    fn advance_to(&mut self, stage: NewStage) {
        // Semua stage ada di ALL; tanpa kecocokan tidak ada yang dimajukan.
        let Some(idx) = NewStage::ALL.iter().position(|s| *s == stage) else {
            return;
        };
        if idx > self.stage_idx {
            self.stage_idx = idx;
        }
    }

    pub fn on_event(&mut self, event: NewEvent) -> NewAction {
        match event {
            NewEvent::Fail(code) => NewAction::Fail(code),
            NewEvent::GuestLoginDone => {
                self.advance_to(NewStage::Popup);
                NewAction::Work(self.stage())
            }
            NewEvent::PopupsCleared => {
                self.advance_to(NewStage::Lobby);
                NewAction::Work(self.stage())
            }
            NewEvent::LobbyVerified => {
                // Lobby terbukti: tahap berikutnya 7D dulu, bukan Gift Box.
                self.advance_to(if self.config.claim_7d {
                    NewStage::SevenDay
                } else {
                    NewStage::GiftBox
                });
                NewAction::Work(self.stage())
            }
            NewEvent::SevenDayOpened => {
                self.advance_to(NewStage::Ticket);
                NewAction::Work(self.stage())
            }
            NewEvent::Ticket(status) => {
                self.ticket = Some(status);
                match status {
                    TicketStatus::Claimable => NewAction::Work(NewStage::Ticket),
                    TicketStatus::Unreadable => {
                        self.seven_day_checks += 1;
                        if self.seven_day_checks >= MAX_SEVEN_DAY_CHECKS {
                            NewAction::Fail("SEVEN_DAY_UNVERIFIED")
                        } else {
                            NewAction::Work(NewStage::SevenDay)
                        }
                    }
                    TicketStatus::AlreadyClaimed | TicketStatus::NotYetClaimable => {
                        debug_assert!(gift_box_gate_open(self.config.claim_7d, self.ticket));
                        self.advance_to(NewStage::GiftBox);
                        NewAction::Work(self.stage())
                    }
                }
            }
            NewEvent::GiftBox(outcome) => {
                if !gift_box_gate_open(self.config.claim_7d, self.ticket)
                    && self.config.claim_7d
                {
                    // Gift Box tidak boleh mendahului 7D yang belum terverifikasi.
                    return NewAction::Work(NewStage::SevenDay);
                }
                match outcome {
                    GiftBoxOutcome::Pending => NewAction::Work(NewStage::GiftBox),
                    GiftBoxOutcome::NeedsReview => NewAction::Fail("GIFTBOX_NEEDS_REVIEW"),
                    terminal => {
                        self.advance_to(NewStage::SwitchAccount);
                        NewAction::AccountDone { gift_box: terminal }
                    }
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn replay_full_new_account() {
        let mut run = NewRun::new(NewConfig::default());
        assert_eq!(run.on_event(NewEvent::GuestLoginDone), NewAction::Work(NewStage::Popup));
        assert_eq!(run.on_event(NewEvent::PopupsCleared), NewAction::Work(NewStage::Lobby));
        // Lobby -> 7D dulu, bukan Gift Box.
        assert_eq!(run.on_event(NewEvent::LobbyVerified), NewAction::Work(NewStage::SevenDay));
        run.on_event(NewEvent::SevenDayOpened);
        assert_eq!(run.on_event(NewEvent::Ticket(TicketStatus::Claimable)),
            NewAction::Work(NewStage::Ticket));
        assert_eq!(run.on_event(NewEvent::Ticket(TicketStatus::AlreadyClaimed)),
            NewAction::Work(NewStage::GiftBox));
        assert_eq!(
            run.on_event(NewEvent::GiftBox(GiftBoxOutcome::EmptyAlreadyClaimed)),
            NewAction::AccountDone { gift_box: GiftBoxOutcome::EmptyAlreadyClaimed }
        );
    }

    #[test]
    fn gift_box_cannot_skip_unverified_7d() {
        let mut run = NewRun::new(NewConfig::default());
        run.on_event(NewEvent::GuestLoginDone);
        run.on_event(NewEvent::PopupsCleared);
        run.on_event(NewEvent::LobbyVerified);
        assert_eq!(
            run.on_event(NewEvent::GiftBox(GiftBoxOutcome::ClaimedVerified)),
            NewAction::Work(NewStage::SevenDay)
        );
        // 7D tidak terbaca berulang: berhenti aman, tidak diam-diam lanjut.
        run.on_event(NewEvent::Ticket(TicketStatus::Unreadable));
        run.on_event(NewEvent::Ticket(TicketStatus::Unreadable));
        assert_eq!(run.on_event(NewEvent::Ticket(TicketStatus::Unreadable)),
            NewAction::Fail("SEVEN_DAY_UNVERIFIED"));
    }
}
