package com.finals.lr.rustshell;

import android.content.Context;
import android.content.pm.PackageInfo;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * OTA GitHub raw: unduh release.json + manifest.json, keputusan
 * upgrade/downgrade dan verifikasi hash/ukuran dari core Rust.
 * Berkas yang gagal selalu disebut namanya. Tidak ada yang
 * dipasang sebelum semua berkas manifest terverifikasi.
 */
final class OtaManager {
    interface Listener {
        void onDone(boolean ok, String message, boolean apkReadyToInstall);
    }

    /** Satu operasi OTA pada satu waktu (audit 1.0.8):
     *  checkAndSync dan installApk tidak boleh balapan menulis
     *  staging/pack/APK pending yang sama. */
    private static final java.util.concurrent.atomic.AtomicBoolean OTA_BUSY =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    private OtaManager() {
    }

    static int installedVersionCode(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return (int) info.getLongVersionCode();
        } catch (Exception error) {
            return -1;
        }
    }

    static String installedVersionName(Context context) {
        try {
            PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return info.versionName == null ? "versi tidak terbaca" : info.versionName;
        } catch (Exception error) {
            return "versi tidak terbaca";
        }
    }

    static void checkAndSync(Context context, String baseUrl, Listener listener) {
        if (!OTA_BUSY.compareAndSet(false, true)) {
            listener.onDone(false,
                    "Operasi OTA lain sedang jalan, tunggu selesai dulu.", false);
            return;
        }
        Context app = context.getApplicationContext();
        new Thread(() -> {
          try {
            String message;
            boolean ok = false;
            boolean apkReady = false;
            try {
                String validation = MainActivity.nativeOtaValidateUrl(baseUrl.trim());
                if (!"OK".equals(validation)) {
                    throw new IllegalStateException(
                            "URL OTA tidak dikenal. Pakai URL bawaan GitHub FinalsLR.");
                }
                String base = baseUrl.trim();
                String releaseJson = new String(download(base + "/release.json"),
                        StandardCharsets.UTF_8);
                int pack = jsonInt(releaseJson, "packVersion");
                int code = jsonInt(releaseJson, "apkVersionCode");
                String name = jsonString(releaseJson, "apkVersionName");
                int installedPack = Prefs.installedPackVersion(app);
                int installedCode = installedVersionCode(app);
                if (installedCode < 0) {
                    throw new IllegalStateException(
                            "Versi terpasang tidak terbaca, OTA dibatalkan aman.");
                }
                String decision = MainActivity.nativeOtaCheck(
                        installedPack, installedCode, pack, code, name);
                if (decision.startsWith("ERR:")) {
                    throw new IllegalStateException("Update ditolak: "
                            + decision.substring(4)
                            + ". Versi di server lebih tua dari yang terpasang.");
                }
                if ("UP_TO_DATE".equals(decision)) {
                    message = "Sudah versi terbaru. Aplikasi " + name
                            + " (code " + code + "), pack template " + pack + ".";
                    ok = true;
                } else {
                    String manifestJson = new String(
                            download(base + "/manifest.json"), StandardCharsets.UTF_8);
                    List<String[]> files = manifestFiles(manifestJson);
                    int manifestPack = jsonInt(manifestJson, "packVersion");
                    int manifestCode = jsonInt(manifestJson, "apkVersionCode");
                    if (manifestPack != pack || manifestCode != code) {
                        throw new IllegalStateException(
                                "manifest.json tidak cocok dengan release.json, update dibatalkan.");
                    }
                    java.util.Set<String> seenPaths = new java.util.HashSet<>();
                    long totalBytes = 0;
                    boolean hasApk = false;
                    for (String[] f : files) {
                        if (!seenPaths.add(f[0])) {
                            throw new IllegalStateException(
                                    "Path manifest duplikat: " + f[0]);
                        }
                        totalBytes += Long.parseLong(f[1]);
                        if ("apk/latest.apk".equals(f[0])) hasApk = true;
                    }
                    if (totalBytes > 64L * 1024 * 1024) {
                        throw new IllegalStateException("Total berkas OTA terlalu besar.");
                    }
                    if (code > installedCode && !hasApk) {
                        throw new IllegalStateException(
                                "manifest.json tidak berisi apk/latest.apk padahal versi naik.");
                    }
                    if (files.isEmpty()) {
                        throw new IllegalStateException(
                                "manifest.json kosong, tidak ada berkas disinkronkan.");
                    }
                    File staging = new File(app.getFilesDir(), "ota-staging");
                    deleteRecursively(staging);
                    for (String[] file : files) {
                        String path = file[0];
                        long size = Long.parseLong(file[1]);
                        String sha256 = file[2];
                        byte[] bytes = download(base + "/" + path);
                        String verified = MainActivity.nativeOtaVerify(
                                path, size, sha256, bytes);
                        if (!"OK".equals(verified)) {
                            throw new IllegalStateException(
                                    "Verifikasi gagal untuk berkas " + path
                                            + " (" + verified.replace("ERR:", "")
                                            + "). Update dibatalkan, versi lama tetap jalan.");
                        }
                        File target = new File(staging, path);
                        File parent = target.getParentFile();
                        if (parent != null && !parent.isDirectory()) {
                            //noinspection ResultOfMethodCallIgnored
                            parent.mkdirs();
                        }
                        try (FileOutputStream out = new FileOutputStream(target)) {
                            out.write(bytes);
                        }
                        ShellLog.log("OTA", "Sinkron", "Berkas terverifikasi: " + path,
                                "OK", "evt=ota-berkas-ok");
                    }
                    // Semua terverifikasi: pindahkan pack + APK ke
                    // tempat tetap. Manifest tanpa templates/ tidak
                    // boleh menghapus pack lama (audit 1.0.8):
                    // pack hanya diganti bila template baru ada.
                    File packDir = new File(app.getFilesDir(), "template-pack");
                    File stagedTemplates = new File(staging, "templates");
                    if (stagedTemplates.isDirectory()
                            && hasAnyFile(stagedTemplates)) {
                        deleteRecursively(packDir);
                        copyRecursively(stagedTemplates, packDir);
                    } else {
                        ShellLog.log("OTA", "Sinkron",
                                "Manifest tanpa templates, pack lama dipertahankan",
                                "OK", "evt=ota-pack-dipertahankan");
                    }
                    File stagedApk = new File(staging, "apk/latest.apk");
                    if (stagedApk.exists()) {
                        File otaDir = new File(app.getFilesDir(), "ota");
                        //noinspection ResultOfMethodCallIgnored
                        otaDir.mkdirs();
                        copyFile(stagedApk, new File(otaDir, "latest.apk"));
                        for (String[] f : files) {
                            if ("apk/latest.apk".equals(f[0])) {
                                Prefs.of(app).edit()
                                        .putString("ota_pending_apk_sha256", f[2])
                                        .putLong("ota_pending_apk_size", Long.parseLong(f[1]))
                                        .putInt("ota_pending_apk_code", code)
                                        .commit();
                            }
                        }
                        apkReady = code > installedCode;
                    }
                    Prefs.saveInstalledPackVersion(app, pack);
                    message = "Update tersinkron dan terverifikasi: aplikasi " + name
                            + " (code " + code + "), pack template " + pack + ", "
                            + files.size() + " berkas."
                            + (apkReady
                            ? " Ketuk Pasang APK update untuk memasangnya."
                            : " APK sama dengan yang terpasang.");
                    ok = true;
                }
            } catch (Exception error) {
                message = error.getMessage() == null
                        ? "Cek update gagal: " + error.getClass().getSimpleName()
                        : error.getMessage();
            }
            ShellLog.log("OTA", "Hasil", message, ok ? "OK" : "GAGAL", "evt=ota-hasil");
            Prefs.of(app).edit().putString("ota_last_result", message).apply();
            listener.onDone(ok, message, apkReady);
          } finally {
            OTA_BUSY.set(false);
          }
        }, "ota-sync").start();
    }

    /** Pasang APK OTA terverifikasi lewat root allowlist core. */
    static void installApk(Context context, Listener listener) {
        if (!OTA_BUSY.compareAndSet(false, true)) {
            listener.onDone(false,
                    "Operasi OTA lain sedang jalan, tunggu selesai dulu.", false);
            return;
        }
        Context app = context.getApplicationContext();
        new Thread(() -> {
          try {
            if (ShellState.running || ShellState.swapping) {
                listener.onDone(false,
                        "Bot/swap sedang jalan. Stop dulu sebelum pasang APK update.", false);
                return;
            }
            String verifyError = verifyPendingApk(app);
            if (verifyError != null) {
                ShellLog.log("OTA", "Pasang", verifyError, "GAGAL", "evt=ota-pasang-ditolak");
                listener.onDone(false, verifyError, false);
                return;
            }
            String script = MainActivity.nativeBotCommand("install-ota", "");
            RootShell.Result result = ProfileStore.sharedRoot().execute(script, 180000L);
            String message = result.ok
                    ? "APK update terpasang. Buka ulang FinalsLR Rust bila diminta."
                    : "Pasang APK update gagal (" + result.errorCode
                    + "). Cek izin root Magisk, lalu coba lagi.";
            ShellLog.log("OTA", "Pasang", message, result.ok ? "OK" : "GAGAL",
                    "evt=ota-pasang");
            listener.onDone(result.ok, message, false);
          } finally {
            OTA_BUSY.set(false);
          }
        }, "ota-install").start();
    }

    /** Verifikasi ulang APK pending tepat sebelum install:
     *  ukuran, SHA-256, package, dan versionCode (audit 1.0.6). */
    private static String verifyPendingApk(Context app) {
        try {
            File apk = new File(new File(app.getFilesDir(), "ota"), "latest.apk");
            if (!apk.exists()) return "APK update tidak ditemukan. Sinkronkan ulang.";
            long expectedSize = Prefs.of(app).getLong("ota_pending_apk_size", -1L);
            String expectedSha = Prefs.of(app).getString("ota_pending_apk_sha256", "");
            int expectedCode = Prefs.of(app).getInt("ota_pending_apk_code", -1);
            if (expectedSize < 0 || expectedSha.isEmpty() || expectedCode < 0) {
                return "Metadata APK update tidak tercatat. Sinkronkan ulang.";
            }
            byte[] bytes = java.nio.file.Files.readAllBytes(apk.toPath());
            String verified = MainActivity.nativeOtaVerify(
                    "apk/latest.apk", expectedSize, expectedSha, bytes);
            if (!"OK".equals(verified)) {
                return "APK update berubah/rusak sejak sinkron. Sinkronkan ulang.";
            }
            PackageInfo info = app.getPackageManager()
                    .getPackageArchiveInfo(apk.getAbsolutePath(), 0);
            if (info == null || !app.getPackageName().equals(info.packageName)
                    || (int) info.getLongVersionCode() != expectedCode) {
                return "APK update bukan FinalsLR Rust versi yang terverifikasi.";
            }
            if (expectedCode < installedVersionCode(app)) {
                return "APK update lebih tua dari yang terpasang, ditolak.";
            }
            return null;
        } catch (Exception error) {
            return "Verifikasi APK update gagal, pemasangan dibatalkan aman.";
        }
    }

    private static byte[] download(String urlText) throws Exception {
        HttpURLConnection connection =
                (HttpURLConnection) new URL(urlText).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(60000);
        connection.setRequestProperty("User-Agent", "FinalsLR-Rust-Shell");
        int status = connection.getResponseCode();
        if (status != 200) {
            throw new IllegalStateException("Unduh gagal HTTP " + status
                    + " untuk " + urlText.substring(urlText.lastIndexOf('/') + 1)
                    + ". Cek koneksi dan isi server OTA.");
        }
        try (InputStream in = connection.getInputStream();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16384];
            int read;
            long total = 0;
            while ((read = in.read(buffer)) > 0) {
                total += read;
                if (total > 64L * 1024L * 1024L) {
                    throw new IllegalStateException("Berkas OTA terlalu besar, dibatalkan.");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    private static int jsonInt(String json, String key) {
        Matcher matcher = Pattern.compile(
                "\"" + key + "\"\\s*:\\s*([0-9]+)").matcher(json);
        if (!matcher.find()) {
            throw new IllegalStateException("release.json tidak punya " + key + ".");
        }
        return Integer.parseInt(matcher.group(1));
    }

    private static String jsonString(String json, String key) {
        Matcher matcher = Pattern.compile(
                "\"" + key + "\"\\s*:\\s*\"([^\"]*)\"").matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    /** Baris manifest: path, size, sha256. */
    private static List<String[]> manifestFiles(String json) {
        List<String[]> files = new ArrayList<>();
        Matcher matcher = Pattern.compile(
                "\\{\\s*\"path\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"size\"\\s*:\\s*([0-9]+)"
                        + "\\s*,\\s*\"sha256\"\\s*:\\s*\"([0-9a-fA-F]+)\"\\s*\\}")
                .matcher(json);
        while (matcher.find()) {
            String path = matcher.group(1);
            if (path.contains("..") || path.startsWith("/")) {
                throw new IllegalStateException(
                        "Path manifest tidak aman: " + path + ". Update dibatalkan.");
            }
            files.add(new String[]{path, matcher.group(2), matcher.group(3)});
        }
        return files;
    }

    private static boolean hasAnyFile(File file) {
        if (file == null || !file.exists()) return false;
        if (file.isFile()) return true;
        File[] children = file.listFiles();
        if (children == null) return false;
        for (File child : children) {
            if (hasAnyFile(child)) return true;
        }
        return false;
    }

    private static void deleteRecursively(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursively(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static void copyRecursively(File from, File to) throws Exception {
        if (from.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            to.mkdirs();
            File[] children = from.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyRecursively(child, new File(to, child.getName()));
                }
            }
        } else {
            copyFile(from, to);
        }
    }

    private static void copyFile(File from, File to) throws Exception {
        File parent = to.getParentFile();
        if (parent != null && !parent.isDirectory()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (InputStream in = new java.io.FileInputStream(from);
             FileOutputStream out = new FileOutputStream(to)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) > 0) {
                out.write(buffer, 0, read);
            }
        }
    }
}
