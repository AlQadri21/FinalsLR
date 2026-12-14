package com.finals.lr

import com.finals.lr.domain.model.DisplayProfiles

import android.content.Context
import android.provider.Settings
import androidx.room.Room
import com.finals.lr.automation.bot.BotLog
import com.finals.lr.automation.bot.FeatureRunGate
import com.finals.lr.automation.bot.LineRangersAutoBot
import com.finals.lr.automation.bot.ModeRoutingTaskRunner
import com.finals.lr.automation.bot.NewConfig
import com.finals.lr.automation.bot.NewConfigStore
import com.finals.lr.automation.bot.RerollConfig
import com.finals.lr.automation.bot.RerollEngine
import com.finals.lr.automation.bot.RerollFeatureConfig
import com.finals.lr.automation.bot.RerollFeatureConfigStore
import com.finals.lr.automation.bot.RerollPack
import com.finals.lr.automation.bot.RerollTargetNames
import com.finals.lr.automation.bot.RerollTargetStore
import com.finals.lr.automation.bot.RootRerollSessionGateway
import com.finals.lr.automation.bot.PassiveTermsWatcher
import com.finals.lr.automation.ocr.MlKitOcrEngine
import com.finals.lr.automation.recovery.SafeRecoveryManager
import com.finals.lr.automation.template.BundledTemplateInstaller
import com.finals.lr.automation.template.OcclusionAwareTemplateMatcher
import com.finals.lr.automation.template.OpenCvTemplateMatcher
import com.finals.lr.automation.template.TemplateRepository
import com.finals.lr.data.db.AppDatabase
import com.finals.lr.data.db.DefaultRunLedger
import com.finals.lr.data.db.RoomTaskRunRepository
import com.finals.lr.data.vault.KeyStoreCipher
import com.finals.lr.data.vault.ProfileImporter
import com.finals.lr.data.vault.ProfileManifest
import com.finals.lr.data.vault.ProfileVault
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.runner.BotPacingConfig
import com.finals.lr.domain.runner.DailyTaskDependencies
import com.finals.lr.domain.runner.DailyTaskRunner
import com.finals.lr.domain.runner.FileTaskDefinitionStore
import com.finals.lr.domain.runner.ProfileRollback
import com.finals.lr.domain.runner.RootAndPermissionPreflight
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskDefinitionStore
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.domain.runner.TaskStateMachine
import com.finals.lr.domain.runner.TemplateResolver
import com.finals.lr.platform.game.FileSwapJournal
import com.finals.lr.platform.game.RootGameDataLocationVerifier
import com.finals.lr.platform.game.RootGameProcessController
import com.finals.lr.platform.game.RootInputController
import com.finals.lr.platform.game.RootScreenCapture
import com.finals.lr.platform.game.RootedProfileSwapStore
import com.finals.lr.platform.game.SafeProfileSwitcher
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.game.VaultPreparedProfileSource
import com.finals.lr.platform.game.VerifiedGameDataLocator
import com.finals.lr.platform.root.MagiskRootShell
import com.finals.lr.platform.root.QueryFocusedWindow
import com.finals.lr.platform.root.RootStatusChecker
import com.finals.lr.platform.root.isTermsOfUseWindowFocused
import com.finals.lr.scheduler.AlarmManagerScheduleAlarm
import com.finals.lr.scheduler.DailyScheduler
import com.finals.lr.scheduler.ProfileQueue
import com.finals.lr.scheduler.SharedPreferencesScheduleStore
import com.finals.lr.scheduler.TaskWorker
import com.finals.lr.ui.overlay.OverlayDependencies
import com.finals.lr.update.HybridOtaUpdater
import com.finals.lr.update.RemoteBotConfig
import com.finals.lr.update.RemoteBotConfigStore
import com.finals.lr.update.SharedPreferencesUpdateSettingsStore
import com.finals.lr.update.UpdateSettingsStore
import com.finals.lr.update.UrlConnectionUpdateHttpClient
import kotlinx.coroutines.CoroutineScope
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    init {
        BotLog.init(appContext)
    }

    val database: AppDatabase by lazy {
        Room.databaseBuilder(appContext, AppDatabase::class.java, "finalslr.db").build()
    }

    val vault: ProfileVault by lazy {
        ProfileVault(File(appContext.filesDir, "profile-vault"), KeyStoreCipher())
    }

    val importer: ProfileImporter by lazy { ProfileImporter(vault) }
    val rootShell: MagiskRootShell by lazy {
        MagiskRootShell(
            onEvent = { line -> BotLog.log("ROOT", line) },
            // Fokus HP: fallback su hanya di emulator terdeteksi; di HP
            // berhenti di su -t 0 agar penolakan Magisk tidak memicu prompt lagi.
            fallbackAllowed = { isEmulatorDevice() },
        )
    }

    private fun isEmulatorDevice(): Boolean {
        val metrics = appContext.resources.displayMetrics
        val w = metrics.widthPixels; val h = metrics.heightPixels
        if ((w == 720 && h == 1280) || (w == 1280 && h == 720)) return true
        val fp = android.os.Build.FINGERPRINT.orEmpty().lowercase()
        val model = android.os.Build.MODEL.orEmpty().lowercase()
        return fp.startsWith("generic") || fp.contains("emulator") || model.contains("emulator") ||
            model.contains("sdk_gphone") || android.os.Build.HARDWARE.orEmpty().lowercase().contains("ranchu")
    }
    val rootStatusChecker: RootStatusChecker by lazy { RootStatusChecker(rootShell) }
    val runLedger: DefaultRunLedger by lazy { DefaultRunLedger(RoomTaskRunRepository(database.taskRunDao())) }
    val profileQueue: ProfileQueue by lazy {
        ProfileQueue(
            database.profileDao(), runLedger,
            checkedIdsProvider = { if (newConfigStore.isCustomized()) newConfig().checkedAccountIds else null },
            skipDoneTodayProvider = { newConfig().skipDoneToday },
        )
    }
    val gameController: RootGameProcessController by lazy {
        RootGameProcessController(rootShell, postStopSettleMs = 1_000L)
    }
    val templateRepository: TemplateRepository by lazy { TemplateRepository(File(appContext.filesDir, "templates")) }
    val taskDefinitionStore: TaskDefinitionStore by lazy {
        FileTaskDefinitionStore(File(appContext.filesDir, "task-definitions.properties"))
    }
    val failureCaptureDirectory: File by lazy { File(appContext.filesDir, "failure-captures") }

    val remoteBotConfigStore: RemoteBotConfigStore by lazy {
        RemoteBotConfigStore(File(appContext.filesDir, "bot-config.json"))
    }

    val updateSettingsStore: UpdateSettingsStore by lazy {
        SharedPreferencesUpdateSettingsStore(appContext)
    }

    val otaApkDirectory: File by lazy {
        File(
            requireNotNull(appContext.getExternalFilesDir(null)) {
                "App-specific external storage is unavailable"
            },
            "ota-updates",
        )
    }

    val hybridOtaUpdater: HybridOtaUpdater by lazy {
        HybridOtaUpdater(
            httpClient = UrlConnectionUpdateHttpClient(),
            templateRepository = templateRepository,
            remoteConfigStore = remoteBotConfigStore,
            settingsStore = updateSettingsStore,
            rootShell = rootShell,
            otaApkDirectory = otaApkDirectory,
        )
    }

    val dailyScheduler: DailyScheduler by lazy {
        DailyScheduler(
            store = SharedPreferencesScheduleStore(appContext),
            alarm = AlarmManagerScheduleAlarm(appContext),
        )
    }

    private val dataLocator: VerifiedGameDataLocator by lazy {
        VerifiedGameDataLocator(RootGameDataLocationVerifier(rootShell))
    }

    private val swapStore: RootedProfileSwapStore by lazy {
        RootedProfileSwapStore(rootShell, appContext.filesDir)
    }

    @Volatile
    private var lastSwitchedProfileId: ProfileId? = null

    fun clearLastSwitchedProfile() {
        lastSwitchedProfileId = null
    }

    private val rawProfileSwitcher: SafeProfileSwitcher by lazy {
        SafeProfileSwitcher(
            source = VaultPreparedProfileSource(vault) { profileId ->
                val entity = database.profileDao().getById(profileId.value) ?: return@VaultPreparedProfileSource null
                ProfileManifest(
                    profileId = ProfileId(entity.profileId),
                    displayName = entity.displayName,
                    sourceFileName = "_LINE_COCOS_PREF_KEY.xml",
                    fileHash = entity.fileHash,
                    storageFileName = "${entity.profileId}.vault",
                    importedAtEpochMillis = entity.importedAtEpochMillis,
                )
            },
            locator = dataLocator,
            gameState = gameController,
            store = swapStore,
            journal = FileSwapJournal(File(appContext.filesDir, "swap-journal.properties")),
        )
    }

    private val profileSwitcher: com.finals.lr.platform.game.ProfileSwitcher by lazy {
        object : com.finals.lr.platform.game.ProfileSwitcher {
            override suspend fun switchTo(profileId: ProfileId) =
                rawProfileSwitcher.switchTo(profileId).also {
                    lastSwitchedProfileId = profileId
                }
        }
    }

    private val rawScreenCapture: RootScreenCapture by lazy {
        RootScreenCapture(
            appContext,
            rootShell,
            preferRawCapture = true,
            onProfileChanged = { mapping ->
                BotLog.log(
                    "DISPLAY",
                    "profil-layar aktif=${mapping.profileName} " +
                        "kanvas=${mapping.canonicalWidth}x${mapping.canonicalHeight}" +
                        if (mapping.isEmulator) {
                            " emulator-720p-240dpi belum-terkalibrasi"
                        } else {
                            ""
                        },
                )
            },
        )
    }

    private val screenCapture: ScreenCapture by lazy {
        object : ScreenCapture {
            // Tanpa hide/show overlay tiap capture: poll 80ms + hide 45ms
            // membuat overlay kedip-kedip selama bot jalan (laporan HP
            // James). Template matching sudah OcclusionAware (match di
            // bawah overlay ditolak), pill mini parkir di zona aman
            // kiri-atas, jadi capture langsung tanpa blackout.
            override suspend fun capture() = rawScreenCapture.capture()

            // Screenshot error harus frame perangkat asli (emulator
            // 1280x720 apa adanya), bukan kanvas ternormalisasi.
            override suspend fun captureRawDeviceFrame() =
                rawScreenCapture.captureRawDeviceFrame()
        }
    }

    private val inputController: RootInputController by lazy {
        RootInputController(rootShell, onEmulatorTap = { line ->
            BotLog.log("DISPLAY", line)
        })
    }

    private val ocrEngine: MlKitOcrEngine by lazy { MlKitOcrEngine() }

    private val newModeRunner: TaskRunner by lazy {
        LineRangersAutoBot(
            preflight = RootAndPermissionPreflight(
                rootStatusChecker = rootStatusChecker,
                permissionsGranted = { Settings.canDrawOverlays(appContext) },
            ),
            profileSwitcher = profileSwitcher,
            gameController = gameController,
            frameSource = screenCapture,
            inputController = inputController,
            matcher = OcclusionAwareTemplateMatcher(OpenCvTemplateMatcher()),
            ocr = ocrEngine,
            templateResolver = TemplateResolver { templateId ->
                templateRepository.find(templateId, LANDSCAPE_DISPLAY_PROFILE)
                    ?: templateRepository.find(templateId, DISPLAY_PROFILE)
            },
            ledger = runLedger,
            recovery = SafeRecoveryManager(
                gameController = gameController,
                frameSource = screenCapture,
                rollback = ProfileRollback { swapResult ->
                    val location = dataLocator.locate()
                    swapStore.restoreBackup(location, swapResult.backupPath)
                    true
                },
                failureCaptureDirectory = failureCaptureDirectory,
                onFailureScreenshot = { line -> BotLog.log("DISPLAY", line) },
            ),
            ensureTemplatesInstalled = {
                BundledTemplateInstaller.ensureInstalled(appContext, templateRepository)
            },
            isProfileAlreadyRunning = { profileId ->
                runCatching {
                    if (gameController.isStopped()) return@runCatching false
                    if (lastSwitchedProfileId == profileId) return@runCatching true
                    val expectedHash = database.profileDao().getById(profileId.value)?.fileHash
                        ?: return@runCatching false
                    val location = dataLocator.locate()
                    swapStore.sha256(location.targetFilePath).equals(expectedHash, ignoreCase = true)
                }.getOrDefault(false)
            },
            configProvider = ::currentAutoBotConfig,
            extraNetworkErrorKeywordsProvider = ::currentExtraNetworkKeywords,
        )
    }

    private val rerollRunner: TaskRunner by lazy {
        RerollEngine(
            preflight = RootAndPermissionPreflight(
                rootStatusChecker = rootStatusChecker,
                permissionsGranted = { Settings.canDrawOverlays(appContext) },
            ),
            gameController = gameController,
            frameSource = screenCapture,
            inputController = inputController,
            matcher = OcclusionAwareTemplateMatcher(OpenCvTemplateMatcher(scaleFactors = OpenCvTemplateMatcher.SINGLE_SCALE_FACTORS)),
            ocr = ocrEngine,
            templateResolver = TemplateResolver { templateId ->
                templateRepository.find(templateId, LANDSCAPE_DISPLAY_PROFILE)
            },
            sessionGateway = RootRerollSessionGateway(rootShell),
            packProvider = { RerollPack.loadBundled(appContext) },
            targetsProvider = { packTargets -> if (rerollFeatureConfigStore.isCustomized()) rerollFeatureConfig().targets else rerollTargetStore.load(packTargets) },
            ensureTemplatesInstalled = {
                BundledTemplateInstaller.ensureInstalled(appContext, templateRepository)
            },
            // Dibaca ulang tiap run: perubahan Setting REROLL langsung
            // berlaku tanpa restart aplikasi.
            configProvider = {
                val feature = rerollFeatureConfig()
                RerollConfig(
                    maxAttempts = feature.maxAttemptsClamped,
                    requireVpn = feature.requireVpn,
                    continueAfterTargetFound = true,
                    backupNonTargetAccounts = feature.backupNonTarget,
                    pullMode = feature.pullMode,
                    backupFolder = feature.backupFolder,
                    resetSession = feature.resetSession,
                )
            },
            failureCaptureDirectory = failureCaptureDirectory,
        )
    }

    /** Start overlay/setup: REROLL ke RerollEngine, mode lain ke bot NEW. */
    val taskRunner: TaskRunner by lazy {
        ModeRoutingTaskRunner(
            newRunner = newModeRunner,
            rerollRunner = rerollRunner,
            modeProvider = { currentAutoBotConfig().mode },
        )
    }

    fun currentRemoteBotConfig(): RemoteBotConfig? = remoteBotConfigStore.load()

    private val localModePrefs
        get() = appContext.getSharedPreferences(LOCAL_MODE_PREFS, Context.MODE_PRIVATE)

    /** Pilihan mode lokal di aplikasi; null bila belum pernah dipilih. */
    fun localBotMode(): BotMode? =
        localModePrefs.getString(KEY_LOCAL_BOT_MODE, null)
            ?.let { raw -> BotMode.entries.firstOrNull { it.name == raw } }

    fun setLocalBotMode(mode: BotMode) {
        localModePrefs.edit().putString(KEY_LOCAL_BOT_MODE, mode.name).apply()
        BotLog.log("MODE", "Mode bot dipilih lokal: ${mode.label}")
    }

    /** Saklar overlay ON/OFF tersimpan; terpisah dari Bot Start/Stop dan keluar aplikasi. */
    fun overlayEnabled(): Boolean = localModePrefs.getBoolean(KEY_OVERLAY_ENABLED, false)

    fun setOverlayEnabled(enabled: Boolean) {
        localModePrefs.edit().putBoolean(KEY_OVERLAY_ENABLED, enabled).apply()
        BotLog.log("OVERLAY", if (enabled) "Overlay ON" else "Overlay OFF (bot yang jalan tidak dihentikan paksa)")
    }

    /**
     * Target reroll catatan pengguna di SharedPreferences lokal yang sama
     * dengan mode/overlay. Terpisah dari bot-config dan pack OTA, jadi
     * update APK/Bot Pack tidak menimpanya.
     */
    val rerollTargetStore: RerollTargetStore by lazy {
        RerollTargetStore(
            read = { localModePrefs.getString(KEY_REROLL_TARGETS, null) },
            write = { value ->
                val editor = localModePrefs.edit()
                if (value == null) editor.remove(KEY_REROLL_TARGETS)
                else editor.putString(KEY_REROLL_TARGETS, value)
                editor.apply()
            },
        )
    }

    private val packDefaultTargets: List<String> by lazy {
        runCatching { RerollPack.loadBundled(appContext).targets }
            .getOrDefault(RerollTargetNames.DEFAULT)
    }

    fun rerollTargets(): List<String> = rerollTargetStore.load(packDefaultTargets)

    fun rerollTargetsCustomized(): Boolean = rerollTargetStore.isCustomized()

    fun saveRerollTargets(targets: List<String>): List<String> {
        val saved = rerollTargetStore.save(targets)
        // Satu sumber: reroll_config ikut diperbarui.
        if (rerollFeatureConfigStore.isCustomized()) {
            rerollFeatureConfigStore.save(rerollFeatureConfig().copy(targets = saved))
        }
        BotLog.log(
            "REROLL",
            if (saved.isEmpty()) {
                "Target reroll dikosongkan pengguna; REROLL ditolak sampai target diisi"
            } else {
                "Target reroll disimpan: ${saved.joinToString(", ")}"
            },
        )
        return saved
    }

    fun resetRerollTargets(): List<String> {
        rerollTargetStore.clear()
        val defaults = rerollTargets()
        BotLog.log("REROLL", "Target reroll kembali ke bawaan pack: ${defaults.joinToString(", ")}")
        return defaults
    }

    /**
     * Config terpisah per fitur (v0.7.18), tersimpan lokal `finalslr_local`
     * di bawah kunci `new_config` / `reroll_config`, tidak ditimpa update
     * APK/Bot Pack. Belum pernah disimpan = migrasi sekali dari nilai
     * lama (AutoBotConfig / RerollConfig hardcode / target lama).
     */
    val newConfigStore: NewConfigStore by lazy {
        NewConfigStore(
            read = { localModePrefs.getString(KEY_NEW_CONFIG, null) },
            write = { value ->
                val editor = localModePrefs.edit()
                if (value == null) editor.remove(KEY_NEW_CONFIG)
                else editor.putString(KEY_NEW_CONFIG, value)
                editor.apply()
            },
        )
    }

    val rerollFeatureConfigStore: RerollFeatureConfigStore by lazy {
        RerollFeatureConfigStore(
            read = { localModePrefs.getString(KEY_REROLL_CONFIG, null) },
            write = { value ->
                val editor = localModePrefs.edit()
                if (value == null) editor.remove(KEY_REROLL_CONFIG)
                else editor.putString(KEY_REROLL_CONFIG, value)
                editor.apply()
            },
        )
    }

    fun newConfig(): NewConfig =
        if (newConfigStore.isCustomized()) {
            newConfigStore.load()
        } else {
            NewConfig.migrateFrom(
                currentRemoteBotConfig()?.autoBot ?: com.finals.lr.automation.bot.AutoBotConfig(),
                checkedAccountIds = emptyList(),
            )
        }

    fun newConfigCustomized(): Boolean = newConfigStore.isCustomized()

    fun saveNewConfig(config: NewConfig): NewConfig {
        newConfigStore.save(config)
        BotLog.log(
            "NEW",
            "Setting NEW disimpan: ${config.checkedAccountIds.size} akun dicentang, " +
                "7D=${if (config.claim7d) "aktif" else "mati"}, " +
                "GiftBox=${if (config.claimGiftBox) "aktif" else "mati"}",
        )
        return config
    }

    fun rerollFeatureConfig(): RerollFeatureConfig =
        if (rerollFeatureConfigStore.isCustomized()) {
            rerollFeatureConfigStore.load(packDefaultTargets)
        } else {
            RerollFeatureConfig.migrateFrom(
                RerollConfig(
                    requireVpn = true,
                    continueAfterTargetFound = true,
                    backupNonTargetAccounts = true,
                ),
                targets = rerollTargets(),
            )
        }

    fun rerollFeatureConfigCustomized(): Boolean = rerollFeatureConfigStore.isCustomized()

    fun saveRerollFeatureConfig(config: RerollFeatureConfig): RerollFeatureConfig {
        rerollFeatureConfigStore.save(config)
        // Daftar target tetap satu sumber kebenaran di RerollTargetStore.
        rerollTargetStore.save(config.targets)
        BotLog.log(
            "REROLL",
            "Setting REROLL disimpan: maks ${config.maxAttemptsClamped} percobaan, " +
                "pull ${config.pullMode.label}, target ${config.targets.joinToString(", ")}",
        )
        return config
    }

    /** Mode lokal (bila ada) mengalahkan mode dari bot-config OTA. */
    fun currentAutoBotConfig(): com.finals.lr.automation.bot.AutoBotConfig {
        val base = currentRemoteBotConfig()?.autoBot ?: com.finals.lr.automation.bot.AutoBotConfig()
        val local = localBotMode()
        // Toggle klaim NEW dari new_config menimpa nilai OTA/lama.
        val newCfg = runCatching { newConfig() }.getOrNull()
        val withClaims = if (newCfg != null) {
            base.copy(claimSevenDay = newCfg.claim7d, claimGiftBox = newCfg.claimGiftBox)
        } else {
            base
        }
        return if (local == null) withClaims else withClaims.copy(mode = local)
    }

    fun currentBotPacingConfig(): BotPacingConfig = currentRemoteBotConfig()?.pacing ?: BotPacingConfig.DEFAULT

    fun currentExtraNetworkKeywords(): List<String> = currentRemoteBotConfig()?.extraNetworkErrorKeywords ?: emptyList()

    fun ensureBundledTemplatesInstalled() {
        BundledTemplateInstaller.ensureInstalled(appContext, templateRepository)
    }

    fun configuredTaskDefinitions(): List<TaskDefinition> {
        val custom = runCatching { taskDefinitionStore.load() }.getOrDefault(emptyList())
        return custom.ifEmpty { LineRangersAutoBot.defaultTaskDefinitions() }
    }

    fun createOverlayDependencies(scope: CoroutineScope): OverlayDependencies =
        OverlayDependencies(
            queue = profileQueue,
            runner = taskRunner,
            taskDefinitions = ::configuredTaskDefinitions,
            gameController = gameController,
            scope = scope,
            profileSwitcher = profileSwitcher,
            rootCheck = {
                rootStatusChecker.check() == com.finals.lr.platform.root.RootAccessResult.Granted
            },
            pacing = BotPacingConfig.DEFAULT,
            pacingProvider = ::currentBotPacingConfig,
            postSwapLaunchDelayMsProvider = { currentAutoBotConfig().postSwapLaunchDelayMs },
            modeProvider = { currentAutoBotConfig().mode },
            newConfigProvider = ::newConfig,
            rerollConfigProvider = ::rerollFeatureConfig,
            passiveTermsWatcherFactory = { isBusy ->
                PassiveTermsWatcher(
                    isTermsWindowFocused = {
                        val result = rootShell.execute(QueryFocusedWindow)
                        result.succeeded && isTermsOfUseWindowFocused(result.output)
                    },
                    frameSource = screenCapture,
                    inputController = inputController,
                    ocr = ocrEngine,
                    isBotOrTaskBusy = { isBusy() || com.finals.lr.automation.bot.BotActivity.isRunning.value },
                    configProvider = ::currentAutoBotConfig,
                )
            },
        )

    /**
     * Jadwal harian hanya memakai runner NEW (bukan ModeRoutingTaskRunner),
     * dan TaskWorker tetap menolak batch bila mode terpilih bukan NEW.
     * REROLL tidak pernah bisa jalan dari jadwal.
     */
    fun createTaskWorker(): TaskWorker =
        TaskWorker(
            queue = profileQueue,
            runner = newModeRunner,
            taskDefinitions = ::configuredTaskDefinitions,
            pacing = BotPacingConfig.DEFAULT,
            pacingProvider = ::currentBotPacingConfig,
            scheduledModeProvider = { currentAutoBotConfig().mode },
        )

    private companion object {
        const val DISPLAY_PROFILE = DisplayProfiles.PORTRAIT_PROFILE
        const val LANDSCAPE_DISPLAY_PROFILE = DisplayProfiles.LANDSCAPE_PROFILE
        const val LOCAL_MODE_PREFS = "finalslr_local"
        const val KEY_LOCAL_BOT_MODE = "bot_mode"
        const val KEY_OVERLAY_ENABLED = "overlay_enabled"
        const val KEY_REROLL_TARGETS = "reroll_targets"
        const val KEY_NEW_CONFIG = "new_config"
        const val KEY_REROLL_CONFIG = "reroll_config"
    }

}
