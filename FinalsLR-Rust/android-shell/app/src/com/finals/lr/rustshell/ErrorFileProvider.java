package com.finals.lr.rustshell;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Membuka screenshot privat shell ke aplikasi gambar, hanya
 *  error-*.png dan bukti gift-*.jpg di folder privat. */
public final class ErrorFileProvider extends ContentProvider {
    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode)
            throws FileNotFoundException {
        String name = uri.getLastPathSegment();
        boolean allowed = isEvidenceFile(name);
        if (!allowed || name.contains("/") || name.contains("..")) {
            throw new FileNotFoundException("berkas tidak diizinkan");
        }
        File file = new File(getContext().getFilesDir(), name);
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        return mimeOf(name);
    }

    /** Satu aturan untuk daftar, Hapus log, zip, dan provider:
     *  error-*.png, gift-*.jpg (bukti Gift Box), lobby-*.jpg
     *  (lobby tanpa 7D), stats-*.png. */
    static boolean isEvidenceFile(String name) {
        return name != null && !name.contains("/") && !name.contains("..")
                && ((name.startsWith("error-") && name.endsWith(".png"))
                || (name.startsWith("gift-") && name.endsWith(".jpg"))
                || (name.startsWith("lobby-") && name.endsWith(".jpg"))
                || (name.startsWith("stats-") && name.endsWith(".png")));
    }

    static String mimeOf(String name) {
        return name != null && name.endsWith(".jpg") ? "image/jpeg" : "image/png";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
                        String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
                      String[] selectionArgs) {
        return 0;
    }
}
