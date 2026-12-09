package com.finals.lr.ui.setup

import com.finals.lr.domain.model.DisplayProfiles

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.OpenableColumns
import android.provider.Settings
import com.finals.lr.FinalsLRApplication
import com.finals.lr.data.db.ProfileEntity
import com.finals.lr.data.db.TaskRunEntity
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.runner.DryRunReport
import com.finals.lr.domain.runner.SafeDryRunSimulator
import com.finals.lr.platform.root.MagiskRootShell
import com.finals.lr.platform.root.RootAccessResult
import com.finals.lr.platform.root.RootStatusChecker
import com.finals.lr.scheduler.ScheduleConfig
import com.finals.lr.ui.overlay.FloatingOverlayService
import com.finals.lr.ui.overlay.OverlayRuntime
import com.finals.lr.update.ApkInstallResult
import com.finals.lr.update.PackSyncResult
import com.finals.lr.update.RemoteApkArtifact
import com.finals.lr.update.UpdateCheckResult
import com.finals.lr.update.UpdateManifest
import com.finals.lr.update.UpdateSettings
import com.finals.lr.update.UpdateUrlValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.ZoneId

data class SetupStatus(
    val rootGranted: Boolean?,
    val overlayGranted: Boolean,
    val notificationsGranted: Boolean,
    val batteryOptimizationExempt: Boolean,
    val importedProfilesCount: Int = 0,
    val enabledProfilesCount: Int = 0,
    val calibratedTemplatesCount: Int = 0,
    val configuredTasksCount: Int = 0,
    val failureScreenshotsCount: Int = 0,
    val scheduleConfig: ScheduleConfig? = null,
    val updateServerUrl: String = "",
    val installedPackVersion: Int = 0,
    val appVersionName: String = "0.1.0",
    val appVersionCode: Long = 1L,
    val botMode: BotMode = BotMode.NEW,
    val overlayEnabled: Boolean = false,
)

enum class OverlayStartStatus {
    STARTED,
    OVERLAY_PERMISSION_MISSING,
    RUNTIME_NOT_CONFIGURED,
    START_FAILED,
}

class SetupViewModel(context: Context) {
    private val appContext = context.applicationContext
    private val container = (appContext as? FinalsLRApplication)?.container

