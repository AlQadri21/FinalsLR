package com.finals.lr.rustshell;

import android.content.Context;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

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

    /** Jeda bertingkat error jaringan per batch (total ±27 menit). */
    private static final long[] NET_PAUSE_MS = {
            2L * 60_000L, 5L * 60_000L, 10L * 60_000L, 10L * 60_000L};

    /** Kode gagal fase login: tidak restart di tempat, langsung
     *  dijadwalkan ulang di akhir batch. */
    private static final java.util.Set<String> LOGIN_PHASE_CODES =
            new java.util.HashSet<>(java.util.Arrays.asList(
                    "TAP_TO_START_STUCK", "GUEST_LOGIN_STUCK", "LOGIN_REJECTED",
                    "TERMS_STUCK", "TERMS_REPEATED"));

    /** "GAGAL:KODE|stats" -> "KODE"; selain gagal -> "". */
    private static String failCode(String outcome) {
        if (outcome == null || !outcome.startsWith("GAGAL:")) {
            return "";
        }
        return outcome.substring(6).split("\\|", 2)[0];
    }

    private boolean sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            if (stopped()) {
                return false;
            }
            try {
                Thread.sleep(Math.min(100L, end - System.currentTimeMillis()));
            } catch (InterruptedException error) {
                return false;
            }
        }
        return !stopped();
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
        long batchDeadline = android.os.SystemClock.elapsedRealtime()
                + 6L * 60L * 60L * 1000L;
        List<String> failed = new ArrayList<>();
        List<String> statsLines = new ArrayList<>();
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
        ShellState.running = true;
        // "Pakai & masuk" bukan run batch: penanda run tidak
        // digeser, supaya screenshot error batch tetap ikut zip
        // (laporan HP 2026-12-21: "disertakan: 0").
        if (!loginOnly) {
            Prefs.markRunStarted(context);
        }
        // stopRequested hanya direset tryAcquireBot (audit 1.0.8).
        ShellState.mode = "NEW";
        ShellState.overlay("start-new", loginOnly ? "Pakai akun" : "Menyiapkan akun");
        ShellLog.log("NEW", "Mulai", accounts.size() + " akun dicentang diproses",
                "JALAN", "evt=new-mulai akun=" + accounts.size());
        try {
            for (int i = 0; i < queue.size(); i++) {
                if (stopped()) {
                    break;
                }
                if (android.os.SystemClock.elapsedRealtime() >= batchDeadline) {
                    ShellLog.log("NEW", "Berhenti",
                            "Budget batch 6 jam tercapai, sisa akun tidak diproses",
                            "GAGAL", "evt=new-batch-cap");
                    break;
                }
                if (sameFailStreak >= 3) {
                    ShellLog.log("NEW", "Berhenti",
                            "3 akun gagal beruntun kode sama " + lastFailCode
                                    + ", batch berhenti supaya tidak mengunci semalaman",
                            "GAGAL", "evt=new-circuit-breaker kode=" + lastFailCode);
                    break;
                }
                ProfileStore.Account account = queue.get(i);
                final boolean retryRound = i >= firstPass;
                final String pos = retryRound ? "ulang" : (i + 1) + "/" + accounts.size();
                if (retryRound) {
                    ShellLog.log("NEW", "Pulih", "Putaran ulang: " + account.name,
                            "JALAN", "evt=new-putaran-ulang akun=" + account.name);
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
                    continue;
                }
                String outcome = runAccount(account);
                String netCode = failCode(outcome);
                if ("ERROR_NETWORK".equals(netCode) && !stopped()) {
                    // Log HP 2026-12-21: jaringan/server putus untuk
                    // semua akun. Jeda tanpa tap, game ditutup, lalu
                    // ulangi akun yang sama. Tidak memakai jatah
                    // putaran ulang dan tidak dihitung breaker.
                    if (netPauseIndex < NET_PAUSE_MS.length) {
                        long pause = NET_PAUSE_MS[netPauseIndex++];
                        ShellLog.log("NEW", "Jeda jaringan", "Jaringan/server bermasalah, jeda "
                                        + (pause / 60000L) + " menit lalu ulangi " + account.name,
                                "TUNGGU", "evt=new-jeda-jaringan menit=" + (pause / 60000L)
                                        + " ke=" + netPauseIndex + " akun=" + account.name);
                        ShellState.overlay("stage", "Jeda jaringan\t"
                                + (pause / 60000L) + " menit, lalu ulangi " + account.name);
                        root("stop-game", "", 15000L);
                        if (sleep(pause)) {
                            i--;
                            continue;
                        }
                        outcome = null;
                    } else {
                        ShellLog.log("NEW", "Berhenti",
                                "Jaringan tetap bermasalah sesudah jeda ±27 menit, batch berhenti",
                                "GAGAL", "evt=new-jeda-jaringan-habis akun=" + account.name);
                        failedMap.put(account.name, account.name + " (ERROR_NETWORK)");
                        InventoryStore.addStats(context, account.name,
                                "Gagal ERROR_NETWORK", "", "");
                        break;
                    }
                }
                if (outcome != null && outcome.startsWith("GAGAL:") && !stopped()
                        && !LOGIN_PHASE_CODES.contains(failCode(outcome))) {
                    // Tingkat 1: restart game sekali, akun sama.
                    // Kode fase login dilewati: log HP 2026-12-21,
                    // sesudah login ditolak restart di tempat hampir
                    // selalu gagal lagi; putaran ulang akhir batch
                    // (10-25 menit kemudian) yang berhasil.
                    String firstCode = outcome.substring(6).split("\\|", 2)[0];
                    ShellLog.log("NEW", "Pulih", "Restart game sekali untuk "
                                    + account.name + " sesudah " + firstCode, "JALAN",
                            "evt=new-restart-sekali kode=" + firstCode
                                    + " akun=" + account.name);
                    ShellState.overlay("stage", "Restart game\tPulih dari " + firstCode);
                    root("stop-game", "", 15000L);
                    outcome = sleep(2500L) ? runAccount(account) : null;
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
                statsLines.removeIf(line -> line.startsWith(account.name + " "));
                statsLines.add(account.name + " " + statsSummary(stats));
                if (outcome.startsWith("GAGAL:")) {
                    String code = outcome.substring(6);
                    failedMap.put(account.name, account.name + " (" + code + ")");
                    // Tingkat 2: satu putaran ulang di akhir batch.
                    if (!loginOnly && !retryRound && retried.add(account.name)) {
                        queue.add(account);
                        ShellLog.log("NEW", "Pulih", account.name
                                        + " dijadwalkan ulang di akhir batch", "TUNGGU",
                                "evt=new-jadwal-ulang kode=" + code + " akun=" + account.name);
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
                                    + statsSummary(stats),
                            "TUNGGU", "evt=new-leftover-manual akun=" + account.name);
                } else {
                    done++;
                    failedMap.remove(account.name);
                    sameFailStreak = 0;
                    InventoryStore.addStats(context, account.name, "Baru", "", stats);
                    profileStore.markDoneToday(account.name);
                    ShellLog.log("NEW", "Selesai",
                            account.name + " selesai. " + statsSummary(stats),
                            "OK", "evt=new-akun-selesai outcome=" + outcome
                                    + " stats=" + stats);
                }
            }
        } finally {
            failed.clear();
            failed.addAll(failedMap.values());
            try {
                MainActivity.nativeNewStop();
            } catch (Throwable ignored) {
            }
            ShellState.termsHold = false;
            ShellState.overlay("terms-release", "");
            boolean wasStopped = stopped();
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
            } else if (failed.isEmpty()) {
                summary = "NEW selesai. " + done + " akun selesai, 0 gagal.";
                ShellState.overlay("stop", summary);
            } else {
                summary = "NEW selesai sebagian. Selesai " + done
                        + ", gagal " + failed.size() + ": " + join(failed);
                ShellState.overlay("fail", summary);
            }
            if (leftover > 0) {
                summary = summary + " Sisa claim manual: " + leftover + " akun.";
            }
            if (processed < accounts.size()) {
                List<String> rest = new ArrayList<>();
                for (int i = processed; i < accounts.size(); i++) {
                    rest.add(accounts.get(i).name);
                }
                summary = summary + " Tidak diproses: " + join(rest) + ".";
            }
            if (!statsLines.isEmpty()) {
                summary = summary + " " + join(statsLines) + ".";
            }
            if (!loginOnly) {
                Prefs.saveLastResultNew(context, "Run terakhir: " + summary);
            }
            ShellLog.log("NEW", "Hasil", summary,
                    failed.isEmpty() && !wasStopped ? "OK" : "GAGAL",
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

    /** Null = dihentikan James; "GAGAL:<kode>" atau outcome selesai. */
    private String runAccount(ProfileStore.Account account) {
        // Stop selama swap berlaku sebelum game dibuka lagi
        // (audit 2026-12-20).
        if (stopped()) {
            return null;
        }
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
        long deadline = android.os.SystemClock.elapsedRealtime()
                + 15L * 60L * 1000L; // loading lama HP asli, jam monotonic
        int captureFailStreak = 0;
        String lastStage = "";
        String lastStats = "";
        while (!stopped() && android.os.SystemClock.elapsedRealtime() < deadline) {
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
            String raw;
            try {
                raw = MainActivity.nativeNewPoll(rgb, width, height,
                        System.currentTimeMillis());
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
                ShellLog.log("NEW", "Catat", "Keluar menu gacha tanpa pull",
                        "OK", "evt=stats-back akun=" + account.name);
                boolean slept = sleep(parseLong(head[1], 350L));
                if (!head[5].isEmpty()) {
                    return head[5] + "|" + lastStats;
                }
                if (!slept) return null;
            } else if ("DONE".equals(kind)) {
                return (head.length > 1 ? head[1] : "selesai") + "|" + lastStats;
            } else if ("FAIL".equals(kind)) {
                String code = head.length > 1 ? head[1] : "AUTOMATION_FAILED";
                saveErrorScreenshot(account, code);
                ShellLog.log("NEW", head.length > 2 ? head[2] : "Gagal",
                        "Berhenti aman: " + code, "GAGAL",
                        "evt=new-gagal kode=" + code + " akun=" + account.name);
                return "GAGAL:" + code + "|" + lastStats;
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
