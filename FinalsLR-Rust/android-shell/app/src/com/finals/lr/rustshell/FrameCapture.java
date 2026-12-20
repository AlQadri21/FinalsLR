package com.finals.lr.rustshell;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.file.Files;

/**
 * Tangkap frame untuk bot. Jalur utama screencap raw RGBA:
 * tanpa encode PNG di perangkat, tanpa decode BitmapFactory,
 * dan tanpa konversi 2,5 jt piksel satu-satu di Java tiap poll
 * (laporan HP 2026-12-15: respons klik lama). Byte RGBA langsung
 * ke Rust; konversi rgb+gray satu lintasan di core.
 *
 * Bila format raw tidak dikenal di perangkat ini, fallback ke
 * screencap PNG lama dan hasilnya tetap byte RGBA yang sama.
 * Screenshot error/stats dibuat dari frame raw terakhir, hanya
 * saat dibutuhkan.
 */
final class FrameCapture {
    interface RootFn {
        RootShell.Result run(String action);
    }

    static final class Frame {
        final byte[] rgba;
        final int width;
        final int height;

        Frame(byte[] rgba, int width, int height) {
            this.rgba = rgba;
            this.width = width;
            this.height = height;
        }
    }

    private FrameCapture() {
    }

    static Frame capture(Context context, RootFn root) {
        RootShell.Result cap = root.run("screencap");
        if (cap.ok) {
            Frame frame = readRaw(new File(context.getFilesDir(), "frame.raw"));
            if (frame != null) {
                return frame;
            }
        }
        // Fallback PNG: format raw tidak dikenal/gagal di HP ini.
        RootShell.Result png = root.run("screencap-png");
        if (!png.ok) {
            return null;
        }
        Bitmap bitmap = BitmapFactory.decodeFile(
                new File(context.getFilesDir(), "frame.png").getAbsolutePath());
        if (bitmap == null) {
            return null;
        }
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        int[] pixels = new int[width * height];
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
        bitmap.recycle();
        byte[] rgba = new byte[width * height * 4];
        for (int i = 0; i < pixels.length; i++) {
            int p = pixels[i];
            rgba[i * 4] = (byte) ((p >> 16) & 0xFF);
            rgba[i * 4 + 1] = (byte) ((p >> 8) & 0xFF);
            rgba[i * 4 + 2] = (byte) (p & 0xFF);
            rgba[i * 4 + 3] = (byte) ((p >> 24) & 0xFF);
        }
        return new Frame(rgba, width, height);
    }

    /** Header raw Android: lebar, tinggi, format, (dataspace di
     *  versi baru). Terima header 12 atau 16 byte, dimensi kanvas
     *  HP saja, supaya file basi/format lain tidak ditebak. */
    private static Frame readRaw(File file) {
        try {
            if (!file.exists()) {
                return null;
            }
            byte[] all = Files.readAllBytes(file.toPath());
            if (all.length < 12) {
                return null;
            }
            int width = leInt(all, 0);
            int height = leInt(all, 4);
            boolean canvas = (width == 2340 && height == 1080)
                    || (width == 1080 && height == 2340);
            if (!canvas) {
                return null;
            }
            int pixels = width * height * 4;
            int offset;
            if (all.length == 12 + pixels) {
                offset = 12;
            } else if (all.length == 16 + pixels) {
                offset = 16;
            } else {
                return null;
            }
            byte[] rgba = java.util.Arrays.copyOfRange(all, offset, all.length);
            return new Frame(rgba, width, height);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static int leInt(byte[] bytes, int at) {
        return (bytes[at] & 0xFF)
                | ((bytes[at + 1] & 0xFF) << 8)
                | ((bytes[at + 2] & 0xFF) << 16)
                | ((bytes[at + 3] & 0xFF) << 24);
    }

    /** Simpan frame terakhir sebagai PNG (error/stats/review).
     *  Hanya dipanggil saat screenshot memang dibutuhkan. */
    /** Bukti ringan: frame terakhir yang dinilai engine, JPEG
     *  setengah resolusi (~150 KB) supaya zip log tetap kecil. */
    static boolean saveEvidenceJpeg(Context context, File target) {
        Frame frame = readRaw(new File(context.getFilesDir(), "frame.raw"));
        if (frame == null) {
            return false;
        }
        try {
            int[] pixels = new int[frame.width * frame.height];
            for (int i = 0; i < pixels.length; i++) {
                int r = frame.rgba[i * 4] & 0xFF;
                int g = frame.rgba[i * 4 + 1] & 0xFF;
                int b = frame.rgba[i * 4 + 2] & 0xFF;
                pixels[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            Bitmap full = Bitmap.createBitmap(
                    pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888);
            Bitmap half = Bitmap.createScaledBitmap(
                    full, Math.max(1, frame.width / 2), Math.max(1, frame.height / 2), true);
            if (half != full) {
                full.recycle();
            }
            try (FileOutputStream out = new FileOutputStream(target)) {
                boolean ok = half.compress(Bitmap.CompressFormat.JPEG, 80, out);
                half.recycle();
                return ok;
            }
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean saveScreenshot(Context context, File target) {
        Frame frame = readRaw(new File(context.getFilesDir(), "frame.raw"));
        if (frame != null) {
            try {
                int[] pixels = new int[frame.width * frame.height];
                for (int i = 0; i < pixels.length; i++) {
                    int r = frame.rgba[i * 4] & 0xFF;
                    int g = frame.rgba[i * 4 + 1] & 0xFF;
                    int b = frame.rgba[i * 4 + 2] & 0xFF;
                    pixels[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
                Bitmap bitmap = Bitmap.createBitmap(
                        pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    boolean ok = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                    bitmap.recycle();
                    return ok;
                }
            } catch (Exception ignored) {
                return false;
            }
        }
        try {
            File source = new File(context.getFilesDir(), "frame.png");
            if (!source.exists()) {
                return false;
            }
            try (FileInputStream in = new FileInputStream(source);
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
