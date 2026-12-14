package com.finals.lr.scheduler

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import com.finals.lr.FinalsLRApplication
import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.automation.bot.BotLog
import com.finals.lr.automation.bot.FeatureRunGate
import com.finals.lr.automation.bot.StateLog
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.runner.BotPacingConfig
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.ui.setup.SetupActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

data class BatchRunSummary(
    val processedProfiles: List<ProfileId>,
    val completedProfiles: List<ProfileId>,
    val failedProfiles: List<Pair<ProfileId, String>>,
    val haltedByFatalError: Boolean,
    /** Kode penolakan batch sebelum profil apa pun disentuh, bila ada. */
    val rejectionCode: String? = null,
)

class TaskWorker(
    private val queue: ProfileQueue,
    private val runner: TaskRunner,
    private val taskDefinitions: () -> List<TaskDefinition>,
    private val localDate: () -> LocalDate = { LocalDate.now() },
    private val maxProfilesPerRun: Int = Int.MAX_VALUE,
    private val pacing: BotPacingConfig = BotPacingConfig.NONE,
    private val pacingProvider: () -> BotPacingConfig = { pacing },
    /**
     * Mode yang sedang dipilih pengguna/OTA. Jadwal harian HANYA boleh NEW:
     * mode lain (terutama REROLL yang me-reset sesi) ditolak sebelum runner
     * disentuh, apa pun runner yang terpasang.
     */
    private val scheduledModeProvider: () -> BotMode = { BotMode.NEW },
) {
    init {
        require(maxProfilesPerRun > 0) { "Maximum profiles per run must be positive" }
    }

    suspend fun runScheduledBatch(): BatchRunSummary {
        // Jadwal SELALU NEW: mode lokal terakhir (mis. REROLL) diabaikan
        // khusus jadwal, bukan menolak batch diam-diam. Runner yang
        // terpasang di AppContainer adalah runner NEW saja.
        val localMode = scheduledModeProvider()
        if (localMode != BotMode.NEW) {
            BotLog.log("JADWAL", "Jadwal memaksa NEW (mode lokal terakhir=${localMode.label} diabaikan untuk jadwal)")
        }
        if (!BotActivity.tryAcquire(SOURCE)) {
            BotLog.log("JADWAL", "Batch jadwal ditolak: bot lain sedang berjalan")
            return rejectedBatch("BOT_ALREADY_RUNNING")
        }
        try {
            return runScheduledBatchLocked()
        } finally {
            BotActivity.release(SOURCE)
        }
    }

    private fun rejectedBatch(code: String): BatchRunSummary = BatchRunSummary(
        processedProfiles = emptyList(),
        completedProfiles = emptyList(),
        failedProfiles = emptyList(),
        haltedByFatalError = true,
        rejectionCode = code,
    )

    private suspend fun runScheduledBatchLocked(): BatchRunSummary {
        val definitions = taskDefinitions()
        if (definitions.isEmpty()) {
            return BatchRunSummary(
                processedProfiles = emptyList(),
                completedProfiles = emptyList(),
                failedProfiles = emptyList(),
                haltedByFatalError = false,
            )
        }

        val activePacing = pacingProvider()
        queue.resetCycle()
        val date = localDate()
        val processed = mutableListOf<ProfileId>()
        val completed = mutableListOf<ProfileId>()
        val failed = mutableListOf<Pair<ProfileId, String>>()
        var haltedByFatalError = false
        var processedLoginCount = 0
        var consecutiveNetworkErrors = 0
        var pendingWaitMs = 0L

        while (processed.size < maxProfilesPerRun) {
            val profileId = queue.nextIncomplete(date) ?: break
            if (pendingWaitMs > 0L) {
                delay(pendingWaitMs)
                pendingWaitMs = 0L
            }
            processed += profileId
            BotActivity.updateLive { it.copy(feature = BotMode.NEW, stage = "Login", account = profileId.value, doneToday = completed.size, totalToday = processed.size) }
            var profileFailed: Pair<ProfileId, String>? = null
            var fatalStop = false
            var profileSucceeded = false
            var skippedAsAlreadyComplete = false

            runner.run(profileId, definitions).collect { event ->
                when (event) {
                    is RunEvent.Completed -> {
                        profileSucceeded = true
                        consecutiveNetworkErrors = 0
                    }
                    is RunEvent.AlreadyComplete -> {
                        profileSucceeded = true
                        skippedAsAlreadyComplete = true
                        consecutiveNetworkErrors = 0
                    }
                    is RunEvent.Failed -> {
                        profileFailed = profileId to event.errorCode
                        if (event.errorCode == BotPacingConfig.NETWORK_ERROR_CODE) {
                            consecutiveNetworkErrors++
                        } else {
                            consecutiveNetworkErrors = 0
                        }
                        if (event.rollbackRequired || event.errorCode in FATAL_STOP_ERRORS) {
                            fatalStop = true
                        }
                    }
                    is RunEvent.StateChanged,
                    is RunEvent.TaskCompleted,
                    is RunEvent.TaskSkipped,
                    -> Unit
                }
            }

            if (!skippedAsAlreadyComplete) {
                processedLoginCount++
            }
            if (profileSucceeded) {
                completed += profileId
                BotActivity.updateLive { it.copy(doneToday = completed.size) }
            } else if (profileFailed != null) {
                failed += profileFailed!!
            }

            if (!fatalStop && activePacing.shouldHaltForNetworkErrors(consecutiveNetworkErrors)) {
                fatalStop = true
            }

            if (fatalStop) {
                haltedByFatalError = true
                break
            }

            if (processed.size < maxProfilesPerRun) {
                pendingWaitMs = activePacing.delayBeforeNextProfile(
                    processedLoginCount = processedLoginCount,
                    lastErrorCode = profileFailed?.second,
                    skippedAsAlreadyComplete = skippedAsAlreadyComplete,
                )
            }
        }

        return BatchRunSummary(
            processedProfiles = processed,
            completedProfiles = completed,
            failedProfiles = failed,
            haltedByFatalError = haltedByFatalError,
        )
    }

    private companion object {
        /** Jadwal harian NEW-only: sumber gerbang `jadwal-new`, bukan `jadwal`. */
        const val SOURCE = FeatureRunGate.SOURCE_SCHEDULE_NEW
        val FATAL_STOP_ERRORS = setOf(
            "ROOT_DENIED",
            "PERMISSION_DENIED",
            "PROFILE_ROLLBACK_REQUIRED",
        )
    }
}

