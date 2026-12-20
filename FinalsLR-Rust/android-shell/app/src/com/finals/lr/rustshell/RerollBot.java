package com.finals.lr.rustshell;

import android.content.Context;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Tangan REROLL di shell: menjalankan aksi yang diputuskan engine
 * Rust (reset sesi, tap, pull, backup), menyimpan serialize
 * anti-loss SEBELUM setiap aksi dijalankan, dan melaporkan hasil
 * backup/session kembali ke engine. Keputusan layar, vonis, dan
 * gerbang reset tidak dibuat di sini.
 */
final class RerollBot {
    interface Listener {
        void onAttemptResult(String summary);

        void onRunDone(String summary);
    }

    private final Context context;
    private final Listener listener;
    private final boolean restoreMode;
    private Thread thread;
    private volatile boolean stopSent;
    private String lastSummary = "";
    private static String lastEvidence = "";

    RerollBot(Context context, Listener listener, boolean restoreMode) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.restoreMode = restoreMode;
    }

    void start() {
        thread = new Thread(this::runLoop, "reroll-bot");
        thread.start();
    }

    void interrupt() {
        if (thread != null) {
            thread.interrupt();
        }
    }

    private boolean stopRequested() {
        return ShellState.stopRequested;
    }

    private boolean sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            try {
                Thread.sleep(Math.min(100L, Math.max(1L, end - System.currentTimeMillis())));
            } catch (InterruptedException error) {
                return false;
            }
        }
        return true;
    }

    private RootShell.Result root(String action, String arg, long timeoutMs) {
        String script = MainActivity.nativeBotCommand(action, arg);
        return ProfileStore.sharedRoot().execute(script, timeoutMs);
    }

    private void runLoop() {
        ShellState.running = true;
        Prefs.markRunStarted(context);
        // stopRequested hanya direset tryAcquireBot (audit 1.0.8):
        // Stop yang ditekan sebelum thread jalan tidak terhapus.
        ShellState.mode = "REROLL";
        stopSent = false;
        ShellState.overlay("start-reroll", restoreMode ? "Arsip tertunda" : "Menyiapkan");
        ShellLog.log("REROLL", "Mulai",
                restoreMode ? "Melanjutkan arsip REROLL tertunda"
                        : "REROLL mulai, target " + ShellState.pendingRerollTargets
                        .replace('\n', ','),
                "JALAN", "evt=reroll-mulai");
        String summary;
        try {
            String out = restoreMode ? restoreOut() : startOut();
            summary = executeLoop(out);
        } catch (Throwable error) {
            summary = "REROLL berhenti aman: engine tidak terbaca ("
                    + error.getClass().getSimpleName() + ").";
            ShellLog.log("REROLL", "Gagal", summary, "GAGAL", "evt=reroll-engine-gagal");
        } finally {
            ShellState.termsHold = false;
            ShellState.overlay("terms-release", "");
        }
        lastSummary = summary;
        Prefs.saveLastResultReroll(context, "Run terakhir: " + summary);
        boolean failed = summary.contains("gagal") || summary.contains("needs-review")
                || summary.contains("belum terbukti");
        ShellState.overlay(failed ? "fail" : "stop", summary);
        ShellLog.log("REROLL", "Hasil", summary, failed ? "GAGAL" : "OK",
                "evt=reroll-hasil");
        ShellState.notifyChanged();
        if (listener != null) {
            listener.onRunDone(summary);
        }
        // Release sesudah ringkasan/overlay/log selesai (audit
        // 1.0.8), sebelum jadwal mengevaluasi run berikutnya.
        ShellState.releaseBot();
        ScheduleManager.onBotFinished(context);
    }

    private String startOut() {
        return MainActivity.nativeRerollStart(
                ShellState.pendingRerollTargets,
                ShellState.pendingRerollMaxAttempts,
                ShellState.pendingRerollPullSingle ? 1 : 0,
                ShellState.pendingRerollBackupFolder,
                ShellState.pendingRerollResetSession ? 1 : 0,
                ShellState.pendingRerollBannerConfirmed ? 1 : 0,
                ShellState.pendingRerollResetConfirmed ? 1 : 0,
                System.currentTimeMillis());
    }

    private String restoreOut() {
        return MainActivity.nativeRerollRestore(
                Prefs.rerollState(context),
                Prefs.rerollBannerStillValid(context) ? 1 : 0,
                System.currentTimeMillis());
    }

    private String event(String name, String arg) {
        return MainActivity.nativeRerollEvent(name, arg, System.currentTimeMillis());
    }

    /** Jalankan aksi sampai DONE/FAIL/STOPPED. Mengembalikan ringkasan. */
    private String executeLoop(String out) {
        boolean afterBackup = false;
        while (true) {
            Parsed parsed = parse(out);
            // Anti-loss: serialize disimpan sebelum aksi dijalankan.
            if (parsed.state != null
                    && !Prefs.saveRerollState(context, parsed.state)) {
                // State anti-loss tidak durable: jangan keluarkan
                // tap pull/reset/backup apa pun.
                return "REROLL berhenti aman: state anti-loss gagal disimpan. "
                        + "Akun tidak di-reset; cek ruang penyimpanan.";
            }
            for (String[] log : parsed.logs) {
                ShellLog.log("REROLL", log[0], log[1], log[2], log[3]);
            }
            if (parsed.result != null) {
                handleAttemptResult(parsed.result);
            }
            String kind = parsed.head[0];
            updateOverlay(parsed);

            if (stopRequested() && !stopSent
                    && !"BACKUP".equals(kind) && !"DONE".equals(kind)
                    && !"FAIL".equals(kind) && !"STOPPED".equals(kind)) {
                if (afterBackup && ("RESET".equals(kind) || "LAUNCH".equals(kind))) {
                    // Arsip sudah terbukti dan attempt berikutnya
                    // belum disentuh: berhenti bersih tanpa vonis palsu.
                    Prefs.clearRerollState(context);
                    return "REROLL dihentikan James sesudah arsip terbukti.";
                }
                stopSent = true;
                out = event("stop", "");
                continue;
            }
            afterBackup = false;

            switch (kind) {
                case "WAIT": {
                    sleep(parseLong(field(parsed, 1), 300L));
                    out = pollFrame();
                    break;
                }
                case "TAP": {
                    RootShell.Result tap = root("tap",
                            field(parsed, 1) + "," + field(parsed, 2), 10000L);
                    if (!tap.ok && !stopRequested()) {
                        saveReviewScreenshot("tap-gagal");
                        out = event("abort", "TAP_GAGAL");
                        break;
                    }
                    sleep(parseLong(field(parsed, 3), 350L));
                    out = pollFrame();
                    break;
                }
                case "SWIPE": {
                    root("swipe", field(parsed, 1) + "," + field(parsed, 2) + ","
                            + field(parsed, 3) + "," + field(parsed, 4) + ",400", 10000L);
                    sleep(parseLong(field(parsed, 5), 350L));
                    out = pollFrame();
                    break;
                }
                case "RESET": {
                    boolean ok = resetSession();
                    out = event(ok ? "session-ok" : "session-fail", "");
                    break;
                }
                case "LAUNCH": {
                    RootShell.Result launch = root("launch", "", 30000L);
                    sleep(800L);
                    out = event(launch.ok ? "session-ok" : "session-fail", "");
                    break;
                }
                case "PULL": {
                    ShellLog.log("REROLL", "Gacha",
                            "Pull " + field(parsed, 3) + " di titik geometri "
                                    + "sesudah banner terkonfirmasi",
                            "JALAN", "evt=reroll-pull-shell");
                    RootShell.Result tap = root("tap",
                            field(parsed, 1) + "," + field(parsed, 2), 10000L);
                    if (!tap.ok) {
                        // Pull sudah tercatat di engine: abort berubah
                        // jadi arsip needs-review, bukan reset.
                        out = event("abort", "PULL_TAP_GAGAL");
                        break;
                    }
                    sleep(Math.max(600L, parseLong(field(parsed, 4), 350L)));
                    out = pollFrame();
                    break;
                }
                case "GOTOTEAM":
                case "RECHECK7D": {
                    long x = parseLong(field(parsed, 1), -1L);
                    long y = parseLong(field(parsed, 2), -1L);
                    if (x >= 0 && y >= 0) {
                        root("tap", x + "," + y, 10000L);
                    } else {
                        root("back", "", 10000L);
                    }
                    sleep(parseLong(field(parsed, 3), 350L));
                    out = pollFrame();
                    break;
                }
                case "BACKUP": {
                    String folder = backupAccount(parsed);
                    if (folder == null) {
                        out = event("backup-fail", "");
                    } else {
                        out = event("backup-ok", folder);
                        afterBackup = true;
                    }
                    break;
                }
                case "DONE": {
                    Prefs.clearRerollState(context);
                    int saved = (int) parseLong(field(parsed, 2), 0L);
                    return saved > 0
                            ? "REROLL selesai. Target tersimpan: " + saved + " akun."
                            : "REROLL selesai. Target tidak ketemu dalam batas percobaan.";
                }
                case "FAIL": {
                    String code = field(parsed, 1);
                    saveReviewScreenshot(code.toLowerCase(Locale.US));
                    if ("REROLL_BACKUP_FAILED".equals(code)) {
                        // State anti-loss dipertahankan untuk ulangi backup.
                        return "REROLL backup belum terbukti. Akun tidak di-reset; "
                                + "pakai tombol Ulangi backup/arsip di Kontrol.";
                    }
                    if ("REROLL_NEEDS_REVIEW".equals(code)) {
                        Prefs.clearRerollState(context);
                        return "REROLL needs-review: hasil pull terarsip, "
                                + "cek akun dan screenshot TEAM di layar "
                                + "Review akun. "
                                + "OCR TEAM belum tersedia tanpa ML Kit.";
                    }
                    // FAIL tanpa STATE tidak pernah menghapus latch
                    // anti-loss (state rusak dikarantina, bukan dibuang).
                    if (parsed.state != null) {
                        Prefs.clearRerollState(context);
                    }
                    return "REROLL gagal aman (" + code + "). "
                            + (parsed.state == null
                            ? "State anti-loss dipertahankan; jangan reset manual. "
                            : "")
                            + "Cek log dan screenshot error.";
                }
                case "STOPPED": {
                    Prefs.clearRerollState(context);
                    return "REROLL dihentikan James.";
                }
                default: {
                    sleep(300L);
                    out = pollFrame();
                    break;
                }
            }
        }
    }

    private boolean resetSession() {
        ShellState.overlay("stage", "Reset\tMenghentikan game dan reset sesi");
        RootShell.Result stop = root("stop-game", "", 30000L);
        if (!stop.ok) {
            ShellLog.log("REROLL", "Reset", "Game gagal dihentikan", "GAGAL",
                    "evt=reroll-reset-stop-gagal");
            return false;
        }
        RootShell.Result verify = root("verify-stopped", "", 30000L);
        if (!verify.ok) {
            ShellLog.log("REROLL", "Reset", "Game belum terbukti berhenti", "GAGAL",
                    "evt=reroll-reset-belum-berhenti");
            return false;
        }
        // Stop yang ditekan selama stop/verify berlaku sebelum
        // reset destruktif (audit 2026-12-20).
        if (stopRequested()) {
            ShellLog.log("REROLL", "Reset",
                    "Stop diterima sebelum reset, sesi tidak dihapus",
                    "TUNGGU", "evt=reroll-reset-dibatalkan-stop");
            return false;
        }
        RootShell.Result reset = root("reset-session", "", 240000L);
        if (!reset.ok) {
            ShellLog.log("REROLL", "Reset",
                    "Reset sesi gagal (" + reset.errorCode + ")", "GAGAL",
                    "evt=reroll-reset-gagal");
            return false;
        }
        ShellLog.log("REROLL", "Reset", "Sesi direset, aset game dipertahankan", "OK",
                "evt=reroll-reset-ok");
        RootShell.Result launch = root("launch", "", 30000L);
        sleep(800L);
        return launch.ok;
    }

    /** Backup akun: game dihentikan + terbukti, salin + hash di core
     *  root allowlist. Null = belum terbukti, engine mengunci reset. */
    private String backupAccount(Parsed parsed) {
        String kind = field(parsed, 1);
        String label = field(parsed, 2);
        String baseFolder = field(parsed, 3);
        String screenshot = saveReviewScreenshot("team-" + kind);
        ShellState.overlay("stage", "Backup\tMenghentikan game untuk backup");
        RootShell.Result stop = root("stop-game", "", 30000L);
        RootShell.Result verify = stop.ok
                ? root("verify-stopped", "", 30000L)
                : stop;
        if (!verify.ok) {
            ShellLog.log("REROLL", "Backup",
                    "Game belum terbukti berhenti, backup dibatalkan", "GAGAL",
                    "evt=reroll-backup-game-jalan");
            return null;
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new Date());
        String safeLabel = label.replaceAll("[^A-Za-z0-9._-]", "-");
        if (safeLabel.isEmpty() || safeLabel.startsWith(".")) {
            safeLabel = kind;
        }
        String folderLabel = safeLabel + "-" + stamp;
        if (folderLabel.length() > 64) {
            folderLabel = folderLabel.substring(0, 64);
        }
        RootShell.Result backup = root("backup-reroll",
                baseFolder + "\t" + folderLabel, 120000L);
        if (!backup.ok) {
            ShellLog.log("REROLL", "Backup",
                    "Backup gagal (" + backup.errorCode + "), akun tidak di-reset",
                    "GAGAL", "evt=reroll-backup-gagal");
            return null;
        }
        String folderName = backup.output.trim();
        int newline = folderName.lastIndexOf('\n');
        if (newline >= 0) {
            folderName = folderName.substring(newline + 1).trim();
        }
        if (folderName.isEmpty() || folderName.contains("/")) {
            ShellLog.log("REROLL", "Backup", "Nama folder backup tidak terbaca",
                    "GAGAL", "evt=reroll-backup-folder-kosong");
            return null;
        }
        String folder = baseFolder + "/" + folderName;
        ShellLog.log("REROLL", "Backup",
                "Akun terarsip ke " + folder + ", hash terverifikasi", "OK",
                "evt=reroll-backup-ok");
        if ("needs-review".equals(kind) || "needs_review".equals(kind)) {
            // Backup sudah terbukti: akun masuk antrean Review akun
            // untuk verdict manual James dari screenshot TEAM.
            String accountLabel = folderName + " (" + label + ")";
            ReviewStore.Entry queued = ReviewStore.add(
                    context, accountLabel, screenshot, folder);
            ShellLog.log("REROLL", "Review akun",
                    queued == null
                            ? "Akun needs-review " + accountLabel
                            + " terarsip di " + folder
                            + " tetapi gagal masuk antrean Review akun"
                            : "Akun needs-review " + accountLabel
                            + " masuk antrean Review akun, arsip " + folder
                            + (screenshot.isEmpty()
                            ? ", screenshot TEAM tidak tersimpan"
                            : ", screenshot " + screenshot),
                    queued == null ? "GAGAL" : "OK",
                    "evt=reroll-review-antre");
        }
        return folder;
    }

    private String pollFrame() {
        for (int attempt = 0; attempt < 3; attempt++) {
            FrameCapture.Frame captured = FrameCapture.capture(context,
                    action -> root(action, "", 15000L));
            if (captured == null) {
                sleep(300L);
                continue;
            }
            return MainActivity.nativeRerollPoll(
                    captured.rgba, captured.width, captured.height,
                    System.currentTimeMillis());
        }
        return event("abort", "SCREENSHOT_GAGAL");
    }

    private void handleAttemptResult(String[] result) {
        // RESULT attempt, verdict, ranger, folder, reason, seen, durasi
        String verdict = result.length > 1 ? result[1] : "";
        String ranger = result.length > 2 ? result[2] : "";
        String folder = result.length > 3 ? result[3] : "";
        String seen = result.length > 5 ? result[5] : "";
        String status;
        switch (verdict) {
            case "TARGET":
                status = "Target";
                break;
            case "BUKAN_TARGET":
                status = "Zonk";
                break;
            case "NEEDS_REVIEW":
                status = "Needs Review";
                break;
            default:
                status = verdict;
                break;
        }
        // Kunci per attempt (audit 1.0.8): folder arsip unik bila
        // ada, selain itu attempt + timestamp, supaya attempt
        // REROLL hari yang sama tidak saling menimpa di inventaris.
        String attemptKey = !folder.isEmpty() ? folder
                : "REROLL-" + (result.length > 0 ? result[0] : "?")
                + "-" + System.currentTimeMillis();
        InventoryStore.add(context, attemptKey, status,
                ranger.isEmpty() ? seen : ranger);
        String summary = "Percobaan " + (result.length > 0 ? result[0] : "?")
                + ": " + status
                + (ranger.isEmpty() ? "" : " (" + ranger + ")")
                + (folder.isEmpty() ? "" : ", arsip " + folder);
        ShellLog.log("REROLL", "Hasil percobaan", summary, "OK",
                "evt=reroll-hasil-attempt");
        if (listener != null) {
            listener.onAttemptResult(summary);
        }
    }

    private void updateOverlay(Parsed parsed) {
        String kind = parsed.head[0];
        int stageIndex;
        int detailIndex;
        int termsIndex;
        int attemptIndex;
        switch (kind) {
            case "TAP":
            case "SWIPE":
                stageIndex = 4;
                detailIndex = 5;
                termsIndex = 6;
                attemptIndex = 7;
                if ("SWIPE".equals(kind)) {
                    stageIndex = 6;
                    detailIndex = 7;
                    termsIndex = 8;
                    attemptIndex = 9;
                }
                break;
            case "PULL":
                stageIndex = 5;
                detailIndex = 6;
                termsIndex = 7;
                attemptIndex = 8;
                break;
            case "GOTOTEAM":
            case "RECHECK7D":
                stageIndex = 4;
                detailIndex = 5;
                termsIndex = 6;
                attemptIndex = 7;
                break;
            case "BACKUP":
                stageIndex = 4;
                detailIndex = 5;
                termsIndex = 6;
                attemptIndex = 7;
                break;
            case "WAIT":
                stageIndex = 2;
                detailIndex = 3;
                termsIndex = 4;
                attemptIndex = 5;
                break;
            case "DONE":
                stageIndex = 3;
                detailIndex = 4;
                termsIndex = 5;
                attemptIndex = 6;
                break;
            case "FAIL":
                stageIndex = 2;
                detailIndex = 3;
                termsIndex = 4;
                attemptIndex = 5;
                break;
            default:
                stageIndex = 1;
                detailIndex = 2;
                termsIndex = 3;
                attemptIndex = 4;
                break;
        }
        String stage = field(parsed, stageIndex);
        String detail = field(parsed, detailIndex);
        String attempt = field(parsed, attemptIndex);
        boolean termsHold = "1".equals(field(parsed, termsIndex));
        if (termsHold != ShellState.termsHold) {
            ShellState.termsHold = termsHold;
            ShellState.overlay(termsHold ? "terms-acquire" : "terms-release", "");
        }
        ShellState.overlay("stage", stage + "\tPercobaan " + attempt
                + "/" + ShellState.pendingRerollMaxAttempts + " | " + detail);
    }

    /** Salin frame terakhir jadi screenshot review. Mengembalikan
     *  nama berkas tersimpan di filesDir, atau "" bila tidak ada
     *  frame/gagal salin (layar Review menampilkannya jujur). */
    private String saveReviewScreenshot(String label) {
        try {
            String safe = label.replaceAll("[^A-Za-z0-9._-]", "_");
            // Milidetik supaya dua screenshot TEAM beruntun tidak
            // saling menimpa dan antrean Review menunjuk berkas benar.
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US)
                    .format(new Date());
            File target = new File(context.getFilesDir(),
                    "error-reroll-" + safe + "-" + stamp + ".png");
            if (!FrameCapture.saveScreenshot(context, target)) {
                return "";
            }
            try {
                File[] shots = context.getFilesDir().listFiles(
                        (d, n) -> n.startsWith("error-reroll-") && n.endsWith(".png"));
                if (shots != null && shots.length > 50) {
                    java.util.Arrays.sort(shots,
                            (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                    // Screenshot TEAM yang masih ditunggu Review dipertahankan.
                    java.util.Set<String> keep = MainActivity.pendingReviewShots(context);
                    for (int i = 0; i < shots.length - 50; i++) {
                        if (keep.contains(shots[i].getName())) continue;
                        //noinspection ResultOfMethodCallIgnored
                        shots[i].delete();
                    }
                }
            } catch (Exception ignored) {
            }
            ShellLog.log("REROLL", "Screenshot",
                    "Screenshot tersimpan: " + target.getName(), "OK",
                    "evt=screenshot-reroll berkas=" + target.getName());
            return target.getName();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static final class Parsed {
        String[] head = new String[0];
        java.util.List<String[]> logs = new java.util.ArrayList<>();
        String[] result;
        String state;
    }

    private static Parsed parse(String out) {
        Parsed parsed = new Parsed();
        String[] lines = (out == null ? "" : out).split("\n", -1);
        parsed.head = lines[0].split("\t", -1);
        for (int i = 1; i < lines.length; i++) {
            String[] parts = lines[i].split("\t", -1);
            if (parts.length >= 5 && "LOG".equals(parts[0])) {
                parsed.logs.add(new String[]{parts[1], parts[2], parts[3], parts[4]});
            } else if (parts.length >= 2 && "RESULT".equals(parts[0])) {
                parsed.result = java.util.Arrays.copyOfRange(parts, 1, parts.length);
            } else if (parts.length >= 2 && "STATE".equals(parts[0])) {
                parsed.state = parts[1];
            } else if (parts.length >= 2 && "EVIDENCE".equals(parts[0])) {
                if (!parts[1].equals(lastEvidence)) {
                    lastEvidence = parts[1];
                    ShellLog.log("REROLL", "Bukti layar", parts[1], "OK",
                            "evt=reroll-bukti");
                }
            }
        }
        return parsed;
    }

    private static String field(Parsed parsed, int index) {
        return index < parsed.head.length ? parsed.head[index] : "";
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (Exception error) {
            return fallback;
        }
    }
}
