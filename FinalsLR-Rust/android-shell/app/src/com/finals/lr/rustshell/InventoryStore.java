package com.finals.lr.rustshell;

import android.content.Context;

import java.io.File;
import java.io.FileWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Inventaris hasil NEW/REROLL persisten di berkas privat shell.
 * Baris CSV dibuat core Rust (kolom spreadsheet James, kolom belum
 * terbaca kosong); shell hanya menyimpan dan mengekspor.
 */
final class InventoryStore {
    private InventoryStore() {
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "inventory-rows.csv");
    }

    static synchronized void add(Context context, String gameId,
                                 String status, String rangersCsv) {
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        String row;
        try {
            row = MainActivity.nativeInventoryRow(
                    date, gameId == null ? "" : gameId,
                    status == null ? "" : status,
                    rangersCsv == null ? "" : rangersCsv);
        } catch (Throwable error) {
            return;
        }
        boolean written = upsert(context, date, gameId, row);
        // Kunci attempt REROLL (folder arsip / REROLL-n-ms) dan label
        // Review bukan nama file akun: jangan jadi "akun" palsu di database.
        if (AccountDatabaseStore.isProfileName(gameId)) {
            AccountDatabaseStore.update(context, gameId, status, "");
        }
        ShellLog.log("INVENTORY", "Catat",
                written ? "Hasil dicatat ke inventaris" : "Inventaris gagal ditulis",
                written ? "OK" : "GAGAL",
                "evt=inventory-catat status=" + status);
    }

    static synchronized void addStats(Context context, String gameId,
                                      String status, String rangersCsv,
                                      String statsBridge) {
        String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
        String row;
        try {
            row = MainActivity.nativeInventoryRowStats(
                    date, gameId == null ? "" : gameId,
                    status == null ? "" : status,
                    rangersCsv == null ? "" : rangersCsv,
                    statsBridge == null ? "" : statsBridge);
        } catch (Throwable error) {
            return;
        }
        boolean written = upsert(context, date, gameId, row);
        AccountDatabaseStore.update(context, gameId, status, statsBridge);
        ShellLog.log("INVENTORY", "Catat",
                written ? "Hasil + level/ruby/tiket/stamp dicatat ke inventaris"
                        : "Inventaris gagal ditulis",
                written ? "OK" : "GAGAL",
                "evt=inventory-catat status=" + status + " stats=" + statsBridge);
    }

    /** Upsert per (tanggal, Game ID) untuk akun bernama; baris
     *  attempt REROLL tanpa Game ID selalu ditambah, tidak saling
     *  menimpa (audit 1.0.8). Baris sukses tidak diturunkan oleh
     *  gagal/stop berikutnya di hari yang sama. Baca berkas gagal
     *  = batal tulis, riwayat lama tidak dikosongkan. */
    private static boolean upsert(Context context, String date,
                                  String gameId, String row) {
        try {
            List<String> existing = rowsStrict(context);
            String id = gameId == null ? "" : gameId.trim();
            List<String> kept = new ArrayList<>();
            if (id.isEmpty()) {
                kept.addAll(existing);
                kept.add(row);
            } else {
                String existingRow = null;
                for (String line : existing) {
                    List<String> cells = cellsOf(line, 2);
                    if (cells.size() >= 2 && date.equals(cells.get(0))
                            && id.equals(cells.get(1))) {
                        existingRow = line;
                    } else {
                        kept.add(line);
                    }
                }
                if (existingRow != null
                        && statusRank(statusOf(existingRow)) > statusRank(statusOf(row))) {
                    // Sukses lama dipertahankan, gagal/stop baru
                    // tidak menimpanya.
                    kept.add(existingRow);
                } else if (existingRow != null) {
                    // Rank sama/lebih baik: sel kosong baris baru
                    // diisi dari baris lama (log HP 2026-12-21: ruby 6
                    // / tiket 4 Cony-6 hilang ditimpa baris kosong).
                    kept.add(mergeCells(row, existingRow));
                } else {
                    kept.add(row);
                }
            }
            File tmp = new File(context.getFilesDir(), "inventory-rows.tmp");
            try (FileWriter writer = new FileWriter(tmp, false)) {
                for (String line : kept) {
                    writer.write(line);
                    writer.write('\n');
                }
            }
            return tmp.renameTo(file(context));
        } catch (Exception error) {
            return false;
        }
    }

    static int statusRank(String status) {
        if (status == null) return 0;
        String value = status.trim();
        if (value.equals("Baru") || value.equals("Target")) return 3;
        if (value.equals("Sisa claim manual") || value.equals("Needs Review")
                || value.equals("Zonk") || value.equals("Bukan Target")) return 2;
        if (value.startsWith("Gagal") || value.startsWith("Dihentikan")
                || value.equals("Abort") || value.equals("Timeout")) return 1;
        return 1;
    }

    private static String statusOf(String row) {
        List<String> cells = cellsOf(row, 6);
        return cells.size() > 5 ? cells.get(5) : "";
    }

    /** Sel kosong di baris baru diisi sel baris lama (status
     *  dan tanggal dari baris baru tetap). */
    static String mergeCells(String fresh, String old) {
        List<String> a = cellsOf(fresh, Integer.MAX_VALUE);
        List<String> b = cellsOf(old, Integer.MAX_VALUE);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < a.size(); i++) {
            String cell = a.get(i);
            if (cell.trim().isEmpty() && i < b.size()) {
                cell = b.get(i);
            }
            if (i > 0) out.append(',');
            if (cell.contains(",") || cell.contains("\"") || cell.contains("\n")) {
                out.append('"').append(cell.replace("\"", "\"\"")).append('"');
            } else {
                out.append(cell);
            }
        }
        return out.toString();
    }

    /** Sel CSV pertama sebanyak maxCells, sadar kutip. */
    private static List<String> cellsOf(String row, int maxCells) {
        List<String> cells = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < row.length() && cells.size() < maxCells; i++) {
            char c = row.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < row.length() && row.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                cells.add(cell.toString());
                cell.setLength(0);
            } else {
                cell.append(c);
            }
        }
        cells.add(cell.toString());
        return cells;
    }

    /** Baca ketat untuk tulis: berkas ada tapi gagal dibaca
     *  melempar, supaya upsert batal dan riwayat tidak hilang. */
    private static List<String> rowsStrict(Context context) throws Exception {
        List<String> rows = new ArrayList<>();
        File file = file(context);
        if (!file.exists()) {
            return rows;
        }
        for (String line : Files.readAllLines(
                file.toPath(), StandardCharsets.UTF_8)) {
            if (!line.trim().isEmpty()) {
                rows.add(line);
            }
        }
        return rows;
    }

    static synchronized boolean clear(Context context) {
        File file = file(context);
        return !file.exists() || file.delete();
    }

    static synchronized List<String> rows(Context context) {
        try {
            return rowsStrict(context);
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    static String csv(Context context) {
        String header;
        try {
            header = MainActivity.nativeInventoryHeader();
        } catch (Throwable error) {
            header = "Tanggal Dibuat,Game ID,Level,Ruby,Tiket,Status,PVP,"
                    + "Database Account,Rangers,Gambar";
        }
        StringBuilder out = new StringBuilder(header).append('\n');
        for (String row : rows(context)) {
            out.append(row).append('\n');
        }
        return out.toString();
    }
}
