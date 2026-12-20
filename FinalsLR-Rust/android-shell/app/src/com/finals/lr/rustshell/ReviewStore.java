package com.finals.lr.rustshell;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Antrean review manual akun REROLL needs-review, persisten di
 * filesDir/review-queue.tsv. Satu baris per akun:
 * id \t timestampMs \t labelAkun \t namaScreenshot \t folderBackup
 * \t verdict(pending|target|not_target|keep).
 * Tab dan newline di dalam nilai diganti spasi supaya format TSV
 * tidak rusak. Kelas ini hanya menyimpan antrean dan verdict
 * manual James; tidak ada jalur reset akun dari sini.
 */
final class ReviewStore {
    static final String VERDICT_PENDING = "PENDING";
    static final String VERDICT_TARGET = "TARGET";
    static final String VERDICT_NOT_TARGET = "BUKAN_TARGET";
    static final String VERDICT_KEEP = "SIMPAN_DICEK";

    private ReviewStore() {
    }

    static final class Entry {
        final String id;
        final long timestampMs;
        final String label;
        final String screenshot;
        final String folder;
        String verdict;

        Entry(String id, long timestampMs, String label, String screenshot,
              String folder, String verdict) {
            this.id = id;
            this.timestampMs = timestampMs;
            this.label = label;
            this.screenshot = screenshot;
            this.folder = folder;
            this.verdict = verdict;
        }

        /** Masih menunggu verdict akhir (pending atau disimpan). */
        boolean awaitingVerdict() {
            return VERDICT_PENDING.equals(verdict) || VERDICT_KEEP.equals(verdict);
        }
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "review-queue.tsv");
    }

    private static String clean(String value) {
        if (value == null) {
            return "";
        }
        return value.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ').trim();
    }

    private static String cleanVerdict(String verdict) {
        if (VERDICT_TARGET.equals(verdict) || VERDICT_NOT_TARGET.equals(verdict)
                || VERDICT_KEEP.equals(verdict)) {
            return verdict;
        }
        return VERDICT_PENDING;
    }

    private static String line(Entry entry) {
        return clean(entry.id) + '\t' + entry.timestampMs + '\t'
                + clean(entry.label) + '\t' + clean(entry.screenshot) + '\t'
                + clean(entry.folder) + '\t' + cleanVerdict(entry.verdict);
    }

    static synchronized List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        File file = file(context);
        if (!file.exists()) {
            return entries;
        }
        try {
            for (String raw : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                if (raw.trim().isEmpty()) {
                    continue;
                }
                String[] parts = raw.split("\t", -1);
                if (parts.length < 6) {
                    continue;
                }
                long timestampMs;
                try {
                    timestampMs = Long.parseLong(parts[1].trim());
                } catch (Exception error) {
                    timestampMs = 0L;
                }
                entries.add(new Entry(parts[0], timestampMs, parts[2], parts[3],
                        parts[4], cleanVerdict(parts[5].trim())));
            }
        } catch (Exception ignored) {
            // Antrean tidak terbaca tampil sebagai kosong, bukan crash.
        }
        return entries;
    }

    static synchronized int pendingCount(Context context) {
        int count = 0;
        for (Entry entry : list(context)) {
            if (VERDICT_PENDING.equals(entry.verdict)) {
                count++;
            }
        }
        return count;
    }

    static synchronized int keepCount(Context context) {
        int count = 0;
        for (Entry entry : list(context)) {
            if (VERDICT_KEEP.equals(entry.verdict)) {
                count++;
            }
        }
        return count;
    }

    /**
     * Catat akun needs-review yang backupnya sudah terbukti.
     * Folder backup yang sama tidak dicatat dua kali (mis. backup
     * diulang sesudah aplikasi mati), entri lama dikembalikan.
     * Null bila gagal ditulis.
     */
    static synchronized Entry add(Context context, String label,
                                  String screenshot, String folder) {
        String cleanFolder = clean(folder);
        for (Entry existing : list(context)) {
            if (!cleanFolder.isEmpty() && cleanFolder.equals(existing.folder)) {
                return existing;
            }
        }
        Entry entry = new Entry(UUID.randomUUID().toString(),
                System.currentTimeMillis(), clean(label), clean(screenshot),
                cleanFolder, VERDICT_PENDING);
        try (FileOutputStream stream = new FileOutputStream(file(context), true);
             Writer writer = new OutputStreamWriter(stream, StandardCharsets.UTF_8)) {
            writer.write(line(entry));
            writer.write('\n');
            writer.flush();
            stream.getFD().sync();
        } catch (Exception error) {
            return null;
        }
        return entry;
    }

    /**
     * Ubah verdict satu entri dan tulis ulang seluruh TSV lewat
     * berkas sementara + rename supaya antrean tidak setengah
     * tertulis bila aplikasi mati di tengah. Mengembalikan entri
     * sesudah diubah, atau null bila id tidak ketemu/gagal tulis.
     */
    static synchronized Entry updateVerdict(Context context, String id, String verdict) {
        List<Entry> entries = list(context);
        Entry found = null;
        for (Entry entry : entries) {
            if (entry.id.equals(id)) {
                entry.verdict = cleanVerdict(verdict);
                found = entry;
            }
        }
        if (found == null) {
            return null;
        }
        File target = file(context);
        File temp = new File(context.getFilesDir(), "review-queue.tsv.tmp");
        try (Writer writer = new OutputStreamWriter(
                new FileOutputStream(temp, false), StandardCharsets.UTF_8)) {
            for (Entry entry : entries) {
                writer.write(line(entry));
                writer.write('\n');
            }
        } catch (Exception error) {
            return null;
        }
        if (!temp.renameTo(target)) {
            // Rename gagal (jarang di filesDir yang sama): salin isi
            // temp ke target sebagai jalan terakhir.
            try {
                Files.copy(temp.toPath(), target.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            } catch (Exception error) {
                return null;
            }
        }
        return found;
    }
}
