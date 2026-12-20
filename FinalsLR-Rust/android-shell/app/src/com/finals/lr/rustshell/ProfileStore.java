package com.finals.lr.rustshell;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Folder profil dan swap akun tahap shell.
 *
 * Folder: semua berkas *.xml bernama apa pun terbaca sebagai akun
 * (keputusan nama akun dari core Rust). Isi berkas tidak pernah
 * ditampilkan atau dilog; saat swap berkas disalin byte-per-byte ke
 * staging privat, hash SHA-256 dihitung untuk verifikasi, lalu
 * dipasang root dengan nama yang dibutuhkan game.
 *
 * Swap mengikuti rencana core: game dihentikan dan terbukti berhenti,
 * backup profil aktif + verifikasi hash, stage + verifikasi hash,
 * commit, verifikasi hash terpasang. Gagal sesudah backup berarti
 * rollback otomatis; jurnal privat menyimpan backup terakhir supaya
 * pemulihan manual tetap bisa bila HP mati di tengah.
 */
final class ProfileStore {
    static final class Account {
        final String name;
        final String sourceFilename;
        final Uri uri;

        Account(String name, String sourceFilename, Uri uri) {
            this.name = name;
            this.sourceFilename = sourceFilename;
            this.uri = uri;
        }
    }

    interface Callback {
        void onDone(boolean ok, String message);
    }

    private static final long MAX_PROFILE_BYTES = 2L * 1024L * 1024L;
    private static final int MAX_SCAN_DEPTH = 3;
    private static final String PREFS = "rustshell";
    private static final String KEY_ACTIVE = "active_account";
    private static final String KEY_BACKUP = "last_backup_path";
    private static final String KEY_JOURNAL = "swap_journal_backup";
    private static final String KEY_FOLDER = "profile_folder_uri";

    private final Context context;
    private static final RootShell SHARED_ROOT = new RootShell();
    private final RootShell root = SHARED_ROOT;

    static RootShell sharedRoot() {
        return SHARED_ROOT;
    }

    ProfileStore(Context context) {
        this.context = context.getApplicationContext();
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String activeAccount() {
        return prefs().getString(KEY_ACTIVE, "");
    }

    String savedFolderUri() {
        return prefs().getString(KEY_FOLDER, "");
    }

    void saveFolderUri(Uri uri) {
        prefs().edit().putString(KEY_FOLDER, uri.toString()).apply();
    }

    /**
     * "Selesai hari ini" dikunci ke hash SHA-256 isi XML akun, bukan
     * nama folder (laporan HP 2026-12-21: Cony-1 di folder lain
     * ikut tercatat selesai karena namanya sama). XML hanya dibaca
     * untuk hash, tidak pernah diubah atau dilog isinya. Nama ->
     * hash diisi saat folder dipindai.
     */
    private static final java.util.Map<String, String> NAME_HASH =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final String HASH_PREFIX = "h:";

    private static String today() {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date());
    }

    private java.util.Set<String> doneKeys() {
        if (!today().equals(prefs().getString("done_date", ""))) {
            return new HashSet<>();
        }
        return new HashSet<>(prefs().getStringSet("done_accounts", new HashSet<>()));
    }

    /** Kunci simpan: hash isi XML bila diketahui, nama bila tidak. */
    private static String keyFor(String account) {
        String hash = NAME_HASH.get(account);
        return hash != null ? HASH_PREFIX + hash : account;
    }

    /** Nama akun (dari pindaian terakhir) yang selesai hari ini. */
    java.util.Set<String> doneToday() {
        java.util.Set<String> keys = doneKeys();
        java.util.Set<String> names = new HashSet<>();
        for (java.util.Map.Entry<String, String> entry : NAME_HASH.entrySet()) {
            if (keys.contains(HASH_PREFIX + entry.getValue())) names.add(entry.getKey());
        }
        // Kunci lama berbasis nama (sebelum 1.0.21) hanya berlaku
        // untuk nama yang tidak punya hash.
        for (String key : keys) {
            if (!key.startsWith(HASH_PREFIX) && !NAME_HASH.containsKey(key)) names.add(key);
        }
        return names;
    }

