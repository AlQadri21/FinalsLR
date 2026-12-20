package com.finals.lr.rustshell;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * UI FinalsLR Rust, arah Dark-Slate Control Room:
 * Kontrol hub NEW/REROLL, Setting NEW, Setting REROLL, Log, Lainnya.
 * Shell tidak mengambil keputusan bot; engine, overlay, jadwal,
 * OTA, vault, dan inventaris diputuskan core Rust.
 */
public final class MainActivity extends Activity {
    private static final int CANVAS = Color.rgb(0x12, 0x14, 0x17);
    private static final int SURFACE = Color.rgb(0x1B, 0x1F, 0x24);
    private static final int SURFACE_ALT = Color.rgb(0x2A, 0x31, 0x3A);
    private static final int TEXT = Color.rgb(0xF1, 0xF5, 0xF9);
    private static final int MUTED = Color.rgb(0xA8, 0xB6, 0xC6);
    private static final int ACCENT = Color.rgb(0x22, 0xD4, 0x7F);
    private static final int ON_ACCENT = Color.rgb(0x0B, 0x1F, 0x14);
    private static final int DANGER = Color.rgb(0xC2, 0x26, 0x26);
    private static final int WARNING = Color.rgb(0xFF, 0xB4, 0x54);

    private static final int REQUEST_FOLDER = 101;
    private static final int REQUEST_NOTIFICATIONS = 102;
    private static final int REQUEST_LOG_ZIP = 103;
    private static final int REQUEST_INVENTORY_CSV = 104;
    private static final int REQUEST_BACKUP_EXPORT = 105;
    private static final int REQUEST_BACKUP_IMPORT = 106;
    private static final int REQUEST_IMPORT_FOLDER = 107;
    private static final int REQUEST_DATABASE_CSV = 108;

    static {
        System.loadLibrary("finalslr_shell");
    }

    static native String nativeCoreVersion();

    static native String nativeSelfTest();

    static native String nativeOverlayCommand(String action, String arg);

    static native String nativeScanProfiles(String input);

    static native String nativeSwapPlan(String account, String backupName, String stagingName);

    static native String nativeSwapCommand(String step, String backupPath, String stagingPath);

    static native String nativeHashesMatch(String expected, String actual);

    static native String nativeReadableLog(String time, String feature, String stage,
                                           String action, String result, String evidence);

    static native String nativeLogSummary(String logText);

    static native String nativeNewStart(int claim7d, int claimGiftBox);

    static native String nativeNewStop();

    static native String nativeBotCommand(String action, String arg);

    static native String nativeNewPoll(byte[] rgb, int width, int height, long nowMs);

    static native String nativeRerollStart(String targets, int maxAttempts, int pullSingle,
                                           String backupFolder, int resetSession,
                                           int bannerConfirmed, int resetConfirmed,
                                           long nowMs);

    static native String nativeRerollRestore(String saved, int bannerConfirmed, long nowMs);

    static native String nativeRerollPoll(byte[] rgb, int width, int height, long nowMs);

    static native String nativeRerollEvent(String event, String arg, long nowMs);

    static native String nativeScheduleSaved(int enabled, int hour, int minute, int offset);

    static native String nativeScheduleEval(String saved, long nowMs, long lastFiredMs,
                                            String running);

    static native String nativeScheduleNext(String saved, long nowMs);

    static native String nativeOtaBaseUrl();

    static native String nativeOtaCheck(int installedPack, int installedCode,
                                        int pack, int code, String name);

    static native String nativeOtaValidateUrl(String url);

    static native String nativeOtaVerify(String path, long size, String sha256, byte[] bytes);

    static native String nativeVaultEncrypt(String password, String plainB64,
                                            String saltB64, String nonceB64);

    static native String nativeVaultDecrypt(String password, String sealedB64);

    static native String nativeInventoryHeader();

    static native String nativeInventoryRow(String date, String gameId,
                                            String status, String rangers);
    static native String nativeInventoryRowStats(String date, String gameId,
                                            String status, String rangers,
                                            String stats);

    static native String nativeRedactLog(String text);

    static native String nativeTemplateInfo();

    /** Versi tampil selalu dari PackageManager (audit 1.0.8),
     *  bukan teks hardcode yang basi tiap rilis. */
    private String versionName() {
        return OtaManager.installedVersionName(this);
    }

    private String versionLabel() {
        return versionName() + " (versionCode "
                + OtaManager.installedVersionCode(this) + ")";
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private ProfileStore profileStore;
    private final List<ProfileStore.Account> accounts = new ArrayList<>();
    private final List<String> checkedOrder = new ArrayList<>();
    private String accountsSignature = "";
    private String currentTab = "Kontrol";
    private LinearLayout content;
    private final Map<String, Button> tabButtons = new LinkedHashMap<>();

    // Referensi view dinamis per tab (null bila tab lain aktif).
    private TextView statusView;
    private TextView newCardStatus;
    private TextView rerollCardStatus;
    private Button newCardButton;
    private Button rerollCardButton;
    private Button overlayButton;
    private TextView accountsView;
    private LinearLayout accountsList;
    private TextView scheduleNextView;
    private TextView logView;
    private boolean showFullLog;
    private String logFilter = "Semua";
    private TextView otaResultView;
    private Button otaInstallButton;
    private boolean otaApkReady;
    private TextView permissionStatusView;
    private TextView vpnStatusView;
    private Button reviewAccessButton;
    private TextView bannerStatusView;
    private Button bannerButton;
    private boolean vpnCheckInFlight;
    private String pendingBackupPassword = "";
    private final Map<String, byte[]> pendingImportFiles = new LinkedHashMap<>();

    private final ShellState.Listener listener = () -> handler.post(this::refresh);

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private SharedPreferences prefs() {
        return Prefs.of(this);
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setLineSpacing(0f, 1.25f);
        if (bold) {
            view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }
        return view;
    }

    private GradientDrawable rounded(int fill, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private LinearLayout card(LinearLayout parent) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(SURFACE, 16));
        card.setPadding(dp(16), dp(16), dp(16), dp(16));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(16);
        parent.addView(card, params);
        return card;
    }

