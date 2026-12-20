package com.finals.lr.rustshell;

import android.content.Context;
import android.content.SharedPreferences;

/** Pengaturan persisten shell. Keputusan bot tetap di core Rust;
 *  kelas ini hanya menyimpan pilihan James dan hasil terakhir. */
final class Prefs {
    static final String NAME = "rustshell";

    private Prefs() {
    }

    static SharedPreferences of(Context context) {
        return context.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    static String lastResultNew(Context context) {
        return of(context).getString("last_result_new", "Belum ada hasil NEW.");
    }

    static String lastResultReroll(Context context) {
        return of(context).getString("last_result_reroll", "Belum ada hasil REROLL.");
    }

    static void saveLastResultNew(Context context, String summary) {
        of(context).edit().putString("last_result_new", summary).apply();
        ShellState.lastResultNew = summary;
        ShellState.lastResult = summary;
    }

    static void saveLastResultReroll(Context context, String summary) {
        of(context).edit().putString("last_result_reroll", summary).apply();
        ShellState.lastResultReroll = summary;
        ShellState.lastResult = summary;
    }

    /** Awal run bot terakhir: zip log hanya menyertakan
     *  screenshot error run itu, bukan tumpukan run lama. */
    static long lastRunStartedMs(Context context) {
        try {
            return of(context).getLong("last_run_started_ms", 0L);
        } catch (ClassCastException error) {
            return 0L;
        }
    }

    static void markRunStarted(Context context) {
        of(context).edit()
                .putLong("last_run_started_ms", System.currentTimeMillis())
                .commit();
    }

    static String rerollTargets(Context context) {
        return of(context).getString("reroll_targets", "izuku\nkatsuki\nshoto");
    }

    static int rerollMaxAttempts(Context context) {
        return of(context).getInt("reroll_max_attempts", 20);
    }

    static boolean rerollPullSingle(Context context) {
        return of(context).getBoolean("reroll_pull_single", false);
    }

    static String rerollBackupFolder(Context context) {
        return of(context).getString("reroll_backup_folder", "/sdcard/BackupLR");
    }

    static boolean rerollResetSession(Context context) {
        return of(context).getBoolean("reroll_reset_session", true);
    }

    static boolean rerollBannerConfirmed(Context context) {
        return of(context).getBoolean("reroll_banner_confirmed", false);
    }

    /** Kapan banner terakhir dikonfirmasi (ms), 0 bila belum pernah
     *  tercatat (mis. konfirmasi lama sebelum timestamp ada). */
    static long rerollBannerConfirmedAt(Context context) {
        try {
            return of(context).getLong("reroll_banner_confirmed_at", 0L);
        } catch (ClassCastException error) {
            return 0L;
        }
    }

    static void confirmRerollBanner(Context context) {
        of(context).edit()
                .putBoolean("reroll_banner_confirmed", true)
                .putLong("reroll_banner_confirmed_at", System.currentTimeMillis())
                .putString("reroll_banner_targets", rerollTargets(context))
                .commit();
    }

    /** Konfirmasi banner hanya berlaku hari yang sama dan untuk
     *  daftar target yang sama (audit 1.0.6). */
    static boolean rerollBannerStillValid(Context context) {
        if (!rerollBannerConfirmed(context)) return false;
        long at = rerollBannerConfirmedAt(context);
        if (at <= 0) return false;
        java.util.Calendar a = java.util.Calendar.getInstance();
        a.setTimeInMillis(at);
        java.util.Calendar b = java.util.Calendar.getInstance();
        boolean sameDay = a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)
                && a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR);
        String bound = of(context).getString("reroll_banner_targets", "");
        return sameDay && rerollTargets(context).equals(bound);
    }

    static void clearRerollBannerConfirmation(Context context) {
        of(context).edit()
                .putBoolean("reroll_banner_confirmed", false)
                .remove("reroll_banner_confirmed_at")
                .apply();
    }

    /** State anti-loss REROLL (serialize core, ter-escape satu baris). */
    static String rerollState(Context context) {
        return of(context).getString("reroll_state", "");
    }

    /** Commit sinkron: state anti-loss harus durable sebelum
     *  tap pull/reset dikeluarkan (audit 1.0.6). */
    static boolean saveRerollState(Context context, String state) {
        return of(context).edit()
                .putString("reroll_state", state == null ? "" : state).commit();
    }

    static boolean clearRerollState(Context context) {
        return of(context).edit().remove("reroll_state").commit();
    }

    /** Arsip tertunda: pull tercatat tapi belum terbukti terarsip. */
    static boolean rerollArchivePending(Context context) {
        String state = rerollState(context);
        return state.contains("pull_recorded=1")
                && state.contains("archive_proven=0");
    }

    static int installedPackVersion(Context context) {
        return of(context).getInt("ota_pack_version", 1);
    }

    static void saveInstalledPackVersion(Context context, int packVersion) {
        of(context).edit().putInt("ota_pack_version", packVersion).apply();
    }
}