    void markDoneToday(String account) {
        java.util.Set<String> done = doneKeys();
        done.add(keyFor(account));
        prefs().edit().putString("done_date", today())
                .putStringSet("done_accounts", done).commit();
    }

    /** Untuk Urungkan "Tandai selesai". */
    void unmarkDoneToday(String account) {
        java.util.Set<String> done = doneKeys();
        boolean changed = done.remove(keyFor(account));
        changed |= done.remove(account);
        if (changed) {
            prefs().edit().putStringSet("done_accounts", done).commit();
        }
    }

    /** Hash isi berkas akun, baca saja. Null bila gagal dibaca. */
    private String hashOf(Uri uri) {
        try (InputStream input = context.getContentResolver().openInputStream(uri)) {
            if (input == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            long total = 0;
            int read;
            while ((read = input.read(buffer)) > 0) {
                total += read;
                if (total > MAX_PROFILE_BYTES) return null;
                digest.update(buffer, 0, read);
            }
            if (total == 0) return null;
            StringBuilder hex = new StringBuilder();
            for (byte b : digest.digest()) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception error) {
            return null;
        }
    }

    boolean hasUnfinishedSwap() {
        return !prefs().getString(KEY_JOURNAL, "").isEmpty();
    }

    // --- Pindai folder ---

    List<Account> scan(Uri treeUri) {
        List<String[]> candidates = new ArrayList<>(); // folder, filename, uri
        String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
        String rootName = rootDocId.substring(rootDocId.lastIndexOf('/') + 1);
        rootName = rootName.substring(rootName.lastIndexOf(':') + 1);
        if (rootName.isEmpty()) {
            rootName = "profile";
        }
        scanDirectory(treeUri, rootDocId, rootName, 0, new HashSet<>(), candidates);

        StringBuilder input = new StringBuilder();
        for (String[] candidate : candidates) {
            input.append(candidate[0].replace('\t', ' ')
                            .replace('\n', ' ').replace('\r', ' '))
                    .append('\t')
                    .append(candidate[1].replace('\t', ' ')
                            .replace('\n', ' ').replace('\r', ' '))
                    .append('\n');
        }
        List<Account> accounts = new ArrayList<>();
        String output;
        try {
            output = MainActivity.nativeScanProfiles(input.toString());
        } catch (Throwable error) {
            output = "";
        }
        if (output != null && !output.trim().isEmpty()) {
            for (String line : output.split("\n")) {
                String[] parts = line.split("\t", -1);
                if (parts.length != 3) {
                    continue;
                }
                int index;
                try {
                    index = Integer.parseInt(parts[0]);
                } catch (NumberFormatException error) {
                    continue;
                }
                if (index < 0 || index >= candidates.size()) {
                    continue;
                }
                accounts.add(new Account(parts[1], parts[2],
                        Uri.parse(candidates.get(index)[2])));
            }
        }
        accounts.sort(Comparator.comparing(a -> a.name.toLowerCase()));
        NAME_HASH.clear();
        int hashed = 0;
        for (Account account : accounts) {
            String hash = hashOf(account.uri);
            if (hash != null) {
                NAME_HASH.put(account.name, hash);
                hashed++;
            }
        }
        ShellLog.log("PROFIL", "Folder", "Folder profil dipindai", "OK",
                "evt=profil-scan akun=" + accounts.size() + " hash=" + hashed);
        return accounts;
    }

    private void scanDirectory(Uri treeUri, String docId, String folderName, int depth,
                               Set<String> visited, List<String[]> candidates) {
        if (!visited.add(docId)) {
            return;
        }
        List<String[]> children = listChildren(treeUri, docId);
        children.sort(Comparator.comparing(c -> c[1].toLowerCase()));
        for (String[] child : children) {
            boolean isDirectory = "1".equals(child[2]);
            if (!isDirectory) {
                candidates.add(new String[]{folderName, child[1], child[3]});
            }
        }
        if (depth >= MAX_SCAN_DEPTH) {
            return;
        }
        for (String[] child : children) {
            if ("1".equals(child[2])) {
                scanDirectory(treeUri, child[0], child[1], depth + 1, visited, candidates);
            }
        }
    }

    /** Baris: documentId, displayName, isDirectory(0/1), uri. */
    private List<String[]> listChildren(Uri treeUri, String parentDocumentId) {
        List<String[]> entries = new ArrayList<>();
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(
                treeUri, parentDocumentId);
        String[] projection = {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
        };
        try (Cursor cursor = context.getContentResolver().query(
                childrenUri, projection, null, null, null)) {
            if (cursor == null) {
                return entries;
            }
            int idIndex = cursor.getColumnIndex(projection[0]);
            int nameIndex = cursor.getColumnIndex(projection[1]);
            int mimeIndex = cursor.getColumnIndex(projection[2]);
            while (cursor.moveToNext()) {
                String docId = idIndex >= 0 ? cursor.getString(idIndex) : null;
                String name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
                String mime = mimeIndex >= 0 ? cursor.getString(mimeIndex) : "";
                if (docId == null || name == null) {
                    continue;
                }
                boolean isDirectory = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                entries.add(new String[]{docId, name, isDirectory ? "1" : "0", uri.toString()});
            }
        } catch (Exception error) {
            ShellLog.log("PROFIL", "Folder", "Folder tidak terbaca", "GAGAL",
                    "evt=profil-scan-gagal izin-folder");
        }
        return entries;
    }

    // --- Swap ---

    /** Swap sinkron untuk thread bot NEW. Null = berhasil. */
    String swapInternal(Account account) {
        try {
            swapLocked(account, true);
            ShellState.releaseSwap();
            ShellState.overlay("stop-enabled", "");
            ShellState.notifyChanged();
            return null;
        } catch (SwapFailure failure) {
            ShellState.releaseSwap();
            ShellState.overlay("stop-enabled", "");
            ShellState.notifyChanged();
            return failure.getMessage();
        } catch (Exception error) {
            ShellState.releaseSwap();
            ShellState.overlay("stop-enabled", "");
            ShellState.notifyChanged();
            return "Swap gagal: " + error.getClass().getSimpleName();
        }
    }

    void swapTo(Account account, Callback callback) {
        String blocked = ShellState.recoveryBlockReason(context);
        if (blocked != null) { callback.onDone(false, blocked); return; }
        if (!ShellState.tryAcquireSwap()) {
            callback.onDone(false, "Bot/swap lain sedang jalan."); return;
        }
        new Thread(() -> {
            String message;
            boolean ok;
            try {
                message = swapLocked(account, false);
                ok = true;
            } catch (SwapFailure failure) {
                message = failure.getMessage();
                ok = false;
            } catch (Exception error) {
                message = "Swap gagal: " + error.getClass().getSimpleName()
                        + ". Akun aktif tidak diubah bila rollback berhasil; cek log.";
                ok = false;
            }
            ShellState.releaseSwap();
            ShellState.overlay("stop-enabled", "");
            ShellState.overlay(ok ? "stop" : "fail", message);
            ShellState.notifyChanged();
            callback.onDone(ok, message);
        }, "profile-swap").start();
    }

    private static final class SwapFailure extends Exception {
        SwapFailure(String message) {
            super(message);
        }
    }

    private String swapLocked(Account account, boolean fromBot) throws Exception {
        if (ShellState.running && !fromBot) {
            throw new SwapFailure("Bot shell sedang jalan. Stop dulu sebelum swap akun.");
        }
        ShellState.swapping = true;
        ShellState.overlay("start-new", "Swap profil");
        ShellState.overlay("stage", "Swap profil\tMenyiapkan akun " + account.name);
        ShellState.overlay("stop-disabled", "");
        ShellLog.log("SWAP", "Mulai", "Swap ke akun " + account.name, "JALAN",
                "evt=swap-mulai akun=" + account.name);

        String id = UUID.randomUUID().toString().replace("-", "");
        String plan = MainActivity.nativeSwapPlan(
                account.name, "backup-" + id + ".xml", "profile-" + id + ".tmp");
        if (plan == null || plan.startsWith("ERR:")) {
            throw new SwapFailure("Rencana swap ditolak core: "
                    + (plan == null ? "tidak terbaca" : plan.substring(4)));
        }
        String[] paths = plan.split("\t", -1);
        String backupPath = paths[0];
        String stagingPath = paths[1];

        // Salin berkas pilihan ke staging privat + hash. Isi tidak
        // ditampilkan/dilog, hanya ukuran dan hash yang dipakai.
        File stagingFile = new File(stagingPath);
        File stagingDir = stagingFile.getParentFile();
        if (stagingDir != null && !stagingDir.isDirectory() && !stagingDir.mkdirs()) {
            throw new SwapFailure("Folder staging privat tidak bisa dibuat.");
        }
        File backupDir = new File(backupPath).getParentFile();
        if (backupDir != null && !backupDir.isDirectory() && !backupDir.mkdirs()) {
            throw new SwapFailure("Folder backup privat tidak bisa dibuat.");
        }
        String sourceHash = copyToStaging(account.uri, stagingFile);
        ShellLog.log("SWAP", "Siapkan", "Berkas akun disalin ke staging", "OK",
                "evt=swap-stage-siap hash=" + sourceHash.substring(0, 12));

        boolean commitAttempted = false;
        try {
            step("check-root", backupPath, stagingPath, "Cek root Magisk");
            step("stop-game", backupPath, stagingPath, "Hentikan game");
            step("verify-stopped", backupPath, stagingPath, "Buktikan game berhenti");
            String activeHashBefore = hashStep("hash-active", backupPath, stagingPath,
                    "Hash profil aktif");
            prefs().edit().putString(KEY_JOURNAL, backupPath)
                    .putString("swap_journal_account", account.name).commit();
            step("backup", backupPath, stagingPath, "Backup profil aktif");
            String backupHash = hashStep("hash-backup", backupPath, stagingPath,
                    "Verifikasi hash backup");
            requireHash(activeHashBefore, backupHash,
                    "Hash backup tidak sama dengan profil aktif. Swap dibatalkan.");
            // Backup terakhir hanya sesudah hash terbukti
            // (audit 2026-12-20): backup korup tidak menjadi
            // patokan pulih.
            prefs().edit().putString(KEY_BACKUP, backupPath).commit();
            step("stage", backupPath, stagingPath, "Siapkan profil baru di folder game");
            String stagedHash = hashStep("hash-staged", backupPath, stagingPath,
                    "Verifikasi hash profil baru");
            requireHash(sourceHash, stagedHash,
                    "Hash profil baru tidak sama dengan berkas pilihan. Swap dibatalkan.");
            step("stop-game", backupPath, stagingPath, "Hentikan game lagi");
            step("verify-stopped", backupPath, stagingPath, "Cek game tetap berhenti");
            commitAttempted = true;
            step("commit", backupPath, stagingPath, "Pasang profil baru");
            String activeHash = hashStep("hash-active", backupPath, stagingPath,
                    "Verifikasi hash terpasang");
            requireHash(sourceHash, activeHash,
                    "Hash terpasang tidak sama dengan akun pilihan.");
        } catch (SwapFailure failure) {
            // Rollback hanya bila commit sudah dicoba; gagal
            // sebelum itu profil aktif sehat tidak disentuh.
            if (commitAttempted) {
                rollback(backupPath, stagingPath, failure);
            }
            prefs().edit().remove(KEY_JOURNAL)
                    .remove("swap_journal_account").commit();
            throw failure;
        } catch (Exception error) {
            if (commitAttempted) {
                rollback(backupPath, stagingPath,
                        new SwapFailure("Swap gagal: " + error.getClass().getSimpleName()));
            }
            prefs().edit().remove(KEY_JOURNAL)
                    .remove("swap_journal_account").commit();
            throw error;
        } finally {
            // Staging privat selalu dibersihkan, berhasil atau gagal.
            //noinspection ResultOfMethodCallIgnored
            stagingFile.delete();
        }

        prefs().edit()
                .putString(KEY_ACTIVE, account.name)
                .remove(KEY_JOURNAL)
                .remove("swap_journal_account")
                .commit();
        pruneBackups(backupPath);
        ShellState.activeAccount = account.name;
        String message = "Akun aktif sekarang: " + account.name
                + ". Buka game untuk membuktikannya.";
        ShellLog.log("SWAP", "Selesai", "Swap ke akun " + account.name, "OK",
                "evt=swap-selesai akun=" + account.name);
        return message;
    }

    private void rollback(String backupPath, String stagingPath, SwapFailure cause)
            throws SwapFailure {
        ShellLog.log("SWAP", "Rollback", "Swap gagal, profil lama dipulihkan", "JALAN",
                "evt=swap-rollback");
        try {
            step("stop-game", backupPath, stagingPath, "Hentikan game untuk rollback");
            step("restore", backupPath, stagingPath, "Pulihkan backup profil lama");
            String restoredHash = hashStep("hash-active", backupPath, stagingPath,
                    "Verifikasi hash hasil rollback");
            String backupHash = hashStep("hash-backup", backupPath, stagingPath,
                    "Hash backup pembanding");
            requireHash(backupHash, restoredHash, "Hash rollback tidak sama dengan backup.");
            ShellLog.log("SWAP", "Rollback", "Profil lama kembali aktif", "OK",
                    "evt=swap-rollback-ok");
        } catch (SwapFailure rollbackFailure) {
            throw new SwapFailure(cause.getMessage()
                    + " Rollback juga gagal (" + rollbackFailure.getMessage()
                    + "). Jangan buka game dulu; pakai tombol Pulihkan backup terakhir.");
        }
    }

    /** Retensi backup swap privat: simpan 3 terbaru, jangan hapus
     *  yang dirujuk jurnal (audit 1.0.6). */
    private void pruneBackups(String keepPath) {
        try {
            File dir = new File(keepPath).getParentFile();
            if (dir == null) return;
            File[] files = dir.listFiles((d, n) -> n.startsWith("backup-") && n.endsWith(".xml"));
            if (files == null || files.length <= 3) return;
            java.util.Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            String journal = prefs().getString(KEY_JOURNAL, "");
            for (int i = 3; i < files.length; i++) {
                if (!files[i].getAbsolutePath().equals(journal)
                        && !files[i].getAbsolutePath().equals(keepPath)) {
                    //noinspection ResultOfMethodCallIgnored
                    files[i].delete();
                    //noinspection ResultOfMethodCallIgnored
                    new File(files[i].getAbsolutePath() + ".trident.bak").delete();
                    //noinspection ResultOfMethodCallIgnored
                    new File(files[i].getAbsolutePath() + ".cocos.bak").delete();
                }
            }
        } catch (Exception ignored) {
        }
    }

    /** Pemulihan manual dari backup terakhir / jurnal swap terputus. */
    void restoreLastBackup(Callback callback) {
        if (!ShellState.tryAcquireSwap()) {
            callback.onDone(false, "Bot/swap lain sedang jalan."); return;
        }
        new Thread(() -> {
            String backupPath = prefs().getString(KEY_JOURNAL, "");
            if (backupPath.isEmpty()) {
                backupPath = prefs().getString(KEY_BACKUP, "");
            }
            if (backupPath.isEmpty()) {
                ShellState.releaseSwap();
                callback.onDone(false, "Belum ada backup swap yang tercatat.");
                return;
            }
            ShellState.overlay("start-new", "Pulihkan backup");
            ShellState.overlay("stop-disabled", "");
            try {
                step("check-root", backupPath, "", "Cek root Magisk");
                step("stop-game", backupPath, "", "Hentikan game");
                step("verify-stopped", backupPath, "", "Buktikan game berhenti");
                step("restore", backupPath, "", "Pulihkan backup profil lama");
                String restoredHash = hashStep("hash-active", backupPath, "",
                        "Verifikasi hash hasil pulih");
                String backupHash = hashStep("hash-backup", backupPath, "",
                        "Hash backup pembanding");
                requireHash(backupHash, restoredHash,
                        "Hash hasil pulih tidak sama dengan backup.");
                prefs().edit().remove(KEY_JOURNAL).remove("swap_journal_account")
                        .putString(KEY_ACTIVE, "tidak diketahui (hasil pulih)").commit();
                ShellState.releaseSwap();
                ShellState.overlay("stop-enabled", "");
                ShellState.overlay("stop", "Backup terakhir dipulihkan");
                ShellLog.log("SWAP", "Pulih", "Backup terakhir dipulihkan", "OK",
                        "evt=swap-pulih-manual");
                callback.onDone(true, "Backup terakhir dipulihkan. Buka game untuk mengecek akunnya.");
            } catch (Exception error) {
                ShellState.releaseSwap();
                ShellState.overlay("stop-enabled", "");
                ShellState.overlay("fail", "Pulihkan backup gagal");
                callback.onDone(false, "Pulihkan backup gagal: " + error.getMessage());
            }
            ShellState.notifyChanged();
        }, "profile-restore").start();
    }

    private RootShell.Result runStep(String step, String backupPath, String stagingPath) {
        String script = MainActivity.nativeSwapCommand(step, backupPath, stagingPath);
        return root.execute(script, 30000L);
    }

    private void step(String step, String backupPath, String stagingPath, String label)
            throws SwapFailure {
        ShellState.overlay("stage", "Swap profil\t" + label);
        RootShell.Result result = runStep(step, backupPath, stagingPath);
        if (!result.ok) {
            ShellLog.log("SWAP", label, label, "GAGAL",
                    "evt=swap-gagal langkah=" + step + " kode=" + result.errorCode);
            throw new SwapFailure(label + " gagal (" + result.errorCode
                    + "). Cek izin root Magisk untuk shell ini, lalu coba lagi.");
        }
        ShellLog.log("SWAP", label, label, "OK", "evt=swap-langkah langkah=" + step);
    }

    private String hashStep(String step, String backupPath, String stagingPath, String label)
            throws SwapFailure {
        ShellState.overlay("stage", "Swap profil\t" + label);
        RootShell.Result result = runStep(step, backupPath, stagingPath);
        String hash = result.output.trim().split("\\s+")[0].toLowerCase();
        if (!result.ok || hash.length() != 64) {
            ShellLog.log("SWAP", label, label, "GAGAL",
                    "evt=swap-gagal langkah=" + step + " kode=" + result.errorCode);
            throw new SwapFailure(label + " gagal (" + result.errorCode + ").");
        }
        ShellLog.log("SWAP", label, label, "OK",
                "evt=swap-hash langkah=" + step + " hash=" + hash.substring(0, 12));
        return hash;
    }

    private void requireHash(String expected, String actual, String message)
            throws SwapFailure {
        boolean match;
        try {
            match = "1".equals(MainActivity.nativeHashesMatch(expected, actual));
        } catch (Throwable error) {
            match = expected.equalsIgnoreCase(actual);
        }
        if (!match) {
            throw new SwapFailure(message);
        }
    }

    private String copyToStaging(Uri uri, File stagingFile) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        long total = 0;
        try (InputStream input = context.getContentResolver().openInputStream(uri);
             FileOutputStream output = new FileOutputStream(stagingFile)) {
            if (input == null) {
                throw new SwapFailure("Berkas akun tidak bisa dibuka. Pilih folder lagi.");
            }
            byte[] buffer = new byte[8192];
            int read;
            while ((read = input.read(buffer)) > 0) {
                total += read;
                if (total > MAX_PROFILE_BYTES) {
                    throw new SwapFailure("Berkas akun terlalu besar untuk profil (maks 2 MB).");
                }
                digest.update(buffer, 0, read);
                output.write(buffer, 0, read);
            }
            output.getFD().sync();
        }
        if (total == 0) {
            throw new SwapFailure("Berkas akun kosong. Swap dibatalkan.");
        }
        // Staging hanya untuk pemilik aplikasi.
        //noinspection ResultOfMethodCallIgnored
        stagingFile.setReadable(false, false);
        //noinspection ResultOfMethodCallIgnored
        stagingFile.setWritable(false, false);
        //noinspection ResultOfMethodCallIgnored
        stagingFile.setReadable(true, true);
        //noinspection ResultOfMethodCallIgnored
        stagingFile.setWritable(true, true);
        StringBuilder hash = new StringBuilder();
        for (byte value : digest.digest()) {
            hash.append(String.format("%02x", value));
        }
        return hash.toString();
    }
}
