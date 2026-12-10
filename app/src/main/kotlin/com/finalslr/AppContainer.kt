package com.finals.lr

import com.finals.lr.domain.model.DisplayProfiles

import android.content.Context
import android.provider.Settings
import androidx.room.Room
import com.finals.lr.automation.bot.BotLog
import com.finals.lr.automation.bot.LineRangersAutoBot
import com.finals.lr.automation.bot.ModeRoutingTaskRunner
import com.finals.lr.automation.bot.RerollConfig
import com.finals.lr.automation.bot.RerollEngine
import com.finals.lr.automation.bot.RerollPack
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
    val rootShell: MagiskRootShell by lazy { MagiskRootShell() }
    val rootStatusChecker: RootStatusChecker by lazy { RootStatusChecker(rootShell) }
    val runLedger: DefaultRunLedger by lazy { DefaultRunLedger(RoomTaskRunRepository(database.taskRunDao())) }
    val profileQueue: ProfileQueue by lazy { ProfileQueue(database.profileDao(), runLedger) }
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
        RootScreenCapture(appContext, rootShell, preferRawCapture = true)
    }

    private val screenCapture: ScreenCapture by lazy {
        object : ScreenCapture {
            // Tanpa hide/show overlay tiap capture: poll 80ms + hide 45ms
            // membuat overlay kedip-kedip selama bot jalan (laporan HP
            // James). Template matching sudah OcclusionAware (match di
            // bawah overlay ditolak), pill mini parkir di zona aman
            // kiri-atas, jadi capture langsung tanpa blackout.
            override suspend fun capture() = rawScreenCapture.capture()
        }
    }

    private val inputController: RootInputController by lazy { RootInputController(rootShell) }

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
            matcher = OpenCvTemplateMatcher(scaleFactors = OpenCvTemplateMatcher.SINGLE_SCALE_FACTORS),
            ocr = ocrEngine,
            templateResolver = TemplateResolver { templateId ->
                templateRepository.find(templateId, LANDSCAPE_DISPLAY_PROFILE)
            },
            sessionGateway = RootRerollSessionGateway(rootShell),
            packProvider = { RerollPack.loadBundled(appContext) },
            ensureTemplatesInstalled = {
                BundledTemplateInstaller.ensureInstalled(appContext, templateRepository)
            },
            config = RerollConfig(
                requireVpn = true,
                continueAfterTargetFound = true,
                backupNonTargetAccounts = true,
            ),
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

    /** Mode lokal (bila ada) mengalahkan mode dari bot-config OTA. */
    fun currentAutoBotConfig(): com.finals.lr.automation.bot.AutoBotConfig {
        val base = currentRemoteBotConfig()?.autoBot ?: com.finals.lr.automation.bot.AutoBotConfig()
        val local = localBotMode() ?: return base
        return base.copy(mode = local)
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
            passiveTermsWatcherFactory = { isBusy ->
                PassiveTermsWatcher(
                    isTermsWindowFocused = {
                        val result = rootShell.execute(QueryFocusedWindow)
                        result.succeeded && isTermsOfUseWindowFocused(result.output)
                    },
                    frameSource = screenCapture,
                    inputController = inputController,
                    ocr = ocrEngine,
                    isBotOrTaskBusy = isBusy,
                    configProvider = ::currentAutoBotConfig,
                )
            },
        )

    fun createTaskWorker(): TaskWorker =
        TaskWorker(
            queue = profileQueue,
            runner = taskRunner,
            taskDefinitions = ::configuredTaskDefinitions,
            pacing = BotPacingConfig.DEFAULT,
            pacingProvider = ::currentBotPacingConfig,
        )

    private companion object {
        const val DISPLAY_PROFILE = DisplayProfiles.PORTRAIT_PROFILE
        const val LANDSCAPE_DISPLAY_PROFILE = DisplayProfiles.LANDSCAPE_PROFILE
        const val LOCAL_MODE_PREFS = "finalslr_local"
        const val KEY_LOCAL_BOT_MODE = "bot_mode"
        const val KEY_OVERLAY_ENABLED = "overlay_enabled"
    }

}
