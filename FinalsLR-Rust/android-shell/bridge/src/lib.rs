//! Jembatan JNI shell Android ke finalslr-core.
//!
//! Sengaja tanpa crate JNI: fungsi yang diekspor memanggil balik JVM lewat NewStringUTF (indeks 167 di tabel
//! JNINativeInterface, diverifikasi dari jni.h NDK r27d). Shell tidak
//! mengambil keputusan bot; ia menampilkan hasil core apa adanya.

use finalslr_core::config::{NewConfig, RerollConfig};
use finalslr_core::gate::{Feature, RunGate, StartSource};
use finalslr_core::new_bot::{NewAction, NewEvent, NewRun, NewStage};
use finalslr_core::reroll::{judge, RerollAction, RerollRun, Verdict};
use finalslr_core::rewards::{GiftBoxOutcome, TicketStatus};
use std::ffi::{c_char, c_void, CString};

type JNIEnv = *mut c_void;
type JObject = *mut c_void;
type JString = *mut c_void;

/// Indeks NewStringUTF di JNINativeInterface (jni.h NDK r27d).
const NEW_STRING_UTF_INDEX: usize = 167;

unsafe fn to_jstring(env: JNIEnv, text: &str) -> JString {
    let table = *(env as *const *const usize);
    let slot = *table.add(NEW_STRING_UTF_INDEX);
    let new_string_utf: unsafe extern "C" fn(JNIEnv, *const c_char) -> JString =
        std::mem::transmute(slot);
    let c_text = CString::new(text).unwrap_or_default();
    new_string_utf(env, c_text.as_ptr())
}

/// Panic di core tidak boleh menembus batas JNI: profil release memakai
/// panic=unwind, dan panic diubah jadi balasan `ERR:RUST_PANIC:<fungsi>`
/// supaya shell bisa menghentikan akun dengan aman, bukan mati total.
fn jni_guard(env: JNIEnv, name: &str, body: impl FnOnce() -> JString) -> JString {
    guard_text(body, || unsafe { to_jstring(env, &format!("ERR:RUST_PANIC:{name}")) })
}

/// Bentuk pembungkus teks tanpa JNI, agar bisa diuji di host.
pub(crate) fn guard_text<T>(body: impl FnOnce() -> T, on_panic: impl FnOnce() -> T) -> T {
    match std::panic::catch_unwind(std::panic::AssertUnwindSafe(body)) {
        Ok(value) => value,
        Err(_) => on_panic(),
    }
}

/// Uji nyata state machine core, bukan mock: replay NEW utuh dan vonis
/// REROLL memakai API publik finalslr-core yang sama dengan test host.
fn self_test() -> String {
    let mut lines: Vec<String> = Vec::new();
    let mut ok = true;
    let mut check = |name: &str, passed: bool, detail: String, lines: &mut Vec<String>| {
        if !passed {
            ok = false;
        }
        lines.push(format!(
            "{} {}: {}",
            if passed { "LULUS" } else { "GAGAL" },
            name,
            detail
        ));
    };

    // Run gate: jadwal memaksa NEW, REROLL terkunci selama NEW jalan.
    let mut gate = RunGate::new();
    let scheduled = gate.try_start(StartSource::Schedule);
    check(
        "Jadwal memaksa NEW",
        scheduled == Ok(Feature::New),
        format!("hasil {scheduled:?}"),
        &mut lines,
    );
    let locked = gate.try_start(StartSource::Manual(Feature::Reroll));
    check(
        "Satu bot jalan",
        locked.is_err(),
        "REROLL ditolak selama NEW berjalan".into(),
        &mut lines,
    );
    gate.stop(Feature::New);

    // NEW: login, popup, lobby, 7D, tiket sudah claim, Gift Box kosong.
    let mut run = NewRun::new(NewConfig {
        checked_accounts: vec!["Uji".into()],
        ..Default::default()
    });
    run.on_event(NewEvent::GuestLoginDone);
    run.on_event(NewEvent::PopupsCleared);
    let to_seven_day = run.on_event(NewEvent::LobbyVerified);
    check(
        "NEW lobby ke 7D",
        to_seven_day == NewAction::Work(NewStage::SevenDay),
        format!("aksi {to_seven_day:?}"),
        &mut lines,
    );
    run.on_event(NewEvent::SevenDayOpened);
    run.on_event(NewEvent::Ticket(TicketStatus::AlreadyClaimed));
    let done = run.on_event(NewEvent::GiftBox(GiftBoxOutcome::EmptyAlreadyClaimed));
    check(
        "Gift Box kosong selesai",
        done == NewAction::AccountDone {
            gift_box: GiftBoxOutcome::EmptyAlreadyClaimed,
        },
        "akun selesai tanpa keluar-masuk".into(),
        &mut lines,
    );

    // REROLL: target di kandidat kedua ketemu, OCR kosong needs-review.
    let targets = RerollConfig::default().targets;
    let verdict = judge(&["Cony".into(), "Shoto".into()], &targets);
    check(
        "REROLL target ketemu",
        verdict == Verdict::Pass("shoto".into()),
        format!("vonis {verdict:?}"),
        &mut lines,
    );
    match RerollRun::new(RerollConfig::default()) {
        Ok(mut reroll) => {
            let backup = reroll.on_verdict(verdict);
            check(
                "REROLL backup target",
                backup == RerollAction::Backup {
                    target: "shoto".into(),
                },
                format!("aksi {backup:?}"),
                &mut lines,
            );
            let review = reroll.on_verdict(judge(&[], &targets));
            check(
                "OCR kosong needs-review",
                review == RerollAction::ArchiveNeedsReview,
                "tidak di-reset".into(),
                &mut lines,
            );
        }
        Err(error) => check("REROLL mulai", false, error.into(), &mut lines),
    }

    let head = if ok {
        "Core Rust hidup. Semua uji lulus."
    } else {
        "Core Rust hidup, tapi ada uji gagal."
    };
    format!("{head}\n{}", lines.join("\n"))
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeCoreVersion(
    env: JNIEnv,
    _this: JObject,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeCoreVersion", move || -> JString {
        unsafe { to_jstring(env, finalslr_core::CORE_VERSION) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeSelfTest(
    env: JNIEnv,
    _this: JObject,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeSelfTest", move || -> JString {
        unsafe { to_jstring(env, &self_test()) }
    })
}


// --- Tahap overlay + swap: jembatan stateful ke core ---

use finalslr_core::log::{display_summary, readable_line};
use finalslr_core::overlay::OverlayState;
use finalslr_core::profile::{scan_profile_entries, ProfileCandidate};
use finalslr_core::root::RootCommand;
use finalslr_core::swap::{hashes_match, SwapPlan, GAME_PROFILE_PATH, GAME_STAGED_PATH};
use std::sync::{Mutex, OnceLock};

/// Indeks GetStringUTFChars / ReleaseStringUTFChars (jni.h NDK r27d).
const GET_STRING_UTF_CHARS_INDEX: usize = 169;
const RELEASE_STRING_UTF_CHARS_INDEX: usize = 170;

unsafe fn from_jstring(env: JNIEnv, value: JString) -> String {
    if value.is_null() {
        return String::new();
    }
    let table = *(env as *const *const usize);
    let get_slot = *table.add(GET_STRING_UTF_CHARS_INDEX);
    let get_chars: unsafe extern "C" fn(JNIEnv, JString, *mut u8) -> *const c_char =
        std::mem::transmute(get_slot);
    let chars = get_chars(env, value, std::ptr::null_mut());
    if chars.is_null() {
        return String::new();
    }
    let text = std::ffi::CStr::from_ptr(chars).to_string_lossy().into_owned();
    let release_slot = *table.add(RELEASE_STRING_UTF_CHARS_INDEX);
    let release_chars: unsafe extern "C" fn(JNIEnv, JString, *const c_char) =
        std::mem::transmute(release_slot);
    release_chars(env, value, chars);
    text
}

fn overlay() -> &'static Mutex<OverlayState> {
    static OVERLAY: OnceLock<Mutex<OverlayState>> = OnceLock::new();
    OVERLAY.get_or_init(|| Mutex::new(OverlayState::new()))
}