    suspend fun loadStatus(): SetupStatus {
        val rootGranted = withContext(Dispatchers.IO) {
            runCatching {
                val checker = container?.rootStatusChecker
                if (checker != null) {
                    checker.check() == RootAccessResult.Granted
                } else {
                    MagiskRootShell().use { shell ->
                        RootStatusChecker(shell).check() == RootAccessResult.Granted
                    }
                }
            }.getOrDefault(false)
        }
        val profiles = withContext(Dispatchers.IO) {
            runCatching { container?.database?.profileDao()?.getAll().orEmpty() }.getOrDefault(emptyList())
        }
        val templatesCount = withContext(Dispatchers.IO) {
            runCatching {
                container?.ensureBundledTemplatesInstalled()
                val landscape = container?.templateRepository?.list(DisplayProfiles.LANDSCAPE_PROFILE)?.size ?: 0
                val portrait = container?.templateRepository?.list(DisplayProfiles.PORTRAIT_PROFILE)?.size ?: 0
                landscape + portrait
            }.getOrDefault(0)
        }
        val tasksCount = withContext(Dispatchers.IO) {
            runCatching { container?.configuredTaskDefinitions()?.size ?: 0 }.getOrDefault(0)
        }
        val failureShotsCount = withContext(Dispatchers.IO) {
            runCatching {
                container?.failureCaptureDirectory?.listFiles()
                    ?.count { it.isFile && it.name.endsWith(".png") } ?: 0
            }.getOrDefault(0)
        }
        val scheduleConfig = withContext(Dispatchers.IO) {
            runCatching { container?.dailyScheduler?.currentConfig() }.getOrNull()
        }
        val otaSettings = withContext(Dispatchers.IO) {
            runCatching { container?.updateSettingsStore?.load() }.getOrNull() ?: UpdateSettings()
        }
        val pkgInfo = runCatching {
            appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        }.getOrNull()
        return SetupStatus(
            rootGranted = rootGranted,
            overlayGranted = Settings.canDrawOverlays(appContext),
            notificationsGranted = Build.VERSION.SDK_INT < 33 ||
                appContext.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED,
            batteryOptimizationExempt = (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .isIgnoringBatteryOptimizations(appContext.packageName),
            importedProfilesCount = profiles.size,
            enabledProfilesCount = profiles.count { it.enabled },
            calibratedTemplatesCount = templatesCount,
            configuredTasksCount = tasksCount,
            failureScreenshotsCount = failureShotsCount,
            scheduleConfig = scheduleConfig,
            updateServerUrl = otaSettings.serverUrl,
            installedPackVersion = otaSettings.installedPackVersion,
            appVersionName = pkgInfo?.versionName ?: "0.1.0",
            appVersionCode = pkgInfo?.longVersionCode ?: 1L,
            botMode = runCatching { container?.currentAutoBotConfig()?.mode }.getOrNull() ?: BotMode.NEW,
            overlayEnabled = runCatching { container?.overlayEnabled() }.getOrNull() ?: false,
        )
    }

    /** Simpan pilihan mode lokal; mengalahkan mode dari bot-config OTA. */
    fun setBotMode(mode: BotMode) {
        container?.setLocalBotMode(mode)
    }

    fun overlayPermissionIntent(): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${appContext.packageName}"))

    fun batteryOptimizationIntent(): Intent =
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)

    /**
     * Saklar overlay ON/OFF ala PGTools: terpisah dari Bot Start/Stop dan
     * keluar aplikasi. OFF hanya menyembunyikan overlay; bot yang sedang
     * jalan tidak dihentikan paksa.
     */
    fun setOverlayEnabled(enabled: Boolean): OverlayStartStatus {
        container?.setOverlayEnabled(enabled)
        return if (enabled) {
            if (FloatingOverlayService.isRunning) {
                val intent = Intent(appContext, FloatingOverlayService::class.java)
                    .setAction(FloatingOverlayService.ACTION_SHOW)
                runCatching { appContext.startService(intent) }
                OverlayStartStatus.STARTED
            } else {
                startOverlayWithStatus()
            }
        } else {
            if (FloatingOverlayService.isRunning) {
                val intent = Intent(appContext, FloatingOverlayService::class.java)
                    .setAction(FloatingOverlayService.ACTION_HIDE)
                runCatching { appContext.startService(intent) }
            }
            OverlayStartStatus.STARTED
        }
    }

    fun overlayEnabledPref(): Boolean = container?.overlayEnabled() ?: false

    /** Keluar aplikasi: hentikan layanan overlay juga, terpisah dari saklar OFF. */
    fun exitApp() {
        com.finals.lr.automation.bot.BotLog.log("APP", "Keluar aplikasi dari menu Kontrol")
        runCatching {
            appContext.stopService(Intent(appContext, FloatingOverlayService::class.java))
        }
    }

    fun readBotLogTail(): String {
        com.finals.lr.automation.bot.BotLog.flushBlocking()
        return com.finals.lr.automation.bot.BotLog.readTail()
    }

    fun clearBotLog() {
        com.finals.lr.automation.bot.BotLog.clear()
        com.finals.lr.automation.bot.BotLog.log("LOG", "Log dibersihkan dari menu Kontrol")
    }

    fun startOverlay(): Boolean = startOverlayWithStatus() == OverlayStartStatus.STARTED

