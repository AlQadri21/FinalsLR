package com.finals.lr.ui.setup

import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.DisplayProfiles

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.finals.lr.R
import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.automation.bot.LogExport
import com.finals.lr.automation.bot.PullMode
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.ui.common.UiKit
import com.finals.lr.ui.overlay.FeatureOverlayState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SetupActivity : Activity() {
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var viewModel: SetupViewModel

    private lateinit var topBarTitle: TextView
    private lateinit var topBarSubtitle: TextView
    private lateinit var topReadinessPill: TextView
    private lateinit var pageBody: LinearLayout
    private lateinit var bottomNavRow: LinearLayout

    private var navState = SetupNavState()
    private var lastStatus: SetupStatus? = null
    private var cachedProfiles: List<ProfileEntity> = emptyList()
    /** Setting fitur yang sedang dibuka di tab Kontrol ("new"/"reroll"/null). */
    private var expandedSettings: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = SetupViewModel(this)
        buildShell()
        // Status saklar overlay konsisten: ON tersimpan -> overlay ditampilkan lagi.
        if (viewModel.overlayEnabledPref()) {
            viewModel.setOverlayEnabled(true)
        }
        refreshStatus()
        // Tombol tengah mengikuti state bot sebenarnya: jalan -> Stop.
        screenScope.launch {
            viewModel.botRunning.collect {
                if (::bottomNavRow.isInitialized) renderBottomNav()
            }
        }
        // Hub tidak statis saat bot jalan: refresh status berkala.
        screenScope.launch {
            while (true) {
                kotlinx.coroutines.delay(2_000L)
                if (BotActivity.isRunning.value && ::pageBody.isInitialized) refreshStatus()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::pageBody.isInitialized) refreshStatus()
    }

    override fun onDestroy() {
        screenScope.cancel()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) refreshStatus()
    }

    @Deprecated("Uses Activity.startActivityForResult without AppCompat dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_PROFILE_FOLDER && resultCode == RESULT_OK) {
            data?.data?.let(::showSelectedProfileFolder)
        } else if (requestCode == REQUEST_LOG_EXPORT && resultCode == RESULT_OK) {
            data?.data?.let(::writeLogExportZip)
        } else {
            refreshStatus()
        }
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            UiKit.applyCanvasBackground(this)
        }

        root.addView(buildTopAppBar())

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
        }
        pageBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(20))
        }
        scroll.addView(pageBody)
        root.addView(scroll)

        root.addView(buildBottomBar())
        renderBottomNav()
        setContentView(root)
    }

    private fun buildTopAppBar(): LinearLayout {
        val barWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_BAR)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        applyTopBarInsets(row)

        val avatar = ImageView(this).apply {
            setImageResource(R.drawable.brown_avatar)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = UiKit.roundedDrawable(UiKit.BG_SURFACE_ELEVATED, 999, this@SetupActivity, UiKit.BORDER_SUBTLE)
            val pad = dp(5)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                marginEnd = dp(12)
            }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        topBarTitle = TextView(this).apply {
            text = "FinalsLR"
            textSize = 17f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        topBarSubtitle = TextView(this).apply {
            text = "LINE Rangers · ${DisplayProfiles.PORTRAIT_LABEL}"
            textSize = 11.5f
            setTextColor(UiKit.TEXT_SECONDARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, 0)
        }
        titleCol.addView(topBarTitle)
        titleCol.addView(topBarSubtitle)

        topReadinessPill = UiKit.pillBadge(this, "CEK…").apply {
            textSize = 11f
            minHeight = dp(48)
            gravity = Gravity.CENTER
            contentDescription = "Status kesiapan izin, ketuk untuk buka Pengaturan"
            setPadding(dp(10), dp(5), dp(10), dp(5))
            setOnClickListener {
                switchMainTab(MainTab.LAINNYA)
            }
        }

        row.addView(avatar)
        row.addView(titleCol)
        row.addView(topReadinessPill)
        barWrapper.addView(row)
        barWrapper.addView(UiKit.dividerHairline(this))
        return barWrapper
    }

    private fun buildBottomBar(): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_BAR)
        }
        wrapper.addView(UiKit.dividerHairline(this))
        bottomNavRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(10))
        }
        applyBottomBarInsets(bottomNavRow)
        wrapper.addView(bottomNavRow)
        return wrapper
    }

    private fun applyTopBarInsets(target: View) {
        val baseL = dp(16)
        val baseT = dp(10)
        val baseR = dp(16)
        val baseB = dp(10)
        target.setOnApplyWindowInsetsListener { v, insets ->
            val bars = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout())
            } else {
                null
            }
            @Suppress("DEPRECATION")
            val top = bars?.top ?: insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            val left = bars?.left ?: insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            val right = bars?.right ?: insets.systemWindowInsetRight
            v.setPadding(baseL + left, baseT + top, baseR + right, baseB)
            insets
        }
    }

    private fun applyBottomBarInsets(target: View) {
        val baseL = dp(14)
        val baseT = dp(8)
        val baseR = dp(14)
        val baseB = dp(10)
        target.setOnApplyWindowInsetsListener { v, insets ->
            val bars = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(
                    WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout(),
                )
            } else {
                null
            }
            @Suppress("DEPRECATION")
            val bottom = bars?.bottom ?: insets.systemWindowInsetBottom
            @Suppress("DEPRECATION")
            val left = bars?.left ?: insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            val right = bars?.right ?: insets.systemWindowInsetRight
            v.setPadding(baseL + left, baseT, baseR + right, baseB + bottom)
            insets
        }
    }

    private fun switchMainTab(tab: MainTab) {
        navState = navState.copy(mainTab = tab)
        renderShellUi()
    }

    private fun refreshStatus() {
        screenScope.launch {
            val status = viewModel.loadStatus()
            val profiles = viewModel.listImportedProfiles()
            lastStatus = status
            cachedProfiles = profiles
            renderShellUi()
        }
    }

    private fun renderShellUi() {
        val status = lastStatus ?: return
        val readyCount = countReadyPermissions(status)
        val allReady = readyCount == 4
        stylePill(topReadinessPill, DashboardFormatter.readinessBadge(readyCount, 4), positive = allReady)

        when (navState.mainTab) {
            MainTab.PROFIL -> {
                topBarTitle.text = "Brankas Profil"
                topBarSubtitle.text = "${status.enabledProfilesCount} aktif dari ${status.importedProfilesCount} profil"
            }
            MainTab.KONTROL -> {
                topBarTitle.text = "FinalsLR"
                topBarSubtitle.text = "v${status.appVersionName} · LINE Rangers · ${DisplayProfiles.PORTRAIT_LABEL}"
            }
            MainTab.LAINNYA -> {
                topBarTitle.text = "Pengaturan"
                topBarSubtitle.text = "v${status.appVersionName} (#${status.appVersionCode}) · Pack v${status.installedPackVersion}"
            }
        }

        renderMainBody(status, readyCount)
        renderBottomNav()
    }

    private fun renderMainBody(status: SetupStatus, readyCount: Int) {
        pageBody.removeAllViews()
        when (navState.mainTab) {
            MainTab.KONTROL -> renderKontrolTab(status, readyCount)
            MainTab.PROFIL -> renderProfilTab(status)
            MainTab.LAINNYA -> renderLainnyaTab(status, readyCount)
        }
    }

    /**
     * Hub Kontrol dua fitur (v0.7.18): kartu FITUR NEW dan FITUR REROLL
     * dengan Start/Stop dan Setting sendiri, lalu MID/PROGRES terkunci.
     * Pemilih mode global lama diganti hub ini; overlay, jadwal, dan log
     * tetap di bawah sebagai bagian aplikasi, bukan milik satu fitur.
     */
    private fun renderKontrolTab(status: SetupStatus, readyCount: Int) {
        renderFeatureHub(status)

        pageBody.addView(sectionHeader("OVERLAY"))
        val overlayCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Overlay",
                    subtitle = "Saklar kontrol mengambang. OFF menyembunyikan overlay saja; bot yang jalan tidak dihentikan, aplikasi tidak dimatikan.",
                    trailingText = if (status.overlayEnabled) "ON" else "OFF",
                    trailingColor = if (status.overlayEnabled) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ) {
                    val target = !status.overlayEnabled
                    when (viewModel.setOverlayEnabled(target)) {
                        OverlayStartStatus.STARTED ->
                            toast(if (target) "Overlay ON" else "Overlay OFF")
                        OverlayStartStatus.OVERLAY_PERMISSION_MISSING -> {
                            toast("Aktifkan izin overlay terlebih dahulu")
                            switchMainTab(MainTab.LAINNYA)
                        }
                        else -> toast("Gagal mengubah overlay")
                    }
                    refreshStatus()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Tampilkan Kontrol Mengambang",
                    subtitle = "Tutup panel setup dan munculkan overlay di atas LINE Rangers",
                    trailingText = "Buka",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    launchFloatingOverlay()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Jalankan NEW Akun Dicentang",
                    subtitle = "Aturan sama dengan Mulai NEW: hanya akun dicentang, sesuai urutan centang",
                    trailingText = "Mulai",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    if (viewModel.startBackgroundBot()) {
                        toast("NEW dimulai — memproses akun yang dicentang")
                    } else {
                        toast("Gagal memulai bot background")
                    }
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Hentikan Bot Background",
                    subtitle = "Kirim sinyal berhenti aman ke antrean latar belakang",
                    trailingText = "Stop",
                    trailingColor = UiKit.DANGER_TEXT,
                ) {
                    viewModel.stopBackgroundBot()
                    toast("Sinyal henti dikirim ke bot background")
                },
            )
        }
        pageBody.addView(overlayCard)

        pageBody.addView(sectionHeader("AUTO BOT"))
        val autoBotCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Auto-Centang Terms of Use",
                    subtitle = "Pantau layar Terms LINE GAME saat overlay aktif meski bot OFF",
                    trailingText = "Aktif",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Jeda Pasca-Tukar Profil",
                    subtitle = "Stabilisasi Cocos & Trident sebelum meluncurkan game",
                    trailingText = "${status.postSwapLaunchDelayMs} ms · aktif",
                    trailingColor = UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Uji Aman (Dry-Run)",
                    subtitle = "Simulasikan urutan state machine tanpa membuka game",
                ) {
                    runDryRunDialog()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Riwayat Eksekusi Terbaru",
                    subtitle = "Lihat catatan sukses & error eksekusi akun",
                ) {
                    showHistoryDialog()
                },
            )
        }
        pageBody.addView(autoBotCard)

        pageBody.addView(sectionHeader("JADWAL"))
        val sched = status.scheduleConfig
        val activeSched = sched?.takeIf { it.enabled }
        val schedLabel = if (activeSched != null) {
            "AKTIF · %02d:%02d".format(activeSched.hour, activeSched.minute)
        } else {
            "NONAKTIF"
        }
        val schedSub = when {
            sched == null -> "Belum ada jadwal harian diatur. Jadwal hanya menjalankan NEW, tidak pernah memicu REROLL."
            sched.enabled -> "Berjalan otomatis setiap hari (%s). Hanya NEW, tidak pernah memicu REROLL.".format(sched.timezone)
            else -> "Terakhir diatur pukul %02d:%02d (%s). Jadwal hanya menjalankan NEW.".format(sched.hour, sched.minute, sched.timezone)
        }
        val jadwalCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Status Jadwal Harian (NEW saja)",
                    subtitle = schedSub,
                    trailingText = schedLabel,
                    trailingColor = if (activeSched != null) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Atur Jam Jadwal Harian",
                    subtitle = "Tentukan jam otomatis untuk menjalankan antrean profil",
                ) {
                    openSchedulePicker(status)
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Nonaktifkan Jadwal Harian",
                    subtitle = "Hentikan alarm eksekusi harian otomatis",
                    trailingText = if (activeSched != null) "Matikan" else "Nonaktif",
                    trailingColor = if (activeSched != null) UiKit.DANGER_TEXT else UiKit.TEXT_TERTIARY,
                    enabled = activeSched != null,
                ) {
                    val current = lastStatus?.scheduleConfig
                    val saved = viewModel.updateDailySchedule(current?.hour ?: 6, current?.minute ?: 0, enabled = false)
                    if (saved != null) {
                        toast("Jadwal harian dinonaktifkan")
                        refreshStatus()
                    }
                },
            )
        }
        pageBody.addView(jadwalCard)

        pageBody.addView(sectionHeader("KALIBRASI"))
        val kalibrasiCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Template Terkalibrasi",
                    subtitle = "Kumpulan area UI untuk resolusi aktif ${DisplayProfiles.PORTRAIT_LABEL}",
                    trailingText = "${status.calibratedTemplatesCount} template",
                    trailingColor = UiKit.TEXT_PRIMARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Definisi Tugas Aktif",
                    subtitle = "Login harian, pembukaan event & klaim misi",
                    trailingText = "${status.configuredTasksCount} tugas",
                    trailingColor = UiKit.TEXT_PRIMARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Buka Kalibrasi Template & Tugas",
                    subtitle = "Tangkap screenshot baru dan atur tombol target",
                    trailingText = "Buka",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    startActivity(Intent(this@SetupActivity, CalibrationActivity::class.java))
                },
            )
        }
        pageBody.addView(kalibrasiCard)

        pageBody.addView(sectionHeader("LOG BOT"))
        val logCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Lihat Log Bot",
                    subtitle = "Catatan start/stop, mode, template, tap, OCR, rule reroll, dan error",
                    trailingText = "Buka",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    showBotLogDialog()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Lihat Log NEW",
                    subtitle = "Hanya baris log NEW dan jadwal NEW",
                    trailingText = "Buka",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    showBotLogDialog(BotMode.NEW)
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Lihat Log REROLL",
                    subtitle = "Hanya baris log REROLL",
                    trailingText = "Buka",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    showBotLogDialog(BotMode.REROLL)
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Salin Log Bot",
                    subtitle = "Salin log terakhir untuk dikirim saat ada error",
                    trailingText = "Salin",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    copyBotLog()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Download Log Keseluruhan",
                    subtitle = "Satu zip: log-rapi.txt, applog, script-log, log NEW/REROLL, settings.txt, screenshot gagal",
                    trailingText = "Download",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    requestLogExport()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Hapus Log Bot",
                    subtitle = "Bersihkan file log bot",
                    trailingText = "Hapus",
                    trailingColor = UiKit.DANGER_TEXT,
                ) {
                    UiKit.dialogBuilder(this@SetupActivity)
                        .setTitle("Hapus log bot?")
                        .setMessage("File log bot akan dibersihkan. Download Log Keseluruhan dulu bila masih dibutuhkan.")
                        .setNegativeButton("Batal", null)
                        .setPositiveButton("Hapus Log") { _, _ ->
                            viewModel.clearBotLog()
                            toast("Log bot dibersihkan")
                        }
                        .show()
                },
            )
        }
        pageBody.addView(logCard)

        val quickGroup = UiKit.groupedCard(this, bottomMarginDp = 6).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "BRANKAS PROFIL",
                    trailingText = "${status.enabledProfilesCount}/${status.importedProfilesCount} aktif",
                    trailingColor = if (status.enabledProfilesCount > 0) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    switchMainTab(MainTab.PROFIL)
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "UPDATE SERVER (OTA)",
                    trailingText = "Pack v${status.installedPackVersion}",
                ) {
                    checkAndShowUpdatesDialog()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "IZIN & ROOT PERANGKAT",
                    trailingText = DashboardFormatter.readinessBadge(readyCount, 4),
                    trailingColor = if (readyCount == 4) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    switchMainTab(MainTab.LAINNYA)
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "KELUAR APLIKASI",
                    subtitle = "Tutup FinalsLR. Terpisah dari saklar Overlay dan Bot Start/Stop.",
                    trailingText = "Keluar",
                    trailingColor = UiKit.DANGER_TEXT,
                ) {
                    viewModel.exitApp()
                    finishAffinity()
                },
            )
        }
        pageBody.addView(quickGroup)
    }

    private fun requestLogExport() {
        val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
            .format(java.util.Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
            putExtra(Intent.EXTRA_TITLE, "finalslr-log-$stamp.zip")
        }
        runCatching { startActivityForResult(intent, REQUEST_LOG_EXPORT) }
            .onFailure { toast("Tidak bisa membuka penyimpanan") }
    }

    private fun writeLogExportZip(uri: Uri) {
        screenScope.launch(Dispatchers.IO) {
            val ok = runCatching {
                val bytes = viewModel.exportLogZipBytes()
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: error("stream kosong")
            }.isSuccess
            launch(Dispatchers.Main) {
                toast(if (ok) "Log keseluruhan tersimpan" else "Gagal menyimpan log")
            }
        }
    }

    private fun copyBotLog(feature: BotMode? = null) {
        val raw = viewModel.readBotLogTail()
        val text = if (feature == null) {
            com.finals.lr.automation.bot.LogExport.redactSecrets(raw)
        } else {
            LogExport.filterByFeature(raw, feature)
        }
        if (text.isBlank()) {
            toast("Log bot masih kosong")
            return
        }
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("FinalsLR bot log", text))
        toast("Log bot tersalin")
    }

    private fun showBotLogDialog(feature: BotMode? = null) {
        val fullText = viewModel.readBotLogTail()
        val text = when (feature) {
            null -> fullText.ifBlank { "(log bot masih kosong)" }
            else -> LogExport.filterByFeature(fullText, feature)
                .ifBlank { "(belum ada log ${feature.label})" }
        }
        val logView = TextView(this).apply {
            this.text = text
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(UiKit.TEXT_PRIMARY)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(logView) }
        UiKit.dialogBuilder(this)
            .setTitle(if (feature == null) "Log Bot" else "Log ${feature.label}")
            .setView(scroll)
            .setPositiveButton("Salin") { _, _ -> copyBotLog(feature) }
            .setNeutralButton("Bagikan") { _, _ ->
                val share = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "FinalsLR bot log")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                startActivity(Intent.createChooser(share, "Bagikan log bot"))
            }
            .setNegativeButton("Tutup", null)
            .show()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /**
     * Target reroll catatan James: bot mencocokkan kartu pertama ke daftar
     * ini. Tersimpan lokal, tidak ditimpa update APK/Bot Pack.
     */
    /**
     * Hub dua kartu fitur: status ditulis paling besar dulu (R1), tahap
     * sebagai stepper teks, lalu Start/Stop dan Setting per fitur. Kartu
     * yang tidak jalan saat fitur lain jalan terkunci dengan alasan (R8);
     * Setting-nya tetap bisa dibuka.
     */
    private fun renderFeatureHub(status: SetupStatus) {
        pageBody.addView(sectionHeader("FITUR BOT"))
        pageBody.addView(featureCard(status, BotMode.NEW))
        if (expandedSettings == "new") renderNewSettingsSection(status)
        pageBody.addView(featureCard(status, BotMode.REROLL))
        if (expandedSettings == "reroll") renderRerollSettingsSection(status)
        pageBody.addView(sectionHeader("FITUR LAIN (TERKUNCI)"))
        val lockedCard = UiKit.groupedCard(this, bottomMarginDp = 14)
        BotMode.entries.filter { !it.runnable }.forEachIndexed { index, mode ->
            if (index > 0) lockedCard.addView(UiKit.rowDivider(this))
            lockedCard.addView(
                UiKit.settingRow(
                    this,
                    title = mode.label,
                    subtitle = "${mode.description}. Belum siap, ditolak aman (fail-closed).",
                    trailingText = "Belum siap",
                    trailingColor = UiKit.WARNING_TEXT,
                    showChevron = false,
                    enabled = false,
                ),
            )
        }
        pageBody.addView(lockedCard)
    }

    private fun featureCard(status: SetupStatus, feature: BotMode): LinearLayout {
        val running = status.runningFeature
        val isRunning = running == feature
        val lockedReason = if (running != null && !isRunning) {
            BotActivity.lockedReasonFor(feature)
        } else {
            null
        }
        val statusText = when {
            isRunning -> "Berjalan"
            lockedReason != null -> lockedReason
            else -> "Siap"
        }
        val stages = if (feature == BotMode.NEW) {
            FeatureOverlayState.NEW_STAGES
        } else {
            FeatureOverlayState.REROLL_STAGES
        }
        val live = BotActivity.live.value
        val liveSummary = if (isRunning && live.feature == feature) {
            when (feature) {
                BotMode.NEW -> "Tahap ${live.stage ?: "-"} · akun ${live.account ?: "-"} · selesai ${live.doneToday}/${live.totalToday}"
                BotMode.REROLL -> "Tahap ${live.stage ?: "-"} · percobaan ${live.attempt}/${live.maxAttempts}" +
                    (live.lastCard?.let { " · kartu $it" } ?: "")
                else -> ""
            }
        } else ""
        val summary = if (feature == BotMode.NEW) {
            val cfg = status.newConfig
            "${cfg.checkedAccountIds.size} akun dicentang · " +
                "7D ${if (cfg.claim7d) "aktif" else "mati"} · " +
                "Gift Box ${if (cfg.claimGiftBox) "aktif" else "mati"}"
        } else {
            val cfg = status.rerollFeatureConfig
            if (cfg.targets.isEmpty()) {
                "Target masih kosong, REROLL belum bisa jalan"
            } else {
                "Target ${cfg.targets.joinToString(", ")} · " +
                    "maks ${cfg.maxAttemptsClamped} percobaan · pull ${cfg.pullMode.label}"
            }
        }
        return UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                TextView(this@SetupActivity).apply {
                    text = "FITUR ${feature.label} · $statusText"
                    textSize = 20f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(
                        when {
                            isRunning -> UiKit.ACCENT_PRIMARY
                            lockedReason != null -> UiKit.WARNING_TEXT
                            else -> UiKit.TEXT_PRIMARY
                        },
                    )
                    setPadding(dp(16), dp(12), dp(16), 0)
                },
            )
            addView(
                TextView(this@SetupActivity).apply {
                    text = stages.joinToString(" → ")
                    textSize = 12f
                    setTextColor(UiKit.TEXT_SECONDARY)
                    setPadding(dp(16), dp(4), dp(16), 0)
                },
            )
            addView(
                TextView(this@SetupActivity).apply {
                    text = if (liveSummary.isBlank()) summary else "$liveSummary\n$summary"
                    textSize = 12f
                    setTextColor(UiKit.TEXT_SECONDARY)
                    setPadding(dp(16), dp(4), dp(16), dp(12))
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                LinearLayout(this@SetupActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(12), dp(10), dp(12), dp(4))
                    val startBtn = UiKit.solidPrimaryButton(
                        this@SetupActivity,
                        "Mulai ${feature.label}",
                    ) { startFeature(feature) }.apply {
                        isEnabled = !isRunning && lockedReason == null
                        alpha = if (isEnabled) 1f else 0.65f
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                            marginEnd = dp(8)
                        }
                    }
                    val stopBtn = UiKit.outlinedButton(
                        this@SetupActivity,
                        "Hentikan ${feature.label}",
                    ) { stopFeature(feature) }.apply {
                        isEnabled = isRunning
                        alpha = if (isEnabled) 1f else 0.65f
                        layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
                    }
                    // Label tombol Start menyesuaikan fitur (bukan hardcode NEW).
                    startBtn.text = if (isRunning) "${feature.label} berjalan" else "Mulai ${feature.label}"
                    addView(startBtn)
                    addView(stopBtn)
                },
            )
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Setting ${feature.label}",
                    subtitle = if (feature == BotMode.NEW) {
                        "Akun yang dicentang, klaim 7D/Gift Box, dan jadwal NEW"
                    } else {
                        "Target reroll, maks percobaan, pull, dan backup"
                    },
                    trailingText = if (expandedSettings == feature.name.lowercase()) "Tutup" else "Buka",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    expandedSettings = if (expandedSettings == feature.name.lowercase()) {
                        null
                    } else {
                        feature.name.lowercase()
                    }
                    renderShellUi()
                },
            )
        }
    }

    /** Start per fitur; fitur lain yang jalan menolak dengan alasan tertulis. */
    private fun startFeature(feature: BotMode) {
        val locked = BotActivity.lockedReasonFor(feature)
        if (locked != null) {
            toast(locked)
            return
        }
        val status = lastStatus
        if (feature == BotMode.NEW) {
            if (status?.newConfig?.checkedAccountIds.isNullOrEmpty()) {
                toast("Centang minimal satu akun di Setting NEW dulu")
                expandedSettings = "new"
                renderShellUi()
                return
            }
            viewModel.setBotMode(BotMode.NEW)
            if (viewModel.startBackgroundBot()) {
                toast("NEW dimulai, memproses akun yang dicentang")
            } else {
                toast("Gagal memulai NEW, coba lagi")
            }
        } else {
            if (status?.rerollFeatureConfig?.targets.isNullOrEmpty()) {
                toast("Isi target reroll dulu di Setting REROLL")
                expandedSettings = "reroll"
                renderShellUi()
                return
            }
            UiKit.dialogBuilder(this)
                .setTitle("Mulai REROLL?")
                .setMessage(FeatureOverlayState.REROLL_CONFIRM_TEXT)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Mulai REROLL") { _, _ ->
                    viewModel.setBotMode(BotMode.REROLL)
                    if (viewModel.startRerollBot()) {
                        toast("REROLL dimulai")
                    } else {
                        toast("Gagal memulai REROLL, cek izin overlay")
                        launchFloatingOverlay()
                    }
                    refreshStatus()
                }
                .show()
        }
        refreshStatus()
    }

    /** Stop satu fitur saja; setting, progres, dan log fitur lain tetap utuh. */
    private fun stopFeature(feature: BotMode) {
        if (BotActivity.runningFeature() != feature) {
            toast("${feature.label} tidak sedang berjalan")
            return
        }
        viewModel.stopAllBot()
        toast("${feature.label} dihentikan, setting dan log fitur lain tetap tersimpan")
        refreshStatus()
    }

    /** Setting NEW: daftar akun centang + urutan, klaim, dan jadwal NEW. */
    private fun renderNewSettingsSection(status: SetupStatus) {
        val cfg = status.newConfig
        pageBody.addView(sectionHeader("SETTING NEW"))
        if (status.profiles.isEmpty()) {
            val card = UiKit.groupedCard(this, bottomMarginDp = 14)
            card.addView(
                UiKit.settingRow(
                    this,
                    title = "Belum ada profil yang diimpor",
                    subtitle = "Impor profil dulu di tab Akun, lalu centang akun untuk NEW di sini.",
                    trailingText = "Kosong",
                    trailingColor = UiKit.WARNING_TEXT,
                    showChevron = false,
                ),
            )
            pageBody.addView(card)
        } else {
            val card = UiKit.groupedCard(this, bottomMarginDp = 14)
            if (cfg.checkedAccountIds.isEmpty()) {
                card.addView(
                    UiKit.settingRow(
                        this,
                        title = "Belum ada akun yang dicentang",
                        subtitle = cfg.emptyStateMessage(),
                        trailingText = "Kosong",
                        trailingColor = UiKit.WARNING_TEXT,
                        showChevron = false,
                    ),
                )
                card.addView(UiKit.rowDivider(this))
            }
            status.profiles.forEachIndexed { index, profile ->
                if (index > 0) card.addView(UiKit.rowDivider(this))
                val checked = profile.profileId in cfg.checkedAccountIds
                card.addView(
                    UiKit.settingRow(
                        this,
                        title = profile.displayName.ifBlank { profile.profileId },
                        subtitle = if (profile.enabled) {
                            "Akun aktif di Profil"
                        } else {
                            "Akun nonaktif di Profil, tetap bisa dicentang untuk NEW"
                        },
                        trailingText = if (checked) "Dicentang" else "Centang",
                        trailingColor = if (checked) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY,
                        showChevron = false,
                    ) {
                        val updated = if (checked) {
                            cfg.checkedAccountIds - profile.profileId
                        } else {
                            cfg.checkedAccountIds + profile.profileId
                        }
                        viewModel.saveNewConfig(cfg.copy(checkedAccountIds = updated))
                        toast(
                            if (checked) {
                                "Akun ${profile.profileId} tidak lagi ikut NEW"
                            } else {
                                "Akun ${profile.profileId} ikut NEW"
                            },
                        )
                        refreshStatus()
                    },
                )
            }
            pageBody.addView(card)
        }
        val togglesCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                toggleRow(
                    title = "Klaim kalender 7D",
                    subtitle = "Buka kalender 7D dan klaim tiket sebelum Gift Box",
                    enabled = cfg.claim7d,
                ) {
                    viewModel.saveNewConfig(cfg.copy(claim7d = !cfg.claim7d))
                    toast(if (!cfg.claim7d) "Klaim 7D diaktifkan" else "Klaim 7D dimatikan, NEW langsung ke Gift Box")
                    refreshStatus()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                toggleRow(
                    title = "Klaim Gift Box",
                    subtitle = "Buka Gift Box dan klaim semua hadiah",
                    enabled = cfg.claimGiftBox,
                ) {
                    viewModel.saveNewConfig(cfg.copy(claimGiftBox = !cfg.claimGiftBox))
                    toast(if (!cfg.claimGiftBox) "Klaim Gift Box diaktifkan" else "Klaim Gift Box dimatikan")
                    refreshStatus()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                toggleRow(
                    title = "Lewati akun yang sudah selesai hari ini",
                    subtitle = "Akun yang sudah klaim hari ini tidak diulang",
                    enabled = cfg.skipDoneToday,
                ) {
                    viewModel.saveNewConfig(cfg.copy(skipDoneToday = !cfg.skipDoneToday))
                    refreshStatus()
                },
            )
        }
        pageBody.addView(togglesCard)
        val sched = status.scheduleConfig
        val jadwalCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Jadwal NEW",
                    subtitle = if (sched?.enabled == true) {
                        "Aktif setiap hari pukul %02d:%02d (%s). Hanya menjalankan NEW, tidak pernah memicu REROLL.".format(
                            sched.hour, sched.minute, sched.timezone,
                        )
                    } else {
                        "Jadwal NEW tidak aktif. Jadwal ini hanya menjalankan NEW, tidak pernah memicu REROLL."
                    },
                    trailingText = if (sched?.enabled == true) {
                        "AKTIF · %02d:%02d".format(sched.hour, sched.minute)
                    } else {
                        "NONAKTIF"
                    },
                    trailingColor = if (sched?.enabled == true) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Atur Jam Jadwal NEW",
                    subtitle = "Tentukan jam otomatis untuk antrean NEW",
                ) {
                    openSchedulePicker(status)
                },
            )
        }
        pageBody.addView(jadwalCard)
    }

    /** Setting REROLL: target, maks percobaan, pull, backup, reset sesi. */
    private fun renderRerollSettingsSection(status: SetupStatus) {
        pageBody.addView(sectionHeader("SETTING REROLL"))
        val cfg = status.rerollFeatureConfig
        if (cfg.targets.isEmpty()) {
            val emptyCard = UiKit.groupedCard(this, bottomMarginDp = 14)
            emptyCard.addView(
                UiKit.settingRow(
                    this,
                    title = "Target reroll masih kosong",
                    subtitle = cfg.emptyStateMessage(),
                    trailingText = "Kosong",
                    trailingColor = UiKit.WARNING_TEXT,
                    showChevron = false,
                ),
            )
            pageBody.addView(emptyCard)
        }
        renderRerollTargetsSection(status)
        val card = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Maks percobaan",
                    subtitle = "Bot berhenti sesudah percobaan sebanyak ini bila target belum ketemu",
                    trailingText = "${cfg.maxAttemptsClamped} kali",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    showTextInputDialog(
                        title = "Maks percobaan REROLL",
                        label = "Jumlah percobaan (1-100)",
                        hint = "20",
                        initial = cfg.maxAttemptsClamped.toString(),
                        inputType = InputType.TYPE_CLASS_NUMBER,
                        validate = { raw ->
                            val n = raw.toIntOrNull()
                            if (n == null || n !in 1..100) "Isi angka 1 sampai 100" else null
                        },
                    ) { raw ->
                        viewModel.saveRerollFeatureConfig(cfg.copy(maxAttempts = raw.toInt()))
                        toast("Maks percobaan REROLL: $raw kali")
                        refreshStatus()
                    }
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                toggleRow(
                    title = "Pull multi",
                    subtitle = if (cfg.pullMode == PullMode.MULTI) {
                        "Tarik gacha multi (10x) tiap percobaan"
                    } else {
                        "Tarik gacha satuan (1x) tiap percobaan"
                    },
                    enabled = cfg.pullMode == PullMode.MULTI,
                ) {
                    val next = if (cfg.pullMode == PullMode.MULTI) PullMode.SATUAN else PullMode.MULTI
                    viewModel.saveRerollFeatureConfig(cfg.copy(pullMode = next))
                    toast("Pull REROLL: ${next.label}")
                    refreshStatus()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Folder backup",
                    subtitle = "Akun target dan akun bukan target disimpan di sini",
                    trailingText = cfg.backupFolder,
                    trailingColor = UiKit.TEXT_PRIMARY,
                ) {
                    showTextInputDialog(
                        title = "Folder backup REROLL",
                        label = "Folder backup",
                        hint = "/sdcard/BackupLR",
                        initial = cfg.backupFolder,
                        inputType = InputType.TYPE_CLASS_TEXT,
                        validate = { raw ->
                            if (raw.isBlank() || !raw.startsWith("/")) "Isi path folder, diawali /" else null
                        },
                    ) { raw ->
                        viewModel.saveRerollFeatureConfig(cfg.copy(backupFolder = raw.trim()))
                        toast("Folder backup REROLL: ${raw.trim()}")
                        refreshStatus()
                    }
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                toggleRow(
                    title = "Reset sesi tiap percobaan",
                    subtitle = "Sesi game direset sebelum percobaan baru dimulai",
                    enabled = cfg.resetSession,
                ) {
                    viewModel.saveRerollFeatureConfig(cfg.copy(resetSession = !cfg.resetSession))
                    refreshStatus()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Jadwal REROLL",
                    subtitle = "Mati, manual saja. Bila nanti diminta, ditambah terpisah.",
                    trailingText = "Mati",
                    trailingColor = UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ),
            )
        }
        pageBody.addView(card)
    }

    private fun toggleRow(
        title: String,
        subtitle: String,
        enabled: Boolean,
        onClick: () -> Unit,
    ): LinearLayout = UiKit.settingRow(
        this,
        title = title,
        subtitle = subtitle,
        trailingText = if (enabled) "Aktif" else "Mati",
        trailingColor = if (enabled) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY,
        showChevron = false,
        onClick = onClick,
    )

    /** Dialog input teks satu field dengan error inline (pola dialog target reroll). */
    private fun showTextInputDialog(
        title: String,
        label: String,
        hint: String,
        initial: String,
        inputType: Int,
        validate: (String) -> String?,
        onSave: (String) -> Unit,
    ) {
        val (group, input) = UiKit.labeledInput(this, label = label, hint = hint, initialValue = initial, inputType = inputType)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(group)
        }
        val dialog = UiKit.dialogBuilder(this)
            .setTitle(title)
            .setView(container)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val error = validate(input.text.toString())
                if (error != null) {
                    input.error = error
                    input.requestFocus()
                    return@setOnClickListener
                }
                onSave(input.text.toString())
                dialog.dismiss()
            }
        }
        dialog.show()
        input.setSelection(input.text.length)
    }

    private fun renderRerollTargetsSection(status: SetupStatus) {
        pageBody.addView(sectionHeader("TARGET REROLL"))
        val targets = status.rerollTargets
        val card = UiKit.groupedCard(this, bottomMarginDp = 14)
        card.addView(
            UiKit.settingRow(
                this,
                title = "Target kartu pertama",
                subtitle = if (targets.isEmpty()) {
                    "Kosong. REROLL tidak jalan sampai target diisi."
                } else {
                    "Bot menyimpan akun bila kartu pertama cocok: ${targets.joinToString(", ")}"
                },
                trailingText = if (targets.isEmpty()) "Kosong" else "${targets.size} target",
                trailingColor = if (targets.isEmpty()) UiKit.WARNING_TEXT else UiKit.ACCENT_PRIMARY,
                showChevron = false,
            ),
        )
        targets.forEachIndexed { index, name ->
            card.addView(UiKit.rowDivider(this))
            card.addView(
                rerollTargetRow(
                    name = name,
                    onEdit = { showRerollTargetDialog(targets, editIndex = index) },
                    onDelete = { confirmDeleteRerollTarget(targets, index) },
                ),
            )
        }
        card.addView(UiKit.rowDivider(this))
        card.addView(
            UiKit.settingRow(
                this,
                title = "Tambah target",
                subtitle = "Nama Ranger yang dicari, mis. nama pada kartu pertama",
                trailingText = "Tambah",
                trailingColor = UiKit.ACCENT_PRIMARY,
            ) {
                showRerollTargetDialog(targets, editIndex = null)
            },
        )
        if (status.rerollTargetsCustomized) {
            card.addView(UiKit.rowDivider(this))
            card.addView(
                UiKit.settingRow(
                    this,
                    title = "Pakai target bawaan pack",
                    subtitle = "Kembalikan daftar ke bawaan pack",
                    trailingText = "Reset",
                    trailingColor = UiKit.TEXT_SECONDARY,
                ) {
                    val defaults = viewModel.resetRerollTargets()
                    toast("Target bawaan pack: ${defaults.joinToString(", ")}")
                    refreshStatus()
                },
            )
        }
        pageBody.addView(card)
    }

    private fun rerollTargetRow(
        name: String,
        onEdit: () -> Unit,
        onDelete: () -> Unit,
    ): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(16), dp(6), dp(12), dp(6))
            addView(
                TextView(this@SetupActivity).apply {
                    text = name
                    textSize = 14f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(UiKit.TEXT_PRIMARY)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                },
            )
            addView(
                UiKit.compactButton(this@SetupActivity, label = "Ubah", onClick = onEdit).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(76), dp(48))
                    contentDescription = "Ubah nama target $name"
                },
            )
            addView(
                UiKit.compactButton(
                    this@SetupActivity,
                    label = "Hapus",
                    fillColor = UiKit.DANGER_BG,
                    textColor = UiKit.DANGER_TEXT,
                    strokeColor = UiKit.DANGER_STROKE,
                    onClick = onDelete,
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(76), dp(48)).apply {
                        marginStart = dp(8)
                    }
                    contentDescription = "Hapus target $name"
                },
            )
        }

    private fun showRerollTargetDialog(targets: List<String>, editIndex: Int?) {
        val current = editIndex?.let { targets.getOrNull(it) }.orEmpty()
        val (group, input) = UiKit.labeledInput(
            this,
            label = "Nama target",
            hint = "Mis. Izuku",
            initialValue = current,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS,
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(group)
        }
        val dialog = UiKit.dialogBuilder(this)
            .setTitle(if (editIndex == null) "Tambah target reroll" else "Ubah target reroll")
            .setView(container)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = com.finals.lr.automation.bot.RerollTargetNames
                    .normalizeOne(input.text.toString())
                if (name == null) {
                    input.error = "Isi minimal 2 huruf"
                    input.requestFocus()
                    return@setOnClickListener
                }
                val duplicate = targets.withIndex().any { (i, existing) ->
                    i != editIndex &&
                        com.finals.lr.automation.bot.RerollJudge.simplifyText(existing) ==
                        com.finals.lr.automation.bot.RerollJudge.simplifyText(name)
                }
                if (duplicate) {
                    input.error = "Target $name sudah ada"
                    input.requestFocus()
                    return@setOnClickListener
                }
                val updated = if (editIndex == null) {
                    targets + name
                } else {
                    targets.toMutableList().also { it[editIndex] = name }
                }
                val saved = viewModel.saveRerollTargets(updated)
                toast("Target tersimpan: ${saved.joinToString(", ")}")
                dialog.dismiss()
                refreshStatus()
            }
        }
        dialog.show()
        input.setSelection(input.text.length)
    }

    private fun confirmDeleteRerollTarget(targets: List<String>, index: Int) {
        val name = targets.getOrNull(index) ?: return
        UiKit.dialogBuilder(this)
            .setTitle("Hapus target $name?")
            .setMessage(
                if (targets.size == 1) {
                    "Ini target terakhir. Tanpa target, REROLL tidak akan jalan."
                } else {
                    "Bot tidak lagi menyimpan akun karena kartu $name."
                },
            )
            .setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ ->
                val saved = viewModel.saveRerollTargets(
                    targets.filterIndexed { i, _ -> i != index },
                )
                toast(
                    if (saved.isEmpty()) {
                        "Target kosong. Isi target dulu sebelum menjalankan REROLL"
                    } else {
                        "Target tersisa: ${saved.joinToString(", ")}"
                    },
                )
                refreshStatus()
            }
            .show()
    }

    private fun renderProfilTab(status: SetupStatus) {
        val summaryCard = UiKit.groupedCard(this, bottomMarginDp = 12).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Profil aktif",
                    trailingText = DashboardFormatter.formatProfileFraction(
                        status.enabledProfilesCount,
                        status.importedProfilesCount,
                    ),
                    trailingColor = if (status.enabledProfilesCount > 0) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ),
            )
        }
        pageBody.addView(summaryCard)

        pageBody.addView(
            UiKit.solidPrimaryButton(this, "+ Pilih Folder Keseluruhan Profil") {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),
                    REQUEST_PROFILE_FOLDER,
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(8) }
            },
        )
        pageBody.addView(
            UiKit.outlinedButton(this, "Uji Aman (Dry-Run)") {
                runDryRunDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { bottomMargin = dp(14) }
            },
        )

        if (cachedProfiles.isEmpty()) {
            val emptyCard = UiKit.groupedCard(this, bottomMarginDp = 8).apply {
                setPadding(dp(16), dp(18), dp(16), dp(18))
                addView(
                    TextView(this@SetupActivity).apply {
                        text = "Belum ada profil di brankas"
                        textSize = 14f
                        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                        setTextColor(UiKit.TEXT_PRIMARY)
                    },
                )
                addView(
                    UiKit.subtitle(
                        this@SetupActivity,
                        "Pilih folder berisi akun LINE Rangers untuk mengimpor profil terenkripsi.",
                        4,
                    ),
                )
            }
            pageBody.addView(emptyCard)
            return
        }

        cachedProfiles.forEach { profile ->
            pageBody.addView(buildProfileCard(profile))
        }
    }

    private fun buildProfileCard(profile: ProfileEntity): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.rippleDrawable(this@SetupActivity, UiKit.BG_SURFACE, 14, UiKit.BORDER_SUBTLE)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { showSingleProfileActionsDialog(profile) }
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        val badge = TextView(this).apply {
            val initials = profile.displayName.trim().take(2).uppercase().ifBlank { "LR" }
            text = initials
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(if (profile.enabled) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY)
            gravity = Gravity.CENTER
            background = UiKit.roundedDrawable(
                if (profile.enabled) UiKit.ACCENT_MUTED else UiKit.SURFACE_2,
                999,
                this@SetupActivity,
                if (profile.enabled) UiKit.ACCENT_STROKE else UiKit.BORDER_SUBTLE,
            )
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(12) }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(
            TextView(this).apply {
                text = profile.displayName
                textSize = 15f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(UiKit.TEXT_PRIMARY)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
        )
        titleCol.addView(
            TextView(this).apply {
                text = if (profile.enabled) "● Aktif" else "● Nonaktif"
                textSize = 12f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(if (profile.enabled) UiKit.ACCENT_PRIMARY else UiKit.TEXT_TERTIARY)
                setPadding(0, dp(2), 0, 0)
            },
        )
        val moreGlyph = TextView(this).apply {
            text = "⋮"
            textSize = 18f
            setTextColor(UiKit.TEXT_TERTIARY)
            setPadding(dp(8), 0, dp(2), 0)
        }
        topRow.addView(badge)
        topRow.addView(titleCol)
        topRow.addView(moreGlyph)
        card.addView(topRow)

        card.addView(
            View(this).apply {
                setBackgroundColor(UiKit.BORDER_SUBTLE)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(1).coerceAtLeast(1),
                ).apply { bottomMargin = dp(10) }
            },
        )

        card.addView(profileMetaRow("ID Profil", profile.profileId, bottomMarginDp = 6))
        card.addView(profileMetaRow("SHA-256", "${profile.fileHash.take(16)}…", bottomMarginDp = 0))
        return card
    }

    private fun profileMetaRow(label: String, value: String, bottomMarginDp: Int): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(bottomMarginDp) }
            addView(
                TextView(this@SetupActivity).apply {
                    text = label
                    textSize = 12f
                    setTextColor(UiKit.TEXT_SECONDARY)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                },
            )
            addView(
                TextView(this@SetupActivity).apply {
                    text = value
                    textSize = 12f
                    typeface = Typeface.MONOSPACE
                    setTextColor(UiKit.TEXT_PRIMARY)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                },
            )
        }

    private fun renderLainnyaTab(status: SetupStatus, readyCount: Int) {
        pageBody.addView(sectionHeader("STATUS PERANGKAT ($readyCount/4)"))
        val permsCard = UiKit.groupedCard(this, bottomMarginDp = 16).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Root (Magisk/Emulator)",
                    subtitle = when {
                        status.rootGranted == true && status.rootPathLabel != null ->
                            "Jalur aktif: ${status.rootPathLabel}"
                        status.rootGranted == true -> "uid=0 terbukti"
                        else -> "Ketuk untuk meminta izin root lagi"
                    },
                    trailingText = if (status.rootGranted == true) "Aktif" else "Perlu Izin",
                    trailingColor = if (status.rootGranted == true) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    toast("Memeriksa root, izinkan bila popup Superuser muncul")
                    screenScope.launch {
                        val granted = viewModel.recheckRoot()
                        toast(
                            if (granted) {
                                "Root aktif"
                            } else {
                                "Root belum aktif: aktifkan root di Magisk/emulator lalu ketuk lagi"
                            },
                        )
                        refreshStatus()
                    }
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Izin Overlay (Tampil di Atas Aplikasi)",
                    trailingText = if (status.overlayGranted) "Aktif" else "Perlu Izin",
                    trailingColor = if (status.overlayGranted) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    runCatching { startActivity(viewModel.overlayPermissionIntent()) }
                        .onFailure { toast("Pengaturan overlay tidak tersedia") }
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Izin Notifikasi",
                    trailingText = if (status.notificationsGranted) "Aktif" else "Perlu Izin",
                    trailingColor = if (status.notificationsGranted) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    if (Build.VERSION.SDK_INT >= 33) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                    } else {
                        toast("Notifikasi sudah aktif")
                    }
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Bebas Optimasi Baterai",
                    trailingText = if (status.batteryOptimizationExempt) "Aktif" else "Perlu Izin",
                    trailingColor = if (status.batteryOptimizationExempt) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    runCatching { startActivity(viewModel.batteryOptimizationIntent()) }
                        .onFailure { toast("Buka pengaturan baterai secara manual") }
                },
            )
        }
        pageBody.addView(permsCard)

        pageBody.addView(sectionHeader("UPDATE SERVER (OTA)"))
        val otaCard = UiKit.groupedCard(this, bottomMarginDp = 16).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Cek & Sinkronkan Update",
                    subtitle = "Periksa Bot Pack, template & versi APK terbaru",
                    trailingText = "Pack v${status.installedPackVersion}",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    checkAndShowUpdatesDialog()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Atur URL Server",
                    subtitle = status.updateServerUrl.ifBlank { "Belum diatur" },
                ) {
                    showUpdateSettingsDialog()
                },
            )
        }
        pageBody.addView(otaCard)

        pageBody.addView(sectionHeader("DIAGNOSTIK & INFO"))
        val infoCard = UiKit.groupedCard(this, bottomMarginDp = 8).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Riwayat Eksekusi Terbaru",
                    subtitle = "Catatan sukses & gagal eksekusi harian",
                ) {
                    showHistoryDialog()
                },
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Screenshot Error",
                    trailingText = status.failureScreenshotsCount.toString(),
                    trailingColor = if (status.failureScreenshotsCount > 0) UiKit.DANGER_TEXT else UiKit.TEXT_PRIMARY,
                    showChevron = false,
                ),
            )
            addView(UiKit.rowDivider(this@SetupActivity))
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Versi Aplikasi",
                    trailingText = "v${status.appVersionName} (#${status.appVersionCode})",
                    trailingColor = UiKit.TEXT_SECONDARY,
                    showChevron = false,
                ),
            )
        }
        pageBody.addView(infoCard)
    }

    private fun sectionHeader(title: String): TextView = TextView(this).apply {
        text = title
        textSize = 11f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        letterSpacing = 0.12f
        setTextColor(UiKit.TEXT_TERTIARY)
        setPadding(dp(4), 0, dp(4), dp(8))
    }

    private fun renderBottomNav() {
        bottomNavRow.removeAllViews()
        bottomNavRow.addView(
            bottomNavItem(
                label = "Profil",
                iconRes = R.drawable.ic_face,
                selected = navState.mainTab == MainTab.PROFIL,
            ) {
                switchMainTab(MainTab.PROFIL)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )

        val centerWrapper = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f).apply {
                marginStart = dp(10)
                marginEnd = dp(10)
            }
        }
        if (SetupNavigation.centerActionShowsStart(navState.mainTab)) {
            val botRunning = viewModel.botRunning.value
            val startBtn = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                minimumHeight = dp(48)
                background = UiKit.rippleDrawable(
                    this@SetupActivity,
                    if (botRunning) UiKit.DANGER_BG else UiKit.ACCENT_PRIMARY,
                    999,
                    rippleColor = Color.argb(56, 4, 21, 12),
                )
                setPadding(dp(22), dp(10), dp(24), dp(10))
                contentDescription = if (botRunning) {
                    "Stop, hentikan keseluruhan aktivitas bot"
                } else {
                    "Overlay, tampilkan kontrol mengambang"
                }
                setOnClickListener {
                    if (botRunning) {
                        viewModel.stopAllBot()
                        toast("Bot dihentikan")
                    } else {
                        launchFloatingOverlay()
                    }
                }
            }
            startBtn.addView(
                ImageView(this).apply {
                    setImageResource(if (botRunning) R.drawable.ic_stop else R.drawable.ic_play)
                    imageTintList = ColorStateList.valueOf(
                        if (botRunning) UiKit.DANGER_TEXT else UiKit.ACCENT_ON_PRIMARY,
                    )
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        marginEnd = dp(8)
                    }
                },
            )
            startBtn.addView(
                TextView(this).apply {
                    text = if (botRunning) "Stop" else "Overlay"
                    textSize = 14f
                    typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                    setTextColor(if (botRunning) UiKit.DANGER_TEXT else UiKit.ACCENT_ON_PRIMARY)
                },
            )
            centerWrapper.addView(startBtn)
        } else {
            centerWrapper.addView(
                bottomNavItem(
                    label = "Kontrol",
                    iconRes = R.drawable.ic_density,
                    selected = false,
                ) {
                    switchMainTab(MainTab.KONTROL)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    )
                },
            )
        }
        bottomNavRow.addView(centerWrapper)

        bottomNavRow.addView(
            bottomNavItem(
                label = "Lainnya",
                iconRes = R.drawable.ic_settings,
                selected = navState.mainTab == MainTab.LAINNYA,
            ) {
                switchMainTab(MainTab.LAINNYA)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
    }

    private fun bottomNavItem(
        label: String,
        iconRes: Int,
        selected: Boolean,
        onClick: () -> Unit,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(8), dp(6), dp(8), dp(6))
        background = if (selected) {
            UiKit.roundedDrawable(UiKit.BG_SURFACE_ELEVATED, 12, this@SetupActivity, UiKit.BORDER_SUBTLE)
        } else {
            UiKit.rippleDrawable(this@SetupActivity, Color.TRANSPARENT, 12)
        }
        isClickable = true
        isFocusable = true
        contentDescription = if (selected) "$label, tab terpilih" else label
        setOnClickListener { onClick() }

        addView(
            ImageView(this@SetupActivity).apply {
                setImageResource(iconRes)
                imageTintList = ColorStateList.valueOf(if (selected) UiKit.ACCENT_PRIMARY else UiKit.TEXT_SECONDARY)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    bottomMargin = dp(3)
                }
            },
        )
        addView(
            TextView(this@SetupActivity).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.create(Typeface.DEFAULT, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (selected) UiKit.TEXT_PRIMARY else UiKit.TEXT_SECONDARY)
            },
        )
    }

    private fun launchFloatingOverlay() {
        when (viewModel.startOverlayWithStatus()) {
            OverlayStartStatus.STARTED -> toast("Kontrol mengambang dimulai")
            OverlayStartStatus.OVERLAY_PERMISSION_MISSING -> {
                toast("Aktifkan izin overlay terlebih dahulu")
                switchMainTab(MainTab.LAINNYA)
            }
            OverlayStartStatus.RUNTIME_NOT_CONFIGURED -> toast("Runtime kontrol belum dikonfigurasi")
            OverlayStartStatus.START_FAILED -> toast("Gagal memulai layanan overlay")
        }
    }

    private fun openSchedulePicker(status: SetupStatus) {
        val current = status.scheduleConfig
        TimePickerDialog(
            this,
            R.style.Theme_FinalsLR_Dialog,
            { _, hourOfDay, minute ->
                val saved = viewModel.updateDailySchedule(hourOfDay, minute, enabled = true)
                if (saved != null) {
                    toast("Jadwal aktif pukul %02d:%02d (%s)".format(saved.hour, saved.minute, saved.timezone))
                    refreshStatus()
                }
            },
            current?.hour ?: 6,
            current?.minute ?: 0,
            true,
        ).show()
    }

    private fun showSingleProfileActionsDialog(selected: ProfileEntity) {
        UiKit.dialogBuilder(this)
            .setTitle(selected.displayName)
            .setMessage("ID: ${selected.profileId}\nSHA-256: ${selected.fileHash.take(16)}…\nStatus: ${if (selected.enabled) "AKTIF" else "NONAKTIF"}")
            .setPositiveButton(if (selected.enabled) "Nonaktifkan" else "Aktifkan") { _, _ ->
                screenScope.launch {
                    viewModel.toggleProfileEnabled(selected.profileId)
                    refreshStatus()
                }
            }
            .setNegativeButton("Hapus dari brankas") { _, _ ->
                UiKit.dialogBuilder(this)
                    .setTitle("Hapus profil ${selected.displayName}?")
                    .setMessage("Profil dihapus dari brankas aplikasi dan tidak bisa dikembalikan dari FinalsLR.")
                    .setNegativeButton("Batal", null)
                    .setPositiveButton("Hapus Profil") { _, _ ->
                        screenScope.launch {
                            viewModel.deleteImportedProfile(selected.profileId)
                            toast("Profil ${selected.displayName} dihapus dari brankas aplikasi")
                            refreshStatus()
                        }
                    }
                    .show()
            }
            .setNeutralButton("Tutup", null)
            .show()
    }

    private fun countReadyPermissions(status: SetupStatus): Int = listOf(
        status.rootGranted == true,
        status.overlayGranted,
        status.notificationsGranted,
        status.batteryOptimizationExempt,
    ).count { it }

    private fun stylePill(
        view: TextView,
        text: String,
        positive: Boolean,
    ) {
        view.text = text
        view.setTextColor(if (positive) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT)
        view.background = UiKit.roundedDrawable(
            if (positive) UiKit.ACCENT_MUTED else UiKit.WARNING_BG,
            999,
            this,
        )
    }

    private fun runDryRunDialog() {
        screenScope.launch {
            val report = viewModel.runSafeDryRun()
            val summary = buildString {
                append("Profil uji: ").append(report.profileId.value).append("\n")
                append("Status: ").append(if (report.succeeded) "BERHASIL" else "GAGAL (${report.errorCode})").append("\n")
                append("Tap terencana (tidak dikirim): ").append(report.plannedTaps.size).append("\n")
                append("Urutan state (${report.states.size}):\n")
                append(report.states.joinToString(" → ") { it.name })
            }
            UiKit.dialogBuilder(this@SetupActivity)
                .setTitle("Hasil uji aman (Dry-Run)")
                .setMessage(summary)
                .setPositiveButton("Tutup", null)
                .show()
        }
    }

    private fun showSelectedProfileFolder(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        runCatching { contentResolver.takePersistableUriPermission(treeUri, flags) }
        screenScope.launch {
            val discovered = viewModel.scanProfileTree(treeUri)
            if (discovered.isEmpty()) {
                UiKit.dialogBuilder(this@SetupActivity)
                    .setTitle("Profil tidak ditemukan")
                    .setMessage("Tidak ditemukan berkas ${SetupViewModel.EXPECTED_PROFILE_FILENAME} di dalam folder tersebut atau subfoldernya.")
                    .setPositiveButton("Tutup", null)
                    .show()
                return@launch
            }
            val existingCount = viewModel.listImportedProfiles().size
            val previewNames = discovered.take(12).joinToString("\n") { "• ${it.displayName}" } +
                if (discovered.size > 12) "\n…dan ${discovered.size - 12} folder lainnya" else ""
            val runSync: (Boolean) -> Unit = { replaceExisting ->
                screenScope.launch {
                    val summary = viewModel.importProfileFolders(discovered, replaceExisting = replaceExisting)
                    val baseMsg = if (summary.removedCount > 0) {
                        "${summary.importedCount} profil disinkronkan (${summary.removedCount} profil lama dihapus)."
                    } else {
                        "${summary.importedCount} profil berhasil diimpor terenkripsi."
                    }
                    val msg = if (summary.failedFolders.isEmpty()) {
                        baseMsg
                    } else {
                        "$baseMsg ${summary.failedFolders.size} gagal: ${summary.failedFolders.joinToString()}"
                    }
                    toast(msg)
                    refreshStatus()
                }
            }
            val builder = UiKit.dialogBuilder(this@SetupActivity)
                .setTitle("Impor ${discovered.size} profil?")
                .setNegativeButton("Batal", null)
            if (existingCount > 0) {
                builder.setMessage(
                    "Isi berkas rahasia tidak ditampilkan. Pilih 'Ganti & sinkronkan' agar isi brankas dan antrean persis mengikuti folder ini ($existingCount profil lama diganti):\n\n$previewNames",
                )
                    .setPositiveButton("Ganti & sinkronkan") { _, _ -> runSync(true) }
                    .setNeutralButton("Tambahkan saja") { _, _ -> runSync(false) }
            } else {
                builder.setMessage(
                    "Isi berkas rahasia tidak ditampilkan. Salinan terenkripsi akan disimpan ke brankas aplikasi:\n\n$previewNames",
                )
                    .setPositiveButton("Impor semua") { _, _ -> runSync(true) }
            }
            builder.show()
        }
    }

    private fun showHistoryDialog() {
        screenScope.launch {
            val runs = viewModel.recentRuns()
            val message = if (runs.isEmpty()) {
                "Belum ada catatan eksekusi tugas."
            } else {
                runs.joinToString("\n\n") { run ->
                    val outcome = if (run.succeeded) "SELESAI" else "GAGAL (${run.errorCode ?: "UNKNOWN"} @ ${run.failureState ?: "-"})"
                    "${run.localDate} · ${run.profileId} · ${run.taskType}\n$outcome"
                }
            }
            UiKit.dialogBuilder(this@SetupActivity)
                .setTitle("Riwayat eksekusi terbaru")
                .setMessage(message)
                .setPositiveButton("Tutup", null)
                .show()
        }
    }

    private fun showUpdateSettingsDialog() {
        val current = viewModel.updateSettings()
        val padH = dp(20)
        val padV = dp(12)
        val (urlGroup, urlInput) = UiKit.labeledInput(
            this,
            label = "URL Server Update",
            hint = "http://192.168.1.8:8787 atau https://…",
            initialValue = current.serverUrl,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        val (tokenGroup, tokenInput) = UiKit.labeledInput(
            this,
            label = "Token Server (Opsional)",
            hint = "Kosongkan untuk server LAN lokal",
            initialValue = current.bearerToken,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, padV, padH, 0)
            addView(urlGroup)
            addView(tokenGroup)
        }

        UiKit.dialogBuilder(this)
            .setTitle("Pengaturan Server Update")
            .setView(container)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                viewModel.saveUpdateSettings(urlInput.text.toString(), tokenInput.text.toString())
                    .onSuccess {
                        toast("URL server tersimpan: ${it.serverUrl}")
                        refreshStatus()
                    }
                    .onFailure { err ->
                        toast(err.message ?: "URL server tidak valid")
                    }
            }
            .show()
    }

    private fun checkAndShowUpdatesDialog() {
        if (viewModel.updateSettings().serverUrl.isBlank()) {
            toast("Isi URL server update terlebih dahulu")
            showUpdateSettingsDialog()
            return
        }
        toast("Memeriksa update dari server…")
        screenScope.launch {
            viewModel.checkServerUpdates()
                .onSuccess { check ->
                    val manifest = check.manifest
                    val apk = manifest.apk
                    val details = buildString {
                        append("Bot Pack (tanpa ganti APK):\n")
                        append("  Terpasang: v").append(check.currentPackVersion)
                        append(" · Server: v").append(manifest.packVersion)
                        if (check.packUpdateAvailable) append("  [TERSEDIA BARU]")
                        append("\n  Template: ").append(manifest.templates.size)
                        append(if (manifest.botConfig != null) " + Bot Config" else "")
                        append("\n\nAplikasi APK:\n")
                        if (apk == null) {
                            append("  Belum ada APK baru di server")
                        } else {
                            append("  Terpasang: #").append(check.currentApkVersionCode)
                            append(" · Server: v").append(apk.versionName).append(" (#").append(apk.versionCode).append(")")
                            if (check.apkUpdateAvailable) append("  [UPDATE TERSEDIA]")
                        }
                        if (manifest.releaseNotes.isNotBlank()) {
                            append("\n\nCatatan rilis:\n").append(manifest.releaseNotes)
                        }
                    }

                    val dialog = UiKit.dialogBuilder(this@SetupActivity)
                        .setTitle(
                            when {
                                check.apkUpdateAvailable || check.packUpdateAvailable -> "Update Tersedia dari Server"
                                else -> "Server Terhubung (Sudah Terbaru)"
                            },
                        )
                        .setMessage(details)
                        .setNeutralButton("Tutup", null)
                    if (check.packUpdateAvailable) {
                        dialog.setNegativeButton("Sinkronkan Bot Pack (v${manifest.packVersion})") { _, _ ->
                            screenScope.launch {
                                toast("Mengunduh & verifikasi SHA-256 Bot Pack…")
                                viewModel.syncBotPack(manifest)
                                    .onSuccess { res ->
                                        toast("Bot Pack v${res.packVersion} aktif (${res.updatedTemplatesCount} template)")
                                        refreshStatus()
                                    }
                                    .onFailure { err ->
                                        toast("Gagal sinkron Bot Pack: ${err.message}")
                                    }
                            }
                        }
                    }
                    if (apk != null && check.apkUpdateAvailable) {
                        dialog.setPositiveButton("Update APK v${apk.versionName}") { _, _ ->
                            screenScope.launch {
                                toast("Mengunduh APK & verifikasi SHA-256…")
                                viewModel.installApkUpdate(apk)
                                    .onSuccess { res ->
                                        if (res.succeeded) {
                                            toast("APK v${res.versionName} berhasil terpasang")
                                            refreshStatus()
                                        } else {
                                            toast("Gagal pasang APK: ${res.errorMessage}")
                                        }
                                    }
                                    .onFailure { err ->
                                        toast("Gagal download APK: ${err.message}")
                                    }
                            }
                        }
                    }

                    dialog.show()
                }
                .onFailure { err ->
                    UiKit.dialogBuilder(this@SetupActivity)
                        .setTitle("Gagal cek update")
                        .setMessage(err.message ?: "Tidak dapat terhubung ke server update")
                        .setPositiveButton("Tutup", null)
                        .show()
                }
        }
    }

    private fun dp(value: Int): Int = UiKit.dp(this, value)

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val REQUEST_NOTIFICATIONS = 1001
        const val REQUEST_PROFILE_FOLDER = 1002
        const val REQUEST_LOG_EXPORT = 1003
    }
}