/// Perintah overlay dari shell. Keputusan tampil/sembunyi/anti-kedip
/// tetap di core; shell hanya menggambar hasil render.
/// action: start-new, start-reroll, stage, stop, fail, show, hide,
/// terms-acquire, terms-release, stop-enabled, stop-disabled, render.
/// arg: tahap/detail sesuai action. Balasan render:
/// visible \t title \t detail \t stopEnabled \t changed
fn overlay_command(action: &str, arg: &str) -> String {
    let mut state = overlay().lock().unwrap_or_else(|e| e.into_inner());
    match action {
        "start-new" => state.start(Feature::New, arg),
        "start-reroll" => state.start(Feature::Reroll, arg),
        "stage" => {
            let mut parts = arg.splitn(2, '\t');
            let stage = parts.next().unwrap_or("");
            let detail = parts.next().unwrap_or("Bot berjalan");
            state.set_stage(stage, detail);
        }
        "stop" => state.stop(false, arg),
        "fail" => state.stop(true, arg),
        "show" => state.set_user_visible(true),
        "hide" => state.set_user_visible(false),
        "terms-acquire" => state.acquire_terms_hold(),
        "terms-release" => state.release_terms_hold(),
        "stop-enabled" => state.set_stop_enabled(true),
        "stop-disabled" => state.set_stop_enabled(false),
        _ => {}
    }
    // Hanya render eksplisit dari overlay yang mengonsumsi perubahan;
    // mutasi dan peek dari UI tidak boleh menelan update overlay.
    let render = if action == "render" {
        state.render()
    } else {
        state.render_peek()
    };
    format!(
        "{}\t{}\t{}\t{}\t{}",
        if render.visible { 1 } else { 0 },
        render.title,
        render.detail,
        if render.stop_enabled { 1 } else { 0 },
        if render.changed { 1 } else { 0 }
    )
}

/// Input per baris: folder \t nama berkas. Output per baris:
/// indeks \t nama akun \t nama berkas sumber.
fn scan_profiles(input: &str) -> String {
    let rows: Vec<(&str, &str)> = input
        .lines()
        .filter(|line| !line.trim().is_empty())
        .map(|line| {
            let mut parts = line.splitn(2, '\t');
            (parts.next().unwrap_or(""), parts.next().unwrap_or(""))
        })
        .collect();
    let candidates: Vec<ProfileCandidate<'_>> = rows
        .iter()
        .map(|(folder, filename)| ProfileCandidate {
            folder_name: folder,
            filename,
        })
        .collect();
    scan_profile_entries(&candidates)
        .iter()
        .map(|entry| {
            format!(
                "{}\t{}\t{}",
                entry.entry_index, entry.account_name, entry.source_filename
            )
        })
        .collect::<Vec<_>>()
        .join("\n")
}

/// Rencana swap dari core: backupPath \t stagingPath \t targetPath,
/// atau ERR:<kode> bila nama tidak aman.
fn swap_plan(account: &str, backup_name: &str, staging_name: &str) -> String {
    match SwapPlan::new(account, backup_name, staging_name) {
        Ok(plan) => format!(
            "{}\t{}\t{}",
            plan.backup_path, plan.staging_path, plan.target_path
        ),
        Err(code) => format!("ERR:{code}"),
    }
}

