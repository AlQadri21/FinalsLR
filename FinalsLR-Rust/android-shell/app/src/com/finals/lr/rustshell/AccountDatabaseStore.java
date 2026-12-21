package com.finals.lr.rustshell;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Panel Database Akun persisten: satu baris per nama file akun.
 * Kolom: Nama File, Level, Ruby, Tiket, Stamp Reward Earned,
 * Terakhir Login, Status terakhir. Angka kosong = belum terbaca,
 * tidak pernah dikarang. Update parsial tidak menghapus angka
 * lama yang sudah terbaca.
 */
final class AccountDatabaseStore {
    static final class Row {
        String name = "";
        String level = "";
        String ruby = "";
        String ticket = "";
        String stamp = "";
        String lastLogin = "";
        String status = "";

        String summary() {
            return "Level " + orUnread(level) + " | Ruby " + orUnread(ruby)
                    + " | Tiket " + orUnread(ticket)
                    + " | Stamp " + orUnread(stamp);
        }

        private static String orUnread(String value) {
            return value == null || value.isEmpty() ? "belum terbaca" : value;
        }
    }

    private AccountDatabaseStore() {
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "account-database.tsv");
    }

    private static String clean(String value) {
        return value == null ? "" : value.replace('\t', ' ')
                .replace('\n', ' ').replace('\r', ' ').trim();
    }

    static synchronized Map<String, Row> rows(Context context) {
        Map<String, Row> out = new LinkedHashMap<>();
        File file = file(context);
        if (!file.exists()) {
            return out;
        }
        try {
            for (String line : Files.readAllLines(
                    file.toPath(), StandardCharsets.UTF_8)) {
                if (line.trim().isEmpty()) continue;
                String[] p = line.split("\t", -1);
                if (p.length < 7 || p[0].isEmpty()) continue;
                Row row = new Row();
                row.name = p[0];
                row.level = p[1];
                row.ruby = p[2];
                row.ticket = p[3];
                row.stamp = p[4];
                row.lastLogin = p[5];
                row.status = p[6];
                out.put(row.name, row);
            }
        } catch (Exception ignored) {
            // Baca gagal: tampil kosong, tulis berikutnya batal
            // lewat rowsStrict di update.
        }
        return out;
    }

    private static Map<String, Row> rowsStrict(Context context) throws Exception {
        File file = file(context);
        if (!file.exists()) {
            return new LinkedHashMap<>();
        }
        // Lempar bila berkas ada tapi tidak terbaca: riwayat lama
        // tidak boleh tertimpa satu baris baru.
        Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        return rows(context);
    }

    /** statsBridge: level,ruby,tiket,stamp (kosong = belum terbaca). */
    static synchronized void update(Context context, String name,
                                    String status, String statsBridge) {
        String key = clean(name);
        if (key.isEmpty()) {
            return;
        }
        try {
            Map<String, Row> all = rowsStrict(context);
            Row row = all.get(key);
            if (row == null) {
                row = new Row();
                row.name = key;
                all.put(key, row);
            }
            String[] p = statsBridge == null
                    ? new String[0] : statsBridge.split(",", -1);
            if (p.length > 0 && !p[0].trim().isEmpty()) row.level = p[0].trim();
            if (p.length > 1 && !p[1].trim().isEmpty()) row.ruby = p[1].trim();
            if (p.length > 2 && !p[2].trim().isEmpty()) row.ticket = p[2].trim();
            if (p.length > 3 && !p[3].trim().isEmpty()) row.stamp = p[3].trim();
            String previousLogin = row.lastLogin == null ? "" : row.lastLogin;
            row.lastLogin = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                    .format(new Date());
            if (status != null && !status.trim().isEmpty()) {
                // Log HP 2026-12-21: "Dihentikan James" menimpa
                // "Sisa claim manual" hari yang sama. Gagal/stop
                // otomatis tidak menurunkan status lebih baik hari
                // ini (aturan rank sama dengan inventaris).
                String next = status.trim();
                boolean automatedBad = next.startsWith("Dihentikan") || next.startsWith("Gagal");
                boolean sameDay = previousLogin.length() >= 10 && row.lastLogin.length() >= 10
                        && previousLogin.substring(0, 10).equals(row.lastLogin.substring(0, 10));
                if (!(automatedBad && sameDay && row.status != null
                        && InventoryStore.statusRank(row.status)
                                > InventoryStore.statusRank(next))) {
                    row.status = clean(status);
                }
            }
            File tmp = new File(context.getFilesDir(), "account-database.tmp");
            try (FileWriter writer = new FileWriter(tmp, false)) {
                for (Row r : all.values()) {
                    writer.write(String.join("\t", clean(r.name), clean(r.level),
                            clean(r.ruby), clean(r.ticket), clean(r.stamp),
                            clean(r.lastLogin), clean(r.status)));
                    writer.write('\n');
                }
            }
            if (!tmp.renameTo(file(context))) {
                ShellLog.log("DATABASE", "Catat", "Panel database gagal ditulis",
                        "GAGAL", "evt=database-gagal-tulis");
            }
        } catch (Exception error) {
            ShellLog.log("DATABASE", "Catat", "Panel database gagal ditulis",
                    "GAGAL", "evt=database-gagal-tulis");
        }
    }

    /** Urutan run: akun yang sudah gagal hari ini ke belakang,
     *  urutan lain tetap (log HP 2026-12-21: tiap run ulang mulai
     *  dari #1 lagi, ±22 menit terbuang di akun yang sama). */
    static List<ProfileStore.Account> orderForRun(Context context,
                                                  List<ProfileStore.Account> accounts) {
        Map<String, Row> all = rows(context);
        String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        List<ProfileStore.Account> fresh = new java.util.ArrayList<>();
        List<ProfileStore.Account> failed = new java.util.ArrayList<>();
        for (ProfileStore.Account account : accounts) {
            Row row = all.get(clean(account.name));
            boolean failedToday = row != null && row.lastLogin != null
                    && row.lastLogin.startsWith(today)
                    && row.status != null && row.status.startsWith("Gagal");
            (failedToday ? failed : fresh).add(account);
        }
        fresh.addAll(failed);
        return fresh;
    }

    static String csv(Context context, List<String> accountNames) {
        StringBuilder out = new StringBuilder(
                "Nama File,Level,Ruby,Tiket,Stamp Reward Earned,Terakhir Login,Status\n");
        Map<String, Row> all = rows(context);
        List<String> names = new ArrayList<>();
        if (accountNames != null) {
            names.addAll(accountNames);
        }
        for (String name : all.keySet()) {
            // Baris lama dari kunci REROLL/Review tidak diekspor sebagai akun.
            if (!names.contains(name) && isProfileName(name)) names.add(name);
        }
        for (String name : names) {
            Row row = all.get(name);
            out.append(csvCell(name)).append(',')
                    .append(csvCell(row == null ? "" : row.level)).append(',')
                    .append(csvCell(row == null ? "" : row.ruby)).append(',')
                    .append(csvCell(row == null ? "" : row.ticket)).append(',')
                    .append(csvCell(row == null ? "" : row.stamp)).append(',')
                    .append(csvCell(row == null ? "" : row.lastLogin)).append(',')
                    .append(csvCell(row == null ? "Belum login" : row.status))
                    .append('\n');
        }
        return out.toString();
    }

    /** Nama file profil, bukan kunci attempt REROLL / folder arsip. */
    static boolean isProfileName(String name) {
        return name != null && !name.isEmpty() && !name.startsWith("REROLL-")
                && !name.startsWith("/") && !name.contains("/");
    }

    private static String csvCell(String value) {
        String v = value == null ? "" : value;
        // Netralkan formula spreadsheet dari nama file.
        if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) {
            v = "'" + v;
        }
        if (v.contains(",") || v.contains("\"") || v.contains("\n")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }
}
