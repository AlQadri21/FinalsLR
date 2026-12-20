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
    private static final int WIDTH_COMPACT_DP = 210;
    private static final int WIDTH_FULL_DP = 260;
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
            return;
        }
        boolean loginOnly = ShellState.pendingLoginOnly;
        ShellState.pendingLoginOnly = false;
        if (!ShellState.tryAcquireBot("NEW")) {
            ShellLog.log("NEW", "Mulai", "NEW ditolak, bot lain jalan", "GAGAL",
                    "evt=run-gate terkunci");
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
            return;
        }
        boolean wasRunning = ShellState.running;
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
        overlayView = new LinearLayout(this);
        overlayView.setOrientation(LinearLayout.VERTICAL);
        overlayView.setBackground(rounded(SURFACE, 12));
        overlayView.setPadding(dp(8), dp(6), dp(8), dp(6));

        // Baris atas selalu tampil: judul (ketuk = kecil/besar,
        // seret = pindah) + Stop. Mode kecil menyembunyikan sisanya.
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        overlayView.addView(topRow);

        titleView = new TextView(this);
        titleView.setTextColor(TEXT);
        titleView.setTextSize(12);
        titleView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        titleView.setMaxLines(1);
        titleView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titleView.setContentDescription("Ketuk untuk perbesar atau perkecil overlay");
        topRow.addView(titleView, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        detailView = new TextView(this);
        detailView.setTextColor(MUTED);
        detailView.setTextSize(12);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(2);
        overlayView.addView(detailView, detailParams);

        LinearLayout row = new LinearLayout(this);
        bottomRow = row;
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = dp(6);
        overlayView.addView(row, rowParams);

        accountButton = null;
        stopButton = new Button(this);
        stopButton.setText("Stop");
        stopButton.setTextSize(12);
        stopButton.setTextColor(Color.WHITE);
        stopButton.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        stopButton.setBackground(rounded(DANGER, 8));
        stopButton.setAllCaps(false);
        stopButton.setContentDescription("Stop bot");
        stopButton.setFocusable(false);
        stopButton.setMinHeight(0);
        stopButton.setMinimumHeight(0);
        stopButton.setMinWidth(dp(52));
        stopButton.setMinimumWidth(dp(52));
        stopButton.setPadding(dp(8), 0, dp(8), 0);
        stopButton.setOnClickListener(view -> stopActivity("Dihentikan James", "overlay"));
        LinearLayout.LayoutParams stopParams =
                new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(32));
        stopParams.leftMargin = dp(6);
        topRow.addView(stopButton, stopParams);
        bottomRow.setOrientation(LinearLayout.VERTICAL);
        buildSwitcher(bottomRow);

        // Kecilkan = sembunyikan isi (panel jadi baris judul saja).
        hideButton = new Button(this);
        hideButton.setText("\u2212");
        hideButton.setTextSize(16);
        hideButton.setMinHeight(0);
        hideButton.setMinimumHeight(0);
        hideButton.setMinWidth(0);
        hideButton.setMinimumWidth(0);
        hideButton.setTextColor(MUTED);
        hideButton.setBackground(rounded(SURFACE_ALT, 16));
        hideButton.setAllCaps(false);
        hideButton.setPadding(0, 0, 0, 0);
        hideButton.setContentDescription("Kecilkan overlay");
        hideButton.setOnClickListener(view -> {
            compact = !compact;
            applyCompact();
        });
        LinearLayout.LayoutParams hideParams = new LinearLayout.LayoutParams(dp(32), dp(32));
        hideParams.leftMargin = dp(6);
        topRow.addView(hideButton, 1, hideParams);

        buildPickerView();

        applyCompact();

        overlayParams = new WindowManager.LayoutParams(
                dp(compact ? WIDTH_COMPACT_DP : WIDTH_FULL_DP),
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        overlayParams.gravity = Gravity.TOP | Gravity.START;
        overlayParams.x = dp(8);
        overlayParams.y = dp(8);

        // Seret kartu dari area judul supaya tidak menutupi tombol game.
        final int[] drag = new int[4];
        titleView.setOnTouchListener((view, event) -> {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    drag[0] = overlayParams.x;
                    drag[1] = overlayParams.y;
                    drag[2] = (int) event.getRawX();
                    drag[3] = (int) event.getRawY();
                    return true;
                case MotionEvent.ACTION_UP:
                    // Gerak kecil = ketuk: ganti mode kecil/besar.
                    if (Math.abs((int) event.getRawX() - drag[2]) < dp(8)
                            && Math.abs((int) event.getRawY() - drag[3]) < dp(8)) {
                        compact = !compact;
                        applyCompact();
                    }
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int maxX = Math.max(0, getResources().getDisplayMetrics().widthPixels
                            - overlayView.getWidth());
                    int maxY = Math.max(0, getResources().getDisplayMetrics().heightPixels
                            - overlayView.getHeight());
                    overlayParams.x = Math.max(0, Math.min(maxX,
                            drag[0] + (int) event.getRawX() - drag[2]));
                    overlayParams.y = Math.max(0, Math.min(maxY,
                            drag[1] + (int) event.getRawY() - drag[3]));
                    if (overlayAttached) {
                        windowManager.updateViewLayout(overlayView, overlayParams);
                    }
                    return true;
                default:
                    return false;
            }
        });
    }

    private void applyCompact() {
        if (overlayView == null) return;
        int state = compact ? android.view.View.GONE : android.view.View.VISIBLE;
        // Ringkas: sembunyikan detail + tombol aksi saja; baris ‹ nama ›
        // tetap tampil supaya ganti akun selalu bisa.
        detailView.setVisibility(state);
        if (swActions != null) swActions.setVisibility(state);
        if (swCount != null) swCount.setVisibility(state);
        if (hideButton != null) {
            hideButton.setText(compact ? "+" : "\u2212");
            hideButton.setContentDescription(compact ? "Besarkan overlay" : "Kecilkan overlay");
        }
        if (compact && pickerOpen && pickerView != null && overlayParams != null) {
            togglePicker(); // tutup pemilih + kembalikan flag fokus
        }
        if (overlayParams != null) {
            overlayParams.width = dp(compact ? WIDTH_COMPACT_DP : WIDTH_FULL_DP);
            if (overlayAttached) {
                windowManager.updateViewLayout(overlayView, overlayParams);
            }
        }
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
        if (!changed) {
            return; // Anti-kedip: state sama, view tidak disentuh.
        }
        titleView.setText(render[1]);
        detailView.setText(render[2]);
        boolean stopEnabled = "1".equals(render[3]);
        if (stopButton.isEnabled() != stopEnabled) {
            stopButton.setEnabled(stopEnabled);
        }
        stopButton.setAlpha(stopEnabled ? 1f : 0.45f);
        String stopLabel = ShellState.swapping ? "Swap berjalan" : "Stop";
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
        pickerParams.topMargin = dp(10);
        overlayView.addView(pickerView, pickerParams);

        pickerStatus = new TextView(this);
        pickerStatus.setTextColor(MUTED);
        pickerStatus.setTextSize(14);
        pickerView.addView(pickerStatus);

        pickerSearch = new EditText(this);
        pickerSearch.setHint("Cari nama file akun");
        pickerSearch.setHintTextColor(MUTED);
        pickerSearch.setTextColor(TEXT);
        pickerSearch.setTextSize(16);
        pickerSearch.setSingleLine(true);
        pickerSearch.setBackground(rounded(Color.rgb(0x2A, 0x31, 0x3A), 12));
        pickerSearch.setPadding(dp(14), dp(10), dp(14), dp(10));
        pickerSearch.setMinHeight(dp(56));
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        searchParams.topMargin = dp(8);
        pickerView.addView(pickerSearch, searchParams);
        pickerSearch.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {
                rebuildPickerList();
            }
            @Override public void afterTextChanged(android.text.Editable s) { }
        });

        ScrollView scroll = new ScrollView(this);
        pickerList = new LinearLayout(this);
        pickerList.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(pickerList);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(240));
        scrollParams.topMargin = dp(8);
        pickerView.addView(scroll, scrollParams);

        pickerConfirm = new LinearLayout(this);
        pickerConfirm.setOrientation(LinearLayout.VERTICAL);
        pickerConfirm.setVisibility(View.GONE);
        pickerConfirmText = new TextView(this);
        pickerConfirmText.setTextColor(TEXT);
        pickerConfirmText.setTextSize(15);
        pickerConfirm.addView(pickerConfirmText);
        Button runNewButton = new Button(this);
        runNewButton.setText("Jalankan NEW akun ini");
        runNewButton.setTextSize(16);
        runNewButton.setTextColor(Color.rgb(0x0B, 0x1F, 0x14));
        runNewButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        runNewButton.setBackground(rounded(ACCENT, 12));
        runNewButton.setAllCaps(false);
        runNewButton.setMinHeight(dp(56));
        runNewButton.setContentDescription("Ganti ke akun ini lalu jalankan NEW");
        runNewButton.setOnClickListener(view -> confirmPickerRunNew());
        LinearLayout.LayoutParams runParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(56));
        runParams.topMargin = dp(8);
        pickerConfirm.addView(runNewButton, runParams);
        LinearLayout confirmRow = new LinearLayout(this);
        confirmRow.setOrientation(LinearLayout.HORIZONTAL);
        Button loginButton = new Button(this);
        loginButton.setText("Login saja");
        loginButton.setTextSize(16);
        loginButton.setTextColor(TEXT);
        loginButton.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        loginButton.setBackground(rounded(Color.rgb(0x2A, 0x31, 0x3A), 12));
        loginButton.setAllCaps(false);
        loginButton.setMinHeight(dp(56));
        loginButton.setOnClickListener(view -> confirmPickerLogin());
        confirmRow.addView(loginButton,
                new LinearLayout.LayoutParams(0, dp(56), 1.4f));
        Button cancelButton = new Button(this);
        cancelButton.setText("Batal");
        cancelButton.setTextSize(16);
        cancelButton.setTextColor(TEXT);
        cancelButton.setBackground(rounded(Color.rgb(0x2A, 0x31, 0x3A), 12));
        cancelButton.setAllCaps(false);
        cancelButton.setMinHeight(dp(56));
        cancelButton.setOnClickListener(view -> {
            pickerSelected = null;
            pickerConfirm.setVisibility(View.GONE);
        });
        LinearLayout.LayoutParams cancelParams =
                new LinearLayout.LayoutParams(0, dp(56), 1f);
        cancelParams.leftMargin = dp(8);
        confirmRow.addView(cancelButton, cancelParams);
        LinearLayout.LayoutParams confirmRowParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        confirmRowParams.topMargin = dp(8);
        pickerConfirm.addView(confirmRow, confirmRowParams);
        LinearLayout.LayoutParams confirmParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        confirmParams.topMargin = dp(10);
        pickerView.addView(pickerConfirm, confirmParams);
    }

    private void togglePicker() {
        ensureOverlayView();
        pickerOpen = !pickerOpen;
        pickerSelected = null;
        if (pickerConfirm != null) {
            pickerConfirm.setVisibility(View.GONE);
        }
        pickerView.setVisibility(pickerOpen ? View.VISIBLE : View.GONE);
        overlayParams.width = dp(pickerOpen ? 340
                : (compact ? WIDTH_COMPACT_DP : WIDTH_FULL_DP));
        // Pencarian butuh fokus keyboard hanya saat pemilih buka.
        overlayParams.flags = pickerOpen
                ? WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        if (overlayAttached) {
            windowManager.updateViewLayout(overlayView, overlayParams);
        }
        if (pickerOpen) {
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
        swCount.setTextSize(11);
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
        pickerSelected = list.get(i);
        if (runBot) confirmPickerRunNew(); else confirmPickerLogin();
    }

    private void renderSwitcher() {
        if (switcherBox == null) return;
        if (swAccounts.isEmpty() && !swLoading) {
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
                    renderSwitcher();
                    // Gagal/kosong boleh dicoba lagi pada render berikutnya.
                    handler.postDelayed(() -> swLoading = false, 5000);
                });
            }, "overlay-switcher-scan").start();
        }
        boolean locked = ShellState.running || ShellState.swapping;
        // Saat bot jalan: panah dan tombol pilih disembunyikan.
        switcherBox.setVisibility(locked ? View.GONE : View.VISIBLE);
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
            if (isActive) label.append("AKTIF | ");
            label.append(account.name);
            if (order >= 0) label.append(" | NEW #").append(order + 1);
            if (done.contains(account.name)) label.append(" | selesai hari ini");
            label.append("\n");
            label.append(row == null
                    ? "Belum login | Level/Ruby/Tiket/Stamp belum terbaca"
                    : row.summary() + " | " + row.status
                    + (row.lastLogin.isEmpty() ? ""
                    : " | " + row.lastLogin));
            Button item = new Button(this);
            item.setText(label.toString());
            item.setTextSize(15);
            item.setTextColor(TEXT);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setAllCaps(false);
            item.setBackground(rounded(isActive
                    ? Color.rgb(0x14, 0x3D, 0x2B)
                    : Color.rgb(0x2A, 0x31, 0x3A), 12));
            item.setPadding(dp(14), dp(10), dp(14), dp(10));
            item.setMinHeight(dp(64));
            item.setEnabled(!locked);
            item.setAlpha(item.isEnabled() ? 1f : 0.55f);
            item.setContentDescription("Login akun " + account.name);
            ProfileStore.Account chosen = account;
            item.setOnClickListener(view -> {
                pickerSelected = chosen;
                pickerConfirmText.setText(chosen.name
                        + "\nJalankan NEW: bot ganti ke akun ini lalu login "
                        + "harian otomatis.\nLogin saja: ganti akun dan buka "
                        + "game, tanpa bot.");
                pickerConfirm.setVisibility(View.VISIBLE);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            params.topMargin = dp(8);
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
            pickerStatus.setText(pickerAccounts.size() + " akun. "
                    + "Ketuk akun, lalu Jalankan NEW atau Login saja."
                    + (shown == 0 ? " Tidak ada hasil pencarian." : ""));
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
            pickerStatus.setText("Bot/swap sedang jalan. Stop dulu, "
                    + "lalu pilih akun lagi.");
            rebuildPickerList();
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
            pickerStatus.setText("Bot/swap sedang jalan. Stop dulu, "
                    + "lalu pilih akun lagi.");
            rebuildPickerList();
            return;
        }
        String blocked = ShellState.recoveryBlockReason(this);
        if (blocked != null) {
            pickerStatus.setText(blocked);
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