/// String shell root allowlist untuk satu langkah swap.
/// step: check-root, stop-game, verify-stopped, hash-active,
/// backup, hash-backup, stage, hash-staged, commit, restore.
fn swap_command(step: &str, backup_path: &str, staging_path: &str) -> String {
    let command = match step {
        "check-root" => RootCommand::CheckUid,
        "stop-game" => RootCommand::StopGame,
        "verify-stopped" => RootCommand::VerifyGameStopped,
        "hash-active" => RootCommand::HashFile {
            path: GAME_PROFILE_PATH.into(),
        },
        "backup" => RootCommand::BackupActiveProfile {
            backup_path: backup_path.into(),
        },
        "hash-backup" => RootCommand::HashFile {
            path: backup_path.into(),
        },
        "stage" => RootCommand::StageProfileFile {
            source_path: staging_path.into(),
        },
        "hash-staged" => RootCommand::HashFile {
            path: GAME_STAGED_PATH.into(),
        },
        "commit" => RootCommand::CommitStagedProfile,
        "restore" => RootCommand::RestoreProfileBackup {
            backup_path: backup_path.into(),
        },
        _ => return "ERR:SWAP_STEP_TIDAK_DIKENAL".into(),
    };
    match command.to_shell() {
        Ok(script) => script,
        Err(code) => format!("ERR:{code}"),
    }
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeOverlayCommand(
    env: JNIEnv,
    _this: JObject,
    action: JString,
    arg: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeOverlayCommand", move || -> JString {
        let action = unsafe { from_jstring(env, action) };
        let arg = unsafe { from_jstring(env, arg) };
        unsafe { to_jstring(env, &overlay_command(&action, &arg)) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeScanProfiles(
    env: JNIEnv,
    _this: JObject,
    input: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeScanProfiles", move || -> JString {
        let input = unsafe { from_jstring(env, input) };
        unsafe { to_jstring(env, &scan_profiles(&input)) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeSwapPlan(
    env: JNIEnv,
    _this: JObject,
    account: JString,
    backup_name: JString,
    staging_name: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeSwapPlan", move || -> JString {
        let account = unsafe { from_jstring(env, account) };
        let backup_name = unsafe { from_jstring(env, backup_name) };
        let staging_name = unsafe { from_jstring(env, staging_name) };
        unsafe { to_jstring(env, &swap_plan(&account, &backup_name, &staging_name)) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeSwapCommand(
    env: JNIEnv,
    _this: JObject,
    step: JString,
    backup_path: JString,
    staging_path: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeSwapCommand", move || -> JString {
        let step = unsafe { from_jstring(env, step) };
        let backup_path = unsafe { from_jstring(env, backup_path) };
        let staging_path = unsafe { from_jstring(env, staging_path) };
        unsafe { to_jstring(env, &swap_command(&step, &backup_path, &staging_path)) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeHashesMatch(
    env: JNIEnv,
    _this: JObject,
    expected: JString,
    actual: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeHashesMatch", move || -> JString {
        let expected = unsafe { from_jstring(env, expected) };
        let actual = unsafe { from_jstring(env, actual) };
        unsafe {
            to_jstring(
                env,
                if hashes_match(&expected, &actual) { "1" } else { "0" },
            )
        }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeReadableLog(
    env: JNIEnv,
    _this: JObject,
    time: JString,
    feature: JString,
    stage: JString,
    action: JString,
    result: JString,
    evidence: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeReadableLog", move || -> JString {
        let line = readable_line(
            &unsafe { from_jstring(env, time) },
            &unsafe { from_jstring(env, feature) },
            &unsafe { from_jstring(env, stage) },
            &unsafe { from_jstring(env, action) },
            &unsafe { from_jstring(env, result) },
            &unsafe { from_jstring(env, evidence) },
        );
        unsafe { to_jstring(env, &line) }
    })
}

/// Ringkasan tampilan log dari core: 8 baris manusia terakhir,
/// evt disembunyikan. Log penuh tetap di shell untuk diagnosis.
#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeLogSummary(
    env: JNIEnv,
    _this: JObject,
    log_text: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeLogSummary", move || -> JString {
        let log_text = unsafe { from_jstring(env, log_text) };
        unsafe { to_jstring(env, &display_summary(&log_text, 8)) }
    })
}

#[cfg(test)]
mod tests {
    #[test]
    fn self_test_lulus_semua() {
        let result = super::self_test();
        assert!(result.contains("Semua uji lulus"), "{result}");
        assert!(!result.contains("GAGAL"), "{result}");
    }

    #[test]
    fn overlay_scan_swap_bridge() {
        let render = super::overlay_command("start-new", "Login");
        assert!(render.starts_with("1\tNEW | Login"), "{render}");
        let first = super::overlay_command("render", "");
        assert!(first.ends_with("\t1"), "render pertama berubah: {first}");
        let again = super::overlay_command("render", "");
        assert!(again.ends_with("\t0"), "anti-kedip: {again}");
        let held = super::overlay_command("terms-acquire", "");
        assert!(held.starts_with("0\t"), "{held}");
        super::overlay_command("terms-release", "");
        // Stop overlay harus hidup idle, saat jalan, dan sesudah swap
        // mematikan lalu mengakhiri: bug HP 2026-12-15.
        let stopped = super::overlay_command("stop", "Dihentikan James");
        assert!(stopped.contains("\t1\t"), "stopEnabled sesudah stop: {stopped}");
        super::overlay_command("start-new", "Swap profil");
        let held = super::overlay_command("stop-disabled", "");
        assert!(held.contains("\t0\t"), "swap menahan Stop: {held}");
        let after_swap = super::overlay_command("stop", "Swap selesai");
        assert!(after_swap.contains("\t1\t"), "Stop hidup lagi: {after_swap}");

        let scan = super::scan_profiles("FolderA\tcony.xml\nFolderB\tcatatan.txt\nFolderB\tizuku.XML");
        assert!(scan.contains("0\tcony\tcony.xml"), "{scan}");
        assert!(scan.contains("2\tizuku\tizuku.XML"), "{scan}");

        let plan = super::swap_plan("Cony-3", "backup-abc.xml", "profile-abc.tmp");
        assert!(plan.contains("com.finals.lr.rustshell/files/profile-backups"), "{plan}");
        let backup_path = plan.split('\t').next().unwrap();
        let staging_path = plan.split('\t').nth(1).unwrap();
        assert!(super::swap_command("backup", backup_path, staging_path).contains("set -eu"));
        assert!(super::swap_command("backup", "/etc/passwd", staging_path).starts_with("ERR:"));
        assert!(super::swap_command("ngawur", backup_path, staging_path).starts_with("ERR:"));
    }
}

// --- Tahap NEW penuh: engine core + frame RGB dari shell ---

use finalslr_core::new_engine::{EngineAction, NewEngine};
use finalslr_core::vision::RgbFrame;

const GET_ARRAY_LENGTH_INDEX: usize = 171;
const GET_BYTE_ARRAY_ELEMENTS_INDEX: usize = 184;
const RELEASE_BYTE_ARRAY_ELEMENTS_INDEX: usize = 192;

fn new_engine() -> &'static Mutex<Option<NewEngine>> {
    static ENGINE: OnceLock<Mutex<Option<NewEngine>>> = OnceLock::new();
    ENGINE.get_or_init(|| Mutex::new(None))
}

/// Mulai engine NEW satu akun. claim7d/giftbox dari Setting shell.
fn new_start(claim_7d: bool, claim_gift_box: bool, login_only: bool) -> String {
    let mut slot = new_engine().lock().unwrap_or_else(|e| e.into_inner());
    *slot = Some(NewEngine::new(NewConfig {
        checked_accounts: Vec::new(),
        claim_7d,
        claim_gift_box,
        skip_done_today: true,
        login_only,
    }));
    "OK".into()
}

fn new_stop() -> String {
    let mut slot = new_engine().lock().unwrap_or_else(|e| e.into_inner());
    *slot = None;
    "OK".into()
}

/// Satu poll engine. Balasan baris pertama:
/// TAP⇥x⇥y⇥waitMs⇥stage⇥detail⇥termsHold⇥terminalOutcome
/// WAIT⇥waitMs⇥stage⇥detail⇥termsHold⇥terminalOutcome
/// DONE⇥outcome⇥stage⇥detail⇥termsHold
/// FAIL⇥code⇥stage⇥detail⇥termsHold
/// Baris berikutnya: LOG⇥stage⇥action⇥result⇥evidence
fn new_poll(rgb: Vec<u8>, width: u32, height: u32, now_ms: u64) -> String {
    let Some(frame) = RgbFrame::from_bytes(width, height, rgb) else {
        return "FAIL\tFRAME_TIDAK_VALID\tLogin\tFrame tidak valid\t0".into();
    };
    let mut slot = new_engine().lock().unwrap_or_else(|e| e.into_inner());
    let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let Some(engine) = slot.as_mut() else {
            return String::from("FAIL\tENGINE_BELUM_MULAI\tLogin\tEngine belum mulai\t0");
        };
        new_poll_reply(engine, &frame, now_ms)
    }));
    match outcome {
        Ok(text) => text,
        Err(_) => {
            // State engine tidak lagi dipercaya: dibuang, akun berikutnya
            // harus mulai dari nol lewat new_start.
            *slot = None;
            String::from("FAIL\tCORE_PANIC\tLogin\tCore error internal, akun dihentikan aman\t0")
        }
    }
}

fn new_poll_reply(engine: &mut NewEngine, frame: &RgbFrame, now_ms: u64) -> String {
    let out = engine.poll(now_ms, frame);
    let terms_hold = if out.terms_hold { 1 } else { 0 };
    let terminal = out.terminal_outcome.unwrap_or("");
    let mut lines = vec![match &out.action {
        EngineAction::Tap { point, wait_ms } => format!(
            "TAP\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
            point.x, point.y, wait_ms, out.stage, out.detail, terms_hold, terminal),
        EngineAction::Swipe { from, to, wait_ms } => format!(
            "SWIPE\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
            from.x, from.y, to.x, to.y, wait_ms, out.stage, out.detail, terms_hold, terminal),
        EngineAction::Wait { wait_ms } => format!(
            "WAIT\t{}\t{}\t{}\t{}\t{}",
            wait_ms, out.stage, out.detail, terms_hold, terminal),
        EngineAction::Done { outcome } => format!(
            "DONE\t{}\t{}\t{}\t{}", outcome, out.stage, out.detail, terms_hold),
        EngineAction::Fail { code } => format!(
            "FAIL\t{}\t{}\t{}\t{}", code, out.stage, out.detail, terms_hold),
        EngineAction::CaptureStats { wait_ms } => format!(
            "CAPTURE\t{}\t{}\t{}\t{}\t{}", wait_ms, out.stage, out.detail, terms_hold, terminal),
        EngineAction::Back { wait_ms } => format!(
            "BACK\t{}\t{}\t{}\t{}\t{}", wait_ms, out.stage, out.detail, terms_hold, terminal),
    }];
    for log in &out.logs {
        lines.push(format!("LOG\t{}\t{}\t{}\t{}",
            log.stage, log.action, log.result, log.evidence));
    }
    lines.push(format!("STATS\t{}", out.stats.to_bridge()));
    lines.join("\n")
}

/// Perintah root bot dari allowlist core: launch, wake-screen, screencap, tap, swipe, back, stop-game.
fn bot_command(action: &str, arg: &str) -> String {
    let nums: Vec<u32> = arg.split(',')
        .filter_map(|p| p.trim().parse().ok()).collect();
    let command = match action {
        "launch" => RootCommand::LaunchGame,
        "wake-screen" => RootCommand::WakeScreen,
        "screencap" => RootCommand::ScreencapFrame,
        "screencap-png" => RootCommand::Screencap {
            path: "/data/user/0/com.finals.lr.rustshell/files/frame.png".into(),
        },
        "back" => RootCommand::Back,
        "stop-game" => RootCommand::StopGame,
        "verify-stopped" => RootCommand::VerifyGameStopped,
        "reset-session" => RootCommand::ResetRerollSession,
        "check-vpn" => RootCommand::CheckVpn,
        "install-ota" => RootCommand::InstallOtaApk,
        "backup-reroll" => {
            let mut parts = arg.splitn(2, '\t');
            let base = parts.next().unwrap_or("");
            let label = parts.next().unwrap_or("");
            RootCommand::BackupRerollAccount {
                base_folder: base.to_string(),
                label: label.to_string(),
            }
        }
        "tap" if nums.len() == 2 => RootCommand::Tap { x: nums[0], y: nums[1] },
        "swipe" if nums.len() == 5 => RootCommand::Swipe {
            x1: nums[0], y1: nums[1], x2: nums[2], y2: nums[3], ms: nums[4] },
        _ => return "ERR:BOT_COMMAND_TIDAK_DIKENAL".into(),
    };
    command.to_shell().unwrap_or_else(|code| format!("ERR:{code}"))
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeNewStart(
    env: JNIEnv,
    _this: JObject,
    claim_7d: i32,
    claim_gift_box: i32,
    login_only: i32,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeNewStart", move || -> JString {
        unsafe { to_jstring(env, &new_start(claim_7d != 0, claim_gift_box != 0, login_only != 0)) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeNewStop(
    env: JNIEnv,
    _this: JObject,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeNewStop", move || -> JString {
        unsafe { to_jstring(env, &new_stop()) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeBotCommand(
    env: JNIEnv,
    _this: JObject,
    action: JString,
    arg: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeBotCommand", move || -> JString {
        let action = unsafe { from_jstring(env, action) };
        let arg = unsafe { from_jstring(env, arg) };
        unsafe { to_jstring(env, &bot_command(&action, &arg)) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeNewPoll(
    env: JNIEnv,
    _this: JObject,
    rgb: JObject,
    width: i32,
    height: i32,
    now_ms: i64,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeNewPoll", move || -> JString {
        let bytes = unsafe {
            if rgb.is_null() || width <= 0 || height <= 0 {
                Vec::new()
            } else {
                let table = *(env as *const *const usize);
                let len_fn: unsafe extern "C" fn(JNIEnv, JObject) -> i32 =
                    std::mem::transmute(*table.add(GET_ARRAY_LENGTH_INDEX));
                let get_fn: unsafe extern "C" fn(JNIEnv, JObject, *mut u8) -> *mut i8 =
                    std::mem::transmute(*table.add(GET_BYTE_ARRAY_ELEMENTS_INDEX));
                let release_fn: unsafe extern "C" fn(JNIEnv, JObject, *mut i8, i32) =
                    std::mem::transmute(*table.add(RELEASE_BYTE_ARRAY_ELEMENTS_INDEX));
                let len = len_fn(env, rgb);
                if len <= 0 {
                    Vec::new()
                } else {
                    let elems = get_fn(env, rgb, std::ptr::null_mut());
                    if elems.is_null() {
                        Vec::new()
                    } else {
                        let slice = std::slice::from_raw_parts(elems as *const u8, len as usize);
                        let copied = slice.to_vec();
                        // JNI_ABORT=2: salinan tidak ditulis balik.
                        release_fn(env, rgb, elems, 2);
                        copied
                    }
                }
            }
        };
        let result = new_poll(bytes, width as u32, height as u32, now_ms.max(0) as u64);
        unsafe { to_jstring(env, &result) }
    })
}

#[cfg(test)]
mod new_bridge_tests {
    #[test]
    fn new_poll_lobby_to_seven_day_and_bot_commands() {
        assert_eq!(super::new_start(true, true, false), "OK");
        // Frame kosong landscape: engine menunggu login, bukan klik buta.
        let rgb = vec![24u8; 2340 * 1080 * 3];
        let out = super::new_poll(rgb, 2340, 1080, 0);
        assert!(out.starts_with("WAIT\t"), "{out}");
        assert_eq!(super::new_stop(), "OK");
        assert!(super::bot_command("tap", "100,200").contains("input tap 100 200"));
        assert!(super::bot_command("screencap", "").contains("frame.raw"));
        assert!(super::bot_command("wake-screen", "").contains("keyevent 224"));
        assert!(super::bot_command("ngawur", "").starts_with("ERR:"));
    }
}

// --- Integrasi akhir 1.0.0-rust: REROLL, jadwal, OTA, vault, inventory ---

use finalslr_core::backup_vault;
use finalslr_core::config::PullMode;
use finalslr_core::inventory::{InventoryRecord, CSV_HEADER};
use finalslr_core::log::redact;
use finalslr_core::ota::{check_upgrade, validate_base_url, verify_file, ManifestFile, ReleaseInfo, UpgradeDecision, OTA_BASE_URL};
use finalslr_core::reroll_engine::{RerollAction as EngineRerollAction, RerollEngine, RerollOut};
use finalslr_core::reroll_observe::RerollObserver;
use finalslr_core::schedule::{ScheduleConfig, ScheduleDecision};
use finalslr_core::templates::{ALL_NEW_TEMPLATES, ALL_REROLL_TEMPLATES, NEW_TEMPLATE_GRAY_BYTES, REROLL_TEMPLATE_GRAY_BYTES};

struct RerollSession {
    engine: RerollEngine,
    observer: RerollObserver,
}

fn reroll_session() -> &'static Mutex<Option<RerollSession>> {
    static SESSION: OnceLock<Mutex<Option<RerollSession>>> = OnceLock::new();
    SESSION.get_or_init(|| Mutex::new(None))
}

fn escape_state(state: &str) -> String {
    state.replace('\\', "\\\\").replace('\n', "\\n")
}

fn unescape_state(state: &str) -> String {
    let mut out = String::with_capacity(state.len());
    let mut chars = state.chars();
    while let Some(c) = chars.next() {
        if c == '\\' {
            match chars.next() {
                Some('n') => out.push('\n'),
                Some(other) => out.push(other),
                None => out.push('\\'),
            }
        } else {
            out.push(c);
        }
    }
    out
}

fn clean_field(text: &str) -> String {
    text.replace(['\t', '\n', '\r'], " ")
}

/// Format balasan REROLL untuk shell. Baris terakhir selalu
/// STATE\t<serialize ter-escape>: shell WAJIB menyimpannya sebelum
/// menjalankan aksi baris pertama (anti-loss).
fn reroll_out_text(session: &RerollSession, out: &RerollOut) -> String {
    let terms_hold = if out.terms_hold { 1 } else { 0 };
    let stage = out.stage;
    let detail = clean_field(&out.detail);
    let attempt = out.attempt;
    let head = match &out.action {
        EngineRerollAction::Wait { wait_ms } => format!(
            "WAIT\t{wait_ms}\t{stage}\t{detail}\t{terms_hold}\t{attempt}"),
        EngineRerollAction::Tap { point, wait_ms, label } => format!(
            "TAP\t{}\t{}\t{wait_ms}\t{stage}\t{detail}\t{terms_hold}\t{attempt}\t{label}",
            point.x, point.y),
        EngineRerollAction::Swipe { from, to, wait_ms, label } => format!(
            "SWIPE\t{}\t{}\t{}\t{}\t{wait_ms}\t{stage}\t{detail}\t{terms_hold}\t{attempt}\t{label}",
            from.x, from.y, to.x, to.y),
        EngineRerollAction::ResetSession => format!(
            "RESET\t{stage}\t{detail}\t{terms_hold}\t{attempt}"),
        EngineRerollAction::LaunchGame => format!(
            "LAUNCH\t{stage}\t{detail}\t{terms_hold}\t{attempt}"),
        EngineRerollAction::Pull { point, kind, wait_ms } => format!(
            "PULL\t{}\t{}\t{:?}\t{wait_ms}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            point.x, point.y, kind),
        EngineRerollAction::GoToTeam { point, wait_ms } => format!(
            "GOTOTEAM\t{}\t{}\t{wait_ms}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            point.map(|p| p.x as i64).unwrap_or(-1),
            point.map(|p| p.y as i64).unwrap_or(-1)),
        EngineRerollAction::RecheckSevenDay { point, wait_ms } => format!(
            "RECHECK7D\t{}\t{}\t{wait_ms}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            point.map(|p| p.x as i64).unwrap_or(-1),
            point.map(|p| p.y as i64).unwrap_or(-1)),
        EngineRerollAction::BackupTarget { label, backup_folder } => format!(
            "BACKUP\ttarget\t{}\t{}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            clean_field(label), clean_field(backup_folder)),
        EngineRerollAction::ArchiveZonk { label, backup_folder } => format!(
            "BACKUP\tzonk\t{}\t{}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            clean_field(label), clean_field(backup_folder)),
        EngineRerollAction::ArchiveNeedsReview { reason, backup_folder } => format!(
            "BACKUP\tneeds-review\t{}\t{}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            clean_field(reason), clean_field(backup_folder)),
        EngineRerollAction::Done { found_target, saved_count } => format!(
            "DONE\t{}\t{saved_count}\t{stage}\t{detail}\t{terms_hold}\t{attempt}",
            if *found_target { 1 } else { 0 }),
        EngineRerollAction::Fail { code } => format!(
            "FAIL\t{code}\t{stage}\t{detail}\t{terms_hold}\t{attempt}"),
        EngineRerollAction::Stopped => format!(
            "STOPPED\t{stage}\t{detail}\t{terms_hold}\t{attempt}"),
    };
    let mut lines = vec![head];
    for log in &out.logs {
        lines.push(format!("LOG\t{}\t{}\t{}\t{}",
            log.stage, clean_field(&log.action),
            clean_field(&log.result), clean_field(&log.evidence)));
    }
    if let Some(result) = &out.attempt_result {
        lines.push(format!("RESULT\t{}\t{}\t{}\t{}\t{}\t{}\t{}",
            result.attempt,
            result.verdict.label(),
            clean_field(result.ranger_name.as_deref().unwrap_or("")),
            clean_field(result.backup_folder.as_deref().unwrap_or("")),
            clean_field(result.reason.as_deref().unwrap_or("")),
            clean_field(&result.seen_names.join(", ")),
            result.duration_ms));
    }
    if !session.observer.last_evidence.is_empty() {
        lines.push(format!("EVIDENCE\t{}", clean_field(&session.observer.last_evidence)));
    }
    lines.push(format!("STATE\t{}", escape_state(&session.engine.serialize())));
    lines.join("\n")
}

fn reroll_start(
    targets_text: &str,
    max_attempts: u32,
    pull_single: bool,
    backup_folder: &str,
    reset_session: bool,
    banner_confirmed: bool,
    reset_confirmed: bool,
    now_ms: u64,
) -> String {
    let targets: Vec<String> = targets_text
        .lines()
        .map(|t| t.trim().to_string())
        .filter(|t| !t.is_empty())
        .collect();
    let config = RerollConfig {
        targets,
        max_attempts,
        pull_mode: if pull_single { PullMode::Single } else { PullMode::Multi },
        backup_folder: backup_folder.to_string(),
        reset_session,
        schedule_enabled: false,
    };
    match RerollEngine::new(config) {
        Ok(engine) => {
            let mut session = RerollSession {
                engine,
                observer: RerollObserver::new(banner_confirmed),
            };
            let out = session.engine.confirm_and_start(now_ms, reset_confirmed);
            let text = reroll_out_text(&session, &out);
            let mut slot = reroll_session().lock().unwrap_or_else(|e| e.into_inner());
            *slot = Some(session);
            text
        }
        Err(code) => format!("FAIL\t{code}\tSiap\tTarget REROLL kosong, isi dulu\t0\t0"),
    }
}

fn reroll_restore(saved_escaped: &str, banner_confirmed: bool, now_ms: u64) -> String {
    match RerollEngine::deserialize(&unescape_state(saved_escaped)) {
        Ok(engine) => {
            let mut observer = RerollObserver::new(banner_confirmed);
            // Hitungan pull observer diturunkan dari engine
            // sesudah restore (audit 1.0.8), bukan mulai dari nol.
            observer.sync_pull_state(engine.ruby_pulls(), engine.ticket_pulled());
            let mut session = RerollSession { engine, observer };
            let out = session.engine.resume_archive_only(now_ms);
            let text = reroll_out_text(&session, &out);
            let mut slot = reroll_session().lock().unwrap_or_else(|e| e.into_inner());
            *slot = Some(session);
            text
        }
        Err(code) => format!("FAIL\t{code}\tSiap\tState REROLL tersimpan tidak terbaca\t0\t0"),
    }
}

fn reroll_poll(rgb: Vec<u8>, width: u32, height: u32, now_ms: u64) -> String {
    let Some(frame) = RgbFrame::from_bytes(width, height, rgb) else {
        return "FAIL\tFRAME_TIDAK_VALID\tLogin\tFrame tidak valid\t0\t0".into();
    };
    let mut slot = reroll_session().lock().unwrap_or_else(|e| e.into_inner());
    let outcome = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        let Some(session) = slot.as_mut() else {
            return String::from("FAIL\tENGINE_BELUM_MULAI\tSiap\tEngine REROLL belum mulai\t0\t0");
        };
        reroll_poll_reply(session, &frame, now_ms)
    }));
    match outcome {
        Ok(text) => text,
        Err(_) => {
            // Sesi REROLL yang panic tidak boleh lanjut reset akun.
            // Arsip yang sudah tersimpan tetap ada di folder backup.
            *slot = None;
            String::from("FAIL\tCORE_PANIC\tSiap\tCore error internal, REROLL dihentikan aman\t0\t0")
        }
    }
}

fn reroll_poll_reply(session: &mut RerollSession, frame: &RgbFrame, now_ms: u64) -> String {
    let phase = session.engine.phase();
    let obs = session.observer.observe(phase, &frame, now_ms);
    let out = session.engine.poll(now_ms, &obs);
    // Engine sumber kebenaran hitungan pull (audit 1.0.8).
    session.observer.sync_pull_state(
        session.engine.ruby_pulls(), session.engine.ticket_pulled());
    if matches!(out.action, EngineRerollAction::ResetSession | EngineRerollAction::LaunchGame) {
        session.observer.note_attempt_reset();
    }
    if matches!(out.action, EngineRerollAction::RecheckSevenDay { .. }) {
        // Cek ulang 7D membuka panel lagi, tapi hitungan pull
        // rubi/tiket tidak ikut tereset (audit 1.0.8).
        session.observer.note_recheck_seven_day();
        session.observer.sync_pull_state(
            session.engine.ruby_pulls(), session.engine.ticket_pulled());
    }
    reroll_out_text(session, &out)
}

/// event: session-ok, session-fail, backup-ok (arg folder),
/// backup-fail, retry-backup, stop, resume, abort (arg alasan).
fn reroll_event(event: &str, arg: &str, now_ms: u64) -> String {
    let mut slot = reroll_session().lock().unwrap_or_else(|e| e.into_inner());
    let Some(session) = slot.as_mut() else {
        return "FAIL\tENGINE_BELUM_MULAI\tSiap\tEngine REROLL belum mulai\t0\t0".into();
    };
    let out = match event {
        "session-ok" => session.engine.on_session_ready(now_ms, true),
        "session-fail" => session.engine.on_session_ready(now_ms, false),
        "backup-ok" => session.engine.on_backup_finished(
            now_ms, Some(arg.to_string()), true),
        "backup-fail" => session.engine.on_backup_finished(now_ms, None, false),
        "retry-backup" => session.engine.retry_backup(now_ms),
        "stop" => session.engine.request_stop(now_ms),
        "resume" => session.engine.resume_archive_only(now_ms),
        "abort" => session.engine.on_attempt_aborted(now_ms, arg, false),
        _ => return "FAIL\tEVENT_TIDAK_DIKENAL\tSiap\tEvent tidak dikenal\t0\t0".into(),
    };
    if matches!(out.action, EngineRerollAction::ResetSession | EngineRerollAction::LaunchGame) {
        session.observer.note_attempt_reset();
    }
    reroll_out_text(session, &out)
}

fn schedule_saved(enabled: bool, hour: u8, minute: u8, offset: i32) -> String {
    ScheduleConfig { hour, minute, utc_offset_minutes: offset, enabled }.to_saved_string()
}

fn schedule_eval(saved: &str, now_ms: i64, last_fired_ms: i64, running: &str) -> String {
    let config = match ScheduleConfig::from_saved_string(saved) {
        Ok(config) => config,
        Err(code) => return format!("INVALID\t{code}"),
    };
    let running_feature = match running {
        "NEW" => Some(Feature::New),
        "REROLL" => Some(Feature::Reroll),
        _ => None,
    };
    let last_fired = if last_fired_ms < 0 { None } else { Some(last_fired_ms) };
    match config.evaluate(now_ms, last_fired, running_feature) {
        ScheduleDecision::Disabled => "DISABLED".into(),
        ScheduleDecision::Invalid(code) => format!("INVALID\t{code}"),
        ScheduleDecision::Wait { next_run_ms } => format!("WAIT\t{next_run_ms}"),
        ScheduleDecision::Run { scheduled_for_ms, next_run_ms, .. } => {
            format!("RUN\t{next_run_ms}\t{scheduled_for_ms}")
        }
        ScheduleDecision::BlockedByRunning { scheduled_for_ms, next_run_ms, .. } => {
            format!("BLOCKED\t{next_run_ms}\t{scheduled_for_ms}")
        }
    }
}

fn schedule_next(saved: &str, now_ms: i64) -> String {
    match ScheduleConfig::from_saved_string(saved) {
        Ok(config) => config.next_run_ms(now_ms)
            .map(|next| next.to_string())
            .unwrap_or_else(|| "-1".into()),
        Err(code) => format!("ERR:{code}"),
    }
}

fn ota_check(installed_pack: u32, installed_code: u32, pack: u32, code: u32, name: &str) -> String {
    let remote = ReleaseInfo {
        pack_version: pack,
        apk_version_code: code,
        apk_version_name: name.to_string(),
    };
    match check_upgrade(installed_pack, installed_code, &remote) {
        Ok(UpgradeDecision::UpToDate) => "UP_TO_DATE".into(),
        Ok(UpgradeDecision::UpgradeAvailable) => "UPGRADE".into(),
        Err(message) => format!("ERR:{message}"),
    }
}

fn ota_verify(path: &str, size: u64, sha256: &str, bytes: &[u8]) -> String {
    let entry = ManifestFile { path: path.to_string(), size, sha256: sha256.to_string() };
    match verify_file(&entry, bytes) {
        Ok(()) => "OK".into(),
        Err(message) => format!("ERR:{message}"),
    }
}

const B64: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

fn b64_encode(data: &[u8]) -> String {
    let mut out = String::new();
    for chunk in data.chunks(3) {
        let b = [chunk[0], *chunk.get(1).unwrap_or(&0), *chunk.get(2).unwrap_or(&0)];
        out.push(B64[(b[0] >> 2) as usize] as char);
        out.push(B64[(((b[0] & 3) << 4) | (b[1] >> 4)) as usize] as char);
        out.push(if chunk.len() > 1 {
            B64[(((b[1] & 15) << 2) | (b[2] >> 6)) as usize] as char
        } else { '=' });
        out.push(if chunk.len() > 2 { B64[(b[2] & 63) as usize] as char } else { '=' });
    }
    out
}

fn b64_decode(text: &str) -> Option<Vec<u8>> {
    let mut vals = Vec::new();
    for c in text.chars().filter(|c| !c.is_whitespace()) {
        if c == '=' {
            break;
        }
        vals.push(B64.iter().position(|&x| x == c as u8)? as u32);
    }
    let mut out = Vec::new();
    for chunk in vals.chunks(4) {
        if chunk.len() < 2 {
            return None;
        }
        let n = (chunk[0] << 18)
            | (chunk[1] << 12)
            | (chunk.get(2).copied().unwrap_or(0) << 6)
            | chunk.get(3).copied().unwrap_or(0);
        out.push((n >> 16) as u8);
        if chunk.len() > 2 {
            out.push((n >> 8) as u8);
        }
        if chunk.len() > 3 {
            out.push(n as u8);
        }
    }
    Some(out)
}

fn vault_encrypt_b64(password: &str, plain_b64: &str, salt_b64: &str, nonce_b64: &str) -> String {
    let (Some(plain), Some(salt), Some(nonce)) = (
        b64_decode(plain_b64), b64_decode(salt_b64), b64_decode(nonce_b64),
    ) else {
        return "ERR:VAULT_INPUT_TIDAK_VALID".into();
    };
    let (Ok(salt), Ok(nonce)) = (
        <[u8; backup_vault::SALT_LEN]>::try_from(salt.as_slice()),
        <[u8; backup_vault::NONCE_LEN]>::try_from(nonce.as_slice()),
    ) else {
        return "ERR:VAULT_SALT_NONCE_TIDAK_VALID".into();
    };
    match backup_vault::encrypt(password.as_bytes(), &plain, &salt, &nonce) {
        Ok(sealed) => b64_encode(&sealed),
        Err(error) => format!("ERR:{}", error.code()),
    }
}

fn vault_decrypt_b64(password: &str, sealed_b64: &str) -> String {
    let Some(sealed) = b64_decode(sealed_b64) else {
        return "ERR:VAULT_INPUT_TIDAK_VALID".into();
    };
    match backup_vault::decrypt(password.as_bytes(), &sealed) {
        Ok(plain) => b64_encode(&plain),
        Err(error) => format!("ERR:{}", error.code()),
    }
}

fn inventory_row(date: &str, game_id: &str, status: &str, rangers_csv: &str) -> String {
    inventory_row_stats(date, game_id, status, rangers_csv, "")
}

fn inventory_row_stats(date: &str, game_id: &str, status: &str,
                       rangers_csv: &str, stats_bridge: &str) -> String {
    let stats = finalslr_core::stats::AccountStats::from_bridge(stats_bridge);
    let record = InventoryRecord {
        created_date: Some(date.to_string()).filter(|s| !s.is_empty()),
        game_id: Some(game_id.to_string()).filter(|s| !s.is_empty()),
        level: stats.level,
        ruby: stats.ruby,
        ticket: stats.ticket,
        status: Some(status.to_string()).filter(|s| !s.is_empty()),
        rangers: rangers_csv.split(',')
            .map(|r| r.trim().to_string())
            .filter(|r| !r.is_empty())
            .collect(),
        ..Default::default()
    };
    record.to_csv_row()
}

unsafe fn read_byte_array(env: JNIEnv, array: JObject) -> Vec<u8> {
    if array.is_null() {
        return Vec::new();
    }
    let table = *(env as *const *const usize);
    let len_fn: unsafe extern "C" fn(JNIEnv, JObject) -> i32 =
        std::mem::transmute(*table.add(GET_ARRAY_LENGTH_INDEX));
    let get_fn: unsafe extern "C" fn(JNIEnv, JObject, *mut u8) -> *mut i8 =
        std::mem::transmute(*table.add(GET_BYTE_ARRAY_ELEMENTS_INDEX));
    let release_fn: unsafe extern "C" fn(JNIEnv, JObject, *mut i8, i32) =
        std::mem::transmute(*table.add(RELEASE_BYTE_ARRAY_ELEMENTS_INDEX));
    let len = len_fn(env, array);
    if len <= 0 {
        return Vec::new();
    }
    let elems = get_fn(env, array, std::ptr::null_mut());
    if elems.is_null() {
        return Vec::new();
    }
    let copied = std::slice::from_raw_parts(elems as *const u8, len as usize).to_vec();
    release_fn(env, array, elems, 2);
    copied
}

macro_rules! jni_string {
    ($name:ident, $body:expr) => {
        #[no_mangle]
        pub extern "C" fn $name(env: JNIEnv, _this: JObject) -> JString {
            jni_guard(env, stringify!($name), move || {
                let result: String = $body;
                unsafe { to_jstring(env, &result) }
            })
        }
    };
}

jni_string!(Java_com_finals_lr_rustshell_MainActivity_nativeOtaBaseUrl,
    OTA_BASE_URL.to_string());
jni_string!(Java_com_finals_lr_rustshell_MainActivity_nativeInventoryHeader,
    CSV_HEADER.to_string());
jni_string!(Java_com_finals_lr_rustshell_MainActivity_nativeTemplateInfo,
    format!("{}\t{}\t{}\t{}",
        ALL_NEW_TEMPLATES.len(), ALL_REROLL_TEMPLATES.len(),
        NEW_TEMPLATE_GRAY_BYTES, REROLL_TEMPLATE_GRAY_BYTES));

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeRerollStart(
    env: JNIEnv, _this: JObject,
    targets: JString, max_attempts: i32, pull_single: i32,
    backup_folder: JString, reset_session: i32, banner_confirmed: i32,
    reset_confirmed: i32, now_ms: i64,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeRerollStart", move || -> JString {
        let result = reroll_start(
            &unsafe { from_jstring(env, targets) },
            max_attempts.max(1) as u32,
            pull_single != 0,
            &unsafe { from_jstring(env, backup_folder) },
            reset_session != 0,
            banner_confirmed != 0,
            reset_confirmed != 0,
            now_ms.max(0) as u64,
        );
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeRerollRestore(
    env: JNIEnv, _this: JObject,
    saved: JString, banner_confirmed: i32, now_ms: i64,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeRerollRestore", move || -> JString {
        let result = reroll_restore(
            &unsafe { from_jstring(env, saved) },
            banner_confirmed != 0,
            now_ms.max(0) as u64,
        );
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeRerollPoll(
    env: JNIEnv, _this: JObject,
    rgb: JObject, width: i32, height: i32, now_ms: i64,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeRerollPoll", move || -> JString {
        let bytes = unsafe { read_byte_array(env, rgb) };
        let result = reroll_poll(bytes, width.max(0) as u32, height.max(0) as u32,
            now_ms.max(0) as u64);
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeRerollEvent(
    env: JNIEnv, _this: JObject,
    event: JString, arg: JString, now_ms: i64,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeRerollEvent", move || -> JString {
        let result = reroll_event(
            &unsafe { from_jstring(env, event) },
            &unsafe { from_jstring(env, arg) },
            now_ms.max(0) as u64,
        );
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeScheduleSaved(
    env: JNIEnv, _this: JObject,
    enabled: i32, hour: i32, minute: i32, offset: i32,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeScheduleSaved", move || -> JString {
        let result = schedule_saved(enabled != 0, hour.clamp(0, 255) as u8,
            minute.clamp(0, 255) as u8, offset);
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeScheduleEval(
    env: JNIEnv, _this: JObject,
    saved: JString, now_ms: i64, last_fired_ms: i64, running: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeScheduleEval", move || -> JString {
        let result = schedule_eval(
            &unsafe { from_jstring(env, saved) }, now_ms, last_fired_ms,
            &unsafe { from_jstring(env, running) });
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeScheduleNext(
    env: JNIEnv, _this: JObject, saved: JString, now_ms: i64,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeScheduleNext", move || -> JString {
        let result = schedule_next(&unsafe { from_jstring(env, saved) }, now_ms);
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeOtaCheck(
    env: JNIEnv, _this: JObject,
    installed_pack: i32, installed_code: i32, pack: i32, code: i32, name: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeOtaCheck", move || -> JString {
        let result = ota_check(
            installed_pack.max(0) as u32, installed_code.max(0) as u32,
            pack.max(0) as u32, code.max(0) as u32,
            &unsafe { from_jstring(env, name) });
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeOtaValidateUrl(
    env: JNIEnv, _this: JObject, url: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeOtaValidateUrl", move || -> JString {
        let url = unsafe { from_jstring(env, url) };
        let result = match validate_base_url(url.trim()) {
            Ok(()) => "OK".to_string(),
            Err(code) => format!("ERR:{code}"),
        };
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeOtaVerify(
    env: JNIEnv, _this: JObject,
    path: JString, size: i64, sha256: JString, bytes: JObject,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeOtaVerify", move || -> JString {
        let data = unsafe { read_byte_array(env, bytes) };
        let result = ota_verify(
            &unsafe { from_jstring(env, path) },
            size.max(0) as u64,
            &unsafe { from_jstring(env, sha256) },
            &data);
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeVaultEncrypt(
    env: JNIEnv, _this: JObject,
    password: JString, plain_b64: JString, salt_b64: JString, nonce_b64: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeVaultEncrypt", move || -> JString {
        let result = vault_encrypt_b64(
            &unsafe { from_jstring(env, password) },
            &unsafe { from_jstring(env, plain_b64) },
            &unsafe { from_jstring(env, salt_b64) },
            &unsafe { from_jstring(env, nonce_b64) });
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeVaultDecrypt(
    env: JNIEnv, _this: JObject, password: JString, sealed_b64: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeVaultDecrypt", move || -> JString {
        let result = vault_decrypt_b64(
            &unsafe { from_jstring(env, password) },
            &unsafe { from_jstring(env, sealed_b64) });
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeInventoryRow(
    env: JNIEnv, _this: JObject,
    date: JString, game_id: JString, status: JString, rangers: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeInventoryRow", move || -> JString {
        let result = inventory_row(
            &unsafe { from_jstring(env, date) },
            &unsafe { from_jstring(env, game_id) },
            &unsafe { from_jstring(env, status) },
            &unsafe { from_jstring(env, rangers) });
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeInventoryRowStats(
    env: JNIEnv, _this: JObject,
    date: JString, game_id: JString, status: JString, rangers: JString,
    stats: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeInventoryRowStats", move || -> JString {
        let result = inventory_row_stats(
            &unsafe { from_jstring(env, date) },
            &unsafe { from_jstring(env, game_id) },
            &unsafe { from_jstring(env, status) },
            &unsafe { from_jstring(env, rangers) },
            &unsafe { from_jstring(env, stats) });
        unsafe { to_jstring(env, &result) }
    })
}

#[no_mangle]
pub extern "C" fn Java_com_finals_lr_rustshell_MainActivity_nativeRedactLog(
    env: JNIEnv, _this: JObject, text: JString,
) -> JString {
    jni_guard(env, "Java_com_finals_lr_rustshell_MainActivity_nativeRedactLog", move || -> JString {
        let text = unsafe { from_jstring(env, text) };
        let result = text.lines().map(redact).collect::<Vec<_>>().join("\n");
        unsafe { to_jstring(env, &result) }
    })
}

#[cfg(test)]
mod integration_bridge_tests {
    #[test]
    fn reroll_start_state_and_stop_before_pull() {
        let out = super::reroll_start(
            "izuku\nkatsuki\nshoto", 3, false, "/sdcard/BackupLR",
            true, false, true, 1_000);
        assert!(out.starts_with("RESET\t"), "{out}");
        assert!(out.contains("\nSTATE\tfinalslr-reroll-state-v1"), "{out}");
        let stopped = super::reroll_event("stop", "", 2_000);
        assert!(stopped.starts_with("STOPPED\t"), "{stopped}");
        // Target kosong ditolak sebelum reset.
        let rejected = super::reroll_start(
            "", 3, false, "/sdcard/BackupLR", true, false, true, 3_000);
        assert!(rejected.starts_with("FAIL\tREROLL_TARGET_EMPTY"), "{rejected}");
    }

    #[test]
    fn schedule_ota_vault_inventory_bridge() {
        let saved = super::schedule_saved(true, 7, 0, 480);
        assert_eq!(saved, "v1;enabled=1;hour=7;minute=0;offset=480");
        let next = super::schedule_next(&saved, 0);
        assert!(next.parse::<i64>().unwrap() > 0, "{next}");
        assert_eq!(super::schedule_eval(&saved, 0, -1, ""),
            format!("WAIT\t{next}"));
        assert_eq!(super::ota_check(1, 5, 1, 5, "1.0.0-rust"), "UP_TO_DATE");
        assert!(super::ota_check(2, 5, 1, 6, "x").starts_with("ERR:OTA_DOWNGRADE"));
        let plain = super::b64_encode(b"isi-rahasia-uji");
        let salt = super::b64_encode(&[7u8; 16]);
        let nonce = super::b64_encode(&[9u8; 16]);
        let sealed = super::vault_encrypt_b64("password-uji", &plain, &salt, &nonce);
        assert!(!sealed.starts_with("ERR:"), "{sealed}");
        assert_eq!(super::vault_decrypt_b64("password-uji", &sealed), plain);
        assert_eq!(super::vault_decrypt_b64("salah", &sealed),
            "ERR:VAULT_AUTH_FAILED");
        let row = super::inventory_row("2026-12-15", "", "Needs Review", "");
        assert_eq!(row, "2026-12-15,,,,,Needs Review,,,,");
        let row = super::inventory_row_stats(
            "2026-12-15", "AkunUji", "Baru", "", "12,1400,35");
        assert_eq!(row, "2026-12-15,AkunUji,12,1400,35,Baru,,,,");
        assert!(finalslr_core::inventory::export_csv(&[]).starts_with(super::CSV_HEADER));
    }

    #[test]
    fn guard_text_panic_menjadi_balasan_aman() {
        // Panic di core tidak boleh menembus JNI: balasan fallback.
        assert_eq!(super::guard_text(|| "OK".to_string(), || "X".into()), "OK");
        let got = super::guard_text::<String>(
            || panic!("uji panic"),
            || "ERR:RUST_PANIC:uji".into());
        assert_eq!(got, "ERR:RUST_PANIC:uji");
    }
}
