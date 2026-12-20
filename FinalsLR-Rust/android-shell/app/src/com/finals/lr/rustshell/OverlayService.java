package com.finals.lr.rustshell;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Overlay floating + notifikasi Stop. Isi dan keputusan tampil berasal
 * dari core Rust; service ini hanya menggambar saat core bilang berubah
 * (anti-kedip), menahan sembunyi selama Terms hold, dan menjalankan
 * aktivitas uji tahap ini yang benar-benar berhenti saat Stop ditekan
 * dari overlay maupun notifikasi.
 */
public final class OverlayService extends Service {
    static final String ACTION_SHOW = "com.finals.lr.rustshell.SHOW";
    static final String ACTION_HIDE = "com.finals.lr.rustshell.HIDE";
    static final String ACTION_START_TEST = "com.finals.lr.rustshell.START_TEST";
    static final String ACTION_START_NEW = "com.finals.lr.rustshell.START_NEW";
    static final String ACTION_START_SCHEDULED_NEW =
            "com.finals.lr.rustshell.START_SCHEDULED_NEW";
    static final String ACTION_START_REROLL = "com.finals.lr.rustshell.START_REROLL";
    static final String ACTION_START_REROLL_RESTORE =
            "com.finals.lr.rustshell.START_REROLL_RESTORE";
    static final String ACTION_STOP = "com.finals.lr.rustshell.STOP";
    static final String EXTRA_MODE = "mode";

    private static final int NOTIFICATION_ID = 41;
    private static final String CHANNEL_ID = "finalslr-rust-shell";

    private static final int SURFACE = Color.rgb(0x12, 0x18, 0x26);
    private static final int SURFACE_ALT = Color.rgb(0x1A, 0x22, 0x33);
    private static final int TEXT = Color.rgb(0xF1, 0xF5, 0xF9);
    private static final int MUTED = Color.rgb(0x94, 0xA3, 0xB8);
    private static final int ACCENT = Color.rgb(0x22, 0xC5, 0x5E);
    private static final int ON_ACCENT = Color.rgb(0x05, 0x2E, 0x16);
    private static final int DANGER = Color.rgb(0xDC, 0x26, 0x26);

    // Switcher kiri-kanan (1.0.13): hanya melewati akun sisa.
    private LinearLayout switcherBox;
    private TextView swName;
    private TextView swStatus;
    private TextView swCount;
    private Button swPrev;
    private Button swNext;
    private Button swManual;
    private Button swRun;
    private java.util.List<ProfileStore.Account> swAccounts = new java.util.ArrayList<>();
    private String swSelectedName = "";
    private boolean swLoading;

    private WindowManager windowManager;
    private LinearLayout overlayView;
    private TextView titleView;
    private TextView detailView;
    private LinearLayout bottomRow;
    // Default besar: switcher ‹ › langsung terlihat (laporan James
    // 2026-12-20: overlay ganti akun tidak muncul karena default ringkas).
    // Default kecil (permintaan James 2026-12-20: overlay terlalu besar
    // dan bisa menutupi template bot). Baris ‹ nama › tetap tampil.
    private boolean compact = true;
    private Button hideButton;
    private LinearLayout swActions;
    // Desain 1.0.24 (laporan James 2026-12-21: overlay aneh dan
    // terlalu besar): default PIL kecil satu baris; ketuk = panel.
    // Panel muat di layar landscape 1080 px (~393 dp tinggi).
    private static final int WIDTH_PANEL_DP = 232;
    private static final int WIDTH_PICKER_DP = 280;
    private static final int GOOD = Color.rgb(0x86, 0xEF, 0xAC);
    private static final int WARN = Color.rgb(0xFC, 0xD3, 0x4D);
    private static final int BAD = Color.rgb(0xFC, 0xA5, 0xA5);
    private LinearLayout pillView;
    private TextView pillDot;
    private TextView pillText;
    private Button pillStop;
    private LinearLayout panelView;
    private ScrollView pickerScroll;
    private boolean wasRunning;
    private boolean snappedRight;
    private String swFolder;
    private String swArmed;
    private Button stopButton;
    private Button accountButton;
    private LinearLayout pickerView;
    private EditText pickerSearch;
    private LinearLayout pickerList;
    private TextView pickerStatus;
    private LinearLayout pickerConfirm;
    private TextView pickerConfirmText;
    private boolean pickerOpen;
    private boolean pickerLoading;
    private java.util.List<ProfileStore.Account> pickerAccounts =
            new java.util.ArrayList<>();
    private ProfileStore.Account pickerSelected;
    private WindowManager.LayoutParams overlayParams;
    private boolean overlayAttached;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private Thread testThread;
    private volatile boolean testCancelled;
    private NewBot newBot;
    private RerollBot rerollBot;

    private final ShellState.Listener listener = () -> handler.post(this::render);

