package com.finals.lr.rustshell;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * Sesi root Magisk HP: hanya `su -t 0` (global mount namespace),
 * persis jalur aplikasi lama di HP. Tidak ada fallback su polos di HP,
 * penolakan izin tidak dilewati. Perintah yang dijalankan hanya string
 * allowlist dari core Rust; kelas ini tidak membuat perintah sendiri.
 */
final class RootShell {
    static final class Result {
        final boolean ok;
        final String output;
        final String errorCode;

        Result(boolean ok, String output, String errorCode) {
            this.ok = ok;
            this.output = output == null ? "" : output;
            this.errorCode = errorCode;
        }
    }

    private Process process;
    private BufferedWriter stdin;
    private BufferedReader stdout;
    private ExecutorService reader = Executors.newSingleThreadExecutor();
    /** Sesi kotor sesudah timeout/putus: tidak dipakai lagi,
     *  sesi berikutnya dibuat bersih (audit 1.0.8). */
    private boolean sessionDirty;

    synchronized Result execute(String script, long timeoutMs) {
        if (script == null || script.startsWith("ERR:")) {
            return new Result(false, "", script == null ? "ROOT_PERINTAH_KOSONG" : script.substring(4));
        }
        try {
            ensureSession(timeoutMs);
        } catch (Exception error) {
            return new Result(false, "", "ROOT_TIDAK_TERSEDIA");
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        String wrapped = "(\n" + script + "\n); echo \"__FLR_DONE_" + token + "_$?\"\n";
        // Tangkap stream lokal (audit 1.0.8): reader lama yang
        // masih blocked tidak boleh mencuri output sesi baru
        // lewat field yang sudah diganti closeSession/ensureSession.
        final BufferedReader sessionOut = stdout;
        final BufferedWriter sessionIn = stdin;
        Future<String> reading = reader.submit(() -> {
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = sessionOut.readLine()) != null) {
                if (line.startsWith("__FLR_DONE_" + token + "_")) {
                    out.append('\n').append(line);
                    break;
                }
                out.append(line).append('\n');
            }
            return out.toString();
        });
        try {
            sessionIn.write(wrapped);
            sessionIn.flush();
            String raw = reading.get(timeoutMs, TimeUnit.MILLISECONDS);
            String marker = "__FLR_DONE_" + token + "_";
            int at = raw.lastIndexOf(marker);
            if (at < 0) {
                sessionDirty = true;
                closeSession();
                return new Result(false, raw, "ROOT_SESI_PUTUS");
            }
            String code = raw.substring(at + marker.length()).trim();
            String output = raw.substring(0, at).trim();
            boolean ok = "0".equals(code);
            return new Result(ok, output, ok ? "" : "ROOT_EXIT_" + code);
        } catch (Exception error) {
            // Timeout: sesi ditandai kotor dan dihancurkan,
            // perintah berikutnya membuka sesi bersih.
            sessionDirty = true;
            reading.cancel(true);
            closeSession();
            return new Result(false, "", "ROOT_TIMEOUT");
        }
    }

    private void ensureSession(long timeoutMs) throws Exception {
        if (process != null && process.isAlive() && !sessionDirty) {
            return;
        }
        closeSession();
        process = new ProcessBuilder("su", "-t", "0")
                .redirectErrorStream(true)
                .start();
        stdin = new BufferedWriter(new OutputStreamWriter(
                process.getOutputStream(), StandardCharsets.UTF_8));
        stdout = new BufferedReader(new InputStreamReader(
                process.getInputStream(), StandardCharsets.UTF_8));
        // Probe uid=0 sebelum perintah asli, sama seperti aplikasi lama.
        Result probe = executeLockedProbe(timeoutMs);
        if (!probe.ok || !probe.output.contains("uid=0")) {
            closeSession();
            throw new IllegalStateException("root probe failed");
        }
        sessionDirty = false;
        ShellLog.log("ROOT", "Magisk", "Sesi root dibuka", "OK",
                "evt=root-jalur aktif=magisk-global");
    }

    private Result executeLockedProbe(long timeoutMs) {
        String token = UUID.randomUUID().toString().replace("-", "");
        final BufferedReader sessionOut = stdout;
        final BufferedWriter sessionIn = stdin;
        Future<String> reading = reader.submit(() -> {
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = sessionOut.readLine()) != null) {
                if (line.startsWith("__FLR_DONE_" + token + "_")) {
                    out.append('\n').append(line);
                    break;
                }
                out.append(line).append('\n');
            }
            return out.toString();
        });
        try {
            sessionIn.write("id; echo \"__FLR_DONE_" + token + "_$?\"\n");
            sessionIn.flush();
            String raw = reading.get(Math.min(timeoutMs, 30000L), TimeUnit.MILLISECONDS);
            return new Result(raw.contains("uid=0"), raw, "");
        } catch (Exception error) {
            sessionDirty = true;
            reading.cancel(true);
            return new Result(false, "", "ROOT_PROBE_TIMEOUT");
        }
    }

    synchronized void closeSession() {
        // Reader lama bisa blocked selamanya di readLine pipe anak
        // yang hang; ganti executor supaya perintah berikut jalan.
        try { reader.shutdownNow(); } catch (Exception ignored) { }
        reader = Executors.newSingleThreadExecutor();
        try {
            if (stdin != null) stdin.close();
        } catch (Exception ignored) {
        }
        if (process != null) {
            destroyTree(process);
        }
        process = null;
        stdin = null;
        stdout = null;
    }

    /** Hancurkan proses + descendants sebisa Android API
     *  (audit 1.0.8): ProcessHandle lewat refleksi supaya shell
     *  tetap jalan di API yang belum menyediakannya, lalu
     *  destroyForcibly sebagai penutup. */
    private static void destroyTree(Process target) {
        try {
            Object handle = target.getClass().getMethod("toHandle").invoke(target);
            Object stream = handle.getClass().getMethod("descendants").invoke(handle);
            java.lang.reflect.Method forEach = stream.getClass()
                    .getMethod("forEach", java.util.function.Consumer.class);
            forEach.invoke(stream, (java.util.function.Consumer<Object>) child -> {
                try {
                    child.getClass().getMethod("destroyForcibly").invoke(child);
                } catch (Exception ignored) {
                }
            });
        } catch (Throwable ignored) {
            // API descendants tidak tersedia: destroy di bawah.
        }
        try {
            target.destroy();
            if (target.isAlive()) {
                target.destroyForcibly();
            }
        } catch (Throwable ignored) {
        }
    }
}
