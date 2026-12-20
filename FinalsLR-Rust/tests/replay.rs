//! Replay skenario terbukti dari aplikasi lama, ujung ke ujung di core.

use finalslr_core::config::{NewConfig, RerollConfig};
use finalslr_core::gate::{Feature, RunGate, StartSource};
use finalslr_core::new_bot::{NewAction, NewEvent, NewRun, NewStage};
use finalslr_core::popup::{PopupDecision, PopupId, PopupTracker};
use finalslr_core::profile::scan_profile_filenames;
use finalslr_core::reroll::{judge, RerollAction, RerollRun, Verdict};
use finalslr_core::rewards::{GiftBoxOutcome, TicketStatus};
use finalslr_core::terms::{TermsAction, TermsSession};
use finalslr_core::Point;

#[test]
fn replay_new_account_terms_popup_7d_giftbox_empty() {
    // Folder profil: .xml bernama bebas terbaca.
    let accounts = scan_profile_filenames(&["Cony-3.xml", "James-1.xml"], None).unwrap();
    assert_eq!(accounts.len(), 2);

    let mut gate = RunGate::new();
    assert_eq!(gate.try_start(StartSource::Schedule), Ok(Feature::New));

    // Terms: overlay hilang, centang sekali, Agree, overlay muncul lagi.
    let mut terms = TermsSession::new();
    let agree = Some(Point::new(415, 1189));
    let boxes = |s: &[bool]| -> Vec<(Point, bool)> {
        s.iter().enumerate().map(|(i, c)| (Point::new(1002, 414 + i as u32 * 300), *c)).collect()
    };
    assert_eq!(terms.poll(&boxes(&[false, false]), agree), TermsAction::HideOverlay);
    terms.poll(&boxes(&[false, false]), agree);
    terms.poll(&boxes(&[true, false]), agree);
    assert!(matches!(terms.poll(&boxes(&[true, true]), agree), TermsAction::TapAgree { .. }));
    assert_eq!(terms.terms_gone(), TermsAction::ShowOverlay);

    // Popup banner berurutan, don't-show sekali per banner.
    let mut popup = PopupTracker::new();
    for hash in [1u64, 2, 3] {
        let id = PopupId::new("tutup_popup", 1964, 76, hash);
        assert_eq!(popup.observe(Some(id)), PopupDecision::TickDontShowThenClose);
        assert!(matches!(popup.observe(None), PopupDecision::Cleared { .. }));
    }

    // NEW: lobby -> 7D -> tiket sudah claim -> Gift Box kosong = selesai.
    let mut run = NewRun::new(NewConfig {
        checked_accounts: vec!["Cony-3".into()],
        ..Default::default()
    });
    run.on_event(NewEvent::GuestLoginDone);
    run.on_event(NewEvent::PopupsCleared);
    assert_eq!(run.on_event(NewEvent::LobbyVerified), NewAction::Work(NewStage::SevenDay));
    run.on_event(NewEvent::SevenDayOpened);
    run.on_event(NewEvent::Ticket(TicketStatus::AlreadyClaimed));
    assert_eq!(
        run.on_event(NewEvent::GiftBox(GiftBoxOutcome::EmptyAlreadyClaimed)),
        NewAction::AccountDone { gift_box: GiftBoxOutcome::EmptyAlreadyClaimed }
    );
    gate.stop(Feature::New);
}

#[test]
fn replay_reroll_target_and_needs_review() {
    let mut run = RerollRun::new(RerollConfig::default()).unwrap();
    let targets = RerollConfig::default().targets;
    // Target di kandidat bukan pertama tetap ketemu -> backup.
    let verdict = judge(&["Cony".into(), "Shoto".into()], &targets);
    assert_eq!(verdict, Verdict::Pass("shoto".into()));
    assert_eq!(run.on_verdict(verdict),
        RerollAction::Backup { target: "shoto".into() });
    // OCR kosong -> needs-review, tidak reset.
    assert_eq!(run.on_verdict(judge(&[], &targets)),
        RerollAction::ArchiveNeedsReview);
}
