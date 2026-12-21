package com.finals.lr.rustshell;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Tangan NEW di shell: swap, buka game, screencap, kirim frame RGB
 * ke engine Rust, jalankan tap/wait yang diputuskan core, catat log.
 * Keputusan layar/tahap/claim tidak dibuat di sini.
 */
final class NewBot {
    interface Listener {
        void onBatchDone(String summary);
    }

    private final Context context;
    private final ProfileStore profileStore;
    private final List<ProfileStore.Account> accounts;
    private final boolean claim7d;
    private final boolean claimGiftBox;
    private final boolean loginOnly;
    private final Listener listener;
    private Thread thread;

    NewBot(Context context, ProfileStore profileStore,
           List<ProfileStore.Account> accounts,
           boolean claim7d, boolean claimGiftBox, boolean loginOnly,
           Listener listener) {
        this.context = context.getApplicationContext();
        this.profileStore = profileStore;
        this.accounts = new ArrayList<>(accounts);
        this.claim7d = claim7d;
        this.claimGiftBox = claimGiftBox;
        this.loginOnly = loginOnly;
        this.listener = listener;
    }

    void start() {
        thread = new Thread(this::runBatch, "new-bot");
        thread.start();
    }

    void interrupt() {
        if (thread != null) {
            thread.interrupt();
        }
    }

    private boolean stopped() {
        return ShellState.stopRequested || Thread.currentThread().isInterrupted();
    }

    /** Jeda bertingkat error jaringan (total ±27 menit). Jatahnya
     *  mulai ulang tiap ada akun yang selesai. */
    private static final long[] NET_PAUSE_MS = {
            2L * 60_000L, 5L * 60_000L, 10L * 60_000L, 10L * 60_000L};

    /** Jeda sesudah 3 akun beruntun gagal kode sama; kali ketiga
     *  batch berhenti. Jatahnya mulai ulang tiap ada akun selesai. */
    private static final long[] STREAK_PAUSE_MS = {10L * 60_000L, 20L * 60_000L};

    /** Jarak minimal sebelum login yang gagal diulang. Log HP
     *  2026-12-21: yang berhasil diulang 10-25 menit kemudian. */
    private static final long LOGIN_RETRY_GAP_MS = 10L * 60_000L;

    /** Layar tegak selama ini = cek proses game. Harus lebih lama
     *  dari 5 dtk milik engine (tahap Catat selesai sendiri). */
    private static final long PORTRAIT_CHECK_MS = 8_000L;

    private static final String SEVEN_GONE = "7D tidak ada";

