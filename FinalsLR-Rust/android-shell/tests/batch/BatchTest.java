package com.finals.lr.rustshell;

import android.content.Context;
import android.os.PowerManager;
import android.os.SystemClock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Kebocoran batch NEW (docs/AUDIT-2026-12-21-KEBOCORAN.md, B1-B13). */
public final class BatchTest {
    private static final long MINUTE = 60_000L;
    private static int failures;
    private static String scenario;
    private static Context context;

    interface Scenario {
        void run() throws Exception;
    }

    private static void test(String name, Scenario body) throws Exception {
        scenario = name;
        int before = failures;
        Phone.reset();
        context = new Context(Files.createTempDirectory("batch").toFile());
        body.run();
        if (failures == before) {
            System.out.println("LULUS " + name);
        }
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            failures++;
            System.out.println("GAGAL " + scenario + ": " + what);
        }
    }

    private static void plan(String account, String... results) {
        Phone.PLAN.put(account, Arrays.asList(results));
    }

    private static String run(String... names) throws Exception {
        return run(false, names);
    }

    private static String run(boolean loginOnly, String... names) throws Exception {
        List<ProfileStore.Account> accounts = new ArrayList<>();
        for (String name : names) {
            accounts.add(new ProfileStore.Account(name));
        }
        CountDownLatch finished = new CountDownLatch(1);
        Phone.finished = finished::countDown;
        String[] summary = {""};
        NewBot bot = new NewBot(context, new ProfileStore(), accounts, true, true, loginOnly,
                text -> summary[0] = text);
        bot.start();
        if (!finished.await(10, TimeUnit.SECONDS)) {
            check(false, "batch tidak selesai dalam 10 dtk nyata");
            ShellState.stopRequested = true;
            bot.interrupt();
            finished.await(5, TimeUnit.SECONDS);
        }
        return summary[0];
    }

    private static int opened(String account) {
        return Phone.RUNS.getOrDefault(account, 0);
    }

    /** Jam virtual saat game akun dibuka untuk kali ke-n (dari 1). */
    private static long openedAt(String account, int n) {
        int seen = 0;
        for (String entry : Phone.OPENED) {
            String[] parts = entry.split("@");
            if (parts[0].equals(account) && ++seen == n) {
                return Long.parseLong(parts[1]);
            }
        }
        check(false, account + " tidak pernah dibuka " + n + "x");
        return 0L;
    }

    private static long logs(String part) {
        return Phone.LOG.stream().filter(line -> line.contains(part)).count();
    }

    private static void done(String... names) {
        check(new TreeSet<>(Phone.DONE).equals(new TreeSet<>(Arrays.asList(names))),
                "selesai " + Phone.DONE + ", harusnya " + Arrays.toString(names));
    }

    public static void main(String[] args) throws Exception {
        test("kontrol: semua sukses", () -> {
            plan("A", "claimed");
            plan("B", "empty");
            String summary = run("A", "B");
            done("A", "B");
            check(summary.startsWith("NEW selesai. 2 akun selesai, 0 gagal."), summary);
        });
        test("kontrol: gagal terpisah diulang di akhir", () -> {
            plan("A", "!GIFTBOX_OPEN_TIMEOUT", "!GIFTBOX_OPEN_TIMEOUT", "claimed");
            plan("B", "claimed");
            run("A", "B");
            done("A", "B");
            check(Phone.OPENED.get(2).startsWith("B@"), "urutan " + Phone.OPENED);
        });
        test("kontrol: Stop langsung berhenti", () -> {
            plan("A", "stop");
            plan("B", "claimed");
            String summary = run("A", "B");
            done();
            check(opened("B") == 0, "B tetap dibuka");
            check(summary.startsWith("NEW dihentikan James."), summary);
        });

        // B1: 3 akun beruntun gagal kode sama.
        test("b1: 3 login ditolak = jeda lalu lanjut, semua akhirnya diulang", () -> {
            for (String name : new String[]{"A", "B", "C"}) {
                plan(name, "!LOGIN_REJECTED", "claimed");
            }
            plan("D", "claimed");
            String summary = run("A", "B", "C", "D");
            done("A", "B", "C", "D");
            check(openedAt("D", 1) - openedAt("C", 1) >= 10 * MINUTE, "tanpa jeda 10 menit");
            check(summary.contains("4 akun selesai, 0 gagal"), summary);
        });
        test("b1: jeda 10 lalu 20 menit, kali ketiga berhenti", () -> {
            String[] names = "A B C D E F G H I J K".split(" ");
            for (String name : names) {
                plan(name, "!LOGIN_REJECTED");
            }
            String summary = run(names);
            check(openedAt("G", 1) - openedAt("F", 1) >= 20 * MINUTE, "jeda kedua bukan 20 menit");
            check(opened("J") == 0, "J tetap dibuka");
            check(summary.contains("Tidak diproses: J, K."), summary);
        });
        test("b1: kerusakan HP langsung berhenti tanpa jeda", () -> {
            for (String name : new String[]{"A", "B", "C", "D"}) {
                plan(name, "!CORE_PANIC");
            }
            run("A", "B", "C", "D");
            check(opened("C") > 0 && opened("D") == 0, "dibuka " + Phone.OPENED);
            check(openedAt("C", 1) - openedAt("A", 1) < 5 * MINUTE, "ada jeda");
        });
        test("b1: hitungan beruntun tidak terbawa ke putaran ulang", () -> {
            plan("A", "!TAP_TO_START_STUCK", "!TAP_TO_START_STUCK");
            plan("B", "claimed");
            plan("C", "!TAP_TO_START_STUCK", "claimed");
            plan("D", "!TAP_TO_START_STUCK", "claimed");
            run("A", "B", "C", "D");
            done("B", "C", "D");
            check(logs("new-jeda-beruntun") == 0, "ada jeda beruntun padahal hanya 2 berturut");
        });

        test("b1: Stop tetap berlaku selama jeda", () -> {
            for (String name : new String[]{"A", "B", "C", "D"}) {
                plan(name, "!LOGIN_REJECTED");
            }
            long start = SystemClock.now;
            SystemClock.stopAt = start + 5 * MINUTE;
            SystemClock.stop = () -> ShellState.stopRequested = true;
            String summary = run("A", "B", "C", "D");
            check(SystemClock.now - start < 6 * MINUTE, "baru berhenti sesudah jeda habis");
            check(opened("D") == 0, "D tetap dibuka");
            check(summary.startsWith("NEW dihentikan James."), summary);
            check(PowerManager.EVENTS.equals(Arrays.asList("acquire", "release")),
                    "wakelock " + PowerManager.EVENTS);
        });
        test("b1: tombol Stop terlihat selama jeda walau gagal di Terms", () -> {
            for (String name : new String[]{"A", "B", "C"}) {
                plan(name, "terms,!GAME_BOOT_TIMEOUT", "terms,!GAME_BOOT_TIMEOUT");
            }
            plan("D", "claimed");
            run("A", "B", "C", "D");
            boolean hidden = false;
            boolean paused = false;
            for (String entry : Phone.OVERLAY) {
                if (entry.startsWith("terms-")) {
                    hidden = entry.startsWith("terms-acquire");
                }
                if (entry.startsWith("stage Jeda")) {
                    paused = true;
                    check(!hidden, "overlay masih tersembunyi: " + entry);
                }
            }
            check(paused, "tidak ada jeda");
        });

        // B2: jarak sebelum login diulang.
        test("b2: login ditolak diulang paling cepat 10 menit kemudian", () -> {
            plan("A", "!LOGIN_REJECTED", "claimed");
            run("A");
            done("A");
            check(openedAt("A", 2) - openedAt("A", 1) >= 10 * MINUTE, "terlalu cepat diulang");
        });
        test("b2: gagal selain login tidak menunggu", () -> {
            plan("A", "!GIFTBOX_OPEN_TIMEOUT", "!GIFTBOX_OPEN_TIMEOUT", "claimed");
            run("A");
            done("A");
            check(openedAt("A", 3) - openedAt("A", 1) < MINUTE, "menunggu tanpa perlu");
        });

        // B3 + B4: jeda jaringan.
        test("b3: jaringan putus sesudah restart dapat jeda", () -> {
            plan("A", "!SEVEN_DAY_UNVERIFIED", "!ERROR_NETWORK", "claimed");
            plan("B", "claimed");
            run("A", "B");
            done("A", "B");
            check(openedAt("A", 3) - openedAt("A", 2) >= 2 * MINUTE, "tanpa jeda jaringan");
            check(openedAt("A", 3) < openedAt("B", 1), "A tidak langsung diulang");
        });
        test("b4: jatah jeda jaringan mulai ulang sesudah akun selesai", () -> {
            plan("A", "!ERROR_NETWORK", "!ERROR_NETWORK", "!ERROR_NETWORK", "claimed");
            plan("B", "!ERROR_NETWORK", "!ERROR_NETWORK", "claimed");
            run("A", "B");
            done("A", "B");
        });
        test("b4: jaringan mati terus tetap berhenti", () -> {
            plan("A", "!ERROR_NETWORK");
            plan("B", "claimed");
            String summary = run("A", "B");
            check(opened("A") == 5, "A dibuka " + opened("A") + "x");
            check(summary.contains("gagal 1: A (ERROR_NETWORK)")
                    && summary.contains("Tidak diproses: B."), summary);
        });

        // B5: nama akun yang tidak diproses.
        test("b5: nama 'Tidak diproses' sesuai antrean", () -> {
            AccountDatabaseStore.update(context, "A", "Gagal TAP_TO_START_STUCK", "");
            for (String name : new String[]{"B", "C", "D"}) {
                plan(name, "!TAP_GAGAL");
            }
            plan("A", "claimed");
            plan("E", "claimed");
            String summary = run("A", "B", "C", "D", "E");
            check(summary.contains("Tidak diproses: E, A."), summary);
        });

        // B6: swap gagal.
        test("b6: swap gagal diulang sekali di akhir", () -> {
            Phone.SWAP_PLAN.put("A", Arrays.asList("Berkas akun tidak bisa dibaca.", "ok"));
            plan("A", "claimed");
            plan("B", "claimed");
            run("A", "B");
            done("A", "B");
            check(Phone.SWAPS.get("A") == 2, "swap A " + Phone.SWAPS.get("A") + "x");
        });
        test("b6: swap tidak aman tetap menghentikan batch", () -> {
            Phone.SWAP_PLAN.put("A", Arrays.asList("Rollback gagal. Pakai Pulihkan backup.", "ok"));
            plan("A", "claimed");
            plan("B", "claimed");
            run("A", "B");
            done();
            check(Phone.SWAPS.get("A") == 1 && opened("B") == 0, "batch tetap jalan");
        });

        // B7: akun macet.
        test("b7: akun lewat batas waktu tidak dibuka 4x", () -> {
            plan("A", "!ACCOUNT_TIMEOUT@720");
            plan("B", "claimed");
            run("A", "B");
            done("B");
            check(opened("A") == 2, "A dibuka " + opened("A") + "x");
            check(openedAt("B", 1) < openedAt("A", 2), "B menunggu A");
        });

        // B8: game mati.
        test("b8: game crash dibuka ulang, bukan ditunggu 5 menit", () -> {
            plan("A", "crash", "claimed");
            run("A");
            done("A");
            check(openedAt("A", 2) - openedAt("A", 1) < MINUTE, "terlalu lama");
            check(logs("kode=GAME_CLOSED") > 0, "GAME_CLOSED tidak dicatat");
            check(Phone.EVIDENCE.stream().anyMatch(name -> name.contains("GAME_CLOSED")),
                    "tanpa screenshot");
        });

        test("b8: Terms tegak dengan game hidup bukan game mati", () -> {
            plan("A", "terms,claimed");
            run("A");
            done("A");
            check(opened("A") == 1, "A dibuka " + opened("A") + "x");
        });

        // B9: layar HP.
        test("b9: layar dinyalakan sebelum game dibuka dan dijaga selama batch", () -> {
            plan("A", "!GIFTBOX_OPEN_TIMEOUT", "claimed");
            run("A");
            for (int i = 0; i < Phone.COMMANDS.size(); i++) {
                check(!"launch".equals(Phone.COMMANDS.get(i))
                                || i > 0 && "wake-screen".equals(Phone.COMMANDS.get(i - 1)),
                        "game dibuka tanpa menyalakan layar");
            }
            check(PowerManager.EVENTS.equals(Arrays.asList("acquire", "release")),
                    "wakelock " + PowerManager.EVENTS);
        });

        // B10: jam.
        test("b10: engine dan jeda memakai jam monotonic", () -> {
            plan("A", "!GIFTBOX_OPEN_TIMEOUT@30", "claimed");
            run("A");
            done("A");
            check(Phone.monotonicOnly, "jam sistem masih dipakai");
        });

        // B11: jejak run yang terputus.
        test("b11: 'Run terakhir' sudah ditulis saat batch mulai", () -> {
            plan("A", "claimed");
            run("A");
            check(Phone.LAST_RESULT.size() == 2
                    && Phone.LAST_RESULT.get(0).contains("belum sampai selesai")
                    && Phone.LAST_RESULT.get(1).contains("1 akun selesai"),
                    "" + Phone.LAST_RESULT);
        });
        test("b11: Pakai akun tidak menimpa 'Run terakhir'", () -> {
            plan("A", "login-only");
            String summary = run(true, "A");
            check(Phone.LAST_RESULT.isEmpty(), "" + Phone.LAST_RESULT);
            check(summary.contains("sudah di lobby"), summary);
        });

        // B12: hasil 7D.
        test("b12: hasil 7D per akun, jumlah hilang, 1 screenshot", () -> {
            plan("A", "7d-tidak-ada,claimed");
            plan("B", "klaim-tiket-7d,tiket-sudah-di-claim,claimed");
            plan("C", "tiket-sudah-di-claim,claimed");
            plan("D", "7d-tidak-ada,empty");
            String summary = run("A", "B", "C", "D");
            check(summary.contains("7D tidak ada: 2 akun"), summary);
            check(summary.matches("(?s).*A Level [^,]*7D tidak ada.*"), summary);
            check(summary.matches("(?s).*B Level [^,]*7D diklaim.*"), summary);
            check(summary.matches("(?s).*C Level [^,]*7D sudah diklaim.*"), summary);
            check(Phone.EVIDENCE.stream().filter(name -> name.startsWith("lobby-")
                    && name.endsWith("-7d-tidak-ada.jpg")).count() == 1, "" + Phone.EVIDENCE);
        });
        test("b12: klaim di percobaan pertama tetap tercatat sesudah restart", () -> {
            plan("A", "klaim-get-7d,!GIFTBOX_OPEN_TIMEOUT", "tiket-sudah-di-claim,claimed");
            String summary = run("A");
            check(summary.contains("7D diklaim"), summary);
        });

        // B13: penjelasan kode gagal.
        test("b13: semua kode gagal punya penjelasan", () -> {
            TreeSet<String> codes = new TreeSet<>();
            Path root = Path.of(args[0]);
            collect(codes, Files.readString(root.resolve("src/new_engine.rs")),
                    "\"([A-Z]+(?:_[A-Z]+)+)\"");
            collect(codes, Files.readString(root.resolve("src/terms.rs")),
                    "\"([A-Z]+(?:_[A-Z]+)+)\"");
            collect(codes, Files.readString(root.resolve("src/popup.rs")),
                    "\"([A-Z]+(?:_[A-Z]+)+)\"");
            String bridge = Files.readString(root.resolve("android-shell/bridge/src/lib.rs"));
            collect(codes, bridge.substring(0, bridge.indexOf("struct RerollSession")),
                    "FAIL\\\\t([A-Z]+(?:_[A-Z]+)+)");
            collect(codes, Files.readString(root.resolve(
                    "android-shell/app/src/com/finals/lr/rustshell/NewBot.java")),
                    "\"([A-Z]+(?:_[A-Z]+)+)[\"|]");
            check(codes.size() > 30, "kode terbaca hanya " + codes);
            codes.removeIf(code -> !"Lainnya".equals(
                    FailReason.fromStatus("Gagal " + code).shortLabel));
            check(codes.isEmpty(), "tanpa penjelasan: " + codes);
        });
        test("b13: tombol Back tidak dicatat dua kali", () -> {
            plan("A", "back,claimed");
            run("A");
            check(logs("Keluar menu gacha") == 0, "" + Phone.LOG);
        });

        // Ringkasan jujur.
        test("b15: nama berawalan sama tidak saling menghapus di ringkasan", () -> {
            plan("Anya 2", "claimed");
            plan("Anya", "claimed");
            String summary = run("Anya 2", "Anya");
            check(summary.contains(" Anya 2 Level"), summary);
        });
        test("b15: kena batas 6 jam bukan 'NEW selesai'", () -> {
            String[] names = new String[30];
            for (int i = 0; i < names.length; i++) {
                names[i] = "akun" + i;
                plan(names[i], "claimed@780");
            }
            String summary = run(names);
            check(summary.startsWith("NEW selesai sebagian. Selesai ")
                    && summary.contains(", gagal 0.")
                    && summary.contains("Tidak diproses: "), summary.substring(0, 80));
        });

        // Error Java di satu akun.
        test("b14: error tak terduga di satu akun tidak mematikan batch", () -> {
            plan("A", "claimed");
            plan("B", "error", "claimed");
            plan("C", "claimed");
            run("A", "B", "C");
            done("A", "B", "C");
            check(logs("evt=new-gagal kode=BOT_ERROR") == 1, "BOT_ERROR tidak dicatat");
        });

        System.out.println(failures == 0 ? "Semua simulasi batch lulus."
                : failures + " pemeriksaan gagal.");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void collect(TreeSet<String> codes, String text, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(text);
        while (matcher.find()) {
            codes.add(matcher.group(1));
        }
    }
}
