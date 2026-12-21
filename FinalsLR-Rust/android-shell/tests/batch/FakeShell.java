package com.finals.lr.rustshell;

import android.content.Context;
import android.os.SystemClock;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** HP tiruan untuk BatchTest. Tiap akun punya daftar hasil, satu
 *  per kali game dibuka (yang terakhir diulang):
 *  "claimed" / "empty" / ... = selesai; "!KODE" = gagal; "...@720" =
 *  baru sesudah 720 dtk; "crash" = proses game mati; "error" = Java
 *  melempar error; "stop" = James menekan Stop. Log engine bisa
 *  ditaruh di depan ("7d-tidak-ada,claimed"); "back" di depan =
 *  engine menekan Back sekali; "terms" di depan = layar Terms tegak
 *  selama 60 dtk, overlay disembunyikan. */
final class Phone {
    static final Map<String, List<String>> PLAN = new HashMap<>();
    static final Map<String, List<String>> SWAP_PLAN = new HashMap<>();
    static final Map<String, Integer> RUNS = new HashMap<>();
    static final Map<String, Integer> SWAPS = new HashMap<>();
    /** "akun@ms" tiap kali game dibuka. */
    static final List<String> OPENED = new ArrayList<>();
    static final List<String> COMMANDS = new ArrayList<>();
    static final List<String> LOG = new ArrayList<>();
    static final List<String> DONE = new ArrayList<>();
    static final List<String> EVIDENCE = new ArrayList<>();
    static final List<String> LAST_RESULT = new ArrayList<>();
    static final List<String> OVERLAY = new ArrayList<>();
    static boolean monotonicOnly = true;
    static Runnable finished = () -> { };
    private static boolean gameAlive;
    private static boolean logsSent;
    private static long openedAt;

    private Phone() {
    }

    static void reset() {
        PLAN.clear();
        SWAP_PLAN.clear();
        RUNS.clear();
        SWAPS.clear();
        OPENED.clear();
        COMMANDS.clear();
        LOG.clear();
        DONE.clear();
        EVIDENCE.clear();
        LAST_RESULT.clear();
        OVERLAY.clear();
        android.os.PowerManager.EVENTS.clear();
        monotonicOnly = true;
        gameAlive = false;
        SystemClock.now = 5_000_000L;
        SystemClock.stopAt = Long.MAX_VALUE;
        ShellState.stopRequested = false;
    }

    private static String nth(List<String> results, int run) {
        return results.get(Math.min(run, results.size()) - 1);
    }

    private static String current() {
        String account = ShellState.activeAccount;
        return nth(PLAN.get(account), RUNS.get(account));
    }

    static String swap(String account) {
        int count = SWAPS.merge(account, 1, Integer::sum);
        List<String> results = SWAP_PLAN.get(account);
        if (results == null) {
            return null;
        }
        String message = nth(results, count);
        return "ok".equals(message) ? null : message;
    }

    static RootShell.Result root(String action) {
        COMMANDS.add(action);
        if ("stop-game".equals(action)) {
            gameAlive = false;
        } else if ("launch".equals(action)) {
            gameAlive = true;
        } else if ("verify-stopped".equals(action)) {
            return new RootShell.Result(!gameAlive, "", "");
        }
        return new RootShell.Result(true, "", "");
    }

    static void engineStart() {
        RUNS.merge(ShellState.activeAccount, 1, Integer::sum);
        OPENED.add(ShellState.activeAccount + "@" + SystemClock.now);
        openedAt = SystemClock.now;
        logsSent = false;
        if ("crash".equals(current())) {
            gameAlive = false;
        }
    }

    static FrameCapture.Frame frame() {
        SystemClock.sleep(100);
        if ("error".equals(current())) {
            throw new IllegalStateException("tiruan");
        }
        return gameAlive && !inTerms() ? new FrameCapture.Frame(2340, 1080)
                : new FrameCapture.Frame(1080, 2340);
    }

    private static boolean inTerms() {
        return current().startsWith("terms,") && SystemClock.now - openedAt < 60_000L;
    }