    /** Kode gagal fase login: tidak restart di tempat, langsung
     *  dijadwalkan ulang di akhir batch. */
    private static final java.util.Set<String> LOGIN_PHASE_CODES =
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "TAP_TO_START_STUCK", "GUEST_LOGIN_STUCK", "LOGIN_REJECTED",
                    "TERMS_STUCK", "TERMS_REPEATED"));

    /** Rusaknya di HP/aplikasi, bukan akun atau server: jeda tidak
     *  menolong, 3x beruntun langsung berhenti. */
    private static final java.util.Set<String> DEVICE_CODES =
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "SWAP", "SCREENSHOT_GAGAL", "TAP_GAGAL", "GAME_LAUNCH_FAILED",
                    "ENGINE_TIDAK_TERBACA", "CORE_PANIC", "FRAME_TIDAK_VALID",
                    "ENGINE_BELUM_MULAI", "BOT_ERROR"));

    /** Pantas restart game di tempat? Login, jaringan, dan lewat
     *  batas waktu (12-15 menit terpakai) punya jalannya sendiri. */
    private static boolean restartInPlace(String code) {
        return !code.isEmpty() && !"ERROR_NETWORK".equals(code)
                && !code.endsWith("ACCOUNT_TIMEOUT")
                && !LOGIN_PHASE_CODES.contains(code);
    }

    /** "GAGAL:KODE|stats" -> "KODE"; selain gagal -> "". */
    private static String failCode(String outcome) {
        if (outcome == null || !outcome.startsWith("GAGAL:")) {
            return "";
        }
        return outcome.substring(6).split("\\|", 2)[0];
    }

    /** Jam monotonic: ganti jam/sinkron waktu HP tidak mengubah jeda. */
    private boolean sleep(long ms) {
        long end = SystemClock.elapsedRealtime() + ms;
        long left;
        while ((left = end - SystemClock.elapsedRealtime()) > 0L) {
            if (stopped()) {
                return false;
            }
            SystemClock.sleep(Math.min(100L, left));
        }
        return !stopped();
    }

    private static long minutes(long ms) {
        return (ms + 59_999L) / 60_000L;
    }

    /** Jeda tanpa tap: game ditutup, layar tetap dijaga, tombol Stop
     *  tetap terlihat dan berlaku. False = dihentikan James. */
    private boolean pauseGame(long ms, String title, String next) {
        setTermsHold(false);
        ShellState.overlay("stage", title + "\t" + minutes(ms) + " menit, lalu " + next);
        root("stop-game", "", 15000L);
        return sleep(ms);
    }

    /** Satu putaran ulang per akun, di akhir batch. */
    private void scheduleRetry(List<ProfileStore.Account> queue,
                               java.util.Set<String> retried,
                               ProfileStore.Account account, String code) {
        if (loginOnly || !retried.add(account.name)) {
            return;
        }
        queue.add(account);
        ShellLog.log("NEW", "Pulih", account.name
                        + " dijadwalkan ulang di akhir batch", "TUNGGU",
                "evt=new-jadwal-ulang kode=" + code + " akun=" + account.name);
    }

    private RootShell.Result root(String action, String arg, long timeoutMs) {
        String script = MainActivity.nativeBotCommand(action, arg);
        return ProfileStore.sharedRoot().execute(script, timeoutMs);
    }

    private void runBatch() {
        int done = 0;
        int leftover = 0;
        int loginReady = 0;
        int processed = 0;
        String lastFailCode = "";
        int sameFailStreak = 0;
        int netPauseIndex = 0;
        int streakPauseIndex = 0;
        long batchDeadline = SystemClock.elapsedRealtime()
                + 6L * 60L * 60L * 1000L;
        List<String> failed = new ArrayList<>();
        java.util.Map<String, String> statsLines = new java.util.LinkedHashMap<>();
        // Pulih bertingkat (laporan HP 2026-12-21): akun gagal dapat
        // 1x restart game di tempat, lalu 1x putaran ulang (swap
        // ulang) di akhir batch. Gagal lama dihapus bila ulangan sukses.
        List<ProfileStore.Account> queue = new ArrayList<>(
                AccountDatabaseStore.orderForRun(context, accounts));
        if (!queue.equals(accounts)) {
            ShellLog.log("NEW", "Urutan", "Akun yang gagal hari ini diproses paling akhir",
                    "OK", "evt=new-urutan gagal-di-belakang");
        }
        final int firstPass = accounts.size();
        java.util.Set<String> retried = new java.util.HashSet<>();
        java.util.Map<String, String> failedMap = new java.util.LinkedHashMap<>();
        java.util.Map<String, Long> loginFailedAt = new java.util.HashMap<>();
        // Layar mati di tengah jeda = frame hitam, dan HP ber-PIN
        // terkunci. Dilepas di finally, paling lama 8 jam.
        PowerManager.WakeLock screen = ((PowerManager) context
                .getSystemService(Context.POWER_SERVICE)).newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK, "finalslr:new");
        screen.setReferenceCounted(false);
        ShellState.running = true;
        // "Pakai & masuk" bukan run batch: penanda run tidak
        // digeser, supaya screenshot error batch tetap ikut zip
        // (laporan HP 2026-12-21: "disertakan: 0").
        if (!loginOnly) {
            Prefs.markRunStarted(context);
            // Ditimpa ringkasan saat batch selesai. Tetap terbaca =
            // aplikasi tertutup di tengah jalan.
            Prefs.saveLastResultNew(context, "Run terakhir: NEW mulai "
                    + new SimpleDateFormat("d MMM HH:mm", new Locale("id")).format(new Date())
                    + ", " + accounts.size() + " akun, belum sampai selesai.");
        }
        // stopRequested hanya direset tryAcquireBot (audit 1.0.8).
        ShellState.mode = "NEW";
        ShellState.overlay("start-new", loginOnly ? "Pakai akun" : "Menyiapkan akun");
        ShellLog.log("NEW", "Mulai", accounts.size() + " akun dicentang diproses",
                "JALAN", "evt=new-mulai akun=" + accounts.size());
        try {
            screen.acquire(8L * 60L * 60L * 1000L);
            for (int i = 0; i < queue.size(); i++) {
                if (stopped()) {
                    break;
                }
                if (SystemClock.elapsedRealtime() >= batchDeadline) {
                    ShellLog.log("NEW", "Berhenti",
                            "Budget batch 6 jam tercapai, sisa akun tidak diproses",
                            "GAGAL", "evt=new-batch-cap");
                    break;
                }
                if (i == firstPass && !DEVICE_CODES.contains(lastFailCode)) {
                    sameFailStreak = 0; // putaran ulang = hitungan baru
                }
                if (sameFailStreak >= 3) {
                    if (DEVICE_CODES.contains(lastFailCode)
                            || streakPauseIndex >= STREAK_PAUSE_MS.length) {
                        ShellLog.log("NEW", "Berhenti",
                                "3 akun gagal beruntun kode sama " + lastFailCode
                                        + ", batch berhenti supaya tidak mengunci semalaman",
                                "GAGAL", "evt=new-circuit-breaker kode=" + lastFailCode);
                        break;
                    }
                    long pause = STREAK_PAUSE_MS[streakPauseIndex++];
                    sameFailStreak = 0;
                    ShellLog.log("NEW", "Jeda",
                            "3 akun gagal beruntun kode sama " + lastFailCode + ", jeda "
                                    + minutes(pause) + " menit lalu lanjut",
                            "TUNGGU", "evt=new-jeda-beruntun kode=" + lastFailCode
                                    + " menit=" + minutes(pause) + " ke=" + streakPauseIndex);
                    if (!pauseGame(pause, "Jeda", "lanjut. 3 akun gagal: "
                            + FailReason.fromStatus("Gagal " + lastFailCode).shortLabel)) {
                        break;
                    }
                }
                ProfileStore.Account account = queue.get(i);
                final boolean retryRound = i >= firstPass;
                final String pos = retryRound ? "ulang" : (i + 1) + "/" + accounts.size();
                if (retryRound) {
                    ShellLog.log("NEW", "Pulih", "Putaran ulang: " + account.name,
                            "JALAN", "evt=new-putaran-ulang akun=" + account.name);
                    Long failedAt = loginFailedAt.get(account.name);
                    long wait = failedAt == null ? 0L
                            : failedAt + LOGIN_RETRY_GAP_MS - SystemClock.elapsedRealtime();
                    if (wait > 0L) {
                        ShellLog.log("NEW", "Jeda", "Login " + account.name
                                        + " baru saja gagal, ditunggu " + minutes(wait) + " menit",
                                "TUNGGU", "evt=new-jeda-login menit=" + minutes(wait)
                                        + " akun=" + account.name);
                        if (!pauseGame(wait, "Jeda login", "ulangi " + account.name)) {
                            break;
                        }
                    }
                }
                ShellState.activeAccount = account.name;
                ShellState.overlay("stage",
                        "Swap profil\tAkun " + pos
                                + ": " + account.name);
                ShellLog.log("NEW", "Akun",
                        "Memproses " + account.name + " (" + pos + ")", "JALAN",
                        "evt=new-akun akun=" + account.name);
                String swapMessage = profileStore.swapInternal(account);
                if (swapMessage != null) {
                    if (!retryRound) processed++;
                    failedMap.put(account.name, account.name + " (" + swapMessage + ")");
                    InventoryStore.addStats(context, account.name,
                            "Gagal swap", "", "");
                    if ("SWAP".equals(lastFailCode)) sameFailStreak++;
                    else { lastFailCode = "SWAP"; sameFailStreak = 1; }
                    ShellLog.log("NEW", "Swap", "Swap gagal: " + account.name,
                            "GAGAL", "evt=new-swap-gagal " + swapMessage);
                    if (swapMessage.contains("Pulihkan")) {
                        ShellLog.log("NEW", "Berhenti",
                                "Batch berhenti, keadaan profil tidak aman",
                                "GAGAL", "evt=new-batch-berhenti swap-tidak-aman");
                        break;
                    }
                    scheduleRetry(queue, retried, account, "SWAP");
                    continue;
                }
                String outcome = runAccount(account);
                String firstCode = failCode(outcome);
                if (restartInPlace(firstCode) && !stopped()) {
                    // Tingkat 1: restart game sekali, akun sama.
                    // Kode fase login dilewati: log HP 2026-12-21,
                    // sesudah login ditolak restart di tempat hampir
                    // selalu gagal lagi; putaran ulang akhir batch
                    // (10-25 menit kemudian) yang berhasil.
                    ShellLog.log("NEW", "Pulih", "Restart game sekali untuk "
                                    + account.name + " sesudah " + firstCode, "JALAN",
                            "evt=new-restart-sekali kode=" + firstCode
                                    + " akun=" + account.name);
                    ShellState.overlay("stage", "Restart game\tPulih dari " + firstCode);
                    root("stop-game", "", 15000L);
                    outcome = sleep(2500L) ? runAccount(account) : null;
                }
                if ("ERROR_NETWORK".equals(failCode(outcome)) && !stopped()) {
                    // Log HP 2026-12-21: jaringan/server putus untuk
                    // semua akun. Jeda tanpa tap, game ditutup, lalu
                    // ulangi akun yang sama. Tidak memakai jatah
                    // putaran ulang dan tidak dihitung breaker.
                    if (netPauseIndex < NET_PAUSE_MS.length) {
                        long pause = NET_PAUSE_MS[netPauseIndex++];
                        ShellLog.log("NEW", "Jeda jaringan", "Jaringan/server bermasalah, jeda "
                                        + minutes(pause) + " menit lalu ulangi " + account.name,
                                "TUNGGU", "evt=new-jeda-jaringan menit=" + minutes(pause)
                                        + " ke=" + netPauseIndex + " akun=" + account.name);
                        if (pauseGame(pause, "Jeda jaringan", "ulangi " + account.name)) {
                            i--;
                            continue;
                        }
                        outcome = null;
                    } else {
                        ShellLog.log("NEW", "Berhenti",
                                "Jaringan tetap bermasalah sesudah jeda ±27 menit, batch berhenti",
                                "GAGAL", "evt=new-jeda-jaringan-habis akun=" + account.name);
                        if (!retryRound) processed++;
                        failedMap.put(account.name, account.name + " (ERROR_NETWORK)");
                        InventoryStore.addStats(context, account.name,
                                "Gagal ERROR_NETWORK", "", "");
                        break;
                    }
                }
                if (outcome == null) {
                    InventoryStore.addStats(context, account.name,
                            "Dihentikan James", "", "");
                    break;
                }
                if (!retryRound) processed++;
                String stats = "";
                int bar = outcome.indexOf('|');
                if (bar >= 0) {
                    stats = outcome.substring(bar + 1);
                    outcome = outcome.substring(0, bar);
                }
                String result = statsSummary(stats) + (seven.containsKey(account.name)
                        ? " | " + seven.get(account.name) : "");
                statsLines.put(account.name, account.name + " " + result);
                if (outcome.startsWith("GAGAL:")) {
                    String code = outcome.substring(6);
                    failedMap.put(account.name, account.name + " (" + code + ")");
                    // Tingkat 2: satu putaran ulang di akhir batch.
                    scheduleRetry(queue, retried, account, code);
                    if (LOGIN_PHASE_CODES.contains(code)) {
                        loginFailedAt.put(account.name, SystemClock.elapsedRealtime());
                    }
                    InventoryStore.addStats(context, account.name,
                            "Gagal " + code, "", stats);
                    if (code.equals(lastFailCode)) sameFailStreak++;
                    else { lastFailCode = code; sameFailStreak = 1; }
                } else if ("login-only".equals(outcome)) {
                    // Pakai manual: sudah di Lobby, bukan selesai harian.
                    loginReady++;
                    failedMap.remove(account.name);
                    sameFailStreak = 0;
                    AccountDatabaseStore.update(context, account.name,
                            "Login manual overlay", "");
                    ShellLog.log("NEW", "Pakai akun",
                            account.name + " sudah di lobby, silakan main",
                            "OK", "evt=login-only-lobby akun=" + account.name);
                } else if (!isKnownDoneOutcome(outcome)) {
                    failedMap.put(account.name, account.name + " (outcome tidak dikenal: "
                            + outcome + ")");
                    InventoryStore.addStats(context, account.name,
                            "Gagal outcome tidak dikenal", "", stats);
                    ShellLog.log("NEW", "Hasil",
                            account.name + " outcome tidak dikenal, "
                                    + "tidak ditandai selesai",
                            "GAGAL", "evt=new-outcome-asing");
                } else if ("leftover-manual".equals(outcome)) {
                    leftover++;
                    failedMap.remove(account.name);
                    sameFailStreak = 0;
                    // Sisa Gift Box claim manual: terlihat, tidak
                    // ditandai selesai hari ini.
                    InventoryStore.addStats(context, account.name,
                            "Sisa claim manual", "", stats);
                    ShellLog.log("NEW", "Sisa claim manual",
                            account.name + " ada sisa Gift Box untuk kamu claim sendiri. "
                                    + result,
                            "TUNGGU", "evt=new-leftover-manual akun=" + account.name);
                } else {
                    done++;
                    failedMap.remove(account.name);
                    sameFailStreak = 0;
                    InventoryStore.addStats(context, account.name, "Baru", "", stats);
                    profileStore.markDoneToday(account.name);
                    ShellLog.log("NEW", "Selesai",
                            account.name + " selesai. " + result,
                            "OK", "evt=new-akun-selesai outcome=" + outcome
                                    + " stats=" + stats);
                }
                if (!outcome.startsWith("GAGAL:")) {
                    netPauseIndex = 0;
                    streakPauseIndex = 0;
                }
            }
        } finally {
            screen.release();
            failed.clear();
            failed.addAll(failedMap.values());
            try {
                MainActivity.nativeNewStop();
            } catch (Throwable ignored) {
            }
            ShellState.termsHold = false;
            ShellState.overlay("terms-release", "");
            boolean wasStopped = stopped();
            // Berhenti lebih awal (batas 6 jam) bukan "NEW selesai".
            boolean complete = !wasStopped && failed.isEmpty() && processed >= firstPass;
            String summary;
            if (loginOnly) {
                String name = accounts.isEmpty() ? "" : accounts.get(0).name;
                if (wasStopped) {
                    summary = "Pakai akun " + name + " dihentikan James.";
                    ShellState.overlay("stop", "Dihentikan James");
                } else if (loginReady > 0) {
                    summary = name + " sudah di lobby. Silakan main.";
                    ShellState.overlay("stop", summary);
                } else {
                    summary = "Gagal masuk " + name + ": " + join(failed);
                    ShellState.overlay("fail", summary);
                }
            } else if (wasStopped) {
                summary = "NEW dihentikan James. Selesai " + done
                        + ", gagal " + failed.size()
                        + (failed.isEmpty() ? "." : ": " + join(failed));
                ShellState.overlay("stop", "Dihentikan James");
            } else if (complete) {
                summary = "NEW selesai. " + done + " akun selesai, 0 gagal.";
                ShellState.overlay("stop", summary);
            } else {
                summary = "NEW selesai sebagian. Selesai " + done
                        + ", gagal " + failed.size()
                        + (failed.isEmpty() ? "" : ": " + join(failed)) + ".";
                ShellState.overlay("fail", summary);
            }
            if (leftover > 0) {
                summary = summary + " Sisa claim manual: " + leftover + " akun.";
            }
            long sevenGone = seven.values().stream().filter(SEVEN_GONE::equals).count();
            if (sevenGone > 0) {
                summary = summary + " " + SEVEN_GONE + ": " + sevenGone
                        + " akun (cek screenshot lobby di Log).";
            }
            if (processed < firstPass) {
                List<String> rest = new ArrayList<>();
                for (int i = processed; i < firstPass; i++) {
                    rest.add(queue.get(i).name); // urutan antrean, bukan centang
                }
                summary = summary + " Tidak diproses: " + join(rest) + ".";
            }
            if (!statsLines.isEmpty()) {
                summary = summary + " " + join(new ArrayList<>(statsLines.values())) + ".";
            }
            if (!loginOnly) {
                Prefs.saveLastResultNew(context, "Run terakhir: " + summary);
            }
            ShellLog.log("NEW", "Hasil", summary,
                    complete ? "OK" : "GAGAL",
                    "evt=new-hasil selesai=" + done + " gagal=" + failed.size());
            ShellState.notifyChanged();
            if (listener != null) {
                listener.onBatchDone(summary);
            }
            // Release sesudah ringkasan/overlay/log selesai
            // (audit 1.0.8), sebelum jadwal jalan berikutnya.
            ShellState.releaseBot();
            ScheduleManager.onBotFinished(context);
        }
    }

    private static String join(List<String> items) {
        StringBuilder out = new StringBuilder();
        for (String item : items) {
            if (out.length() > 0) {
                out.append(", ");
            }
            out.append(item);
        }
        return out.toString();
    }

    private static boolean isKnownDoneOutcome(String outcome) {
        return "claimed".equals(outcome) || "empty".equals(outcome)
                || "already-claimed".equals(outcome)
                || "giftbox-dilewati".equals(outcome)
                || "leftover-manual".equals(outcome)
                || "selesai".equals(outcome);
    }

    /** Null = dihentikan James; "GAGAL:<kode>" atau outcome selesai.
     *  Error tak terduga hanya menggagalkan akun ini, bukan batch. */
    private String runAccount(ProfileStore.Account account) {
        try {
            return playAccount(account);
        } catch (Throwable error) {
            StackTraceElement[] trace = error.getStackTrace();
            ShellLog.log("NEW", "Gagal", "Error aplikasi: BOT_ERROR", "GAGAL",
                    "evt=new-gagal kode=BOT_ERROR akun=" + account.name
                            + " error=" + error.getClass().getSimpleName()
                            + " di=" + (trace.length > 0 ? trace[0] : "-"));
            return "GAGAL:BOT_ERROR";
        }
    }

    private String playAccount(ProfileStore.Account account) {
        // Stop selama swap berlaku sebelum game dibuka lagi
        // (audit 2026-12-20).
        if (stopped()) {
            return null;
        }
        lastStageText = "";
        root("wake-screen", "", 10000L);
        RootShell.Result launch = root("launch", "", 30000L);
        if (!launch.ok) {
            saveErrorScreenshot(account, "GAME_LAUNCH_FAILED");
            return "GAGAL:GAME_LAUNCH_FAILED";
        }
        ShellLog.log("NEW", "Login", "Game dibuka", "JALAN", "evt=game-launch");
        if (!sleep(600L)) {
            return null;
        }
        try {
            MainActivity.nativeNewStart(claim7d ? 1 : 0, claimGiftBox ? 1 : 0,
                    loginOnly ? 1 : 0);
        } catch (Throwable error) {
            return "GAGAL:ENGINE_TIDAK_TERBACA";
        }
        long deadline = SystemClock.elapsedRealtime()
                + 15L * 60L * 1000L; // loading lama HP asli, jam monotonic
        long aliveCheckAt = 0L;
        int captureFailStreak = 0;
        String lastStage = "";
        String lastStats = "";
        while (!stopped() && SystemClock.elapsedRealtime() < deadline) {
            FrameCapture.Frame captured = FrameCapture.capture(context,
                    action -> root(action, "", 15000L));
            if (captured == null) {
                if (++captureFailStreak >= 5) {
                    return "GAGAL:SCREENSHOT_GAGAL|" + lastStats;
                }
                if (!sleep(300L)) {
                    return null;
                }
                continue;
            }
            captureFailStreak = 0;
            byte[] rgb = captured.rgba;
            int width = captured.width;
            int height = captured.height;
            // Game mati = HP kembali ke layar tegak dan prosesnya
            // hilang. Terms juga tegak, tapi prosesnya hidup.
            long now = SystemClock.elapsedRealtime();
            if (height <= width) {
                aliveCheckAt = 0L;
            } else if (aliveCheckAt == 0L) {
                aliveCheckAt = now + PORTRAIT_CHECK_MS;
            } else if (now >= aliveCheckAt) {
                if (root("verify-stopped", "", 10000L).ok) {
                    return failSafely(account, "Game", "GAME_CLOSED", lastStats);
                }
                aliveCheckAt = now + PORTRAIT_CHECK_MS;
            }
            String raw;
            try {
                raw = MainActivity.nativeNewPoll(rgb, width, height, now);
            } catch (Throwable error) {
                saveErrorScreenshot(account, "ENGINE_TIDAK_TERBACA");
                return "GAGAL:ENGINE_TIDAK_TERBACA";
            }
            String[] lines = raw.split("\n", -1);
            String[] head = lines[0].split("\t", -1);
            boolean errorCapture = false;
            for (int i = 1; i < lines.length; i++) {
                String[] parts = lines[i].split("\t", -1);
                if (parts.length >= 5 && "LOG".equals(parts[0])) {
                    ShellLog.log("NEW", parts[1], parts[2], parts[3], parts[4]);
                    // Screenshot dialog error jaringan bukan layar
                    // gacha: jangan timpa stats-*-gacha.png.
                    if ("error-jaringan-terdeteksi".equals(parts[2])) {
                        errorCapture = true;
                    }
                    // Bukti sisa Gift Box: frame yang sama yang dinilai
                    // engine, disimpan sebelum tap tutup dikirim.
                    if ("giftbox-sisa-claim-manual".equals(parts[2])) {
                        saveGiftEvidence(account);
                    }
                    noteSeven(account, parts[2]);
                } else if (parts.length >= 2 && "STATS".equals(parts[0])) {
                    lastStats = parts[1];
                }
            }
            String kind = head[0];
            if ("TAP".equals(kind) && head.length >= 8) {
                String stage = head[4];
                String detail = head[5];
                updateStage(stage, detail, account);
                setTermsHold("1".equals(head[6]));
                RootShell.Result tap = root("tap", head[1] + "," + head[2], 10000L);
                if (!tap.ok) {
                    if (stopped()) {
                        return null;
                    }
                    saveErrorScreenshot(account, "TAP_GAGAL");
                    return "GAGAL:TAP_GAGAL";
                }
                boolean slept = sleep(parseLong(head[3], 350L));
                if (!head[7].isEmpty()) {
                    return head[7] + "|" + lastStats;
                }
                if (!slept) return null;
            } else if ("SWIPE".equals(kind) && head.length >= 10) {
                updateStage(head[6], head[7], account);
                setTermsHold("1".equals(head[8]));
                root("swipe", head[1] + "," + head[2] + "," + head[3] + ","
                        + head[4] + ",300", 10000L);
                boolean slept = sleep(parseLong(head[5], 350L));
                if (!head[9].isEmpty()) {
                    return head[9] + "|" + lastStats;
                }
                if (!slept) return null;
            } else if ("WAIT".equals(kind) && head.length >= 6) {
                updateStage(head[2], head[3], account);
                setTermsHold("1".equals(head[4]));
                boolean slept = sleep(parseLong(head[1], 300L));
                if (!head[5].isEmpty()) {
                    return head[5] + "|" + lastStats;
                }
                if (!slept) return null;
            } else if ("CAPTURE".equals(kind) && head.length >= 6) {
                updateStage(head[2], head[3], account);
                setTermsHold("1".equals(head[4]));
                if (errorCapture) {
                    saveErrorScreenshot(account, "ERROR_NETWORK_POPUP");
                } else {
                    saveStatsScreenshot(account);
                }
                boolean slept = sleep(parseLong(head[1], 300L));
                if (!head[5].isEmpty()) {
                    return head[5] + "|" + lastStats;
                }
                if (!slept) return null;
            } else if ("BACK".equals(kind) && head.length >= 6) {
                updateStage(head[2], head[3], account);
                setTermsHold("1".equals(head[4]));
                root("back", "", 10000L);
                boolean slept = sleep(parseLong(head[1], 350L));
                if (!head[5].isEmpty()) {
                    return head[5] + "|" + lastStats;
                }
                if (!slept) return null;
            } else if ("DONE".equals(kind)) {
                return (head.length > 1 ? head[1] : "selesai") + "|" + lastStats;
            } else if ("FAIL".equals(kind)) {
                return failSafely(account, head.length > 2 ? head[2] : "Gagal",
                        head.length > 1 ? head[1] : "AUTOMATION_FAILED", lastStats);
            } else {
                if (!sleep(300L)) {
                    return null;
                }
            }
            if (!lastStage.equals(kind)) {
                lastStage = kind;
            }
        }
        if (stopped()) {
            return null;
        }
        saveErrorScreenshot(account, "NEW_ACCOUNT_TIMEOUT");
        return "GAGAL:NEW_ACCOUNT_TIMEOUT|" + lastStats;
    }

    private String failSafely(ProfileStore.Account account, String stage,
                              String code, String stats) {
        saveErrorScreenshot(account, code);
        ShellLog.log("NEW", stage, "Berhenti aman: " + code, "GAGAL",
                "evt=new-gagal kode=" + code + " akun=" + account.name);
        return "GAGAL:" + code + "|" + stats;
    }

    /** Hasil 7D per akun selama batch. "7D diklaim" menang atas hasil
     *  percobaan ulang, yang wajar melihat "sudah diklaim". */
    private final java.util.Map<String, String> seven = new java.util.HashMap<>();
    private boolean sevenEvidence;

    private void noteSeven(ProfileStore.Account account, String action) {
        switch (action) {
            case "7d-tidak-ada":
                seven.putIfAbsent(account.name, SEVEN_GONE);
                saveSevenEvidence(account);
                break;
            case "7d-muncul-lagi":
                seven.remove(account.name, SEVEN_GONE);
                break;
            case "klaim-tiket-7d":
            case "klaim-get-7d":
                seven.put(account.name, "7D diklaim");
                break;
            case "tiket-sudah-di-claim":
                seven.merge(account.name, "7D sudah diklaim",
                        (old, now) -> "7D diklaim".equals(old) ? old : now);
                break;
            default:
                break;
        }
    }

    private String lastStageText = "";

    private void updateStage(String stage, String detail, ProfileStore.Account account) {
        String text = stage + "\t" + account.name + " | " + detail;
        if (text.equals(lastStageText)) {
            return;
        }
        lastStageText = text;
        ShellState.overlay("stage", text);
    }

    private void setTermsHold(boolean hold) {
        if (hold == ShellState.termsHold) {
            return;
        }
        ShellState.termsHold = hold;
        ShellState.overlay(hold ? "terms-acquire" : "terms-release", "");
    }

    private static String statsSummary(String stats) {
        String[] parts = (stats == null ? "" : stats).split(",", -1);
        String level = parts.length > 0 && !parts[0].isEmpty() ? parts[0] : "belum terbaca";
        String ruby = parts.length > 1 && !parts[1].isEmpty() ? parts[1] : "belum terbaca";
        String ticket = parts.length > 2 && !parts[2].isEmpty() ? parts[2] : "belum terbaca";
        return "Level " + level + " | Ruby " + ruby + " | Tiket " + ticket;
    }

    /** Screenshot layar angka menu gacha, terikat nama akun. */
    private void saveStatsScreenshot(ProfileStore.Account account) {
        String safe = account.name.replaceAll("[^A-Za-z0-9._-]", "_")
                + "-" + Integer.toHexString(account.name.hashCode());
        File target = new File(context.getFilesDir(),
                "stats-" + safe + "-gacha.png");
        if (FrameCapture.saveScreenshot(context, target)) {
            ShellLog.log("NEW", "Catat",
                    "Screenshot menu gacha tersimpan: " + target.getName(),
                    "OK", "evt=stats-screenshot berkas=" + target.getName());
        }
    }

    /** Bukti ringan (JPEG setengah resolusi) layar Gift Box saat
     *  bot memutuskan "sisa claim manual". Ikut zip log. */
    private void saveGiftEvidence(ProfileStore.Account account) {
        String safe = account.name.replaceAll("[^A-Za-z0-9._-]", "_")
                + "-" + Integer.toHexString(account.name.hashCode());
        File target = new File(context.getFilesDir(), "gift-" + safe + "-sisa.jpg");
        if (FrameCapture.saveEvidenceJpeg(context, target)) {
            ShellLog.log("NEW", "Gift Box",
                    "Screenshot Gift Box sisa tersimpan: " + target.getName(),
                    "OK", "evt=gift-bukti berkas=" + target.getName());
        }
    }

    /** Satu per batch: cukup untuk mengecek apakah ikon 7D memang
     *  hilang atau templatenya yang meleset. */
    private void saveSevenEvidence(ProfileStore.Account account) {
        if (sevenEvidence) {
            return;
        }
        String safe = account.name.replaceAll("[^A-Za-z0-9._-]", "_")
                + "-" + Integer.toHexString(account.name.hashCode());
        File target = new File(context.getFilesDir(),
                "lobby-" + safe + "-7d-tidak-ada.jpg");
        sevenEvidence = FrameCapture.saveEvidenceJpeg(context, target);
        if (sevenEvidence) {
            ShellLog.log("NEW", "7D",
                    "Screenshot lobby tanpa 7D tersimpan: " + target.getName(),
                    "OK", "evt=7d-bukti berkas=" + target.getName());
        }
    }

    private void saveErrorScreenshot(ProfileStore.Account account, String code) {
        String safe = account.name.replaceAll("[^A-Za-z0-9._-]", "_")
                + "-" + Integer.toHexString(account.name.hashCode());
        File target = new File(context.getFilesDir(),
                "error-" + safe + "-" + code + ".png");
        if (FrameCapture.saveScreenshot(context, target)) {
            ShellLog.log("NEW", "Screenshot error",
                    "Screenshot error tersimpan: " + target.getName(),
                    "GAGAL", "evt=screenshot-error berkas=" + target.getName());
        }
    }

    private static long parseLong(String value, long fallback) {
        try {
            return Long.parseLong(value);
        } catch (Exception error) {
            return fallback;
        }
    }
}
