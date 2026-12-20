package com.finals.lr.rustshell;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Jadwal NEW harian. Keputusan (kapan jalan, catch-up sesudah
 * reboot, selalu NEW) dari core Rust schedule.rs; shell hanya
 * memasang AlarmManager dan menyimpan config + last_fired.
 * REROLL tidak pernah dijadwalkan.
 */
final class ScheduleManager {
    private static final int REQUEST_ALARM = 77;

    private ScheduleManager() {
    }

    static boolean enabled(Context context) {
        return Prefs.of(context).getBoolean("schedule_enabled", false);
    }

    static int hour(Context context) {
        return Prefs.of(context).getInt("schedule_hour", 7);
    }

    static int minute(Context context) {
        return Prefs.of(context).getInt("schedule_minute", 0);
    }

    static void save(Context context, boolean enabled, int hour, int minute) {
        Prefs.of(context).edit()
                .putBoolean("schedule_enabled", enabled)
                .putInt("schedule_hour", hour)
                .putInt("schedule_minute", minute)
                .apply();
        if (enabled) {
            // Aktifkan/ubah jam: tidak ada catch-up untuk jam yang
            // sudah lewat sebelum perubahan (aturan core).
            Prefs.of(context).edit().putLong("schedule_last_fired",
                    mostRecentOrNow(context)).commit();
        }
        arm(context);
    }

    private static long mostRecentOrNow(Context context) {
        // Tandai jadwal terakhir sebagai sudah jalan supaya jalan
        // pertama adalah jadwal berikutnya.
        String saved = savedString(context);
        long now = System.currentTimeMillis();
        try {
            String eval = MainActivity.nativeScheduleEval(saved, now, -1L, "");
            String[] parts = eval.split("\t", -1);
            if (parts.length >= 2 && "WAIT".equals(parts[0])) {
                long next = Long.parseLong(parts[1]);
                return next - 86_400_000L;
            }
        } catch (Exception ignored) {
        }
        return now;
    }

    static String savedString(Context context) {
        int offsetMinutes = TimeZone.getDefault()
                .getOffset(System.currentTimeMillis()) / 60_000;
        try {
            return MainActivity.nativeScheduleSaved(
                    enabled(context) ? 1 : 0, hour(context), minute(context),
                    offsetMinutes);
        } catch (Throwable error) {
            return "v1;enabled=0;hour=7;minute=0;offset=480";
        }
    }

    static long nextRunMs(Context context) {
        try {
            return Long.parseLong(MainActivity.nativeScheduleNext(
                    savedString(context), System.currentTimeMillis()));
        } catch (Exception error) {
            return -1L;
        }
    }

    static String nextRunText(Context context) {
        if (!enabled(context)) {
            return "Jadwal NEW mati.";
        }
        long next = nextRunMs(context);
        if (next < 0) {
            return "Jadwal NEW aktif, jam berikutnya tidak terbaca.";
        }
        String when = new SimpleDateFormat("EEEE dd MMM HH:mm", Locale.forLanguageTag("id-ID"))
                .format(new Date(next));
        return "Jadwal NEW berikutnya: " + when
                + ". Jadwal selalu menjalankan NEW, tidak pernah REROLL.";
    }

