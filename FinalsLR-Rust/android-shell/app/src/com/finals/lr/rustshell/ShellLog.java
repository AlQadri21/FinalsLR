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
    /** Tampilan di layar saja. Ekspor zip membaca berkas penuh. */
    private static final int MAX_LINES = 300;
    /** Berkas log: satu batch 61 akun ~1 MB. Dipangkas ke 3 MB
     *  terakhir bila lewat 6 MB, jadi minimal dua batch utuh
     *  (laporan HP 2026-12-21: zip cuma memuat 300 baris, 3 akun). */
    private static final long FILE_MAX_BYTES = 6L * 1024 * 1024;
    private static final int FILE_KEEP_BYTES = 3 * 1024 * 1024;
    private static final StringBuilder BUFFER = new StringBuilder();
    private static File logFile;
    private static String lastDay;

    private ShellLog() {
    }

    static synchronized void init(Context context) {
        if (logFile == null) {
            logFile = new File(context.getFilesDir(), "shell-log.txt");
            // Log lama dimuat lagi supaya hasil run tidak hilang
            // sesudah aplikasi ditutup/dibuka.
            if (BUFFER.length() == 0 && logFile.exists()) {
                // Hanya ekor 256 KB yang dibaca (file bisa 6 MB; ini
                // jalan di thread UI saat app dibuka).
                try (java.io.RandomAccessFile raf =
                             new java.io.RandomAccessFile(logFile, "r")) {
                    long length = raf.length();
                    long from = Math.max(0, length - 256 * 1024);
                    byte[] bytes = new byte[(int) (length - from)];
                    raf.seek(from);
                    raf.readFully(bytes);
                    int start = 0;
                    if (from > 0) {
                        // Potong sampai awal baris: tidak ada baris/UTF-8 terpotong.
                        while (start < bytes.length && bytes[start] != '\n') start++;
                        if (start < bytes.length) start++;
                    }
                    String text = new String(bytes, start, bytes.length - start,
                            java.nio.charset.StandardCharsets.UTF_8);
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
        String full = fileText();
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

    /** Sensor buffer layar (300 baris) untuk Salin/Bagikan:
     *  berkas penuh bisa MB-an dan menjatuhkan clipboard/intent. */
    static String redactedScreenText() {
        try {
            String redacted = MainActivity.nativeRedactLog(text());
            if (redacted == null) {
                throw new IllegalStateException("redaksi log kosong");
            }
            return redacted;
        } catch (Throwable error) {
            throw new IllegalStateException(
                    "Redaksi log gagal, dibatalkan demi keamanan.", error);
        }
    }

    /** Hapus log layar + berkas. Baris tanggal ditulis ulang di
     *  catatan berikutnya. */
    static synchronized boolean clear() {
        BUFFER.setLength(0);
        lastDay = null;
        if (logFile != null && logFile.exists()) {
            return logFile.delete();
        }
        return true;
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
            // Jam saja tidak cukup bila berkas memuat beberapa hari:
            // baris tanggal ditulis saat hari berganti / app dibuka.
            String day = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            String dayLine = null;
            if (!day.equals(lastDay)) {
                lastDay = day;
                dayLine = "=== Tanggal " + day + " ===";
                BUFFER.append(dayLine).append('\n');
            }
            BUFFER.append(line).append('\n');
            trimBuffer();
            if (logFile != null) {
                try {
                    if (logFile.length() > FILE_MAX_BYTES) {
                        byte[] all = java.nio.file.Files.readAllBytes(logFile.toPath());
                        int from = Math.max(0, all.length - FILE_KEEP_BYTES);
                        // Potong di awal baris, bukan di tengah baris/UTF-8.
                        while (from > 0 && from < all.length && all[from - 1] != '\n') {
                            from++;
                        }
                        java.nio.file.Files.write(logFile.toPath(),
                                java.util.Arrays.copyOfRange(all, from, all.length));
                    }
                } catch (Exception ignored) {
                }
                try (FileWriter writer = new FileWriter(logFile, true)) {
                    if (dayLine != null) {
                        writer.write(dayLine);
                        writer.write('\n');
                    }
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

    /** Isi berkas log penuh (maks 6 MB) untuk ekspor; buffer
     *  layar bila berkas belum ada atau gagal dibaca. */
    static synchronized String fileText() {
        if (logFile != null && logFile.exists()) {
            try {
                byte[] all = java.nio.file.Files.readAllBytes(logFile.toPath());
                if (all.length > 0) {
                    return new String(all, java.nio.charset.StandardCharsets.UTF_8);
                }
            } catch (Exception ignored) {
            }
        }
        return text();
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
