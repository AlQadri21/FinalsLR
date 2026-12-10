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
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.ui.common.UiKit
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
            val top = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetTop
            }
            v.setPadding(baseL, baseT + top, baseR, baseB)
            insets
        }
    }

    private fun applyBottomBarInsets(target: View) {
        val baseL = dp(14)
        val baseT = dp(8)
        val baseR = dp(14)
        val baseB = dp(10)
        target.setOnApplyWindowInsetsListener { v, insets ->
            val bottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            v.setPadding(baseL, baseT, baseR, baseB + bottom)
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
     * Satu menu Kontrol (pola PGTools): satu halaman scroll berisi
     * MODE BOT > OVERLAY > AUTO BOT > JADWAL > KALIBRASI, tanpa tab fitur.
     */
    private fun renderKontrolTab(status: SetupStatus, readyCount: Int) {
        pageBody.addView(sectionHeader("MODE BOT"))
        val modeCard = UiKit.groupedCard(this, bottomMarginDp = 14)
        BotMode.entries.forEachIndexed { index, mode ->
            if (index > 0) modeCard.addView(UiKit.rowDivider(this))
            val active = mode == status.botMode
            modeCard.addView(
                UiKit.settingRow(
                    this,
                    title = mode.label,
                    subtitle = if (mode.runnable) {
                        mode.description
                    } else {
                        "${mode.description}. Belum siap, ditolak aman (fail-closed)."
                    },
                    trailingText = when {
                        active -> "AKTIF"
                        mode.runnable -> "Pilih"
                        else -> "Belum siap"
                    },
                    trailingColor = when {
                        active -> UiKit.ACCENT_PRIMARY
                        mode.runnable -> UiKit.TEXT_SECONDARY
                        else -> UiKit.WARNING_TEXT
                    },
                    showChevron = false,
                    enabled = mode.runnable,
                ) {
                    if (!active) {
                        viewModel.setBotMode(mode)
                        toast("Mode bot: ${mode.label}")
                        refreshStatus()
                    }
                },
            )
        }
        pageBody.addView(modeCard)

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
                    title = "Jalankan Bot Semua Akun",
                    subtitle = "Proses berurutan seluruh profil aktif di latar belakang",
                    trailingText = "Mulai",
                    trailingColor = UiKit.ACCENT_PRIMARY,
                ) {
                    if (viewModel.startBackgroundBot()) {
                        toast("Bot background dimulai — memproses antrean akun aktif")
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
                    trailingText = "1.5 dtk · OTA",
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
            sched == null -> "Belum ada jadwal harian diatur"
            sched.enabled -> "Berjalan otomatis setiap hari (%s)".format(sched.timezone)
            else -> "Terakhir diatur pukul %02d:%02d (%s)".format(sched.hour, sched.minute, sched.timezone)
        }
        val jadwalCard = UiKit.groupedCard(this, bottomMarginDp = 14).apply {
            addView(
                UiKit.settingRow(
                    this@SetupActivity,
                    title = "Status Jadwal Harian",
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
                    subtitle = "Satu zip: applog, script-log, dan settings.txt",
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
                    viewModel.clearBotLog()
                    toast("Log bot dibersihkan")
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

    private fun copyBotLog() {
        val text = viewModel.readBotLogTail()
        if (text.isBlank()) {
            toast("Log bot masih kosong")
            return
        }
        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
        clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("FinalsLR bot log", text))
        toast("Log bot tersalin")
    }

    private fun showBotLogDialog() {
        val text = viewModel.readBotLogTail().ifBlank { "(log bot masih kosong)" }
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
            .setTitle("Log Bot")
            .setView(scroll)
            .setPositiveButton("Salin") { _, _ -> copyBotLog() }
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
                    title = "Root Magisk",
                    trailingText = if (status.rootGranted == true) "Aktif" else "Perlu Izin",
                    trailingColor = if (status.rootGranted == true) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT,
                ) {
                    if (status.rootGranted != true) {
                        toast("Izinkan akses Superuser untuk com.finals.lr di Magisk Manager")
                    } else {
                        toast("Akses root Magisk aktif")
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
                iconRes = R.drawable.ic_log,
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
                minimumHeight = dp(44)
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
                    "Start, tampilkan kontrol mengambang"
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
                    text = if (botRunning) "Stop" else "Start"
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
                screenScope.launch {
                    viewModel.deleteImportedProfile(selected.profileId)
                    toast("Profil ${selected.displayName} dihapus dari brankas aplikasi")
                    refreshStatus()
                }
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
                        .setPositiveButton("Sinkronkan Bot Pack (v${manifest.packVersion})") { _, _ ->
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
                        .setNeutralButton("Tutup", null)

                    if (apk != null && check.apkUpdateAvailable) {
                        dialog.setNegativeButton("Update APK v${apk.versionName}") { _, _ ->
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