    @Override
    public void onCreate() {
        super.onCreate();
        ShellLog.init(this);
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification("Siap", "Overlay shell aktif"));
        ShellState.addListener(listener);
        handler.post(this::render);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_SHOW : intent.getAction();
        if (ACTION_START_NEW.equals(action)) {
            startNewBot();
        } else if (ACTION_START_SCHEDULED_NEW.equals(action)) {
            startScheduledNew();
        } else if (ACTION_START_REROLL.equals(action)) {
            startRerollBot(false);
        } else if (ACTION_START_REROLL_RESTORE.equals(action)) {
            startRerollBot(true);
        } else if (ACTION_START_TEST.equals(action)) {
            String mode = intent.getStringExtra(EXTRA_MODE);
            startTestRun(mode == null ? "NEW" : mode);
        } else if (ACTION_STOP.equals(action)) {
            stopActivity("Dihentikan James", "notifikasi");
        } else if (ACTION_HIDE.equals(action)) {
            ShellState.overlay("hide", "");
            ShellLog.log("OVERLAY", "Tampilan", "Overlay disembunyikan", "OK",
                    "evt=overlay-sembunyi bot-tetap-jalan");
        } else {
            ShellState.overlay("show", "");
            ShellLog.log("OVERLAY", "Tampilan", "Overlay ditampilkan", "OK",
                    "evt=overlay-muncul");
        }
        handler.post(this::render);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        ShellState.stopRequested = true;
        // Jangan interrupt thread bot: Future root yang terinterupsi
        // menghancurkan sesi su di tengah langkah swap/claim.
        // Bot mengecek flag Stop di tiap tidur/poll.
        testCancelled = true;
        if (testThread != null) {
            testThread.interrupt();
        }
        ShellState.removeListener(listener);
        detachOverlay();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startNewBot() {
        String blocked = ShellState.recoveryBlockReason(this);
        if (blocked != null) {
            ShellLog.log("NEW", "Mulai", blocked, "GAGAL", "evt=recovery-gate");
            Prefs.saveLastResultNew(this, "Run terakhir: NEW ditolak. " + blocked);
            notifyResult("NEW ditolak", blocked);
            return;
        }
        java.util.List<ProfileStore.Account> pending = ShellState.pendingAccounts;
        if (pending == null || pending.isEmpty()) {
            ShellLog.log("NEW", "Mulai", "Tidak ada akun dicentang", "GAGAL",
                    "evt=new-tanpa-akun");
            notifyResult("NEW ditolak", "Tidak ada akun untuk dijalankan.");
            return;
        }
        boolean loginOnly = ShellState.pendingLoginOnly;
        ShellState.pendingLoginOnly = false;
        if (!ShellState.tryAcquireBot("NEW")) {
            ShellLog.log("NEW", "Mulai", "NEW ditolak, bot lain jalan", "GAGAL",
                    "evt=run-gate terkunci");
            updateNotification(ShellState.mode + " | Berjalan",
                    "NEW ditolak: bot lain masih jalan. Stop dulu.");
            return;
        }
        newBot = new NewBot(this, new ProfileStore(this), pending,
                ShellState.pendingClaim7d, ShellState.pendingClaimGiftBox,
                loginOnly,
                summary -> handler.post(() -> {
                    updateNotification((loginOnly ? "Pakai akun" : "NEW") + " | Hasil", summary);
                    notifyResult(loginOnly ? "Pakai akun" : "NEW selesai", summary);
                }));
        updateNotification("NEW | Berjalan", pending.size()
                + " akun dicentang. Ketuk Stop untuk menghentikan");
        newBot.start();
    }


    /** Jadwal selalu NEW: akun dicentang + setting NEW yang sama,
     *  dipindai dari folder tersimpan. Kosong = hasil tercatat,
     *  bukan terlihat seperti berhasil jalan. */
    private void startScheduledNew() {
        if (ShellState.running || ShellState.swapping) {
            ShellLog.log("JADWAL", "Mulai", "NEW terjadwal ditolak, bot lain jalan",
                    "GAGAL", "evt=jadwal-run-gate");
            return;
        }
        new Thread(() -> {
            ProfileStore store = new ProfileStore(this);
            String folder = store.savedFolderUri();
            java.util.List<ProfileStore.Account> selected = new java.util.ArrayList<>();
            if (folder != null && !folder.isEmpty()) {
                java.util.List<ProfileStore.Account> accounts =
                        store.scan(android.net.Uri.parse(folder));
                String checked = Prefs.of(this).getString("checked_order", "");
                boolean skipDone = Prefs.of(this).getBoolean("skip_done", true);
                java.util.Set<String> done = store.doneToday();
                if (checked != null) {
                    for (String name : checked.split("\n")) {
                        for (ProfileStore.Account account : accounts) {
                            if (account.name.equalsIgnoreCase(name)
                                    && !(skipDone && done.contains(account.name))
                                    && selected.stream().noneMatch(
                                            a -> a.name.equalsIgnoreCase(account.name))) {
                                selected.add(account);
                            }
                        }
                    }
                }
            }
            handler.post(() -> {
                if (selected.isEmpty()) {
                    String summary = "NEW terjadwal tidak jalan: tidak ada akun "
                            + "dicentang yang belum selesai hari ini.";
                    Prefs.saveLastResultNew(this, "Run terakhir: " + summary);
                    ShellLog.log("JADWAL", "Hasil", summary, "GAGAL",
                            "evt=jadwal-tanpa-akun");
                    notifyResult("NEW terjadwal", summary);
                    ShellState.notifyChanged();
                    return;
                }
                ShellState.pendingAccounts = selected;
                ShellState.pendingClaim7d =
                        Prefs.of(this).getBoolean("claim_7d", true);
                ShellState.pendingClaimGiftBox =
                        Prefs.of(this).getBoolean("claim_giftbox", true);
                ShellLog.log("JADWAL", "Mulai",
                        "NEW terjadwal: " + selected.size() + " akun", "JALAN",
                        "evt=jadwal-new-mulai");
                startNewBot();
            });
        }, "scheduled-new").start();
    }

    private void startRerollBot(boolean restoreMode) {
        if (!restoreMode) {
            String blocked = ShellState.recoveryBlockReason(this);
            if (blocked != null) {
                ShellLog.log("REROLL", "Mulai", blocked, "GAGAL", "evt=recovery-gate");
                notifyResult("REROLL ditolak", blocked);
                return;
            }
        }
        if (!ShellState.tryAcquireBot("REROLL")) {
            ShellLog.log("REROLL", "Mulai", "REROLL ditolak, bot lain jalan",
                    "GAGAL", "evt=run-gate terkunci");
            return;
        }
        rerollBot = new RerollBot(this, new RerollBot.Listener() {
            @Override
            public void onAttemptResult(String summary) {
                handler.post(() -> notifyResult("REROLL hasil percobaan", summary));
            }

            @Override
            public void onRunDone(String summary) {
                handler.post(() -> {
                    updateNotification("REROLL | Hasil", summary);
                    notifyResult("REROLL selesai", summary);
                });
            }
        }, restoreMode);
        updateNotification("REROLL | Berjalan",
                "Ketuk Stop untuk menghentikan. Sesudah pull, Stop mengarsip dulu.");
        rerollBot.start();
    }

