package com.finals.lr.rustshell;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Log rapi tahap shell: satu baris per kejadian, bahasa manusia dulu,
 * evt ringkas di belakang. Format dan redaksi diputuskan core Rust
 * (nativeReadableLog); shell hanya menyimpan dan menampilkan.
 * Isi file profil tidak pernah masuk log.
 */
final class ShellLog {
    private static final int MAX_LINES = 300;
    private static final StringBuilder BUFFER = new StringBuilder();
    private static File logFile;

    private ShellLog() {
    }

    static synchronized void init(Context context) {
        if (logFile == null) {
            logFile = new File(context.getFilesDir(), "shell-log.txt");
            // Log lama dimuat lagi supaya hasil run tidak hilang
            // sesudah aplikasi ditutup/dibuka.
            if (BUFFER.length() == 0 && logFile.exists()) {
                try {
                    byte[] all = java.nio.file.Files.readAllBytes(logFile.toPath());
                    int from = Math.max(0, all.length - 256 * 1024);
                    byte[] bytes = java.util.Arrays.copyOfRange(all, from, all.length);
                    String text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
                    BUFFER.append(text);
                    trimBuffer();
                } catch (Exception ignored) {
                }
            }
        }
    }

    static File logFile() {
        return logFile;
    }

    /** Log penuh tersensor untuk ekspor (redaksi core Rust).
     *  Fail-closed (audit 1.0.8): redaksi gagal = ekspor batal,
     *  bukan teks tanpa sensor yang ikut terkirim. */
    static String redactedText() {
        String full = text();
        try {
            String redacted = MainActivity.nativeRedactLog(full);
            if (redacted == null) {
                throw new IllegalStateException("redaksi log kosong");
            }
            return redacted;
        } catch (Throwable error) {
            throw new IllegalStateException(
                    "Redaksi log gagal, ekspor dibatalkan demi keamanan.", error);
        }
    }

    static void log(String feature, String stage, String action, String result, String evidence) {
        String time = new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date());
        String line;
        try {
            line = MainActivity.nativeReadableLog(time, feature, stage, action, result, evidence);
        } catch (Throwable error) {
            line = time + " " + feature + " | " + stage + " | " + action + " | " + result;
        }
        synchronized (ShellLog.class) {
            BUFFER.append(line).append('\n');
            trimBuffer();
            if (logFile != null) {
                try {
                    if (logFile.length() > 2L * 1024 * 1024) {
                        byte[] all = java.nio.file.Files.readAllBytes(logFile.toPath());
                        int from = Math.max(0, all.length - 512 * 1024);
                        java.nio.file.Files.write(logFile.toPath(),
                                java.util.Arrays.copyOfRange(all, from, all.length));
                    }
                } catch (Exception ignored) {
                }
                try (FileWriter writer = new FileWriter(logFile, true)) {
                    writer.write(line);
                    writer.write('\n');
                } catch (Exception ignored) {
                    // Log gagal ditulis tidak boleh menjatuhkan bot.
                }
            }
        }
        ShellState.notifyChanged();
    }

    private static void trimBuffer() {
        int lines = 0;
        for (int i = BUFFER.length() - 1; i >= 0; i--) {
            if (BUFFER.charAt(i) == '\n') {
                lines++;
                if (lines > MAX_LINES) {
                    BUFFER.delete(0, i + 1);
                    return;
                }
            }
        }
    }

    static synchronized String text() {
        return BUFFER.length() == 0 ? "Belum ada catatan." : BUFFER.toString();
    }

    /** Tampilan ringkas dari core: 8 baris manusia terakhir tanpa evt.
     *  Log penuh tetap tersedia lewat text() untuk diagnosis. */
    static String summary() {
        String full = text();
        try {
            return MainActivity.nativeLogSummary(full);
        } catch (Throwable error) {
            return full;
        }
    }
}