class ScheduledTaskService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var batchJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        BotActivity.registerStopHandler(SOURCE) { stopBatch("stop-keseluruhan") }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, buildNotification("Menjalankan antrean jadwal harian…"))
        if (intent?.action == ACTION_STOP_BOT) {
            BotActivity.requestStop("notifikasi-jadwal")
            return START_NOT_STICKY
        }
        if (batchJob?.isActive == true) return START_NOT_STICKY

        val app = application as? FinalsLRApplication
        val worker = app?.createTaskWorker()
        if (worker == null) {
            releaseForegroundAndStop(startId)
            return START_NOT_STICKY
        }

        batchJob = serviceScope.launch {
            try {
                worker.runScheduledBatch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // Errors are recorded in RunLedger by DailyTaskRunner; always release foreground state.
            } finally {
                releaseForegroundAndStop(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        BotActivity.unregisterStopHandler(SOURCE)
        batchJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun stopBatch(reason: String) {
        if (batchJob?.isActive != true) return
        BotLog.log(
            "BOT",
            StateLog.summaryReadable(mode = "JADWAL", done = emptyList(), failed = null, reason = reason),
        )
        batchJob?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseForegroundAndStop(startId: Int) {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun buildNotification(content: String): Notification =
        Notification.Builder(this, CHANNEL_ID)
            .addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(
                        this,
                        com.finals.lr.R.drawable.ic_stop,
                    ),
                    "Stop",
                    PendingIntent.getService(
                        this,
                        1,
                        Intent(this, ScheduledTaskService::class.java).setAction(ACTION_STOP_BOT),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build(),
            )
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("FinalsLR Jadwal Harian")
            .setContentText(content)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, SetupActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .build()

    private fun createNotificationChannel() {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "FinalsLR scheduled tasks", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private companion object {
        const val CHANNEL_ID = "finalslr_scheduler"
        const val NOTIFICATION_ID = 9403
        const val SOURCE = FeatureRunGate.SOURCE_SCHEDULE_NEW
        const val ACTION_STOP_BOT = "com.finals.lr.scheduler.STOP_BOT"
    }
}

/** Jadwal hilang sesudah reboot: pasang ulang alarm, jangan jalankan bot saat boot. */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val store = SharedPreferencesScheduleStore(context)
        val config = store.load() ?: return
        if (!config.enabled) return
        DailyScheduler(store, AlarmManagerScheduleAlarm(context)).schedule(config)
        BotLog.log("JADWAL", "Jadwal NEW dipasang ulang sesudah reboot")
    }
}

class ScheduledRunReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val store = SharedPreferencesScheduleStore(context)
        val config = store.load() ?: return
        if (!config.enabled) return

        val scheduler = DailyScheduler(store, AlarmManagerScheduleAlarm(context))
        scheduler.schedule(config)

        val serviceIntent = Intent(context, ScheduledTaskService::class.java)
        context.startForegroundService(serviceIntent)
    }
}