    private static PendingIntent alarmIntent(Context context) {
        Intent intent = new Intent(context, ScheduleReceiver.class)
                .setAction("com.finals.lr.rustshell.SCHEDULE_NEW");
        return PendingIntent.getBroadcast(context, REQUEST_ALARM, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** Pasang alarm untuk jalan berikutnya. Aman dipanggil ulang. */
    static void arm(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        PendingIntent pending = alarmIntent(context);
        if (!enabled(context)) {
            alarms.cancel(pending);
            return;
        }
        long next = nextRunMs(context);
        if (next < 0) {
            alarms.cancel(pending);
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 31 && alarms.canScheduleExactAlarms()) {
                alarms.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, next, pending);
            } else if (Build.VERSION.SDK_INT >= 23) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending);
            } else {
                alarms.set(AlarmManager.RTC_WAKEUP, next, pending);
            }
        } catch (Exception error) {
            ShellLog.log("JADWAL", "Alarm", "Alarm jadwal gagal dipasang", "GAGAL",
                    "evt=jadwal-alarm-gagal");
        }
    }

    private static void armRetry(Context context, long delayMs) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) {
            return;
        }
        long when = System.currentTimeMillis() + delayMs;
        try {
            if (Build.VERSION.SDK_INT >= 23) {
                alarms.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP, when, alarmIntent(context));
            } else {
                alarms.set(AlarmManager.RTC_WAKEUP, when, alarmIntent(context));
            }
        } catch (Exception ignored) {
        }
    }

    /**
     * Evaluasi jadwal sekarang (alarm bunyi / boot / bot selesai).
     * RUN dicatat fired sebelum bot mulai supaya reboot tidak
     * mengulang; BLOCKED tidak dicatat, dievaluasi lagi nanti.
     */
    static synchronized void evaluate(Context context) {
        Context app = context.getApplicationContext();
        ShellLog.init(app);
        if (!enabled(app)) {
            arm(app);
            return;
        }
        long lastFired = Prefs.of(app).getLong("schedule_last_fired", -1L);
        String running = (ShellState.running || ShellState.swapping) ? ShellState.mode : "";
        String eval;
        try {
            eval = MainActivity.nativeScheduleEval(
                    savedString(app), System.currentTimeMillis(), lastFired, running);
        } catch (Throwable error) {
            ShellLog.log("JADWAL", "Evaluasi", "Keputusan jadwal tidak terbaca", "GAGAL",
                    "evt=jadwal-eval-gagal");
            return;
        }
        String[] parts = eval.split("\t", -1);
        String decision = parts[0];
        if ("RUN".equals(decision) && parts.length >= 3) {
            long scheduledFor = Long.parseLong(parts[2]);
            String blocked = ShellState.recoveryBlockReason(app);
            if (blocked != null) {
                ShellLog.log("JADWAL", "Tunggu", blocked, "TUNGGU",
                        "evt=jadwal-recovery-gate");
                armRetry(app, 5 * 60_000L);
                return;
            }
            try {
                Intent service = new Intent(app, OverlayService.class)
                        .setAction(OverlayService.ACTION_START_SCHEDULED_NEW);
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    app.startForegroundService(service);
                } else {
                    app.startService(service);
                }
            } catch (Exception error) {
                ShellLog.log("JADWAL", "Mulai",
                        "Service jadwal gagal dimulai, dicoba lagi 5 menit",
                        "GAGAL", "evt=jadwal-start-gagal");
                armRetry(app, 5 * 60_000L);
                return;
            }
            // Catat fired hanya sesudah start diterima, commit sinkron.
            Prefs.of(app).edit().putLong("schedule_last_fired", scheduledFor).commit();
            ShellLog.log("JADWAL", "Mulai", "Jadwal menjalankan NEW", "JALAN",
                    "evt=jadwal-run-new");
            arm(app);
        } else if ("BLOCKED".equals(decision)) {
            ShellLog.log("JADWAL", "Tunggu",
                    "Jadwal NEW menunggu bot lain selesai", "TUNGGU",
                    "evt=jadwal-blocked");
            armRetry(app, 5 * 60_000L);
        } else {
            arm(app);
        }
    }

    /** Bot selesai: jadwal yang tertahan bot lain dievaluasi lagi. */
    static void onBotFinished(Context context) {
        evaluate(context);
    }
}

/** Alarm jadwal NEW bunyi. */
final class ScheduleReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        ScheduleManager.evaluate(context);
    }
}

/** Sesudah reboot / aplikasi diperbarui: alarm dipasang lagi dan
 *  jadwal terlewat dievaluasi catch-up satu kali oleh core. */
final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        ScheduleManager.evaluate(context);
    }
}