    static String poll(long nowMs) {
        monotonicOnly &= nowMs == SystemClock.now;
        if (gameAlive && inTerms()) {
            return "WAIT\t500\tTerms\tdetail\t1\t";
        }
        String[] steps = current().split(",");
        StringBuilder logs = new StringBuilder();
        for (int i = 0; i < steps.length - 1 && !logsSent; i++) {
            logs.append("\nLOG\t7D\t").append(steps[i]).append("\tOK\tevt=tiruan");
        }
        boolean back = !logsSent && "back".equals(steps[0]);
        logsSent = true;
        if (back) {
            return "BACK\t180\tTahap\tdetail\t0\t" + logs;
        }
        String result = steps[steps.length - 1];
        String wait = "WAIT\t500\tTahap\tdetail\t0\t" + logs;
        if ("stop".equals(result)) {
            ShellState.stopRequested = true;
            return wait;
        }
        if (!gameAlive) {
            return wait;
        }
        String[] timed = result.split("@");
        if (timed.length > 1
                && SystemClock.now - openedAt < Long.parseLong(timed[1]) * 1000L) {
            return wait;
        }
        return timed[0].startsWith("!")
                ? "FAIL\t" + timed[0].substring(1) + "\tTahap\tdetail\t0" + logs
                : "DONE\t" + timed[0] + "\tSelesai\tdetail\t0" + logs;
    }
}

final class ShellState {
    static volatile boolean running;
    static volatile boolean swapping;
    static volatile boolean stopRequested;
    static volatile boolean termsHold;
    static volatile String mode = "";
    static volatile String activeAccount = "";

    static void overlay(String action, String text) {
        Phone.OVERLAY.add(action + " " + text);
    }

    static void notifyChanged() {
    }

    static void releaseBot() {
        running = false;
    }
}

final class ShellLog {
    static void log(String feature, String stage, String action, String result, String evidence) {
        if ("NEW".equals(feature)) {
            Phone.LOG.add(stage + " | " + action + " | " + evidence);
        }
    }
}

final class MainActivity {
    static String nativeBotCommand(String action, String arg) {
        return action;
    }

    static String nativeNewStart(int claim7d, int claimGiftBox, int loginOnly) {
        Phone.engineStart();
        return "";
    }

    static String nativeNewPoll(byte[] rgba, int width, int height, long nowMs) {
        return Phone.poll(nowMs);
    }

    static String nativeNewStop() {
        return "";
    }

    static String nativeInventoryRow(String date, String id, String status, String rangers) {
        return date + "," + id + ",,,," + status;
    }

    static String nativeInventoryRowStats(String date, String id, String status,
                                          String rangers, String stats) {
        return nativeInventoryRow(date, id, status, rangers);
    }

    static String nativeInventoryHeader() {
        return "";
    }
}

final class ScheduleManager {
    static void onBotFinished(Context context) {
        Phone.finished.run();
    }
}

final class Prefs {
    static void markRunStarted(Context context) {
    }

    static void saveLastResultNew(Context context, String summary) {
        Phone.LAST_RESULT.add(summary);
    }
}

final class RootShell {
    static final class Result {
        final boolean ok;
        final String output;
        final String errorCode;

        Result(boolean ok, String output, String errorCode) {
            this.ok = ok;
            this.output = output;
            this.errorCode = errorCode;
        }
    }

    Result execute(String script, long timeoutMs) {
        return Phone.root(script);
    }
}

final class ProfileStore {
    static final class Account {
        final String name;

        Account(String name) {
            this.name = name;
        }
    }

    private static final RootShell ROOT = new RootShell();

    static RootShell sharedRoot() {
        return ROOT;
    }

    String swapInternal(Account account) {
        return Phone.swap(account.name);
    }

    void markDoneToday(String name) {
        Phone.DONE.add(name);
    }
}

final class FrameCapture {
    interface RootFn {
        RootShell.Result run(String action);
    }

    static final class Frame {
        final byte[] rgba = new byte[0];
        final int width;
        final int height;

        Frame(int width, int height) {
            this.width = width;
            this.height = height;
        }
    }

    static Frame capture(Context context, RootFn root) {
        return Phone.frame();
    }

    static boolean saveScreenshot(Context context, File target) {
        Phone.EVIDENCE.add(target.getName());
        return true;
    }

    static boolean saveEvidenceJpeg(Context context, File target) {
        return saveScreenshot(context, target);
    }
}