    /** Notifikasi hasil terpisah dari notifikasi foreground Stop. */
    private void notifyResult(String title, String detail) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) {
            return;
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openIntent = PendingIntent.getActivity(this, 9, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        manager.notify(42, builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(detail)
                .setStyle(new Notification.BigTextStyle().bigText(detail))
                .setContentIntent(openIntent)
                .setAutoCancel(true)
                .build());
    }

    /**
     * Aktivitas uji tahap overlay: membuktikan Start/Stop, status mode,
     * dan anti-kedip di HP sebelum NEW penuh dipindah. Bukan bot game;
     * tidak menyentuh LINE Rangers sama sekali.
     */
    private void startTestRun(String mode) {
        if (ShellState.running || ShellState.swapping) {
            ShellLog.log(mode, "Mulai", "Uji overlay ditolak", "GAGAL",
                    "evt=run-gate terkunci");
            return;
        }
        if (!ShellState.tryAcquireBot(mode)) return;
        testCancelled = false;
        ShellState.overlay("REROLL".equals(mode) ? "start-reroll" : "start-new", "Uji overlay");
        ShellLog.log(mode, "Uji overlay", "Aktivitas uji dimulai", "OK",
                "evt=overlay-uji-mulai");
        updateNotification(mode + " | Uji overlay", "Ketuk Stop untuk menghentikan");
        final String[] stages = {"Login", "Popup", "Lobby", "7D", "Gift Box"};
        testThread = new Thread(() -> {
            int index = 0;
            while (!testCancelled && !Thread.currentThread().isInterrupted()) {
                String stage = stages[index % stages.length];
                ShellState.overlay("stage", stage + "\tUji overlay, bukan bot game");
                index++;
                try {
                    Thread.sleep(2500L);
                } catch (InterruptedException error) {
                    break;
                }
            }
        }, "overlay-test-run");
        testThread.start();
    }

    private void stopActivity(String detail, String source) {
        ShellState.stopRequested = true;
        // Jangan interrupt thread bot: Future root yang terinterupsi
        // menghancurkan sesi su di tengah langkah swap/claim.
        // Bot mengecek flag Stop di tiap tidur/poll.
        // REROLL tidak diinterupsi paksa: engine mengubah Stop
        // sesudah pull menjadi arsip needs-review dulu (anti-loss).
        boolean rerollRunning = rerollBot != null && ShellState.running
                && "REROLL".equals(ShellState.mode);
        if (ShellState.swapping) {
            ShellLog.log("SWAP", "Stop",
                    "Stop dicatat, berlaku sesudah swap selesai", "TUNGGU",
                    "evt=swap-stop-ditahan profil-bisa-setengah");
            updateNotification("SWAP | Stop ditahan",
                    "Stop dicatat; berlaku sesudah swap selesai.");
            return;
        }
        boolean wasRunning = ShellState.running;
        if (!wasRunning && testThread == null) {
            // Tidak ada yang jalan: jangan timpa hasil/alasan gagal terakhir.
            updateNotification("Siap", "Tidak ada bot berjalan.");
            return;
        }
        if (rerollRunning) {
            ShellLog.log("REROLL", "Stop",
                    "Stop diterima, arsip dulu bila sudah pull", "TUNGGU",
                    "evt=reroll-stop sumber=" + source);
            updateNotification("REROLL | Berhenti",
                    "Stop diterima. Bila sudah pull, akun diarsip dulu.");
            return;
        }
        testCancelled = true;
        if (testThread != null) {
            testThread.interrupt();
            testThread = null;
        }
        if (newBot == null && rerollBot == null) {
            ShellState.releaseBot();
        }
        ShellState.lastResult = wasRunning
                ? "Run terakhir: " + ShellState.mode + " dihentikan James."
                : ShellState.lastResult;
        ShellState.overlay("stop", detail);
        ShellLog.log(ShellState.mode, "Stop", "Aktivitas dihentikan", "OK",
                "evt=bot-stop sumber=" + source);
        updateNotification(ShellState.mode + " | Berhenti", detail);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int fill, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private void ensureOverlayView() {
        if (overlayView != null) {
            return;
        }
        overlayView = new LinearLayout(this) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                // Pemilih terbuka (jendela fokus): Back = tutup pemilih.
                if (event.getKeyCode() == KeyEvent.KEYCODE_BACK && pickerOpen) {
                    if (event.getAction() == KeyEvent.ACTION_UP) togglePicker();
                    return true;
                }
                return super.dispatchKeyEvent(event);
            }
        };
        overlayView.setOrientation(LinearLayout.VERTICAL);

        // --- PIL: satu baris kecil, default. Ketuk = buka panel,
        // seret = pindah (menempel ke tepi kiri/kanan). ---
        pillView = new LinearLayout(this);
        pillView.setOrientation(LinearLayout.HORIZONTAL);
        pillView.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable pillBg = rounded(SURFACE, 18);
        pillBg.setStroke(dp(1), Color.argb(0x55, 0x94, 0xA3, 0xB8));
        pillView.setBackground(pillBg);
        pillView.setPadding(dp(10), dp(4), dp(4), dp(4));
        pillView.setMinimumHeight(dp(36));
        pillView.setContentDescription("Overlay FinalsLR. Ketuk untuk buka panel");
        pillDot = new TextView(this);
        pillDot.setText("\u25CF");
        pillDot.setTextSize(10);
        pillDot.setTextColor(MUTED);
        pillView.addView(pillDot);
        pillText = new TextView(this);
        pillText.setTextColor(TEXT);
        pillText.setTextSize(12);
        pillText.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        pillText.setSingleLine(true);
        pillText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pillText.setMaxWidth(dp(180));
        LinearLayout.LayoutParams pillTextParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pillTextParams.leftMargin = dp(6);
        pillTextParams.rightMargin = dp(6);
        pillView.addView(pillText, pillTextParams);
        pillStop = swButton("\u25A0", DANGER, Color.WHITE, 12);
        pillStop.setContentDescription("Stop bot");
        pillStop.setOnClickListener(view -> stopActivity("Dihentikan James", "overlay"));
        pillView.addView(pillStop, new LinearLayout.LayoutParams(dp(28), dp(28)));
        overlayView.addView(pillView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // --- PANEL: judul + tutup, detail, Stop (saat jalan),
        // pengganti akun (saat diam), pemilih akun. ---
        panelView = new LinearLayout(this);
        panelView.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBg = rounded(SURFACE, 12);
        panelBg.setStroke(dp(1), Color.argb(0x55, 0x94, 0xA3, 0xB8));
        panelView.setBackground(panelBg);
        panelView.setPadding(dp(8), dp(6), dp(8), dp(8));
        overlayView.addView(panelView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        panelView.addView(topRow);

        titleView = new TextView(this);
        titleView.setTextColor(TEXT);
        titleView.setTextSize(12);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setContentDescription("Seret untuk pindah, ketuk untuk kecilkan");
        topRow.addView(titleView, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        hideButton = swButton("\u2715", SURFACE_ALT, MUTED, 12);
        hideButton.setContentDescription("Kecilkan overlay jadi pil");
        hideButton.setOnClickListener(view -> {
            compact = true;
            applyCompact();
        });
        LinearLayout.LayoutParams hideParams = new LinearLayout.LayoutParams(dp(28), dp(28));
        hideParams.leftMargin = dp(6);
        topRow.addView(hideButton, hideParams);

        detailView = new TextView(this);
        detailView.setTextColor(MUTED);
        detailView.setTextSize(12);
        detailView.setMaxLines(2);
        detailView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(2);
        panelView.addView(detailView, detailParams);

        accountButton = null;
        stopButton = swButton("Stop bot", DANGER, Color.WHITE, 13);
        stopButton.setContentDescription("Stop bot");
        stopButton.setOnClickListener(view -> stopActivity("Dihentikan James", "overlay"));
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        stopParams.topMargin = dp(6);
        panelView.addView(stopButton, stopParams);

        LinearLayout row = new LinearLayout(this);
        bottomRow = row;
        row.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(6);
        panelView.addView(row, rowParams);
        buildSwitcher(bottomRow);

        buildPickerView();

        overlayParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        overlayParams.gravity = Gravity.TOP | Gravity.START;
        overlayParams.x = dp(8);
        overlayParams.y = dp(8);

        applyCompact();
        attachDrag(pillView, () -> {
            compact = false;
            swFolder = null; // panel dibuka: daftar akun dipindai ulang
            applyCompact();
            renderSwitcher();
        });
        attachDrag(titleView, () -> {
            compact = true;
            applyCompact();
        });
    }

    /** Seret = pindah, lalu menempel ke tepi kiri/kanan terdekat
     *  supaya tidak menutup tengah layar game. Gerak kecil = ketuk. */
    private void attachDrag(View handle, Runnable onTap) {
        final int[] drag = new int[5];
        handle.setOnTouchListener((view, event) -> {
            int screenW = getResources().getDisplayMetrics().widthPixels;
            int screenH = getResources().getDisplayMetrics().heightPixels;
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    drag[0] = overlayParams.x;
                    drag[1] = overlayParams.y;
                    drag[2] = (int) event.getRawX();
                    drag[3] = (int) event.getRawY();
                    drag[4] = 0;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (Math.abs((int) event.getRawX() - drag[2]) >= dp(8)
                            || Math.abs((int) event.getRawY() - drag[3]) >= dp(8)) {
                        drag[4] = 1;
                    }
                    if (drag[4] == 0) return true;
                    int maxX = Math.max(0, screenW - overlayView.getWidth());
                    int maxY = Math.max(0, screenH - overlayView.getHeight());
                    overlayParams.x = Math.max(0, Math.min(maxX,
                            drag[0] + (int) event.getRawX() - drag[2]));
                    overlayParams.y = Math.max(0, Math.min(maxY,
                            drag[1] + (int) event.getRawY() - drag[3]));
                    if (overlayAttached) {
                        windowManager.updateViewLayout(overlayView, overlayParams);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (drag[4] == 0) {
                        onTap.run();
                    } else {
                        snapToEdge();
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    private void snapToEdge() {
        if (overlayParams == null || overlayView == null) return;
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int width = overlayView.getWidth();
        boolean right = overlayParams.x + width / 2 > screenW / 2;
        snappedRight = right;
        overlayParams.x = right ? Math.max(0, screenW - width - dp(8)) : dp(8);
        if (overlayAttached) {
            windowManager.updateViewLayout(overlayView, overlayParams);
        }
    }

    private void applyCompact() {
        if (overlayView == null || pillView == null) return;
        if (compact && pickerOpen && pickerView != null && overlayParams != null) {
            togglePicker(); // tutup pemilih + kembalikan flag fokus
        }
        pillView.setVisibility(compact ? View.VISIBLE : View.GONE);
        panelView.setVisibility(compact ? View.GONE : View.VISIBLE);
        if (overlayParams != null) {
            overlayParams.width = compact
                    ? WindowManager.LayoutParams.WRAP_CONTENT
                    : dp(pickerOpen ? WIDTH_PICKER_DP : WIDTH_PANEL_DP);
            if (overlayAttached) {
                windowManager.updateViewLayout(overlayView, overlayParams);
                // Lebar berubah: tetap menempel tepi kanan / tidak keluar layar.
                overlayView.post(this::keepOnScreen);
            }
        }
    }

    private void keepOnScreen() {
        if (overlayParams == null || overlayView == null || !overlayAttached) return;
        if (snappedRight) {
            snapToEdge();
            return;
        }
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int maxX = Math.max(0, screenW - overlayView.getWidth());
        if (overlayParams.x > maxX) {
            overlayParams.x = maxX;
            windowManager.updateViewLayout(overlayView, overlayParams);
        }
    }

    /** Core memakai fase "Berhenti" juga untuk run yang SELESAI
     *  (ringkasan sukses). Stop James tetap "Berhenti". */
    private static String displayTitle(String title, String detail) {
        if (title.endsWith("| Berhenti") && !detail.isEmpty()
                && !detail.startsWith("Dihentikan")) {
            return title.substring(0, title.length() - "Berhenti".length()) + "Selesai";
        }
        return title;
    }

    /** Isi pil: tahap + akun saat jalan, status saat diam. */
    private void renderPill(String title, String detail, boolean running) {
        if (pillText == null) return;
        title = displayTitle(title, detail);
        String stage = title.contains("| ") ? title.substring(title.indexOf("| ") + 2) : title;
        String account = detail.contains(" | ") ? detail.substring(0, detail.indexOf(" | ")) : detail;
        String text;
        int dot;
        if (running) {
            text = stage + (account.isEmpty() ? "" : " \u00B7 " + account);
            dot = ACCENT;
        } else if (title.endsWith("Gagal")) {
            text = "Gagal \u00B7 ketuk untuk detail";
            dot = BAD;
        } else if (title.endsWith("Berhenti")) {
            text = "Berhenti";
            dot = WARN;
        } else if (title.endsWith("Selesai")) {
            text = "Selesai \u00B7 ketuk untuk hasil";
            dot = GOOD;
        } else {
            text = swSelectedName.isEmpty() ? "FinalsLR" : swSelectedName;
            dot = MUTED;
        }
        if (!text.equals(pillText.getText().toString())) pillText.setText(text);
        pillDot.setTextColor(dot);
        pillStop.setVisibility(running ? View.VISIBLE : View.GONE);
    }

    private void render() {
        if (!Settings.canDrawOverlays(this)) {
            detachOverlay();
            return;
        }
        String[] render = ShellState.overlayRenderConsume();
        boolean visible = "1".equals(render[0]);
        boolean changed = "1".equals(render[4]);
        if (!visible) {
            detachOverlay();
            return;
        }
        ensureOverlayView();
        if (!overlayAttached) {
            try {
                windowManager.addView(overlayView, overlayParams);
                overlayAttached = true;
                changed = true;
            } catch (Exception error) {
                ShellLog.log("OVERLAY", "Tampilan", "Overlay gagal tampil", "GAGAL",
                        "evt=overlay-gagal izin-belum-ada");
                return;
            }
        }
        // Switcher dirender tiap kali, bukan hanya saat core berubah:
        // akhir NEW mengubah core SEBELUM releaseBot, sehingga dulu
        // switcher tersembunyi permanen (audit 2026-12-20).
        renderSwitcher();
        boolean running = ShellState.running || ShellState.swapping;
        // Bot mulai: otomatis jadi pil supaya tidak menutupi template.
        if (running && !wasRunning && !compact) {
            compact = true;
            applyCompact();
        }
        wasRunning = running;
        renderPill(render[1], render[2], running);
        stopButton.setVisibility(running ? View.VISIBLE : View.GONE);
        if (!changed) {
            return; // Anti-kedip: state sama, view tidak disentuh.
        }
        titleView.setText(displayTitle(render[1], render[2]));
        detailView.setText(render[2]);
        boolean stopEnabled = "1".equals(render[3]);
        if (stopButton.isEnabled() != stopEnabled) {
            stopButton.setEnabled(stopEnabled);
        }
        stopButton.setAlpha(stopEnabled ? 1f : 0.45f);
        String stopLabel = ShellState.swapping ? "Swap berjalan" : "Stop bot";
        if (!stopLabel.equals(stopButton.getText().toString())) {
            stopButton.setText(stopLabel);
        }
    }

    // --- Pemilih akun overlay (seperti overlay lama, ditingkatkan) ---

    private void buildPickerView() {
        pickerView = new LinearLayout(this);
        pickerView.setOrientation(LinearLayout.VERTICAL);
        pickerView.setVisibility(View.GONE);
        LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        pickerParams.topMargin = dp(6);
        panelView.addView(pickerView, pickerParams);

        LinearLayout pickerHead = new LinearLayout(this);
        pickerHead.setOrientation(LinearLayout.HORIZONTAL);
        pickerHead.setGravity(Gravity.CENTER_VERTICAL);
        pickerStatus = new TextView(this);
        pickerStatus.setTextColor(MUTED);
        pickerStatus.setTextSize(11);
        pickerHead.addView(pickerStatus, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button pickerClose = swButton("Tutup", SURFACE_ALT, MUTED, 12);
        pickerClose.setContentDescription("Tutup daftar akun");
        pickerClose.setOnClickListener(v -> {
            if (pickerOpen) togglePicker();
        });
        LinearLayout.LayoutParams closeParams = new LinearLayout.LayoutParams(dp(56), dp(28));
        closeParams.leftMargin = dp(6);
        pickerHead.addView(pickerClose, closeParams);
        pickerView.addView(pickerHead);

        pickerSearch = new EditText(this);
        pickerSearch.setHint("Cari nama file akun");
        pickerSearch.setHintTextColor(MUTED);
        pickerSearch.setTextColor(TEXT);
        pickerSearch.setTextSize(13);
        pickerSearch.setSingleLine(true);
        pickerSearch.setBackground(rounded(SURFACE_ALT, 8));
        pickerSearch.setPadding(dp(10), 0, dp(10), 0);
        pickerSearch.setMinHeight(dp(36));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        searchParams.topMargin = dp(4);
        pickerView.addView(pickerSearch, searchParams);
        pickerSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                rebuildPickerList();
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });

        ScrollView scroll = new ScrollView(this);
        pickerScroll = scroll;
        pickerList = new LinearLayout(this);
        pickerList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(pickerList);
        // Landscape 1080 px: daftar dibatasi ~170 dp supaya panel muat.
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(170));
        scrollParams.topMargin = dp(4);
        pickerView.addView(scroll, scrollParams);

        pickerConfirm = new LinearLayout(this);
        pickerConfirm.setOrientation(LinearLayout.VERTICAL);
        pickerConfirm.setVisibility(View.GONE);
        pickerConfirmText = new TextView(this);
        pickerConfirmText.setTextColor(TEXT);
        pickerConfirmText.setTextSize(12);
        pickerConfirm.addView(pickerConfirmText);
        Button runNewButton = swButton("\u25B6 Jalankan NEW", ACCENT, ON_ACCENT, 13);
        runNewButton.setContentDescription("Ganti ke akun ini lalu jalankan NEW");
        runNewButton.setOnClickListener(view -> confirmPickerRunNew());
        LinearLayout.LayoutParams runParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(36));
        runParams.topMargin = dp(6);
        pickerConfirm.addView(runNewButton, runParams);
        LinearLayout confirmRow = new LinearLayout(this);
        confirmRow.setOrientation(LinearLayout.HORIZONTAL);
        Button loginButton = swButton("Pakai & masuk", SURFACE_ALT, TEXT, 13);
        loginButton.setOnClickListener(view -> confirmPickerLogin());
        confirmRow.addView(loginButton,
                new LinearLayout.LayoutParams(0, dp(36), 1.4f));
        Button cancelButton = swButton("Batal", SURFACE_ALT, MUTED, 13);
        cancelButton.setOnClickListener(view -> {
            pickerSelected = null;
            pickerConfirm.setVisibility(View.GONE);
            setPickerListVisible(true);
        });
        LinearLayout.LayoutParams cancelParams =
                new LinearLayout.LayoutParams(0, dp(36), 1f);
        cancelParams.leftMargin = dp(6);
        confirmRow.addView(cancelButton, cancelParams);
        LinearLayout.LayoutParams confirmRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        confirmRowParams.topMargin = dp(6);
        pickerConfirm.addView(confirmRow, confirmRowParams);
        LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        confirmParams.topMargin = dp(6);
        pickerView.addView(pickerConfirm, confirmParams);
    }

    /** Konfirmasi tampil = daftar + cari disembunyikan, panel tetap
     *  muat di tinggi landscape. */
    private void setPickerListVisible(boolean visible) {
        int state = visible ? View.VISIBLE : View.GONE;
        if (pickerScroll != null) pickerScroll.setVisibility(state);
        if (pickerSearch != null) pickerSearch.setVisibility(state);
    }

    private void togglePicker() {
        ensureOverlayView();
        pickerOpen = !pickerOpen;
        pickerSelected = null;
        if (pickerConfirm != null) {
            pickerConfirm.setVisibility(View.GONE);
        }
        setPickerListVisible(true);
        pickerView.setVisibility(pickerOpen ? View.VISIBLE : View.GONE);
        // Pemilih terbuka: ‹ nama › disembunyikan (daftar sudah memuat semua).
        if (switcherBox != null && !(ShellState.running || ShellState.swapping)) {
            switcherBox.setVisibility(pickerOpen ? View.GONE : View.VISIBLE);
        }
        overlayParams.width = compact ? WindowManager.LayoutParams.WRAP_CONTENT
                : dp(pickerOpen ? WIDTH_PICKER_DP : WIDTH_PANEL_DP);
        // Pencarian butuh fokus keyboard hanya saat pemilih buka.
        overlayParams.flags = pickerOpen
                ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (overlayAttached) {
            windowManager.updateViewLayout(overlayView, overlayParams);
            overlayView.post(this::keepOnScreen);
        }
        if (pickerOpen) {
            if (pickerSearch != null && pickerSearch.length() > 0) {
                pickerSearch.setText(""); // pencarian lama tidak ikut terbawa
            }
            loadPickerAccounts();
        }
    }

    private Button swButton(String label, int fill, int color, int sp) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(sp);
        b.setTextColor(color);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setBackground(rounded(fill, 8));
        b.setAllCaps(false);
        b.setPadding(dp(2), 0, dp(2), 0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setStateListAnimator(null);
        return b;
    }

    private void buildSwitcher(LinearLayout parent) {
        switcherBox = new LinearLayout(this);
        switcherBox.setOrientation(LinearLayout.VERTICAL);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        swPrev = swButton("\u2039", SURFACE_ALT, TEXT, 18);
        swPrev.setContentDescription("Akun sebelumnya");
        swPrev.setOnClickListener(v -> swStep(-1));
        row.addView(swPrev, new LinearLayout.LayoutParams(dp(36), dp(40)));
        LinearLayout center = new LinearLayout(this);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER);
        center.setClickable(true);
        center.setContentDescription("Buka daftar akun");
        center.setOnClickListener(v -> togglePicker());
        swName = new TextView(this);
        swName.setTextColor(TEXT);
        swName.setTextSize(13);
        swName.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        swName.setSingleLine(true);
        swName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        swName.setGravity(Gravity.CENTER);
        center.addView(swName);
        swStatus = new TextView(this);
        swStatus.setTextColor(MUTED);
        swStatus.setTextSize(11);
        swStatus.setSingleLine(true);
        swStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        swStatus.setGravity(Gravity.CENTER);
        center.addView(swStatus);
        swCount = new TextView(this);
        swCount.setTextColor(MUTED);
        swCount.setTextSize(10);
        swCount.setGravity(Gravity.CENTER);
        center.addView(swCount);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cp.leftMargin = dp(6);
        cp.rightMargin = dp(6);
        row.addView(center, cp);
        swNext = swButton("\u203A", SURFACE_ALT, TEXT, 18);
        swNext.setContentDescription("Akun berikutnya");
        swNext.setOnClickListener(v -> swStep(1));
        row.addView(swNext, new LinearLayout.LayoutParams(dp(36), dp(40)));
        switcherBox.addView(row);

        LinearLayout actions = new LinearLayout(this);
        swActions = actions;
        actions.setOrientation(LinearLayout.HORIZONTAL);
        swManual = swButton("Pakai & masuk", SURFACE_ALT, TEXT, 12);
        swManual.setOnClickListener(v -> swAct(false));
        actions.addView(swManual, new LinearLayout.LayoutParams(0, dp(34), 1f));
        swRun = swButton("\u25B6 Jalankan", ACCENT, ON_ACCENT, 12);
        swRun.setOnClickListener(v -> swAct(true));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(0, dp(34), 1f);
        rp.leftMargin = dp(6);
        actions.addView(swRun, rp);
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        ap.topMargin = dp(6);
        switcherBox.addView(actions, ap);
        parent.addView(switcherBox);
    }

    /** Akun sisa hari ini (belum selesai), urutan folder. */
    private java.util.List<ProfileStore.Account> swRemaining() {
        // Semua akun bisa dipilih (permintaan James 2026-12-20), bukan
        // hanya sisa; status Selesai tetap ditampilkan.
        return new java.util.ArrayList<>(swAccounts);
    }

    private void swStep(int delta) {
        java.util.List<ProfileStore.Account> list = swRemaining();
        if (list.isEmpty()) return;
        int i = swIndexOf(list);
        i = ((i < 0 ? 0 : i + delta) % list.size() + list.size()) % list.size();
        swSelectedName = list.get(i).name;
        swArmed = null;
        swResetLabels();
        renderSwitcher();
    }

    private int swIndexOf(java.util.List<ProfileStore.Account> list) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).name.equals(swSelectedName)) return i;
        }
        return -1;
    }

    private void swAct(boolean runBot) {
        java.util.List<ProfileStore.Account> list = swRemaining();
        int i = swIndexOf(list);
        if (i < 0) return;
        ProfileStore.Account acc = list.get(i);
        // Akun yang sudah selesai hari ini / sedang aktif: swap bisa
        // mematikan sesi game yang sedang dipakai. Minta ketuk kedua.
        ProfileStore store = new ProfileStore(this);
        boolean risky = store.doneToday().contains(acc.name)
                || acc.name.equals(store.activeAccount());
        String key = (runBot ? "run:" : "use:") + acc.name;
        if (risky && !key.equals(swArmed)) {
            swArmed = key;
            swResetLabels();
            (runBot ? swRun : swManual).setText("Ketuk lagi");
            handler.postDelayed(() -> {
                if (key.equals(swArmed)) {
                    swArmed = null;
                    swResetLabels();
                }
            }, 3000);
            return;
        }
        swArmed = null;
        swResetLabels();
        pickerSelected = acc;
        if (runBot) confirmPickerRunNew(); else confirmPickerLogin();
    }

    private void swResetLabels() {
        if (swRun != null) swRun.setText("\u25B6 Jalankan");
        if (swManual != null) swManual.setText("Pakai & masuk");
    }

    /** Pesan penolakan harus terlihat: daftar tertutup = tulis di
     *  panel (dibuka), bukan di status pemilih yang tersembunyi. */
    private void overlayNotice(String message) {
        if (pickerOpen && pickerStatus != null) {
            pickerStatus.setText(message);
            return;
        }
        if (detailView != null) {
            detailView.setText(message);
            if (compact) {
                compact = false;
                applyCompact();
            }
        }
    }

    private void renderSwitcher() {
        if (switcherBox == null) return;
        String folderNow = new ProfileStore(this).savedFolderUri();
        boolean folderChanged = !java.util.Objects.equals(folderNow, swFolder);
        if ((swAccounts.isEmpty() || folderChanged) && !swLoading) {
            swLoading = true;
            new Thread(() -> {
                ProfileStore store = new ProfileStore(this);
                String folder = store.savedFolderUri();
                java.util.List<ProfileStore.Account> found = new java.util.ArrayList<>();
                if (folder != null && !folder.isEmpty()) {
                    found = store.scan(android.net.Uri.parse(folder));
                }
                java.util.List<ProfileStore.Account> result = found;
                handler.post(() -> {
                    swAccounts = result;
                    swFolder = folder;
                    renderSwitcher();
                    // Gagal/kosong boleh dicoba lagi pada render berikutnya.
                    handler.postDelayed(() -> swLoading = false, 5000);
                });
            }, "overlay-switcher-scan").start();
        }
        boolean locked = ShellState.running || ShellState.swapping;
        // Saat bot jalan: panah dan tombol pilih disembunyikan.
        switcherBox.setVisibility(locked || pickerOpen ? View.GONE : View.VISIBLE);
        if (locked) return;
        java.util.List<ProfileStore.Account> list = swRemaining();
        if (list.isEmpty()) {
            swName.setText("Belum ada akun");
            swStatus.setText("Pilih folder di aplikasi");
            swCount.setText("");
            swRun.setEnabled(false);
            swManual.setEnabled(false);
            swRun.setAlpha(0.5f);
            swManual.setAlpha(0.5f);
            return;
        }
        int i = swIndexOf(list);
        if (i < 0) {
            i = 0;
            swSelectedName = list.get(0).name;
        }
        ProfileStore.Account acc = list.get(i);
        AccountDatabaseStore.Row row = AccountDatabaseStore.rows(this).get(acc.name);
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(new java.util.Date());
        java.util.Set<String> doneSet = new ProfileStore(this).doneToday();
        int remaining = 0;
        for (ProfileStore.Account a : list) {
            if (!doneSet.contains(a.name)) remaining++;
        }
        String status = "Belum";
        int color = MUTED;
        if (doneSet.contains(acc.name)) {
            status = "Selesai hari ini";
            color = Color.rgb(0x86, 0xEF, 0xAC);
        } else if (row != null && row.lastLogin.startsWith(today)) {
            String st = row.status.toLowerCase(java.util.Locale.US);
            if (st.startsWith("gagal") || st.startsWith("dihentikan")) {
                status = "Gagal \u00B7 " + FailReason.fromStatus(row.status).shortLabel;
                color = Color.rgb(0xFC, 0xA5, 0xA5);
            } else if (st.contains("login manual")) {
                status = "Dipakai manual";
                color = Color.rgb(0x93, 0xC5, 0xFD);
            } else if (st.contains("manual")) {
                status = "Klaim manual";
                color = Color.rgb(0xFC, 0xD3, 0x4D);
            }
        }
        swName.setText(acc.name);
        swStatus.setText(status);
        swStatus.setTextColor(color);
        swCount.setText((i + 1) + "/" + list.size() + " \u00B7 " + remaining + " sisa \u25BE");
        swRun.setEnabled(true);
        swManual.setEnabled(true);
        swRun.setAlpha(1f);
        swManual.setAlpha(1f);
        boolean multi = list.size() > 1;
        swPrev.setEnabled(multi);
        swNext.setEnabled(multi);
        swPrev.setAlpha(multi ? 1f : 0.4f);
        swNext.setAlpha(multi ? 1f : 0.4f);
    }

    private void loadPickerAccounts() {
        if (pickerLoading) {
            return;
        }
        pickerLoading = true;
        pickerStatus.setText("Memuat daftar akun dari folder profil...");
        new Thread(() -> {
            ProfileStore store = new ProfileStore(this);
            String folder = store.savedFolderUri();
            java.util.List<ProfileStore.Account> found =
                    new java.util.ArrayList<>();
            if (folder != null && !folder.isEmpty()) {
                found = store.scan(android.net.Uri.parse(folder));
            }
            java.util.List<ProfileStore.Account> result = found;
            handler.post(() -> {
                pickerLoading = false;
                pickerAccounts = result;
                swAccounts = new java.util.ArrayList<>(result);
                rebuildPickerList();
            });
        }, "overlay-account-scan").start();
    }

    private void rebuildPickerList() {
        if (pickerList == null) {
            return;
        }
        pickerList.removeAllViews();
        boolean locked = ShellState.running || ShellState.swapping;
        String active = new ProfileStore(this).activeAccount();
        if (active == null || active.isEmpty()) {
            active = ShellState.activeAccount;
        }
        String checkedRaw = Prefs.of(this).getString("checked_order", "");
        java.util.List<String> checked = new java.util.ArrayList<>();
        if (checkedRaw != null) {
            for (String name : checkedRaw.split("\n")) {
                if (!name.isEmpty()) checked.add(name);
            }
        }
        java.util.Set<String> done = new ProfileStore(this).doneToday();
        java.util.Map<String, AccountDatabaseStore.Row> database =
                AccountDatabaseStore.rows(this);
        String query = pickerSearch == null ? ""
                : pickerSearch.getText().toString().trim().toLowerCase();
        int shown = 0;
        for (ProfileStore.Account account : pickerAccounts) {
            if (!query.isEmpty()
                    && !account.name.toLowerCase().contains(query)) {
                continue;
            }
            shown++;
            AccountDatabaseStore.Row row = database.get(account.name);
            boolean isActive = account.name.equals(active);
            int order = checked.indexOf(account.name);
            StringBuilder label = new StringBuilder();
            label.append(account.name);
            if (isActive) label.append("  \u2022 aktif");
            if (order >= 0) label.append("  #").append(order + 1);
            label.append("\n");
            label.append(done.contains(account.name) ? "Selesai hari ini"
                    : row == null ? "Belum login" : row.status);
            Button item = new Button(this);
            item.setText(label.toString());
            item.setTextSize(12);
            item.setTextColor(TEXT);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setAllCaps(false);
            item.setBackground(rounded(isActive
                    ? Color.rgb(0x14, 0x3D, 0x2B)
                    : SURFACE_ALT, 8));
            item.setPadding(dp(10), dp(4), dp(10), dp(4));
            item.setMinHeight(dp(44));
            item.setMinimumHeight(dp(44));
            item.setMaxLines(2);
            item.setStateListAnimator(null);
            item.setEnabled(!locked);
            item.setAlpha(item.isEnabled() ? 1f : 0.55f);
            item.setContentDescription("Login akun " + account.name);
            ProfileStore.Account chosen = account;
            item.setOnClickListener(view -> {
                pickerSelected = chosen;
                pickerConfirmText.setText(chosen.name
                        + "\nJalankan NEW: login harian otomatis."
                        + "\nPakai & masuk: bot antar sampai lobby, lalu kamu main.");
                pickerConfirm.setVisibility(View.VISIBLE);
                setPickerListVisible(false);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(4);
            pickerList.addView(item, params);
        }
        if (pickerAccounts.isEmpty()) {
            pickerStatus.setText("Folder profil belum dipilih atau kosong. "
                    + "Pilih folder di tab Akun dulu.");
        } else if (locked) {
            pickerStatus.setText(ShellState.swapping
                    ? "Swap berjalan, pilihan akun dikunci."
                    : "Bot " + ShellState.mode
                    + " jalan, pilihan akun dikunci. Stop dulu.");
        } else {
            pickerStatus.setText((query.isEmpty() ? pickerAccounts.size() + " akun"
                    : shown + " dari " + pickerAccounts.size() + " akun")
                    + " \u00B7 ketuk untuk pilih"
                    + (shown == 0 ? " \u00B7 tidak ada hasil" : ""));
        }
    }

    /** Satu akun pilihan overlay dijalankan NEW. NewBot sendiri
     *  yang stop game, backup, swap + cek hash, lalu login harian,
     *  sama persis seperti batch biasa. Checklist tidak diubah. */
    private void confirmPickerRunNew() {
        ProfileStore.Account account = pickerSelected;
        if (account == null) {
            return;
        }
        if (ShellState.running || ShellState.swapping) {
            overlayNotice("Bot/swap sedang jalan. Stop dulu, "
                    + "lalu pilih akun lagi.");
            rebuildPickerList();
            return;
        }
        String gate = ShellState.recoveryBlockReason(this);
        if (gate != null) {
            overlayNotice(gate); // sama seperti Pakai & masuk: tolak sebelum tutup
            return;
        }
        pickerSelected = null;
        pickerConfirm.setVisibility(View.GONE);
        if (pickerOpen) {
            togglePicker();
        }
        ShellLog.log("OVERLAY", "Pilih akun",
                "Jalankan NEW satu akun dari overlay: " + account.name, "JALAN",
                "evt=overlay-run-new akun=" + account.name);
        java.util.List<ProfileStore.Account> one = new java.util.ArrayList<>();
        one.add(account);
        ShellState.pendingAccounts = one;
        ShellState.pendingClaim7d = Prefs.of(this).getBoolean("claim_7d", true);
        ShellState.pendingClaimGiftBox = Prefs.of(this).getBoolean("claim_giftbox", true);
        startNewBot();
        ShellState.notifyChanged();
        handler.post(this::render);
    }

    private void confirmPickerLogin() {
        ProfileStore.Account account = pickerSelected;
        if (account == null) {
            return;
        }
        if (ShellState.running || ShellState.swapping) {
            overlayNotice("Bot/swap sedang jalan. Stop dulu, "
                    + "lalu pilih akun lagi.");
            rebuildPickerList();
            return;
        }
        String blocked = ShellState.recoveryBlockReason(this);
        if (blocked != null) {
            overlayNotice(blocked);
            return;
        }
        pickerSelected = null;
        pickerConfirm.setVisibility(View.GONE);
        if (pickerOpen) {
            togglePicker();
        }
        detailView.setText("Pakai " + account.name + "...");
        ShellLog.log("OVERLAY", "Pilih akun",
                "Pakai akun (swap + login sampai lobby): " + account.name, "JALAN",
                "evt=overlay-pakai-akun akun=" + account.name);
        // Swap + buka game + login otomatis sampai Lobby memakai jalur
        // NEW yang sudah teruji (backup, hash, Stop aktif), lalu berhenti.
        java.util.List<ProfileStore.Account> one = new java.util.ArrayList<>();
        one.add(account);
        ShellState.pendingAccounts = one;
        ShellState.pendingClaim7d = false;
        ShellState.pendingClaimGiftBox = false;
        ShellState.pendingLoginOnly = true;
        startNewBot();
        ShellState.notifyChanged();
        handler.post(this::render);
    }

    /** Jalur lama: swap + buka game tanpa login otomatis (cadangan). */
    @SuppressWarnings("unused")
    private void swapAndLaunchOnly(ProfileStore.Account account) {
        new ProfileStore(this).swapTo(account, (ok, message) -> handler.post(() -> {
            detailView.setText(message);
            updateNotification(ok ? "Akun aktif" : "Swap gagal", message);
            if (ok) {
                AccountDatabaseStore.update(this, account.name,
                        "Login manual overlay", "");
                Intent launch = getPackageManager()
                        .getLaunchIntentForPackage("com.linecorp.LGRGS");
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                } else {
                    detailView.setText(message
                            + " Game tidak ditemukan, buka manual.");
                }
            }
            ShellState.notifyChanged();
            handler.post(this::render);
        }));
    }

    private void detachOverlay() {
        // Terms hold / sembunyi: pemilih ikut tutup, tidak
        // menutupi Terms dan tidak menyimpan pilihan setengah.
        pickerOpen = false;
        pickerSelected = null;
        if (pickerView != null) {
            pickerView.setVisibility(View.GONE);
        }
        if (overlayAttached && overlayView != null) {
            try {
                windowManager.removeView(overlayView);
            } catch (Exception ignored) {
            }
            overlayAttached = false;
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "FinalsLR Rust Shell", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Status bot dan tombol Stop");
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private PendingIntent serviceIntent(String action, int requestCode) {
        Intent intent = new Intent(this, OverlayService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotification(String title, String detail) {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent openIntent = PendingIntent.getActivity(this, 1, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(detail)
                .setContentIntent(openIntent)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_media_pause, "Stop",
                        serviceIntent(ACTION_STOP, 2)).build())
                .addAction(new Notification.Action.Builder(
                        android.R.drawable.ic_menu_view, "Overlay",
                        serviceIntent(ACTION_SHOW, 3)).build())
                .build();
    }

    private void updateNotification(String title, String detail) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.notify(NOTIFICATION_ID, buildNotification(title, detail));
        }
    }
}