    fun startOverlayWithStatus(): OverlayStartStatus {
        if (!Settings.canDrawOverlays(appContext)) {
            return OverlayStartStatus.OVERLAY_PERMISSION_MISSING
        }
        if (OverlayRuntime.factory == null) {
            return OverlayStartStatus.RUNTIME_NOT_CONFIGURED
        }
        val intent = Intent(appContext, FloatingOverlayService::class.java)
        return runCatching {
            appContext.startForegroundService(intent)
            OverlayStartStatus.STARTED
        }.getOrDefault(OverlayStartStatus.START_FAILED)
    }

    fun resolveDocumentFileName(uri: Uri): String? =
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) cursor.getString(index) else null
            }

    suspend fun scanProfileTree(treeUri: Uri): List<DiscoveredProfileFolder> = withContext(Dispatchers.IO) {
        DocumentTreeProfileScanner(appContext.contentResolver).scan(treeUri)
    }

    suspend fun importProfileFolders(
        folders: List<DiscoveredProfileFolder>,
        replaceExisting: Boolean = true,
    ): FolderImportSummary = withContext(Dispatchers.IO) {
        val activeContainer = requireNotNull(container) { "Aplikasi belum diinisialisasi" }
        val dao = activeContainer.database.profileDao()
        ProfileFolderSyncer(
            listExistingIds = { dao.getAll().map { it.profileId } },
            importOne = { folder ->
                val manifest = appContext.contentResolver.openInputStream(folder.xmlUri)?.use { stream ->
                    activeContainer.importer.importDocument(
                        profileId = folder.profileId,
                        displayName = folder.displayName,
                        documentName = EXPECTED_PROFILE_FILENAME,
                        input = stream,
                    )
                } ?: throw IllegalStateException("Gagal membuka berkas")
                ProfileEntity(
                    profileId = manifest.profileId.value,
                    displayName = manifest.displayName,
                    fileHash = manifest.fileHash,
                    enabled = true,
                    importedAtEpochMillis = manifest.importedAtEpochMillis,
                )
            },
            upsertProfile = { entity -> dao.upsert(entity) },
            deleteProfile = { id ->
                dao.delete(id)
                activeContainer.vault.deleteProfile(ProfileId(id))
            },
            resetQueueSelection = { activeContainer.profileQueue.resetSelection() },
            clearLastSwitchedProfile = { activeContainer.clearLastSwitchedProfile() },
        ).sync(folders, replaceExisting = replaceExisting)
    }

    suspend fun importSelectedProfile(
        uri: Uri,
        profileIdRaw: String,
        displayName: String,
    ): Result<ProfileEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val activeContainer = requireNotNull(container) { "Aplikasi belum diinisialisasi" }
            val fileName = resolveDocumentFileName(uri)
                ?: throw IllegalArgumentException("Nama berkas tidak terbaca")
            require(fileName == EXPECTED_PROFILE_FILENAME) {
                "Berkas harus bernama $EXPECTED_PROFILE_FILENAME"
            }
            val profileId = ProfileId(profileIdRaw)
            val cleanName = displayName.trim().ifBlank { profileId.value }
            val manifest = appContext.contentResolver.openInputStream(uri)?.use { stream ->
                activeContainer.importer.importDocument(profileId, cleanName, fileName, stream)
            } ?: throw IllegalStateException("Gagal membuka berkas terpilih")

            val entity = ProfileEntity(
                profileId = manifest.profileId.value,
                displayName = manifest.displayName,
                fileHash = manifest.fileHash,
                enabled = true,
                importedAtEpochMillis = manifest.importedAtEpochMillis,
            )
            activeContainer.database.profileDao().upsert(entity)
            entity
        }
    }

    suspend fun listImportedProfiles(): List<ProfileEntity> = withContext(Dispatchers.IO) {
        container?.database?.profileDao()?.getAll().orEmpty()
    }

    suspend fun toggleProfileEnabled(profileId: String): ProfileEntity? = withContext(Dispatchers.IO) {
        val dao = container?.database?.profileDao() ?: return@withContext null
        val existing = dao.getById(profileId) ?: return@withContext null
        val updated = existing.copy(enabled = !existing.enabled)
        dao.upsert(updated)
        updated
    }

    suspend fun deleteImportedProfile(profileId: String): Boolean = withContext(Dispatchers.IO) {
        val activeContainer = container ?: return@withContext false
        activeContainer.database.profileDao().delete(profileId)
        val deleted = activeContainer.vault.deleteProfile(ProfileId(profileId))
        if (activeContainer.profileQueue.currentProfileId?.value == profileId) {
            activeContainer.profileQueue.resetSelection()
            activeContainer.clearLastSwitchedProfile()
        }
        deleted
    }

    suspend fun recentRuns(limit: Int = 20): List<TaskRunEntity> = withContext(Dispatchers.IO) {
        container?.database?.taskRunDao()?.recent(limit).orEmpty()
    }

    suspend fun runSafeDryRun(): DryRunReport = withContext(Dispatchers.Default) {
        SafeDryRunSimulator(
            frameProvider = { Bitmap.createBitmap(DisplayProfiles.PORTRAIT_WIDTH, DisplayProfiles.PORTRAIT_HEIGHT, Bitmap.Config.ARGB_8888) },
        ).simulate()
    }

    fun startBackgroundBot(): Boolean {
        val intent = Intent(appContext, com.finals.lr.scheduler.ScheduledTaskService::class.java)
        return runCatching {
            appContext.startForegroundService(intent)
        }.isSuccess
    }

    fun stopBackgroundBot(): Boolean {
        val intent = Intent(appContext, com.finals.lr.scheduler.ScheduledTaskService::class.java)
        return runCatching {
            appContext.stopService(intent)
        }.getOrDefault(false)
    }

    fun updateDailySchedule(hour: Int, minute: Int, enabled: Boolean): ScheduleConfig? {
        val scheduler = container?.dailyScheduler ?: return null
        val config = ScheduleConfig(
            hour = hour,
            minute = minute,
            timezone = ZoneId.systemDefault().id,
            enabled = enabled,
        )
        scheduler.schedule(config)
        return config
    }

    fun updateSettings(): UpdateSettings =
        container?.updateSettingsStore?.load() ?: UpdateSettings()

    fun saveUpdateSettings(rawUrl: String, token: String): Result<UpdateSettings> = runCatching {
        val active = requireNotNull(container) { "Aplikasi belum diinisialisasi" }
        val cleanUrl = UpdateUrlValidator.normalizeAndValidate(rawUrl)
        val current = active.updateSettingsStore.load()
        val updated = current.copy(
            serverUrl = cleanUrl,
            bearerToken = token.trim(),
        )
        active.updateSettingsStore.save(updated)
        updated
    }

    suspend fun checkServerUpdates(): Result<UpdateCheckResult> = withContext(Dispatchers.IO) {
        runCatching {
            val active = requireNotNull(container) { "Aplikasi belum diinisialisasi" }
            val versionCode = appContext.packageManager
                .getPackageInfo(appContext.packageName, 0)
                .longVersionCode
            active.hybridOtaUpdater.checkForUpdates(versionCode)
        }
    }

    suspend fun syncBotPack(manifest: UpdateManifest): Result<PackSyncResult> = withContext(Dispatchers.IO) {
        runCatching {
            requireNotNull(container) { "Aplikasi belum diinisialisasi" }
                .hybridOtaUpdater
                .syncBotPack(manifest)
        }
    }

    suspend fun installApkUpdate(apk: RemoteApkArtifact): Result<ApkInstallResult> = withContext(Dispatchers.IO) {
        runCatching {
            requireNotNull(container) { "Aplikasi belum diinisialisasi" }
                .hybridOtaUpdater
                .downloadAndInstallApk(apk)
        }
    }

    companion object {
        const val EXPECTED_PROFILE_FILENAME = "_LINE_COCOS_PREF_KEY.xml"
    }
}