    private Button button(String label, int fill, int textColor) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(16);
        button.setTextColor(textColor);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setBackground(rounded(fill, 14));
        button.setAllCaps(false);
        button.setGravity(Gravity.CENTER);
        button.setContentDescription(label);
        button.setMinHeight(dp(52));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        params.topMargin = dp(12);
        button.setLayoutParams(params);
        return button;
    }

    private Button secondaryButton(String label) {
        return button(label, SURFACE_ALT, TEXT);
    }

    private void addSpaced(LinearLayout parent, View view, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        parent.addView(view, params);
    }

    private Switch settingSwitch(LinearLayout parent, String label,
                                 String key, boolean fallback) {
        Switch view = new Switch(this);
        view.setText(label);
        view.setTextSize(16);
        view.setTextColor(TEXT);
        view.setMinHeight(dp(52));
        view.setChecked(prefs().getBoolean(key, fallback));
        view.setOnCheckedChangeListener((button, checked) -> {
            prefs().edit().putBoolean(key, checked).apply();
            refresh();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(52));
        params.topMargin = dp(8);
        parent.addView(view, params);
        return view;
    }

    private EditText editText(String value, String hint, boolean multiline) {
        EditText view = new EditText(this);
        view.setText(value);
        view.setHint(hint);
        view.setHintTextColor(MUTED);
        view.setTextColor(TEXT);
        view.setTextSize(16);
        view.setBackground(rounded(SURFACE_ALT, 12));
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        view.setMinHeight(dp(52));
        if (multiline) {
            view.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
            view.setMinLines(3);
            view.setGravity(Gravity.TOP | Gravity.START);
        } else {
            view.setSingleLine(true);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(8);
        view.setLayoutParams(params);
        return view;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ShellLog.init(this);
        profileStore = new ProfileStore(this);
        ShellState.activeAccount = profileStore.activeAccount();
        ShellState.lastResultNew = Prefs.lastResultNew(this);
        ShellState.lastResultReroll = Prefs.lastResultReroll(this);
        ShellState.lastResult = ShellState.lastResultNew;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(CANVAS);
        root.setPadding(dp(20), dp(24), dp(20), dp(12));

        TextView eyebrow = text("FINALLR RUST " + versionName().replace("-rust", ""), 12, ACCENT, true);
        eyebrow.setLetterSpacing(0.12f);
        root.addView(eyebrow);
        TextView title = text("Kontrol bot", 28, TEXT, true);
        addSpaced(root, title, 8);
        root.addView(text(
                "NEW dan REROLL terpisah, satu bot jalan dalam satu waktu. "
                        + "Aplikasi lama tidak disentuh; jangan jalankan bot lama bersamaan.",
                15, MUTED, false));

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] tabs = {"Kontrol", "Database", "Setting NEW", "Setting REROLL", "Log", "Lainnya"};
        for (String tab : tabs) {
            Button tabButton = button(tab, SURFACE_ALT, TEXT);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(52));
            params.topMargin = dp(16);
            params.rightMargin = dp(8);
            tabButton.setLayoutParams(params);
            tabButton.setPadding(dp(16), 0, dp(16), 0);
            tabButton.setOnClickListener(view -> showTab(tab));
            tabButtons.put(tab, tabButton);
            tabRow.addView(tabButton);
        }
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.addView(tabRow);
        root.addView(tabScroll);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(CANVAS);
        scroll.addView(content);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(scroll, scrollParams);
        setContentView(root);

        restoreCheckedOrder();
        requestNotificationPermission();
        restoreSavedFolder();
        ScheduleManager.arm(this);
        ShellState.addListener(listener);
        showTab("Kontrol");
    }

    @Override
    protected void onDestroy() {
        ShellState.removeListener(listener);
        super.onDestroy();
    }

    private void showTab(String tab) {
        currentTab = tab;
        for (Map.Entry<String, Button> entry : tabButtons.entrySet()) {
            boolean active = entry.getKey().equals(tab);
            entry.getValue().setBackground(rounded(active ? ACCENT : SURFACE_ALT, 14));
            entry.getValue().setTextColor(active ? ON_ACCENT : TEXT);
        }
        statusView = null;
        newCardStatus = null;
        rerollCardStatus = null;
        newCardButton = null;
        rerollCardButton = null;
        overlayButton = null;
        accountsView = null;
        accountsList = null;
        scheduleNextView = null;
        logView = null;
        otaResultView = null;
        otaInstallButton = null;
        permissionStatusView = null;
        vpnStatusView = null;
        reviewAccessButton = null;
        bannerStatusView = null;
        bannerButton = null;
        accountsSignature = "";
        content.removeAllViews();
        switch (tab) {
            case "Database":
                buildDatabase(content);
                break;
            case "Setting NEW":
                buildSettingNew(content);
                break;
            case "Setting REROLL":
                buildSettingReroll(content);
                break;
            case "Review":
                buildReview(content);
                break;
            case "Log":
                buildLog(content);
                break;
            case "Lainnya":
                buildLainnya(content);
                break;
            default:
                buildKontrol(content);
                break;
        }
        refresh();
    }

    // --- Kontrol ---

    private String activeText() {
        String active = ShellState.activeAccount;
        return active == null || active.isEmpty()
                ? "Akun aktif dari shell: belum tercatat"
                : "Akun aktif dari shell: " + active;
    }

    private List<ProfileStore.Account> selectedNewAccounts() {
        java.util.Set<String> done = profileStore.doneToday();
        boolean skipDone = prefs().getBoolean("skip_done", true);
        List<ProfileStore.Account> selected = new ArrayList<>();
        for (String name : checkedOrder) {
            for (ProfileStore.Account account : accounts) {
                if (account.name.equals(name)
                        && !(skipDone && done.contains(name))) {
                    selected.add(account);
                }
            }
        }
        return selected;
    }

    private String newReadiness() {
        if (ShellState.running) {
            return "NEW".equals(ShellState.mode)
                    ? "Bot NEW sedang jalan."
                    : "Terkunci: REROLL sedang jalan.";
        }
        if (ShellState.swapping) {
            return "Swap profil berjalan, tunggu selesai.";
        }
        if (!Settings.canDrawOverlays(this)) {
            return "Belum siap: izin overlay belum diberikan.";
        }
        if (accounts.isEmpty()) {
            return "Belum siap: folder profil belum dipilih atau kosong.";
        }
        if (checkedOrder.isEmpty()) {
            return "Belum siap: belum ada akun dicentang.";
        }
        if (selectedNewAccounts().isEmpty()) {
            return "Semua akun dicentang sudah selesai hari ini.";
        }
        return "Siap: " + selectedNewAccounts().size() + " akun akan diproses.";
    }

    private String rerollReadiness() {
        if (ShellState.running) {
            return "REROLL".equals(ShellState.mode)
                    ? "Bot REROLL sedang jalan."
                    : "Terkunci: NEW sedang jalan.";
        }
        if (ShellState.swapping) {
            return "Swap profil berjalan, tunggu selesai.";
        }
        if (Prefs.rerollArchivePending(this)) {
            return "Arsip tertunda: pull tercatat belum terbukti terarsip. "
                    + "Ulangi backup dulu, jangan reset sesi.";
        }
        if (!Settings.canDrawOverlays(this)) {
            return "Belum siap: izin overlay belum diberikan.";
        }
        if (Prefs.rerollTargets(this).trim().isEmpty()) {
            return "Belum siap: target REROLL kosong.";
        }
        if (!Prefs.rerollBannerStillValid(this)) {
            return "Belum siap: banner target belum dikonfirmasi di Setting REROLL.";
        }
        return "Siap: target " + Prefs.rerollTargets(this).replace('\n', ',')
                + ", maks " + Prefs.rerollMaxAttempts(this)
                + " percobaan. VPN dicek saat Mulai REROLL.";
    }

    /** Tanggal + jam zona lokal HP (WITA bila HP di Asia/Makassar). */
    private static String formatDateTime(long ms) {
        if (ms <= 0L) {
            return "waktu tidak tercatat";
        }
        SimpleDateFormat format = new SimpleDateFormat(
                "dd MMM yyyy, HH:mm", new Locale("id", "ID"));
        return format.format(new Date(ms))
                + " (" + TimeZone.getDefault().getID() + ")";
    }

    private String reviewAccessLabel() {
        int pending = ReviewStore.pendingCount(this);
        int keep = ReviewStore.keepCount(this);
        String label = "Review akun (" + pending + " pending";
        if (keep > 0) {
            label += ", " + keep + " disimpan";
        }
        return label + ")";
    }

    private void addReviewAccessButton(LinearLayout parent) {
        reviewAccessButton = secondaryButton(reviewAccessLabel());
        reviewAccessButton.setOnClickListener(view -> showTab("Review"));
        parent.addView(reviewAccessButton);
    }

    private void buildKontrol(LinearLayout parent) {
        LinearLayout statusCard = card(parent);
        String version;
        try {
            version = nativeCoreVersion();
        } catch (Throwable error) {
            version = "tidak terbaca";
        }
        statusCard.addView(text("Status keseluruhan | core " + version, 12, MUTED, true));
        statusView = text("Siap", 22, TEXT, true);
        statusCard.addView(statusView);
        addSpaced(statusCard, text(activeText(), 15, MUTED, false), 4);
        if (profileStore.hasUnfinishedSwap()) {
            addSpaced(statusCard, text(
                    "Ada swap yang terputus. Pulihkan backup terakhir di Setting NEW "
                            + "sebelum membuka game.",
                    15, WARNING, true), 8);
        }
        overlayButton = secondaryButton("Tampilkan overlay");
        overlayButton.setOnClickListener(view -> toggleOverlay());
        statusCard.addView(overlayButton);

        LinearLayout newCard = card(parent);
        newCard.addView(text("NEW", 20, TEXT, true));
        addSpaced(newCard, text(
                "Login harian akun dicentang: login, popup, lobby, 7D, Gift Box.",
                15, MUTED, false), 4);
        newCardStatus = text("", 15, TEXT, false);
        addSpaced(newCard, newCardStatus, 8);
        newCardButton = button("Mulai NEW", ACCENT, ON_ACCENT);
        newCardButton.setOnClickListener(view -> startOrStopNew());
        newCard.addView(newCardButton);
        Button newSetting = secondaryButton("Setting NEW");
        newSetting.setOnClickListener(view -> showTab("Setting NEW"));
        newCard.addView(newSetting);

        LinearLayout rerollCard = card(parent);
        rerollCard.addView(text("REROLL", 20, TEXT, true));
        addSpaced(rerollCard, text(
                "Cari Ranger target: reset sesi, guest login, tutorial, stage 1, "
                        + "7D, Gift Box, gacha, TEAM, backup. Manual saja, tanpa jadwal.",
                15, MUTED, false), 4);
        rerollCardStatus = text("", 15, TEXT, false);
        addSpaced(rerollCard, rerollCardStatus, 8);
        rerollCardButton = button("Mulai REROLL", ACCENT, ON_ACCENT);
        rerollCardButton.setOnClickListener(view -> startOrStopReroll());
        rerollCard.addView(rerollCardButton);
        Button rerollSetting = secondaryButton("Setting REROLL");
        rerollSetting.setOnClickListener(view -> showTab("Setting REROLL"));
        rerollCard.addView(rerollSetting);
        addReviewAccessButton(rerollCard);

        LinearLayout locked = card(parent);
        locked.addView(text("MID dan PROGRES", 18, MUTED, true));
        addSpaced(locked, text(
                "Terkunci. Mode masa depan, belum dibangun di rebuild Rust ini. "
                        + "Tidak ada tombol pajangan untuk keduanya.",
                15, MUTED, false), 4);
    }

    private void startOrStopNew() {
        if (ShellState.running) {
            if ("NEW".equals(ShellState.mode)) {
                stopBot();
            } else {
                toast("REROLL sedang jalan. Stop dulu sebelum NEW.");
            }
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toggleOverlay();
            toast("Beri izin overlay dulu, lalu Mulai NEW lagi.");
            return;
        }
        List<ProfileStore.Account> selected = selectedNewAccounts();
        if (selected.isEmpty()) {
            toast(newReadiness());
            showTab("Setting NEW");
            return;
        }
        ShellState.pendingAccounts = selected;
        ShellState.pendingClaim7d = prefs().getBoolean("claim_7d", true);
        ShellState.pendingClaimGiftBox = prefs().getBoolean("claim_giftbox", true);
        startOverlayService(new Intent(this, OverlayService.class)
                .setAction(OverlayService.ACTION_START_NEW));
        toast("NEW mulai: " + selected.size() + " akun.");
    }

    private void startOrStopReroll() {
        if (ShellState.running) {
            if ("REROLL".equals(ShellState.mode)) {
                stopBot();
            } else {
                toast("NEW sedang jalan. Stop dulu sebelum REROLL.");
            }
            return;
        }
        if (Prefs.rerollArchivePending(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Ulangi backup/arsip?")
                    .setMessage("Pull tercatat belum terbukti terarsip. Bot akan "
                            + "menghentikan game, membackup akun sekarang, dan "
                            + "memverifikasi hash. Sesi tidak di-reset sebelum "
                            + "arsip terbukti.")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Ulangi backup", (dialog, which) -> {
                        if (!Settings.canDrawOverlays(this)) {
                            toggleOverlay();
                            return;
                        }
                        startOverlayService(new Intent(this, OverlayService.class)
                                .setAction(OverlayService.ACTION_START_REROLL_RESTORE));
                    })
                    .show();
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toggleOverlay();
            toast("Beri izin overlay dulu, lalu Mulai REROLL lagi.");
            return;
        }
        String targets = Prefs.rerollTargets(this).trim();
        if (targets.isEmpty()) {
            toast("Target REROLL kosong. Isi dulu di Setting REROLL.");
            showTab("Setting REROLL");
            return;
        }
        if (!Prefs.rerollBannerStillValid(this)) {
            toast("Banner target belum dikonfirmasi. Cek banner di game, "
                    + "lalu ketuk Konfirmasi banner sekarang di Setting REROLL.");
            showTab("Setting REROLL");
            return;
        }
        boolean reset = Prefs.rerollResetSession(this);
        if (!reset && Prefs.rerollMaxAttempts(this) > 1) {
            toast("Reset sesi mati hanya boleh maks 1 percobaan. "
                    + "Ubah di Setting REROLL.");
            showTab("Setting REROLL");
            return;
        }
        String blocked = ShellState.recoveryBlockReason(this);
        if (blocked != null) {
            toast(blocked);
            return;
        }
        android.widget.CheckBox confirmBox = new android.widget.CheckBox(this);
        confirmBox.setText("Akun aktif bukan akun kuning/berharga, "
                + "boleh hilang atau sudah di-backup");
        confirmBox.setTextColor(TEXT);
        long bannerAt = Prefs.rerollBannerConfirmedAt(this);
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Checklist REROLL pertama")
                .setMessage("Akun aktif: " + activeText()
                        + "\nReview pending: " + ReviewStore.pendingCount(this)
                        + " akun (verdict manual di layar Review)"
                        + "\n" + (reset
                        ? "Reset sesi AKAN menghapus sesi akun aktif di atas.\n"
                        : "Reset sesi mati: sesi akun sekarang dipakai lagi.\n")
                        + "Target: " + targets.replace('\n', ',')
                        + "\nMaks percobaan: " + Prefs.rerollMaxAttempts(this)
                        + " (OCR TEAM manual: 1 attempt lalu needs-review)"
                        + "\nPull: " + (Prefs.rerollPullSingle(this) ? "satuan" : "multi")
                        + "\nFolder backup: " + Prefs.rerollBackupFolder(this)
                        + " (terbuka di penyimpanan, jaga folder ini)"
                        + "\nBanner dikonfirmasi: "
                        + (bannerAt > 0 ? formatDateTime(bannerAt) : "belum tercatat")
                        + " (berlaku hari ini, target sama)"
                        + "\n\nSesudah pull akun terarsip needs-review, tidak "
                        + "divonis zonk/reset dari bacaan kosong. Stop sebelum "
                        + "pull berhenti; sesudah pull arsip dulu; saat reset "
                        + "penghapusan tidak bisa dibatalkan."
                        + "\n\nVPN dicek sesudah ini dan mengunci REROLL.")
                .setView(confirmBox)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Mulai REROLL",
                        (d, which) -> checkVpnThenLaunchReroll(targets, reset))
                .create();
        dialog.setOnShowListener(d -> {
            android.widget.Button positive =
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            positive.setEnabled(false);
            confirmBox.setOnCheckedChangeListener(
                    (button, checked) -> positive.setEnabled(checked));
        });
        dialog.show();
    }

    /** Gerbang VPN REROLL: bot hanya jalan bila tunnel terdeteksi,
     *  atau James sadar memilih tetap lanjut tanpa VPN. NEW dan
     *  ulangi backup/arsip tidak dikunci gerbang ini. */
    private void checkVpnThenLaunchReroll(String targets, boolean reset) {
        if (vpnCheckInFlight) {
            toast("VPN sedang dicek, tunggu sebentar.");
            return;
        }
        toast("Mengecek VPN lewat root sebelum REROLL jalan...");
        checkVpnAsync((up, rootFailed, message) -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            if (up) {
                launchReroll(targets, reset);
            } else {
                showVpnGateDialog(targets, reset, rootFailed, message);
            }
        });
    }

    private void showVpnGateDialog(String targets, boolean reset,
                                   boolean rootFailed, String message) {
        String detail = rootFailed
                ? "VPN tidak bisa dicek karena root tidak tersedia, jadi "
                + "dianggap belum terdeteksi.\n\n"
                : "";
        new AlertDialog.Builder(this)
                .setTitle("VPN belum terdeteksi")
                .setMessage(detail
                        + "REROLL belum jalan. Guest login REROLL butuh VPN.\n\n"
                        + "1. Buka aplikasi 1.1.1.1.\n"
                        + "2. Nyalakan VPN dan tunggu sampai terhubung.\n"
                        + "3. Kembali ke FinalsLR, lalu ketuk Cek lagi.\n\n"
                        + message)
                .setNegativeButton("Batal", null)
                .setNeutralButton("Tetap lanjut tanpa VPN", (dialog, which) -> {
                    ShellLog.log("REROLL", "VPN",
                            "Peringatan: James tetap lanjut REROLL tanpa VPN "
                                    + "terdeteksi, sadar guest login bisa gagal",
                            "TUNGGU", "evt=reroll-vpn-tanpa-vpn");
                    launchReroll(targets, reset);
                })
                .setPositiveButton("Cek lagi",
                        (dialog, which) -> checkVpnThenLaunchReroll(targets, reset))
                .show();
    }

    private void launchReroll(String targets, boolean reset) {
        if (ShellState.running || ShellState.swapping) {
            toast("Bot lain sudah jalan. REROLL tidak dimulai.");
            return;
        }
        if (!Prefs.rerollBannerStillValid(this)) {
            // Konfirmasi dibatalkan selagi VPN dicek: gerbang pull
            // tetap berlaku, bot tidak dimulai.
            toast("Banner target belum dikonfirmasi. REROLL tidak dimulai.");
            showTab("Setting REROLL");
            return;
        }
        ShellState.pendingRerollTargets = targets;
        ShellState.pendingRerollMaxAttempts = Prefs.rerollMaxAttempts(this);
        ShellState.pendingRerollPullSingle = Prefs.rerollPullSingle(this);
        ShellState.pendingRerollBackupFolder = Prefs.rerollBackupFolder(this);
        ShellState.pendingRerollResetSession = reset;
        ShellState.pendingRerollBannerConfirmed = true;
        ShellState.pendingRerollResetConfirmed = reset;
        startOverlayService(new Intent(this, OverlayService.class)
                .setAction(OverlayService.ACTION_START_REROLL));
        toast("REROLL mulai.");
    }

    private void stopBot() {
        startOverlayService(new Intent(this, OverlayService.class)
                .setAction(OverlayService.ACTION_STOP));
    }

    private java.util.List<String> accountNames() {
        java.util.List<String> names = new ArrayList<>();
        for (ProfileStore.Account account : accounts) {
            names.add(account.name);
        }
        return names;
    }

    /** Panel Database Akun: Nama File, Level, Ruby, Tiket,
     *  Stamp Reward Earned, Terakhir Login. Terisi dari run
     *  NEW/REROLL dan login manual overlay; belum terbaca jujur. */
    private void buildDatabase(LinearLayout parent) {
        LinearLayout card = card(parent);
        card.addView(text("Database Akun", 20, TEXT, true));
        addSpaced(card, text(
                "Nama File | Level | Ruby | Tiket | Stamp Reward Earned | "
                        + "Terakhir Login. Angka terisi dari run NEW/REROLL "
                        + "dan login manual overlay. Belum terbaca tampil "
                        + "apa adanya, tidak dikarang.",
                15, MUTED, false), 4);
        EditText search = editText("", "Cari nama file akun", false);
        card.addView(search);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        card.addView(list);
        Runnable rebuild = () -> {
            list.removeAllViews();
            String query = search.getText().toString().trim().toLowerCase();
            java.util.Map<String, AccountDatabaseStore.Row> rows =
                    AccountDatabaseStore.rows(this);
            java.util.List<String> names = accountNames();
            for (String name : rows.keySet()) {
                if (!names.contains(name)) names.add(name);
            }
            java.util.Set<String> done = profileStore.doneToday();
            int shown = 0;
            for (String name : names) {
                if (!query.isEmpty()
                        && !name.toLowerCase().contains(query)) {
                    continue;
                }
                shown++;
                AccountDatabaseStore.Row row = rows.get(name);
                boolean active = name.equals(ShellState.activeAccount);
                int order = checkedOrder.indexOf(name);
                String title = (active ? "AKTIF | " : "") + name
                        + (order >= 0 ? " | NEW #" + (order + 1) : "")
                        + (done.contains(name) ? " | selesai hari ini" : "");
                String detail = row == null
                        ? "Level belum terbaca | Ruby belum terbaca | "
                        + "Tiket belum terbaca | Stamp belum terbaca"
                        + "\nTerakhir login: belum tercatat | Status: Belum login"
                        : row.summary()
                        + "\nTerakhir login: "
                        + (row.lastLogin.isEmpty() ? "belum tercatat" : row.lastLogin)
                        + " | Status: "
                        + (row.status.isEmpty() ? "Belum login" : row.status);
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setBackground(rounded(SURFACE_ALT, 12));
                item.setPadding(dp(14), dp(12), dp(14), dp(12));
                item.addView(text(title, 16, TEXT, true));
                item.addView(text(detail, 14, MUTED, false));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
                params.topMargin = dp(8);
                list.addView(item, params);
            }
            if (shown == 0) {
                addSpaced(list, text(names.isEmpty()
                        ? "Folder profil belum dipilih atau kosong. "
                        + "Pilih folder di Setting NEW."
                        : "Tidak ada akun cocok dengan pencarian.",
                        15, MUTED, false), 8);
            }
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                rebuild.run();
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });
        rebuild.run();
        Button export = button("Ekspor database akun CSV", ACCENT, ON_ACCENT);
        export.setOnClickListener(view -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/csv")
                    .putExtra(Intent.EXTRA_TITLE, "database-akun-line-rangers.csv");
            startActivityForResult(intent, REQUEST_DATABASE_CSV);
        });
        card.addView(export);
        Button share = secondaryButton("Bagikan database akun CSV");
        share.setOnClickListener(view -> {
            Intent intent = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Database Akun LINE Rangers")
                    .putExtra(Intent.EXTRA_TEXT,
                            AccountDatabaseStore.csv(this, accountNames()));
            startActivity(Intent.createChooser(intent, "Bagikan database akun"));
        });
        card.addView(share);
    }

    // --- Setting NEW ---

    private void buildSettingNew(LinearLayout parent) {
        LinearLayout newCard = card(parent);
        newCard.addView(text("Setting NEW", 20, TEXT, true));
        addSpaced(newCard, text(
                "Centang akun, urutan centang adalah urutan proses. "
                        + "Akun selesai hari ini ditandai dan bisa dilewati.",
                15, MUTED, false), 4);
        settingSwitch(newCard, "Claim tiket 7D", "claim_7d", true);
        settingSwitch(newCard, "Claim Gift Box", "claim_giftbox", true);
        settingSwitch(newCard, "Lewati akun selesai hari ini", "skip_done", true);
        newCardButton = button("Mulai NEW", ACCENT, ON_ACCENT);
        newCardButton.setOnClickListener(view -> startOrStopNew());
        newCard.addView(newCardButton);
        newCardStatus = text("", 15, MUTED, false);
        addSpaced(newCard, newCardStatus, 8);

        LinearLayout scheduleCard = card(parent);
        scheduleCard.addView(text("Jadwal NEW", 18, TEXT, true));
        addSpaced(scheduleCard, text(
                "Jadwal selalu menjalankan NEW, tidak pernah REROLL. "
                        + "Tahan reboot: alarm dipasang lagi dan jadwal terlewat "
                        + "dijalankan satu kali.",
                15, MUTED, false), 4);
        Switch scheduleSwitch = new Switch(this);
        scheduleSwitch.setText("Jadwal NEW aktif");
        scheduleSwitch.setTextSize(16);
        scheduleSwitch.setTextColor(TEXT);
        scheduleSwitch.setMinHeight(dp(52));
        scheduleSwitch.setChecked(ScheduleManager.enabled(this));
        addSpaced(scheduleCard, scheduleSwitch, 8);
        LinearLayout timeRow = new LinearLayout(this);
        timeRow.setOrientation(LinearLayout.HORIZONTAL);
        EditText hourEdit = editText(String.valueOf(ScheduleManager.hour(this)),
                "Jam 0-23", false);
        hourEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        EditText minuteEdit = editText(String.valueOf(ScheduleManager.minute(this)),
                "Menit 0-59", false);
        minuteEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        hourEdit.setLayoutParams(half);
        LinearLayout.LayoutParams half2 = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        half2.leftMargin = dp(8);
        minuteEdit.setLayoutParams(half2);
        timeRow.addView(hourEdit);
        timeRow.addView(minuteEdit);
        scheduleCard.addView(timeRow);
        Button saveSchedule = button("Simpan jadwal", ACCENT, ON_ACCENT);
        saveSchedule.setOnClickListener(view -> {
            int hour = parseInt(hourEdit.getText().toString(), -1);
            int minute = parseInt(minuteEdit.getText().toString(), -1);
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                toast("Jam harus 0-23 dan menit 0-59.");
                return;
            }
            ScheduleManager.save(this, scheduleSwitch.isChecked(), hour, minute);
            ShellLog.log("JADWAL", "Simpan",
                    scheduleSwitch.isChecked()
                            ? "Jadwal NEW aktif jam " + hour + ":" + minute
                            : "Jadwal NEW mati",
                    "OK", "evt=jadwal-simpan");
            toast(ScheduleManager.nextRunText(this));
            refresh();
        });
        scheduleCard.addView(saveSchedule);
        scheduleNextView = text(ScheduleManager.nextRunText(this), 15, MUTED, false);
        addSpaced(scheduleCard, scheduleNextView, 8);

        LinearLayout profileCard = card(parent);
        profileCard.addView(text("Folder profil akun", 18, TEXT, true));
        addSpaced(profileCard, text(
                "Semua berkas .xml bernama apa pun terbaca sebagai akun, nama file "
                        + "jadi nama akun. Isi berkas tidak pernah ditampilkan atau dilog. "
                        + "Swap menghentikan game, membackup profil aktif, memverifikasi "
                        + "hash, lalu memasang akun pilihan. Gagal berarti rollback.",
                15, MUTED, false), 4);
        Button folderButton = button("Pilih folder profil", ACCENT, ON_ACCENT);
        folderButton.setOnClickListener(view -> pickFolder());
        profileCard.addView(folderButton);
        accountsView = text("Belum ada folder dipilih.", 15, MUTED, false);
        addSpaced(profileCard, accountsView, 12);
        accountsList = new LinearLayout(this);
        accountsList.setOrientation(LinearLayout.VERTICAL);
        profileCard.addView(accountsList);
        Button restoreButton = secondaryButton("Pulihkan backup swap terakhir");
        restoreButton.setOnClickListener(view -> confirmRestore());
        profileCard.addView(restoreButton);
    }

    private void renderAccounts() {
        if (accountsList == null) {
            return;
        }
        String signature = accounts.size() + "|" + checkedOrder + "|"
                + ShellState.activeAccount + "|" + ShellState.running + "|"
                + ShellState.swapping + "|" + profileStore.doneToday();
        if (signature.equals(accountsSignature)) {
            return;
        }
        accountsSignature = signature;
        accountsList.removeAllViews();
        java.util.Set<String> done = profileStore.doneToday();
        for (ProfileStore.Account account : accounts) {
            boolean active = account.name.equals(ShellState.activeAccount);
            int order = checkedOrder.indexOf(account.name);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            CheckBox check = new CheckBox(this);
            check.setChecked(order >= 0);
            check.setMinHeight(dp(52));
            check.setMinWidth(dp(52));
            check.setEnabled(!ShellState.running && !ShellState.swapping);
            check.setContentDescription("Centang akun " + account.name);
            check.setOnCheckedChangeListener((button, checked) -> {
                if (checked && !checkedOrder.contains(account.name)) {
                    checkedOrder.add(account.name);
                } else if (!checked) {
                    checkedOrder.remove(account.name);
                }
                saveCheckedOrder();
                refresh();
            });
            row.addView(check);
            String label = (order >= 0 ? (order + 1) + ". " : "")
                    + account.name
                    + (active ? " (aktif)" : "")
                    + (done.contains(account.name) ? " (selesai hari ini)" : "");
            TextView name = text(label, 16, TEXT, order >= 0);
            row.addView(name, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            Button swap = secondaryButton("Swap");
            swap.setLayoutParams(new LinearLayout.LayoutParams(dp(96), dp(52)));
            swap.setEnabled(!active && !ShellState.swapping && !ShellState.running);
            swap.setOnClickListener(view -> confirmSwap(account));
            row.addView(swap);
            accountsList.addView(row);
        }
        if (accountsView != null) {
            accountsView.setText(accounts.isEmpty()
                    ? "Belum ada akun .xml terbaca dari folder ini."
                    : accounts.size() + " akun terbaca, " + checkedOrder.size()
                    + " dicentang. Urutan centang adalah urutan proses NEW.");
        }
    }

    // --- Setting REROLL ---

    private void buildSettingReroll(LinearLayout parent) {
        LinearLayout rerollCard = card(parent);
        rerollCard.addView(text("Setting REROLL", 20, TEXT, true));
        addSpaced(rerollCard, text(
                "Manual saja, tanpa jadwal. Target kosong tidak boleh disimpan.",
                15, MUTED, false), 4);

        addSpaced(rerollCard, text("TARGET REROLL, satu nama per baris", 14, MUTED, true), 12);
        EditText targetsEdit = editText(Prefs.rerollTargets(this),
                "izuku\nkatsuki\nshoto", true);
        rerollCard.addView(targetsEdit);

        addSpaced(rerollCard, text("Maksimal percobaan (1-100)", 14, MUTED, true), 12);
        EditText maxEdit = editText(String.valueOf(Prefs.rerollMaxAttempts(this)),
                "20", false);
        maxEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        rerollCard.addView(maxEdit);

        addSpaced(rerollCard, text("Folder backup (di /sdcard, terbuka, jaga folder ini)",
                14, MUTED, true), 12);
        EditText folderEdit = editText(Prefs.rerollBackupFolder(this),
                "/sdcard/BackupLR", false);
        rerollCard.addView(folderEdit);

        Switch pullSingle = settingSwitch(rerollCard,
                "Pull satuan (mati = pull multi)", "reroll_pull_single", false);
        Switch resetSwitch = settingSwitch(rerollCard,
                "Reset sesi sebelum tiap percobaan", "reroll_reset_session", true);
        addSpaced(rerollCard, text(
                "Peringatan: reset sesi menghapus sesi akun yang sedang aktif di game. "
                        + "Akun aktif bisa hilang bila belum di-backup.",
                15, WARNING, true), 8);
        addSpaced(rerollCard, text("BANNER GACHA TARGET", 14, MUTED, true), 12);
        bannerStatusView = text("", 15, TEXT, false);
        addSpaced(rerollCard, bannerStatusView, 4);
        bannerButton = secondaryButton("Konfirmasi banner sekarang");
        bannerButton.setOnClickListener(view -> toggleBannerConfirmation());
        rerollCard.addView(bannerButton);
        addSpaced(rerollCard, text(
                "Banner gacha tidak punya template bukti. Pull hanya jalan bila "
                        + "banner terkonfirmasi DAN layar gacha terbukti. Batalkan "
                        + "konfirmasi dan cek ulang bila banner berganti.",
                15, MUTED, false), 4);
        addSpaced(rerollCard, text(
                "OCR TEAM belum tersedia tanpa ML Kit (11 MB). Sesudah pull, hasil "
                        + "selalu needs-review, terarsip, dan masuk antrean Review "
                        + "akun untuk divonis manual dari screenshot TEAM. Tidak ada "
                        + "vonis zonk dari bacaan kosong.",
                15, MUTED, false), 8);

        Button save = button("Simpan setting REROLL", ACCENT, ON_ACCENT);
        save.setOnClickListener(view -> {
            String targets = targetsEdit.getText().toString().trim();
            if (targets.isEmpty()) {
                toast("Target REROLL kosong tidak boleh disimpan.");
                return;
            }
            int max = parseInt(maxEdit.getText().toString(), -1);
            if (max < 1 || max > 100) {
                toast("Maksimal percobaan harus 1-100.");
                return;
            }
            String folder = folderEdit.getText().toString().trim();
            if (!folder.startsWith("/sdcard/") || folder.contains("..")
                    || folder.endsWith("/")) {
                toast("Folder backup harus di /sdcard, contoh /sdcard/BackupLR.");
                return;
            }
            prefs().edit()
                    .putString("reroll_targets", targets)
                    .putInt("reroll_max_attempts", max)
                    .putString("reroll_backup_folder", folder)
                    .putBoolean("reroll_pull_single", pullSingle.isChecked())
                    .putBoolean("reroll_reset_session", resetSwitch.isChecked())
                    .apply();
            ShellLog.log("REROLL", "Setting", "Setting REROLL disimpan", "OK",
                    "evt=reroll-setting-simpan");
            toast("Setting REROLL disimpan.");
            refresh();
        });
        rerollCard.addView(save);

        rerollCardButton = button("Mulai REROLL", ACCENT, ON_ACCENT);
        rerollCardButton.setOnClickListener(view -> startOrStopReroll());
        rerollCard.addView(rerollCardButton);
        rerollCardStatus = text("", 15, MUTED, false);
        addSpaced(rerollCard, rerollCardStatus, 8);
        addReviewAccessButton(rerollCard);

        LinearLayout vpnCard = card(parent);
        vpnCard.addView(text("VPN", 18, TEXT, true));
        addSpaced(vpnCard, text(
                "VPN mengunci REROLL: Mulai REROLL mengecek tunnel tun/wg lewat "
                        + "root dulu. Bila belum terdeteksi, bot tidak jalan sampai "
                        + "VPN 1.1.1.1 dinyalakan dan Cek lagi berhasil, atau James "
                        + "memilih tetap lanjut tanpa VPN (tercatat sebagai peringatan "
                        + "di log). Bila root tidak bisa mengecek, VPN dianggap belum "
                        + "terdeteksi. NEW tidak dikunci VPN.",
                15, MUTED, false), 4);
        vpnStatusView = text("Status VPN belum dicek.", 15, TEXT, false);
        addSpaced(vpnCard, vpnStatusView, 8);
        Button vpnButton = secondaryButton("Cek VPN sekarang");
        vpnButton.setOnClickListener(view -> checkVpn());
        vpnCard.addView(vpnButton);
    }

    private interface VpnCallback {
        void onResult(boolean up, boolean rootFailed, String message);
    }

    /** Cek VPN lewat jalur root check-vpn yang sama untuk tombol
     *  manual dan gerbang Mulai REROLL. Callback di thread UI. */
    private void checkVpnAsync(VpnCallback callback) {
        vpnCheckInFlight = true;
        new Thread(() -> {
            String script = nativeBotCommand("check-vpn", "");
            RootShell.Result result = ProfileStore.sharedRoot().execute(script, 30000L);
            boolean found = result.ok && result.output.matches(
                    "(?s).*\\b(tun|wg)[0-9]*\\b.*");
            boolean up = found && (result.output.contains(",UP")
                    || result.output.contains("<UP")
                    || result.output.contains("state UP"));
            String message = !result.ok
                    ? "VPN tidak bisa dicek: root tidak tersedia (" + result.errorCode + ")."
                    : up ? "VPN terdeteksi aktif (tunnel tun/wg)."
                    : "VPN tidak terdeteksi. Nyalakan VPN 1.1.1.1, lalu cek lagi "
                    + "sebelum Mulai REROLL.";
            ShellLog.log("REROLL", "VPN", message, up ? "OK" : "TUNGGU",
                    "evt=reroll-vpn-cek");
            handler.post(() -> {
                vpnCheckInFlight = false;
                if (vpnStatusView != null) {
                    vpnStatusView.setText(message);
                }
                callback.onResult(up, !result.ok, message);
            });
        }, "vpn-check").start();
    }

    private void checkVpn() {
        if (vpnCheckInFlight) {
            toast("VPN sedang dicek, tunggu sebentar.");
            return;
        }
        if (vpnStatusView != null) {
            vpnStatusView.setText("Mengecek VPN lewat root...");
        }
        checkVpnAsync((up, rootFailed, message) -> {
            // Status sudah ditampilkan checkVpnAsync ke vpnStatusView.
        });
    }

    // --- Banner gacha ---

    private void refreshBannerStatus() {
        if (bannerStatusView == null || bannerButton == null) {
            return;
        }
        boolean confirmed = Prefs.rerollBannerStillValid(this);
        long confirmedAt = Prefs.rerollBannerConfirmedAt(this);
        if (confirmed && confirmedAt > 0L) {
            bannerStatusView.setText("Banner terkonfirmasi pada "
                    + formatDateTime(confirmedAt)
                    + ". Cek ulang bila banner berganti; konfirmasi lama tidak "
                    + "membuktikan banner sekarang masih sama.");
        } else if (confirmed) {
            bannerStatusView.setText("Banner terkonfirmasi, waktu tidak tercatat, "
                    + "cek ulang disarankan. Batalkan lalu konfirmasi lagi sesudah "
                    + "mengecek banner di game supaya waktunya tercatat.");
        } else {
            bannerStatusView.setText("Banner belum dikonfirmasi. Pull ditahan "
                    + "sampai banner target dicek di game lalu dikonfirmasi di sini.");
        }
        bannerButton.setText(confirmed
                ? "Batalkan konfirmasi" : "Konfirmasi banner sekarang");
        bannerButton.setContentDescription(bannerButton.getText());
    }

    private void toggleBannerConfirmation() {
        if (Prefs.rerollBannerStillValid(this)) {
            Prefs.clearRerollBannerConfirmation(this);
            ShellLog.log("REROLL", "Banner",
                    "Konfirmasi banner dibatalkan James, pull ditahan sampai "
                            + "banner dikonfirmasi lagi",
                    "TUNGGU", "evt=reroll-banner-batal");
            toast("Konfirmasi banner dibatalkan. Pull ditahan.");
        } else {
            Prefs.confirmRerollBanner(this);
            ShellLog.log("REROLL", "Banner",
                    "Banner gacha dikonfirmasi James pada "
                            + formatDateTime(Prefs.rerollBannerConfirmedAt(this)),
                    "OK", "evt=reroll-banner-konfirmasi");
            toast("Banner terkonfirmasi sekarang.");
        }
        refresh();
    }

    // --- Review akun needs-review ---

    private void buildReview(LinearLayout parent) {
        LinearLayout head = card(parent);
        head.addView(text("Review akun", 20, TEXT, true));
        addSpaced(head, text(
                "Akun REROLL needs-review yang sudah terarsip. Lihat screenshot "
                        + "TEAM, lalu tandai verdictnya. Menandai tidak me-reset "
                        + "akun apa pun dan tidak menghapus folder backup; verdict "
                        + "manual tercatat ke inventaris CSV.",
                15, MUTED, false), 4);
        Button back = secondaryButton("Kembali ke Kontrol");
        back.setOnClickListener(view -> showTab("Kontrol"));
        head.addView(back);

        java.util.List<ReviewStore.Entry> entries = ReviewStore.list(this);
        if (entries.isEmpty()) {
            LinearLayout empty = card(parent);
            empty.addView(text("Belum ada akun menunggu review", 18, TEXT, true));
            addSpaced(empty, text(
                    "Antrean kosong. Akun needs-review dari REROLL berikutnya "
                            + "akan muncul di sini sesudah backupnya terbukti, "
                            + "lengkap dengan screenshot TEAM dan folder backup.",
                    15, MUTED, false), 4);
            return;
        }
        // Yang menunggu verdict dulu (terbaru di atas), yang sudah
        // divonis akhir sesudahnya sebagai catatan.
        for (int pass = 0; pass < 2; pass++) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                ReviewStore.Entry entry = entries.get(i);
                if ((pass == 0) == entry.awaitingVerdict()) {
                    buildReviewEntry(parent, entry);
                }
            }
        }
    }

    private void buildReviewEntry(LinearLayout parent, ReviewStore.Entry entry) {
        LinearLayout item = card(parent);
        item.addView(text(entry.label.isEmpty() ? "(label akun kosong)" : entry.label,
                18, TEXT, true));
        addSpaced(item, text("Waktu backup: " + formatDateTime(entry.timestampMs),
                15, MUTED, false), 4);
        TextView folder = text("Folder backup: "
                + (entry.folder.isEmpty() ? "(tidak tercatat)" : entry.folder),
                15, MUTED, false);
        folder.setTextIsSelectable(true);
        addSpaced(item, folder, 4);

        if (entry.awaitingVerdict()) {
            addReviewScreenshot(item, entry);
            if (ReviewStore.VERDICT_KEEP.equals(entry.verdict)) {
                addSpaced(item, text(
                        "Status: disimpan untuk dicek. Tandai verdict akhir "
                                + "bila sudah yakin.",
                        15, WARNING, true), 8);
            }
            Button target = button("Target ketemu", ACCENT, ON_ACCENT);
            target.setOnClickListener(view ->
                    markReview(entry, ReviewStore.VERDICT_TARGET));
            item.addView(target);
            Button notTarget = secondaryButton("Bukan target");
            notTarget.setOnClickListener(view ->
                    markReview(entry, ReviewStore.VERDICT_NOT_TARGET));
            item.addView(notTarget);
            if (ReviewStore.VERDICT_PENDING.equals(entry.verdict)) {
                Button keep = secondaryButton("Simpan untuk dicek");
                keep.setOnClickListener(view ->
                        markReview(entry, ReviewStore.VERDICT_KEEP));
                item.addView(keep);
            }
        } else {
            boolean target = ReviewStore.VERDICT_TARGET.equals(entry.verdict);
            addSpaced(item, text(
                    "Verdict manual: " + (target ? "Target ketemu" : "Bukan target")
                            + ". Akun tetap di folder backup di atas; tidak ada "
                            + "reset dari layar ini.",
                    15, target ? ACCENT : MUTED, true), 8);
        }
    }

    private void addReviewScreenshot(LinearLayout parent, ReviewStore.Entry entry) {
        String name = entry.screenshot == null ? "" : new File(entry.screenshot).getName();
        File shot = name.isEmpty() ? null : new File(getFilesDir(), name);
        Bitmap bitmap = shot != null && shot.exists() ? decodeSampled(shot, 1080) : null;
        if (bitmap == null) {
            addSpaced(parent, text(
                    name.isEmpty()
                            ? "Screenshot TEAM tidak tersimpan saat backup akun ini. "
                            + "Cek akun dari folder backup; tombol verdict di bawah "
                            + "tetap bisa dipakai."
                            : "Screenshot TEAM tidak ditemukan (" + name + "). "
                            + "Cek akun dari folder backup; tombol verdict di bawah "
                            + "tetap bisa dipakai.",
                    15, WARNING, true), 8);
            return;
        }
        ImageView image = new ImageView(this);
        image.setImageBitmap(bitmap);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackground(rounded(SURFACE_ALT, 12));
        image.setContentDescription("Screenshot TEAM akun " + entry.label);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(12);
        parent.addView(image, params);
        addSpaced(parent, text("Screenshot TEAM: " + name, 13, MUTED, false), 4);
    }

    /** Decode screenshot hemat memori: downsample pangkat dua sampai
     *  sisi terpanjang di bawah maxDimension piksel. */
    private static Bitmap decodeSampled(File file, int maxDimension) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while (bounds.outWidth / sample > maxDimension
                || bounds.outHeight / sample > maxDimension) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), options);
    }

    private void markReview(ReviewStore.Entry entry, String verdict) {
        ReviewStore.Entry updated = ReviewStore.updateVerdict(this, entry.id, verdict);
        if (updated == null) {
            toast("Verdict gagal disimpan. Antrean review tidak berubah.");
            return;
        }
        String status;
        String human;
        switch (verdict) {
            case ReviewStore.VERDICT_TARGET:
                status = "Target";
                human = "Target ketemu";
                break;
            case ReviewStore.VERDICT_NOT_TARGET:
                status = "Bukan Target";
                human = "Bukan target";
                break;
            default:
                status = "Needs Review";
                human = "Disimpan untuk dicek";
                break;
        }
        // Baris verdict manual: gameId = label akun, status verdict.
        InventoryStore.add(this, updated.label, status, "");
        ShellLog.log("REROLL", "Review akun",
                "Akun " + updated.label + " ditandai " + human
                        + " (verdict manual), arsip " + updated.folder,
                "OK", "evt=reroll-review-verdict verdict=" + verdict);
        toast(updated.label + ": " + human + ".");
        showTab("Review");
    }

    // --- Log ---

    private void buildLog(LinearLayout parent) {
        LinearLayout logCard = card(parent);
        logCard.addView(text("Log", 20, TEXT, true));
        addSpaced(logCard, text(
                "Ringkasan run: " + Prefs.lastResultNew(this) + " "
                        + Prefs.lastResultReroll(this),
                15, MUTED, false), 4);
        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        for (String filter : new String[]{"Semua", "NEW", "REROLL"}) {
            Button filterButton = secondaryButton(filter);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(52), 1f);
            params.topMargin = dp(12);
            params.rightMargin = dp(8);
            filterButton.setLayoutParams(params);
            filterButton.setOnClickListener(view -> {
                logFilter = filter;
                refresh();
            });
            filterRow.addView(filterButton);
        }
        logCard.addView(filterRow);
        logView = text("", 14, TEXT, false);
        addSpaced(logCard, logView, 12);
        Button toggle = secondaryButton(showFullLog
                ? "Tampilkan ringkasan log" : "Lihat log penuh");
        toggle.setOnClickListener(view -> {
            showFullLog = !showFullLog;
            showTab("Log");
        });
        logCard.addView(toggle);
        Button copy = secondaryButton("Salin log");
        copy.setOnClickListener(view -> {
            ClipboardManager clipboard =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                try {
                    clipboard.setPrimaryClip(ClipData.newPlainText(
                            "FinalsLR log", ShellLog.redactedText()));
                    toast("Log tersalin (sudah tersensor).");
                } catch (RuntimeException error) {
                    toast("Redaksi log gagal, salin dibatalkan demi keamanan.");
                }
            }
        });
        logCard.addView(copy);
        Button share = secondaryButton("Bagikan log");
        share.setOnClickListener(view -> {
            try {
                Intent intent = new Intent(Intent.ACTION_SEND)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_SUBJECT, "Log FinalsLR Rust")
                        .putExtra(Intent.EXTRA_TEXT, ShellLog.redactedText());
                startActivity(Intent.createChooser(intent, "Bagikan log"));
            } catch (RuntimeException error) {
                toast("Redaksi log gagal, bagikan dibatalkan demi keamanan.");
            }
        });
        logCard.addView(share);
        Button download = button("Download Log Keseluruhan (zip)", ACCENT, ON_ACCENT);
        download.setOnClickListener(view -> confirmDownloadLog());
        logCard.addView(download);

        LinearLayout shotCard = card(parent);
        shotCard.addView(text("Screenshot error", 18, TEXT, true));
        File[] files = getFilesDir().listFiles((dir, name) ->
                name.startsWith("error-") && name.endsWith(".png"));
        if (files == null || files.length == 0) {
            addSpaced(shotCard, text("Belum ada screenshot error.", 15, MUTED, false), 4);
        } else {
            java.util.Arrays.sort(files, (a, b) ->
                    Long.compare(b.lastModified(), a.lastModified()));
            int shown = 0;
            for (File file : files) {
                if (shown++ >= 10) {
                    break;
                }
                Button open = secondaryButton("Buka " + file.getName());
                open.setOnClickListener(view -> openScreenshot(file));
                shotCard.addView(open);
            }
        }
    }

    private String filteredLog() {
        String full = showFullLog ? ShellLog.text() : ShellLog.summary();
        if ("Semua".equals(logFilter) || showFullLog == false
                && !"Semua".equals(logFilter) && full.startsWith("Belum")) {
            return full;
        }
        if ("Semua".equals(logFilter)) {
            return full;
        }
        StringBuilder out = new StringBuilder();
        for (String line : ShellLog.text().split("\n")) {
            if (line.contains(" " + logFilter + " |")) {
                out.append(line).append('\n');
            }
        }
        return out.length() == 0
                ? "Belum ada catatan " + logFilter + "."
                : out.toString();
    }

    private void openScreenshot(File file) {
        Uri uri = new Uri.Builder()
                .scheme("content")
                .authority("com.finals.lr.rustshell.files")
                .appendPath(file.getName())
                .build();
        Intent intent = new Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "image/png")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            startActivity(intent);
        } catch (Exception error) {
            toast("Tidak ada aplikasi gambar untuk membuka screenshot.");
        }
    }

    private void confirmDownloadLog() {
        new AlertDialog.Builder(this)
                .setTitle("Download Log Keseluruhan?")
                .setMessage("Zip berisi log rapi tersensor, ringkasan, inventaris CSV, "
                        + "dan screenshot error. Screenshot bisa memuat nama akun dan "
                        + "layar game. Isi file profil dan rahasia tidak ikut.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Download zip", (dialog, which) -> {
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("application/zip")
                            .putExtra(Intent.EXTRA_TITLE, "finalslr-log-keseluruhan.zip");
                    startActivityForResult(intent, REQUEST_LOG_ZIP);
                })
                .show();
    }

    private void writeLogZip(Uri uri) {
        new Thread(() -> {
            boolean ok = false;
            try {
                // Redaksi dulu sebelum berkas tujuan dibuka:
                // gagal redaksi = tidak ada zip tanpa sensor.
                String redactedLog = ShellLog.redactedText();
                try (OutputStream raw = getContentResolver().openOutputStream(uri);
                     ZipOutputStream zip = new ZipOutputStream(raw)) {
                writeZipEntry(zip, "log-rapi.txt", redactedLog);
                writeZipEntry(zip, "ringkasan.txt",
                        Prefs.lastResultNew(this) + "\n"
                                + Prefs.lastResultReroll(this) + "\n"
                                + ScheduleManager.nextRunText(this) + "\n");
                writeZipEntry(zip, "inventory.csv", InventoryStore.csv(this));
                // Hanya screenshot error run terakhir: run lama
                // yang ikut ter-zip membingungkan audit (log HP
                // 2026-12-15, 5 screenshot lama + 5 baru).
                long runStarted = Prefs.lastRunStartedMs(this);
                File[] all = getFilesDir().listFiles((dir, name) ->
                        name.startsWith("error-") && name.endsWith(".png"));
                java.util.List<File> files = new java.util.ArrayList<>();
                int excluded = 0;
                if (all != null) {
                    for (File file : all) {
                        if (runStarted == 0
                                || file.lastModified() >= runStarted - 5000) {
                            files.add(file);
                        } else {
                            excluded++;
                        }
                    }
                }
                writeZipEntry(zip, "screenshot-run-terakhir.txt",
                        "Screenshot error disertakan: " + files.size()
                                + " dari run terakhir. Screenshot run lama"
                                + " tidak disertakan: " + excluded + ".\n");
                if (true) {
                    for (File file : files) {
                        zip.putNextEntry(new ZipEntry("screenshot/" + file.getName()));
                        try (InputStream in = new FileInputStream(file)) {
                            byte[] buffer = new byte[16384];
                            int read;
                            while ((read = in.read(buffer)) > 0) {
                                zip.write(buffer, 0, read);
                            }
                        }
                        zip.closeEntry();
                    }
                }
                ok = true;
                }
            } catch (Exception ignored) {
            }
            boolean done = ok;
            handler.post(() -> toast(done
                    ? "Log keseluruhan tersimpan sebagai zip."
                    : "Download log gagal, coba folder lain."));
            ShellLog.log("LOG", "Ekspor", done ? "Zip log tersimpan" : "Zip log gagal",
                    done ? "OK" : "GAGAL", "evt=log-zip");
        }, "log-zip").start();
    }

    private static void writeZipEntry(ZipOutputStream zip, String name, String text)
            throws Exception {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(text.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    // --- Lainnya ---

    private void buildLainnya(LinearLayout parent) {
        LinearLayout permissionCard = card(parent);
        permissionCard.addView(text("Izin", 20, TEXT, true));
        permissionStatusView = text(permissionText(), 15, TEXT, false);
        addSpaced(permissionCard, permissionStatusView, 8);
        Button rootButton = secondaryButton("Cek root Magisk");
        rootButton.setOnClickListener(view -> checkRoot());
        permissionCard.addView(rootButton);
        Button overlayPerm = secondaryButton("Izin overlay");
        overlayPerm.setOnClickListener(view -> toggleOverlay());
        permissionCard.addView(overlayPerm);
        Button notifPerm = secondaryButton("Izin notifikasi");
        notifPerm.setOnClickListener(view -> requestNotificationPermission());
        permissionCard.addView(notifPerm);
        Button batteryPerm = secondaryButton("Baterai: jangan batasi aplikasi ini");
        batteryPerm.setOnClickListener(view -> {
            try {
                startActivity(new Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception error) {
                toast("Pengaturan baterai tidak bisa dibuka dari sini.");
            }
        });
        permissionCard.addView(batteryPerm);
        Button alarmPerm = secondaryButton("Alarm tepat waktu untuk jadwal");
        alarmPerm.setOnClickListener(view -> {
            if (Build.VERSION.SDK_INT >= 31) {
                try {
                    startActivity(new Intent(
                            Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception error) {
                    toast("Pengaturan alarm tidak bisa dibuka dari sini.");
                }
            } else {
                toast("Alarm tepat waktu tidak perlu izin khusus di Android ini.");
            }
        });
        permissionCard.addView(alarmPerm);

        LinearLayout otaCard = card(parent);
        otaCard.addView(text("Update OTA", 20, TEXT, true));
        String templateInfo = "";
        try {
            String[] parts = nativeTemplateInfo().split("\t", -1);
            templateInfo = " Template NEW " + parts[0] + ", REROLL " + parts[1] + ".";
        } catch (Throwable ignored) {
        }
        addSpaced(otaCard, text(
                "Aplikasi " + OtaManager.installedVersionName(this)
                        + " (code " + OtaManager.installedVersionCode(this)
                        + "), pack template " + Prefs.installedPackVersion(this) + "."
                        + templateInfo,
                15, MUTED, false), 4);
        EditText urlEdit = editText(
                prefs().getString("ota_url", defaultOtaUrl()), "URL server OTA", false);
        otaCard.addView(urlEdit);
        Button otaButton = button("Cek & Sinkronkan Update", ACCENT, ON_ACCENT);
        otaButton.setOnClickListener(view -> {
            String url = urlEdit.getText().toString().trim();
            prefs().edit().putString("ota_url", url).apply();
            if (otaResultView != null) {
                otaResultView.setText("Mengecek update...");
            }
            OtaManager.checkAndSync(this, url, (ok, message, apkReady) ->
                    handler.post(() -> {
                        otaApkReady = apkReady;
                        if (otaResultView != null) {
                            otaResultView.setText(message);
                        }
                        if (otaInstallButton != null) {
                            otaInstallButton.setEnabled(apkReady);
                        }
                        refresh();
                    }));
        });
        otaCard.addView(otaButton);
        otaInstallButton = secondaryButton("Pasang APK update terverifikasi");
        otaInstallButton.setEnabled(otaApkReady);
        otaInstallButton.setOnClickListener(view ->
                OtaManager.installApk(this, (ok, message, apkReady) ->
                        handler.post(() -> {
                            if (otaResultView != null) {
                                otaResultView.setText(message);
                            }
                            toast(message);
                        })));
        otaCard.addView(otaInstallButton);
        otaResultView = text(prefs().getString("ota_last_result",
                "Belum pernah cek update."), 15, MUTED, false);
        addSpaced(otaCard, otaResultView, 8);

        LinearLayout inventoryCard = card(parent);
        inventoryCard.addView(text("Inventaris akun", 18, TEXT, true));
        addSpaced(inventoryCard, text(
                InventoryStore.rows(this).size() + " baris hasil NEW/REROLL tercatat. "
                        + "Kolom CSV persis spreadsheet Data Akun LINE Rangers; kolom "
                        + "yang belum terbaca dari layar kosong, tidak dikarang.",
                15, MUTED, false), 4);
        Button exportCsv = button("Ekspor inventaris CSV", ACCENT, ON_ACCENT);
        exportCsv.setOnClickListener(view -> {
            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("text/csv")
                    .putExtra(Intent.EXTRA_TITLE, "inventory-line-rangers.csv");
            startActivityForResult(intent, REQUEST_INVENTORY_CSV);
        });
        inventoryCard.addView(exportCsv);
        Button shareCsv = secondaryButton("Bagikan inventaris CSV");
        shareCsv.setOnClickListener(view -> {
            Intent intent = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Inventaris LINE Rangers")
                    .putExtra(Intent.EXTRA_TEXT, InventoryStore.csv(this));
            startActivity(Intent.createChooser(intent, "Bagikan inventaris"));
        });
        inventoryCard.addView(shareCsv);

        LinearLayout backupCard = card(parent);
        backupCard.addView(text("Cadangan terenkripsi", 18, TEXT, true));
        addSpaced(backupCard, text(
                "Ekspor profil akun dari folder terpilih + pengaturan, terenkripsi "
                        + "password (PBKDF2 + HMAC-SHA256 core Rust, salt/nonce acak). "
                        + "Isi profil tidak pernah ditampilkan. Password hilang berarti "
                        + "cadangan tidak bisa dibuka.",
                15, MUTED, false), 4);
        Button exportBackup = button("Ekspor cadangan berpassword", ACCENT, ON_ACCENT);
        exportBackup.setOnClickListener(view -> askPassword(true));
        backupCard.addView(exportBackup);
        Button importBackup = secondaryButton("Impor cadangan berpassword");
        importBackup.setOnClickListener(view -> askPassword(false));
        backupCard.addView(importBackup);

        LinearLayout aboutCard = card(parent);
        aboutCard.addView(text("Tentang", 18, TEXT, true));
        addSpaced(aboutCard, text(
                "FinalsLR Rust " + versionLabel() + ", package "
                        + "com.finals.lr.rustshell berdampingan dengan aplikasi lama. "
                        + "Tanpa OpenCV dan tanpa ML Kit.\n\n"
                        + "Changelog 1.0.9-rust: integrasi cut pack James, penghitung Gift Box 0/200, guard FREE iklan, RETRY error jaringan terbatas, record reward popup, CANCEL COST tiket tidak terbukti. Sebelumnya 1.0.8-rust: audit perbaikan vision top-K, urutan pull rubi sebelum tiket, debounce waktu stabil, popup di lobby, anti-loss, inventaris per attempt, redaksi fail-closed, OTA satu operasi, impor cadangan allowlist. Sebelumnya 1.0.7-rust: respons klik cepat + anti masuk toko. Sebelumnya 1.0.6-rust: audit run panjang + gerbang REROLL. Sebelumnya 1.0.3-rust: don't-show klik sekali terverifikasi, digit level/ruby/tiket terkalibrasi ELERGames. Sebelumnya 1.0.1-rust: NEW penuh, REROLL penuh dengan "
                        + "anti-loss, jadwal NEW tahan reboot, UI Kontrol/Setting/Log/"
                        + "Lainnya, OTA GitHub terverifikasi hash dan tolak downgrade, "
                        + "inventaris CSV, cadangan terenkripsi. Belum terbukti di HP; "
                        + "OCR TEAM dan banner target masih lubang jujur (needs-review "
                        + "dan konfirmasi manual).",
                15, MUTED, false), 4);
        Button selfTest = secondaryButton("Jalankan uji core Rust");
        TextView selfTestResult = text("", 15, TEXT, false);
        selfTest.setOnClickListener(view -> {
            try {
                selfTestResult.setText(nativeSelfTest());
            } catch (Throwable error) {
                selfTestResult.setText("Uji gagal jalan: " + error);
            }
        });
        aboutCard.addView(selfTest);
        addSpaced(aboutCard, selfTestResult, 8);
    }

    private String defaultOtaUrl() {
        try {
            return nativeOtaBaseUrl();
        } catch (Throwable error) {
            return "https://raw.githubusercontent.com/AlQadri21/FinalsLR/main/server/rust-releases";
        }
    }

    private String permissionText() {
        boolean overlay = Settings.canDrawOverlays(this);
        boolean notifications = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
        PowerManager power = (PowerManager) getSystemService(Context.POWER_SERVICE);
        boolean battery = power != null
                && power.isIgnoringBatteryOptimizations(getPackageName());
        boolean exactAlarm = true;
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager alarms = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            exactAlarm = alarms != null && alarms.canScheduleExactAlarms();
        }
        return "Overlay: " + (overlay ? "diberikan" : "belum")
                + "\nNotifikasi: " + (notifications ? "diberikan" : "belum")
                + "\nBaterai tanpa batas: " + (battery ? "ya" : "belum")
                + "\nAlarm tepat waktu: " + (exactAlarm ? "diberikan" : "belum")
                + "\nRoot: ketuk Cek root Magisk.";
    }

    private void checkRoot() {
        if (permissionStatusView != null) {
            permissionStatusView.setText(permissionText() + "\nRoot: mengecek...");
        }
        new Thread(() -> {
            String script = nativeSwapCommand("check-root", "", "");
            RootShell.Result result = ProfileStore.sharedRoot().execute(script, 30000L);
            boolean ok = result.ok && result.output.contains("uid=0");
            String message = permissionText() + "\nRoot Magisk: "
                    + (ok ? "aktif (uid=0)." : "tidak tersedia (" + result.errorCode
                    + "). Beri izin root untuk shell ini di Magisk.");
            ShellLog.log("ROOT", "Cek", ok ? "Root aktif" : "Root tidak tersedia",
                    ok ? "OK" : "GAGAL", "evt=root-cek");
            handler.post(() -> {
                if (permissionStatusView != null) {
                    permissionStatusView.setText(message);
                }
            });
        }, "root-check").start();
    }

    // --- Cadangan terenkripsi ---

    private void askPassword(boolean export) {
        EditText passwordEdit = editText("", "Password cadangan", false);
        passwordEdit.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        new AlertDialog.Builder(this)
                .setTitle(export ? "Password ekspor cadangan" : "Password impor cadangan")
                .setMessage(export
                        ? "Password ini mengenkripsi profil + pengaturan. "
                        + "Catat baik-baik, tidak ada pemulihan."
                        : "Masukkan password cadangan. Password salah ditolak jelas, "
                        + "tidak ada data yang diubah.")
                .setView(passwordEdit)
                .setNegativeButton("Batal", null)
                .setPositiveButton(export ? "Pilih berkas ekspor" : "Pilih berkas impor",
                        (dialog, which) -> {
                            String password = passwordEdit.getText().toString();
                            if (password.isEmpty()) {
                                toast("Password tidak boleh kosong.");
                                return;
                            }
                            pendingBackupPassword = password;
                            if (export) {
                                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                        .addCategory(Intent.CATEGORY_OPENABLE)
                                        .setType("application/octet-stream")
                                        .putExtra(Intent.EXTRA_TITLE,
                                                "finalslr-cadangan.flrvault");
                                startActivityForResult(intent, REQUEST_BACKUP_EXPORT);
                            } else {
                                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                        .addCategory(Intent.CATEGORY_OPENABLE)
                                        .setType("*/*");
                                startActivityForResult(intent, REQUEST_BACKUP_IMPORT);
                            }
                        })
                .show();
    }

    private static final String[] BACKUP_SETTING_KEYS = {
            "claim_7d", "claim_giftbox", "skip_done", "checked_order",
            "reroll_targets", "reroll_max_attempts", "reroll_pull_single",
            "reroll_backup_folder", "reroll_reset_session",
            "reroll_banner_confirmed", "reroll_banner_confirmed_at",
            "schedule_enabled", "schedule_hour",
            "schedule_minute", "ota_url",
    };

    /** Allowlist kunci SETTING impor + tipe wajib per kunci
     *  (audit 1.0.8): kunci asing / tipe salah ditolak utuh
     *  sebelum prefs berubah, supaya cadangan rusak/jahat tidak
     *  bisa menulis kunci anti-loss/jadwal/OTA sembarangan. */
    private static final java.util.Map<String, String> BACKUP_SETTING_TYPES =
            new LinkedHashMap<>();
    static {
        BACKUP_SETTING_TYPES.put("claim_7d", "b");
        BACKUP_SETTING_TYPES.put("claim_giftbox", "b");
        BACKUP_SETTING_TYPES.put("skip_done", "b");
        BACKUP_SETTING_TYPES.put("checked_order", "s");
        BACKUP_SETTING_TYPES.put("reroll_targets", "s");
        BACKUP_SETTING_TYPES.put("reroll_max_attempts", "i");
        BACKUP_SETTING_TYPES.put("reroll_pull_single", "b");
        BACKUP_SETTING_TYPES.put("reroll_backup_folder", "s");
        BACKUP_SETTING_TYPES.put("reroll_reset_session", "b");
        BACKUP_SETTING_TYPES.put("reroll_banner_confirmed", "b");
        BACKUP_SETTING_TYPES.put("reroll_banner_confirmed_at", "l");
        BACKUP_SETTING_TYPES.put("schedule_enabled", "b");
        BACKUP_SETTING_TYPES.put("schedule_hour", "i");
        BACKUP_SETTING_TYPES.put("schedule_minute", "i");
        BACKUP_SETTING_TYPES.put("ota_url", "s");
    }

    private void exportBackup(Uri uri) {
        String password = pendingBackupPassword;
        pendingBackupPassword = "";
        new Thread(() -> {
            String message;
            boolean ok = false;
            try {
                StringBuilder plain = new StringBuilder("FLRBACKUP1\n");
                SharedPreferences prefs = prefs();
                for (String key : BACKUP_SETTING_KEYS) {
                    Object value = prefs.getAll().get(key);
                    if (value == null) {
                        continue;
                    }
                    String type = value instanceof Boolean ? "b"
                            : value instanceof Integer ? "i"
                            : value instanceof Long ? "l" : "s";
                    String encoded = Base64.encodeToString(
                            String.valueOf(value).getBytes(StandardCharsets.UTF_8),
                            Base64.NO_WRAP);
                    plain.append("SETTING\t").append(key).append('\t')
                            .append(type).append('\t').append(encoded).append('\n');
                }
                int fileCount = 0;
                for (ProfileStore.Account account : accounts) {
                    byte[] bytes = readUriBytes(account.uri, 2 * 1024 * 1024);
                    if (bytes == null || bytes.length == 0) {
                        continue;
                    }
                    plain.append("FILE\t").append(account.sourceFilename).append('\t')
                            .append(Base64.encodeToString(bytes, Base64.NO_WRAP))
                            .append('\n');
                    fileCount++;
                }
                SecureRandom random = new SecureRandom();
                byte[] salt = new byte[16];
                byte[] nonce = new byte[16];
                random.nextBytes(salt);
                random.nextBytes(nonce);
                String sealed = nativeVaultEncrypt(password,
                        Base64.encodeToString(
                                plain.toString().getBytes(StandardCharsets.UTF_8),
                                Base64.NO_WRAP),
                        Base64.encodeToString(salt, Base64.NO_WRAP),
                        Base64.encodeToString(nonce, Base64.NO_WRAP));
                if (sealed.startsWith("ERR:")) {
                    throw new IllegalStateException(
                            "Enkripsi cadangan gagal (" + sealed.substring(4) + ").");
                }
                byte[] sealedBytes = Base64.decode(sealed, Base64.NO_WRAP);
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null) {
                        throw new IllegalStateException("Berkas tujuan tidak bisa dibuka.");
                    }
                    out.write(sealedBytes);
                }
                message = "Cadangan terenkripsi tersimpan: " + fileCount
                        + " profil + pengaturan.";
                ok = true;
            } catch (Exception error) {
                message = error.getMessage() == null
                        ? "Ekspor cadangan gagal." : error.getMessage();
            }
            String done = message;
            boolean success = ok;
            ShellLog.log("CADANGAN", "Ekspor", done, success ? "OK" : "GAGAL",
                    "evt=cadangan-ekspor");
            handler.post(() -> toast(done));
        }, "backup-export").start();
    }

    private void importBackup(Uri uri) {
        String password = pendingBackupPassword;
        pendingBackupPassword = "";
        new Thread(() -> {
            String message;
            boolean ok = false;
            try {
                byte[] sealedBytes = readUriBytes(uri, 64 * 1024 * 1024);
                if (sealedBytes == null) {
                    throw new IllegalStateException("Berkas cadangan tidak terbaca.");
                }
                String plainB64 = nativeVaultDecrypt(password,
                        Base64.encodeToString(sealedBytes, Base64.NO_WRAP));
                if (plainB64.startsWith("ERR:")) {
                    throw new IllegalStateException(
                            plainB64.contains("VAULT_AUTH_FAILED")
                                    ? "Password salah atau berkas cadangan rusak. "
                                    + "Tidak ada data yang diubah."
                                    : "Cadangan tidak bisa dibuka (" + plainB64.substring(4)
                                    + "). Tidak ada data yang diubah.");
                }
                String plain = new String(Base64.decode(plainB64, Base64.NO_WRAP),
                        StandardCharsets.UTF_8);
                if (!plain.startsWith("FLRBACKUP1\n")) {
                    throw new IllegalStateException(
                            "Isi cadangan tidak dikenal. Tidak ada data yang diubah.");
                }
                // Validasi utuh dulu (audit 1.0.8): semua baris
                // SETTING/FILE dicek allowlist + tipe + nilai
                // sebelum prefs/pendingImportFiles berubah.
                java.util.List<String[]> validatedSettings = new ArrayList<>();
                java.util.Map<String, byte[]> validatedFiles = new LinkedHashMap<>();
                java.util.Set<String> seenKeys = new java.util.HashSet<>();
                for (String line : plain.split("\n")) {
                    if (line.isEmpty() || "FLRBACKUP1".equals(line)) {
                        continue;
                    }
                    String[] parts = line.split("\t", -1);
                    if (parts.length == 4 && "SETTING".equals(parts[0])) {
                        String expectedType = BACKUP_SETTING_TYPES.get(parts[1]);
                        if (expectedType == null) {
                            throw new IllegalStateException(
                                    "Kunci pengaturan cadangan tidak dikenal: "
                                            + parts[1]
                                            + ". Impor ditolak utuh, tidak ada data diubah.");
                        }
                        if (!expectedType.equals(parts[2])) {
                            throw new IllegalStateException(
                                    "Tipe pengaturan cadangan salah untuk "
                                            + parts[1]
                                            + ". Impor ditolak utuh, tidak ada data diubah.");
                        }
                        if (!seenKeys.add(parts[1])) {
                            throw new IllegalStateException(
                                    "Kunci pengaturan cadangan duplikat: "
                                            + parts[1]
                                            + ". Impor ditolak utuh, tidak ada data diubah.");
                        }
                        String value = new String(
                                Base64.decode(parts[3], Base64.NO_WRAP),
                                StandardCharsets.UTF_8);
                        if ("b".equals(parts[2])
                                && !"true".equals(value) && !"false".equals(value)) {
                            throw new IllegalStateException(
                                    "Nilai boolean cadangan tidak valid untuk "
                                            + parts[1] + ". Impor ditolak utuh.");
                        }
                        if ("i".equals(parts[2])) {
                            Integer.parseInt(value);
                        }
                        if ("l".equals(parts[2])) {
                            Long.parseLong(value);
                        }
                        validatedSettings.add(new String[]{parts[1], parts[2], value});
                    } else if (parts.length == 3 && "FILE".equals(parts[0])) {
                        String name = parts[1];
                        if (name.contains("/") || name.contains("\\")
                                || name.contains("..")
                                || !name.toLowerCase(Locale.US).endsWith(".xml")) {
                            throw new IllegalStateException(
                                    "Nama profil cadangan tidak aman. "
                                            + "Impor ditolak utuh, tidak ada data diubah.");
                        }
                        byte[] bytes = Base64.decode(parts[2], Base64.NO_WRAP);
                        if (bytes.length == 0) {
                            throw new IllegalStateException(
                                    "Profil cadangan kosong. Impor ditolak utuh.");
                        }
                        validatedFiles.put(name, bytes);
                    } else {
                        throw new IllegalStateException(
                                "Baris cadangan tidak dikenal. "
                                        + "Impor ditolak utuh, tidak ada data diubah.");
                    }
                }
                SharedPreferences.Editor editor = prefs().edit();
                for (String[] setting : validatedSettings) {
                    if ("b".equals(setting[1])) {
                        editor.putBoolean(setting[0], Boolean.parseBoolean(setting[2]));
                    } else if ("i".equals(setting[1])) {
                        editor.putInt(setting[0], Integer.parseInt(setting[2]));
                    } else if ("l".equals(setting[1])) {
                        editor.putLong(setting[0], Long.parseLong(setting[2]));
                    } else {
                        editor.putString(setting[0], setting[2]);
                    }
                }
                pendingImportFiles.clear();
                pendingImportFiles.putAll(validatedFiles);
                editor.apply();
                restoreCheckedOrder();
                ScheduleManager.arm(this);
                message = "Pengaturan dipulihkan. Pilih folder tujuan untuk "
                        + pendingImportFiles.size() + " profil.";
                ok = true;
            } catch (Exception error) {
                message = error.getMessage() == null
                        ? "Impor cadangan gagal." : error.getMessage();
            }
            String done = message;
            boolean success = ok;
            ShellLog.log("CADANGAN", "Impor", done, success ? "OK" : "GAGAL",
                    "evt=cadangan-impor");
            handler.post(() -> {
                toast(done);
                if (success && !pendingImportFiles.isEmpty()) {
                    Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                    startActivityForResult(intent, REQUEST_IMPORT_FOLDER);
                } else if (success) {
                    showTab(currentTab);
                }
            });
        }, "backup-import").start();
    }

    private void writeImportedProfiles(Uri treeUri) {
        new Thread(() -> {
            int written = 0;
            try {
                String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId);
                for (Map.Entry<String, byte[]> entry : pendingImportFiles.entrySet()) {
                    Uri created = DocumentsContract.createDocument(
                            getContentResolver(), parent,
                            "application/octet-stream", entry.getKey());
                    if (created == null) {
                        continue;
                    }
                    try (OutputStream out = getContentResolver().openOutputStream(created)) {
                        if (out != null) {
                            out.write(entry.getValue());
                            written++;
                        }
                    }
                }
            } catch (Exception ignored) {
            }
            int done = written;
            pendingImportFiles.clear();
            handler.post(() -> {
                toast(done + " profil dipulihkan ke folder pilihan. "
                        + "Pilih folder itu sebagai folder profil di Setting NEW.");
                showTab("Setting NEW");
            });
            ShellLog.log("CADANGAN", "Impor profil",
                    done + " profil ditulis ke folder pilihan", "OK",
                    "evt=cadangan-impor-profil");
        }, "backup-import-write").start();
    }

    private byte[] readUriBytes(Uri uri, int maxBytes) {
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) {
                return null;
            }
            byte[] buffer = new byte[16384];
            int read;
            while ((read = in.read(buffer)) > 0) {
                if (out.size() + read > maxBytes) {
                    return null;
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (Exception error) {
            return null;
        }
    }

    // --- Refresh dan pembantu ---

    private void refresh() {
        if (content == null) {
            return;
        }
        String[] render = ShellState.overlayRender();
        if (statusView != null) {
            statusView.setText(render[1] + "\n" + render[2]);
        }
        if (overlayButton != null) {
            boolean visible = "1".equals(render[0]);
            overlayButton.setText(Settings.canDrawOverlays(this)
                    ? (visible ? "Sembunyikan overlay" : "Tampilkan overlay")
                    : "Beri izin overlay");
        }
        if (newCardStatus != null) {
            newCardStatus.setText(newReadiness() + "\n"
                    + Prefs.lastResultNew(this) + "\n"
                    + ScheduleManager.nextRunText(this));
        }
        if (rerollCardStatus != null) {
            rerollCardStatus.setText(rerollReadiness() + "\n"
                    + Prefs.lastResultReroll(this));
        }
        if (newCardButton != null) {
            boolean runningNew = ShellState.running && "NEW".equals(ShellState.mode);
            boolean locked = ShellState.running && !"NEW".equals(ShellState.mode);
            newCardButton.setText(runningNew ? "Stop NEW"
                    : locked ? "NEW terkunci, REROLL jalan"
                    : "Mulai NEW (" + selectedNewAccounts().size() + " akun)");
            newCardButton.setEnabled(!locked && !ShellState.swapping);
            newCardButton.setBackground(rounded(runningNew ? DANGER : ACCENT, 14));
            newCardButton.setTextColor(runningNew ? Color.WHITE : ON_ACCENT);
        }
        if (rerollCardButton != null) {
            boolean runningReroll = ShellState.running && "REROLL".equals(ShellState.mode);
            boolean locked = ShellState.running && !"REROLL".equals(ShellState.mode);
            rerollCardButton.setText(runningReroll ? "Stop REROLL"
                    : locked ? "REROLL terkunci, NEW jalan"
                    : Prefs.rerollArchivePending(this) ? "Ulangi backup/arsip"
                    : "Mulai REROLL");
            rerollCardButton.setEnabled(!locked && !ShellState.swapping);
            rerollCardButton.setBackground(rounded(runningReroll ? DANGER : ACCENT, 14));
            rerollCardButton.setTextColor(runningReroll ? Color.WHITE : ON_ACCENT);
        }
        if (scheduleNextView != null) {
            scheduleNextView.setText(ScheduleManager.nextRunText(this));
        }
        if (reviewAccessButton != null) {
            String label = reviewAccessLabel();
            reviewAccessButton.setText(label);
            reviewAccessButton.setContentDescription(label);
        }
        refreshBannerStatus();
        if (logView != null) {
            logView.setText(filteredLog());
            logView.setTypeface(showFullLog ? Typeface.MONOSPACE : Typeface.DEFAULT);
            logView.setTextSize(showFullLog ? 12 : 14);
        }
        if (permissionStatusView != null
                && !permissionStatusView.getText().toString().contains("mengecek")) {
            permissionStatusView.setText(permissionText());
        }
        renderAccounts();
    }

    private void toggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            ShellLog.log("OVERLAY", "Izin", "Izin overlay diminta", "TUNGGU",
                    "evt=overlay-izin-diminta");
            Intent intent = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(intent);
            toast("Aktifkan izin tampil di atas aplikasi lain, lalu kembali ke sini.");
            return;
        }
        String[] render = ShellState.overlayRender();
        boolean visible = "1".equals(render[0]);
        startOverlayService(new Intent(this, OverlayService.class)
                .setAction(visible ? OverlayService.ACTION_HIDE
                        : OverlayService.ACTION_SHOW));
    }

    private void startOverlayService(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
    }

    private void pickFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        startActivityForResult(intent, REQUEST_FOLDER);
    }

    private void restoreSavedFolder() {
        String saved = profileStore.savedFolderUri();
        if (saved == null || saved.isEmpty()) {
            return;
        }
        try {
            loadFolder(Uri.parse(saved));
        } catch (Exception error) {
            if (accountsView != null) {
                accountsView.setText("Folder tersimpan tidak terbaca. Pilih folder lagi.");
            }
        }
    }

    private void loadFolder(Uri treeUri) {
        new Thread(() -> {
            List<ProfileStore.Account> found = profileStore.scan(treeUri);
            handler.post(() -> {
                accounts.clear();
                accounts.addAll(found);
                accountsSignature = "";
                refresh();
            });
        }, "profile-scan").start();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        Uri uri = data.getData();
        switch (requestCode) {
            case REQUEST_FOLDER: {
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                profileStore.saveFolderUri(uri);
                loadFolder(uri);
                break;
            }
            case REQUEST_LOG_ZIP:
                writeLogZip(uri);
                break;
            case REQUEST_INVENTORY_CSV:
                writeTextDocument(uri, InventoryStore.csv(this),
                        "Inventaris CSV tersimpan.");
                break;
            case REQUEST_DATABASE_CSV:
                writeTextDocument(uri, AccountDatabaseStore.csv(this, accountNames()),
                        "Database akun CSV tersimpan.");
                break;
            case REQUEST_BACKUP_EXPORT:
                exportBackup(uri);
                break;
            case REQUEST_BACKUP_IMPORT:
                importBackup(uri);
                break;
            case REQUEST_IMPORT_FOLDER: {
                try {
                    getContentResolver().takePersistableUriPermission(uri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION
                                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                writeImportedProfiles(uri);
                break;
            }
            default:
                break;
        }
    }

    private void writeTextDocument(Uri uri, String text, String doneMessage) {
        new Thread(() -> {
            boolean ok = false;
            try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out != null) {
                    out.write(text.getBytes(StandardCharsets.UTF_8));
                    ok = true;
                }
            } catch (Exception ignored) {
            }
            boolean done = ok;
            handler.post(() -> toast(done ? doneMessage
                    : "Berkas gagal ditulis, coba folder lain."));
        }, "write-document").start();
    }

    private void confirmSwap(ProfileStore.Account account) {
        new AlertDialog.Builder(this)
                .setTitle("Swap ke " + account.name + "?")
                .setMessage("Game akan dihentikan, profil aktif dibackup dan hash-nya "
                        + "diverifikasi, lalu akun ini dipasang. Bila gagal, profil lama "
                        + "dipulihkan otomatis.\n\nPastikan bot FinalsLR lama tidak sedang jalan.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Swap sekarang", (dialog, which) -> {
                    ensureOverlay();
                    profileStore.swapTo(account, (ok, message) -> handler.post(() -> {
                        toast(message);
                        refresh();
                    }));
                    refresh();
                })
                .show();
    }

    private void confirmRestore() {
        new AlertDialog.Builder(this)
                .setTitle("Pulihkan backup swap terakhir?")
                .setMessage("Game akan dihentikan dan profil dari backup swap terakhir "
                        + "dipasang lagi dengan verifikasi hash. Pakai ini bila swap gagal "
                        + "atau terputus.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Pulihkan", (dialog, which) -> {
                    ensureOverlay();
                    profileStore.restoreLastBackup((ok, message) -> handler.post(() -> {
                        toast(message);
                        refresh();
                    }));
                    refresh();
                })
                .show();
    }

    private void ensureOverlay() {
        if (Settings.canDrawOverlays(this)) {
            startOverlayService(new Intent(this, OverlayService.class)
                    .setAction(OverlayService.ACTION_SHOW));
        }
    }

    private void saveCheckedOrder() {
        prefs().edit().putString("checked_order",
                String.join("\n", checkedOrder)).apply();
    }

    private void restoreCheckedOrder() {
        String saved = prefs().getString("checked_order", "");
        checkedOrder.clear();
        if (saved != null && !saved.isEmpty()) {
            for (String name : saved.split("\n")) {
                if (!name.isEmpty() && !checkedOrder.contains(name)) {
                    checkedOrder.add(name);
                }
            }
        }
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQUEST_NOTIFICATIONS);
        }
    }

    private static int parseInt(String value, int fallback) {
        try {
            return Integer.parseInt(value.trim());
        } catch (Exception error) {
            return fallback;
        }
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }
}
