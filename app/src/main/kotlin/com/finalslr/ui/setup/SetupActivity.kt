package com.finals.lr.ui.setup

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.finals.lr.ui.common.UiKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SetupActivity : Activity() {
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var viewModel: SetupViewModel
    private lateinit var chipsContainer: LinearLayout
    private lateinit var profileSummaryText: TextView
    private lateinit var scheduleSummaryText: TextView
    private lateinit var updateSummaryText: TextView
    private lateinit var readinessBadge: TextView
    private var lastStatus: SetupStatus? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        viewModel = SetupViewModel(this)
        window.statusBarColor = UiKit.BG_CANVAS
        window.navigationBarColor = UiKit.BG_CANVAS
        buildScreen()
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::chipsContainer.isInitialized) refreshStatus()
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
        } else {
            refreshStatus()
        }
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(UiKit.BG_CANVAS)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        UiKit.applySafeInsets(root)
        scroll.addView(root)
        setContentView(scroll)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = UiKit.dp(this@SetupActivity, 14) }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(UiKit.heading(this, "FinalsLR", 26f))
        titleCol.addView(UiKit.subtitle(this, "Manajemen profil & otomasi LINE Rangers", 2))
        readinessBadge = UiKit.pillBadge(this, "MEMERIKSA…")
        headerRow.addView(titleCol)
        headerRow.addView(readinessBadge)
        root.addView(headerRow)

        val readinessCard = UiKit.card(this).apply {
            addView(UiKit.cardTitle(this@SetupActivity, "KESIAPAN PERANGKAT"))
            chipsContainer = LinearLayout(this@SetupActivity).apply {
                orientation = LinearLayout.VERTICAL
            }
            addView(chipsContainer)
            addView(UiKit.subtitle(this@SetupActivity, "Ketuk indikator izin yang belum aktif untuk membukanya langsung.", 8))
        }
        root.addView(readinessCard)

        val profileCard = UiKit.card(this).apply {
            addView(UiKit.cardTitle(this@SetupActivity, "BRANKAS PROFIL TERENKRIPSI"))
            profileSummaryText = UiKit.subtitle(this@SetupActivity, "Memuat ringkasan profil…", 0)
            addView(profileSummaryText)
            addView(UiKit.primaryButton(this@SetupActivity, "Pilih folder keseluruhan profil") {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),
                    REQUEST_PROFILE_FOLDER,
                )
            })
            addView(UiKit.secondaryButton(this@SetupActivity, "Kelola profil tersimpan") {
                showProfilesDialog()
            })
        }
        root.addView(profileCard)

        val scheduleCard = UiKit.card(this).apply {
            addView(UiKit.cardTitle(this@SetupActivity, "JADWAL & KALIBRASI"))
            scheduleSummaryText = UiKit.subtitle(this@SetupActivity, "Jadwal: belum diatur", 0)
            addView(scheduleSummaryText)
            addView(UiKit.secondaryButton(this@SetupActivity, "Atur jam jadwal harian") {
                val current = lastStatus?.scheduleConfig
                TimePickerDialog(
                    this@SetupActivity,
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
            })
            addView(UiKit.secondaryButton(this@SetupActivity, "Nonaktifkan jadwal harian") {
                val current = lastStatus?.scheduleConfig
                val saved = viewModel.updateDailySchedule(current?.hour ?: 6, current?.minute ?: 0, enabled = false)
                if (saved != null) {
                    toast("Jadwal harian dinonaktifkan")
                    refreshStatus()
                }
            })
            addView(UiKit.secondaryButton(this@SetupActivity, "Kalibrasi template & alur tugas") {
                startActivity(Intent(this@SetupActivity, CalibrationActivity::class.java))
            })
        }
        root.addView(scheduleCard)

        val updateCard = UiKit.card(this).apply {
            addView(UiKit.cardTitle(this@SetupActivity, "UPDATE DARI SERVER (OTA)"))
            updateSummaryText = UiKit.subtitle(this@SetupActivity, "Memuat info update…", 0)
            addView(updateSummaryText)
            addView(UiKit.secondaryButton(this@SetupActivity, "Atur URL Server Update") {
                showUpdateSettingsDialog()
            })
            addView(UiKit.primaryButton(this@SetupActivity, "Cek & Sinkronkan Update") {
                checkAndShowUpdatesDialog()
            })
        }
        root.addView(updateCard)

        val controlCard = UiKit.card(this, bottomMarginDp = 4).apply {
            addView(UiKit.cardTitle(this@SetupActivity, "KONTROL & DIAGNOSTIK"))
            addView(UiKit.primaryButton(this@SetupActivity, "Tampilkan kontrol mengambang") {
                when (viewModel.startOverlayWithStatus()) {
                    OverlayStartStatus.STARTED -> toast("Kontrol mengambang dimulai")
                    OverlayStartStatus.OVERLAY_PERMISSION_MISSING -> toast("Aktifkan izin overlay terlebih dahulu")
                    OverlayStartStatus.RUNTIME_NOT_CONFIGURED -> toast("Runtime kontrol belum dikonfigurasi")
                    OverlayStartStatus.START_FAILED -> toast("Gagal memulai layanan overlay")
                }
            })
            addView(UiKit.secondaryButton(this@SetupActivity, "Jalankan Bot Semua Akun (Background)") {
                if (viewModel.startBackgroundBot()) {
                    toast("Bot background dimulai — memproses antrean akun aktif")
                } else {
                    toast("Gagal memulai bot background")
                }
            })
            addView(UiKit.dangerButton(this@SetupActivity, "Hentikan Bot Background") {
                viewModel.stopBackgroundBot()
                toast("Sinyal henti dikirim ke bot background")
            })
            addView(UiKit.secondaryButton(this@SetupActivity, "Uji aman (Dry-Run tanpa buka game)") {
                runDryRunDialog()
            })
            addView(UiKit.secondaryButton(this@SetupActivity, "Riwayat eksekusi & log error") {
                showHistoryDialog()
            })
        }
        root.addView(controlCard)
    }

    private fun refreshStatus() {
        screenScope.launch {
            val status = viewModel.loadStatus()
            lastStatus = status

            val readyCount = listOf(
                status.rootGranted == true,
                status.overlayGranted,
                status.notificationsGranted,
                status.batteryOptimizationExempt,
            ).count { it }
            readinessBadge.text = "$readyCount/4 SIAP"
            readinessBadge.setTextColor(if (readyCount == 4) UiKit.ACCENT_PRIMARY else UiKit.WARNING_TEXT)
            readinessBadge.background = UiKit.roundedDrawable(
                if (readyCount == 4) UiKit.ACCENT_MUTED else UiKit.WARNING_BG,
                999,
                this@SetupActivity,
            )

            renderPermissionChips(status)

            profileSummaryText.text = if (status.importedProfilesCount > 0) {
                "${status.enabledProfilesCount}/${status.importedProfilesCount} profil aktif · " +
                    "${status.calibratedTemplatesCount} template · ${status.configuredTasksCount} tugas · " +
                    "${status.failureScreenshotsCount} screenshot error"
            } else {
                "Belum ada profil diimpor. Pilih folder akun untuk mengimpor sekaligus."
            }

            val sched = status.scheduleConfig
            scheduleSummaryText.text = when {
                sched == null -> "Jadwal harian: belum diatur"
                sched.enabled -> "Jadwal aktif: %02d:%02d (%s)".format(sched.hour, sched.minute, sched.timezone)
                else -> "Jadwal nonaktif (%02d:%02d %s)".format(sched.hour, sched.minute, sched.timezone)
            }

            val serverLabel = if (status.updateServerUrl.isBlank()) "belum diatur" else status.updateServerUrl
            updateSummaryText.text = "App v${status.appVersionName} (#${status.appVersionCode}) · " +
                "Bot Pack v${status.installedPackVersion} · Server: $serverLabel"
        }
    }

    private fun renderPermissionChips(status: SetupStatus) {
        chipsContainer.removeAllViews()
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = UiKit.dp(this@SetupActivity, 8) }
        }
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }

        row1.addView(
            UiKit.statusChip(this, "Root Magisk", status.rootGranted == true) {
                if (status.rootGranted != true) {
                    toast("Izinkan akses Superuser untuk com.finals.lr di Magisk Manager")
                } else {
                    toast("Akses root Magisk aktif")
                }
            },
            chipParams(endMargin = true),
        )
        row1.addView(
            UiKit.statusChip(this, "Overlay", status.overlayGranted) {
                runCatching { startActivity(viewModel.overlayPermissionIntent()) }
                    .onFailure { toast("Pengaturan overlay tidak tersedia") }
            },
            chipParams(endMargin = false),
        )
        row2.addView(
            UiKit.statusChip(this, "Notifikasi", status.notificationsGranted) {
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                } else {
                    toast("Notifikasi sudah aktif")
                }
            },
            chipParams(endMargin = true),
        )
        row2.addView(
            UiKit.statusChip(this, "Bebas Baterai", status.batteryOptimizationExempt) {
                runCatching { startActivity(viewModel.batteryOptimizationIntent()) }
                    .onFailure { toast("Buka pengaturan baterai secara manual") }
            },
            chipParams(endMargin = false),
        )

        chipsContainer.addView(row1)
        chipsContainer.addView(row2)
    }

    private fun chipParams(endMargin: Boolean) =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            if (endMargin) marginEnd = UiKit.dp(this@SetupActivity, 8)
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
            AlertDialog.Builder(this@SetupActivity)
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
                AlertDialog.Builder(this@SetupActivity)
                    .setTitle("Profil tidak ditemukan")
                    .setMessage("Tidak ditemukan berkas ${SetupViewModel.EXPECTED_PROFILE_FILENAME} di dalam folder tersebut atau subfolder langsungnya.")
                    .setPositiveButton("Tutup", null)
                    .show()
                return@launch
            }
            val previewNames = discovered.take(12).joinToString("\n") { "• ${it.displayName}" } +
                if (discovered.size > 12) "\n…dan ${discovered.size - 12} folder lainnya" else ""
            AlertDialog.Builder(this@SetupActivity)
                .setTitle("Impor ${discovered.size} profil?")
                .setMessage("Isi berkas rahasia tidak ditampilkan. Salinan terenkripsi akan disimpan ke brankas aplikasi:\n\n$previewNames")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Impor semua") { _, _ ->
                    screenScope.launch {
                        val summary = viewModel.importProfileFolders(discovered)
                        val msg = if (summary.failedFolders.isEmpty()) {
                            "${summary.importedCount} profil berhasil diimpor terenkripsi."
                        } else {
                            "${summary.importedCount} berhasil, ${summary.failedFolders.size} gagal: ${summary.failedFolders.joinToString()}"
                        }
                        toast(msg)
                        refreshStatus()
                    }
                }
                .show()
        }
    }

    private fun showProfilesDialog() {
        screenScope.launch {
            val profiles = viewModel.listImportedProfiles()
            if (profiles.isEmpty()) {
                toast("Belum ada profil tersimpan")
                return@launch
            }
            val items = profiles.map { p ->
                val stateLabel = if (p.enabled) "AKTIF" else "NONAKTIF"
                "${p.displayName} (${p.profileId}) · $stateLabel · ${p.fileHash.take(8)}…"
            }.toTypedArray()
            AlertDialog.Builder(this@SetupActivity)
                .setTitle("Profil tersimpan (${profiles.size})")
                .setItems(items) { _, index ->
                    val selected = profiles[index]
                    AlertDialog.Builder(this@SetupActivity)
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
                .setPositiveButton("Tutup", null)
                .show()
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
            AlertDialog.Builder(this@SetupActivity)
                .setTitle("Riwayat eksekusi terbaru")
                .setMessage(message)
                .setPositiveButton("Tutup", null)
                .show()
        }
    }

    private fun showUpdateSettingsDialog() {
        val current = viewModel.updateSettings()
        val pad = UiKit.dp(this, 16)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad / 2, pad, 0)
        }
        val urlInput = EditText(this).apply {
            hint = "http://192.168.1.4:8787 atau https://…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(current.serverUrl)
        }
        val tokenInput = EditText(this).apply {
            hint = "Token server (opsional untuk LAN)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(current.bearerToken)
        }
        container.addView(urlInput)
        container.addView(tokenInput)

        AlertDialog.Builder(this)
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

                    val dialog = AlertDialog.Builder(this@SetupActivity)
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
                    AlertDialog.Builder(this@SetupActivity)
                        .setTitle("Gagal cek update")
                        .setMessage(err.message ?: "Tidak dapat terhubung ke server update")
                        .setPositiveButton("Tutup", null)
                        .show()
                }
        }
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val REQUEST_NOTIFICATIONS = 1001
        const val REQUEST_PROFILE_FOLDER = 1002
    }
}
