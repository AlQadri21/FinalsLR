package com.finals.lr.rustshell;

import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Keadaan shell yang dibaca UI dan overlay. Keputusan overlay
 * (tampil/sembunyi, anti-kedip, Terms hold) tetap di core Rust lewat
 * nativeOverlayCommand; kelas ini hanya cermin untuk shell.
 */
final class ShellState {
    interface Listener {
        void onChanged();
    }

    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    static volatile boolean running;
    static volatile boolean swapping;
    static volatile boolean stopRequested;
    static volatile boolean termsHold;
    static volatile java.util.List<ProfileStore.Account> pendingAccounts;
    static volatile boolean pendingClaim7d = true;
    static volatile boolean pendingClaimGiftBox = true;
    /** Pakai manual overlay: swap + login sampai Lobby saja. */
    static volatile boolean pendingLoginOnly = false;
    static volatile String mode = "NEW";
    static volatile String activeAccount = "";
    static volatile String lastResult = "Belum ada hasil run.";
    static volatile String lastResultNew = "Belum ada hasil NEW.";
    static volatile String lastResultReroll = "Belum ada hasil REROLL.";
    // Konfigurasi REROLL yang menunggu dijalankan OverlayService.
    static volatile String pendingRerollTargets = "";
    static volatile int pendingRerollMaxAttempts = 20;
    static volatile boolean pendingRerollPullSingle;
    static volatile String pendingRerollBackupFolder = "/sdcard/BackupLR";
    static volatile boolean pendingRerollResetSession = true;
    static volatile boolean pendingRerollBannerConfirmed;
    static volatile boolean pendingRerollResetConfirmed;

    private ShellState() {
    }

    static void addListener(Listener listener) {
        LISTENERS.addIfAbsent(listener);
    }

    static void removeListener(Listener listener) {
        LISTENERS.remove(listener);
    }

    /** Klaim satu-bot secara atomik sebelum thread dibuat
     *  (audit 1.0.6: flag lama diset di thread anak, dua start
     *  beruntun sama-sama lolos). */
    static synchronized boolean tryAcquireBot(String botMode) {
        if (running || swapping) return false;
        running = true;
        mode = botMode;
        stopRequested = false;
        return true;
    }

    static synchronized boolean tryAcquireSwap() {
        if (running || swapping) return false;
        swapping = true;
        return true;
    }

    static void releaseBot() {
        synchronized (ShellState.class) { running = false; }
        notifyChanged(); // overlay: munculkan lagi switcher ‹ ›
    }
    static void releaseSwap() {
        synchronized (ShellState.class) { swapping = false; }
        notifyChanged();
    }

    /** Gerbang pemulihan lintas mode: arsip pull tertunda atau
     *  swap terputus mengunci NEW/REROLL/swap/restore/jadwal
     *  sampai pemulihan selesai. Null = boleh jalan. */
    static String recoveryBlockReason(android.content.Context context) {
        if (Prefs.rerollArchivePending(context)) {
            return "Arsip REROLL sesudah pull belum terbukti. "
                    + "Pakai Ulangi backup/arsip dulu, jangan mulai bot/swap lain.";
        }
        String journal = Prefs.of(context).getString("swap_journal_backup", "");
        if (journal != null && !journal.isEmpty()) {
            return "Swap profil terputus belum dipulihkan. "
                    + "Pakai Pulihkan backup terakhir dulu, jangan mulai bot/swap lain.";
        }
        String state = Prefs.rerollState(context);
        if (state != null && !state.isEmpty()
                && !state.contains("phase=")) {
            return "State REROLL tidak terbaca. Jangan reset; "
                    + "arsip manual dulu lalu hubungi log.";
        }
        return null;
    }

    private static volatile long lastNotifyMs;
    private static volatile boolean trailingPending;
    private static final android.os.Handler MAIN =
            new android.os.Handler(android.os.Looper.getMainLooper());

    /** UI/overlay tidak boleh memperlambat bot: redraw dibatasi
     *  4x/detik. State-nya sendiri selalu terbaru saat dibaca. */
    static void notifyChanged() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastNotifyMs < 250L) {
            // Jangan buang perubahan terakhir: satu redraw susulan.
            if (!trailingPending) {
                trailingPending = true;
                MAIN.postDelayed(() -> {
                    trailingPending = false;
                    lastNotifyMs = 0L;
                    notifyChanged();
                }, 300L);
            }
            return;
        }
        lastNotifyMs = now;
        for (Listener listener : LISTENERS) {
            try {
                listener.onChanged();
            } catch (Throwable ignored) {
                // Listener UI yang mati tidak boleh menjatuhkan service.
            }
        }
    }

    /** Peek render overlay dari core (tidak mengonsumsi perubahan): visible, title, detail, stopEnabled, changed. */
    static String[] overlayRender() {
        try {
            String raw = MainActivity.nativeOverlayCommand("peek", "");
            String[] parts = raw.split("\t", -1);
            if (parts.length == 5) {
                return parts;
            }
        } catch (Throwable ignored) {
            // Core tidak terbaca: overlay sembunyi aman.
        }
        return new String[]{"0", "FinalsLR | Siap", "Core tidak terbaca", "0", "1"};
    }

    /** Render overlay yang mengonsumsi perubahan (anti-kedip nyata):
     *  hanya OverlayService yang memanggil ini, UI memakai peek. */
    static String[] overlayRenderConsume() {
        try {
            String raw = MainActivity.nativeOverlayCommand("render", "");
            String[] parts = raw.split("\t", -1);
            if (parts.length == 5) {
                return parts;
            }
        } catch (Throwable ignored) {
        }
        return new String[]{"0", "FinalsLR | Siap", "Core tidak terbaca", "0", "1"};
    }

    static void overlay(String action, String arg) {
        try {
            MainActivity.nativeOverlayCommand(action, arg == null ? "" : arg);
        } catch (Throwable ignored) {
            // Keputusan overlay gagal dibaca tidak boleh menjatuhkan shell.
        }
        notifyChanged();
    }
}
