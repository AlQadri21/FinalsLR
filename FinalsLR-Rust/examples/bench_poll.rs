//! Benchmark host: biaya matching per poll pada frame 2340x1080 asli.
//! Pakai: cargo run --release --example bench_poll -- /tmp/lobby.rgb
use finalslr_core::new_engine::NewEngine;
use finalslr_core::config::NewConfig;
use finalslr_core::reroll_engine::RerollPhase;
use finalslr_core::reroll_observe::RerollObserver;
use finalslr_core::templates::*;
use finalslr_core::vision::RgbFrame;
use std::time::Instant;

fn bench(label: &str, iters: u32, mut f: impl FnMut()) {
    f();
    let start = Instant::now();
    for _ in 0..iters { f(); }
    println!("{label:<42} {:>8.2} ms/poll", start.elapsed().as_secs_f64() * 1000.0 / iters as f64);
}

fn main() {
    let path = std::env::args().nth(1).expect("path .rgb 2340x1080");
    let rgb = std::fs::read(&path).expect("baca frame");
    let frame = RgbFrame::new(2340, 1080, rgb.clone()).expect("frame 2340x1080");
    println!("frame {path}");
    bench("RgbFrame::new (gray 2,5jt px)", 50, || {
        std::hint::black_box(RgbFrame::new(2340, 1080, rgb.clone()));
    });
    for spec in [POPUP_OK, TUTUP_POPUP, HOME_GIFTBOX, HOME_7D, HOME_GACHA,
                 TAP_TO_START, LOGIN_GUEST, CHK_DONT_SHOW, GIFTBOX_ACCEPT_ALL,
                 NEW_PLAYERS_GLOW, COMEBACK_GET_YELLOW, LOADING_LINE_GAME,
                 TUTORIAL_ARROW, STAGE_SATU, HOME_SHOP] {
        bench(&format!("find {}", spec.slug), 20, || {
            std::hint::black_box(spec.find(&frame));
        });
        if let Some(m) = spec.find(&frame) {
            println!("    skor {:.3} pusat ({},{}) ROI {}x{} tpl {}x{}",
                m.score, m.center_x, m.center_y, spec.roi.w, spec.roi.h, spec.width, spec.height);
        }
    }
    // Poll NEW utuh dari lobby (engine baru tiap iterasi: fase Popup).
    bench("NewEngine::poll lobby (2 poll)", 20, || {
        let mut e = NewEngine::new(NewConfig {
            checked_accounts: vec!["Bench".into()], ..Default::default() });
        std::hint::black_box(e.poll(0, &frame));
        std::hint::black_box(e.poll(400, &frame));
    });
    for phase in [RerollPhase::GuestLogin, RerollPhase::TutorialSkip,
                  RerollPhase::StageOne, RerollPhase::Lobby,
                  RerollPhase::SevenDay, RerollPhase::GiftBox,
                  RerollPhase::GachaBanner, RerollPhase::Gacha] {
        bench(&format!("RerollObserver::observe {phase:?}"), 20, || {
            let mut o = RerollObserver::new(true);
            std::hint::black_box(o.observe(phase, &frame, 10_000));
        });
    }
}
