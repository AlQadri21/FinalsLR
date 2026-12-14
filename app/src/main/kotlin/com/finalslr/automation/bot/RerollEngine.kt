package com.finals.lr.automation.bot

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.ui.overlay.OverlayOcclusion
import com.finals.lr.ui.overlay.ScreenRegion
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.DisplayProfiles
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.runner.RunEvent
import com.finals.lr.domain.runner.RunnerPreflight
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.domain.runner.TaskRunner
import com.finals.lr.domain.runner.TemplateResolver
import com.finals.lr.platform.game.GameProcessController
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.platform.root.BackupRerollAccount
import com.finals.lr.platform.root.CheckVpnTunnel
import com.finals.lr.platform.root.PressBackKey
import com.finals.lr.platform.root.ReadRerollUserGameId
import com.finals.lr.platform.root.ResetRerollSession
import com.finals.lr.platform.root.RootShell
import com.finals.lr.platform.root.isVpnTunnelUp
import com.finals.lr.ui.overlay.OverlayVisibilityGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Gerbang sesi reroll: cek VPN, reset `external_swap`, tombol Back, dan backup target/zonk. */
interface RerollSessionGateway {
    suspend fun isVpnConnected(): Boolean = true
    suspend fun resetSession(): Boolean

    suspend fun backupAccount(ranger: String): String?
    suspend fun backupAccount(ranger: String, baseFolder: String): String? = backupAccount(ranger)
    suspend fun backupDiscardAccount(rangerLabel: String): String? = null
    suspend fun backupDiscardAccount(rangerLabel: String, baseFolder: String): String? =
        backupDiscardAccount(rangerLabel)

    suspend fun pressBack(): Boolean = false
}

class RootRerollSessionGateway(
    private val rootShell: RootShell,
    private val today: () -> LocalDate = { LocalDate.now() },
    private val nowTime: () -> LocalTime = { LocalTime.now() },
) : RerollSessionGateway {
    override suspend fun isVpnConnected(): Boolean {
        val result = rootShell.execute(CheckVpnTunnel)
        return result.succeeded && isVpnTunnelUp(result.output)
    }

    override suspend fun resetSession(): Boolean {
        val result = rootShell.execute(ResetRerollSession)
        if (!result.succeeded) {
            BotLog.error(
                "REROLL",
                "ResetRerollSession gagal exit=${result.exitCode} timedOut=${result.timedOut}",
            )
        }
        return result.succeeded
    }

    override suspend fun backupAccount(ranger: String): String? = backupAccount(ranger, "/sdcard/BackupLR")
    override suspend fun backupDiscardAccount(rangerLabel: String): String? =
        backupDiscardAccount(rangerLabel, "/sdcard/BackupLR")
    override suspend fun backupAccount(ranger: String, baseFolder: String): String? =
        executeBackup(label = RerollTargetNames.backupLabel(ranger), isTarget = true, baseFolder = baseFolder)

    override suspend fun backupDiscardAccount(rangerLabel: String, baseFolder: String): String? =
        executeBackup(
            label = RerollJudge.sanitizeDiscardLabel(listOf(rangerLabel)),
            isTarget = false,
            baseFolder = baseFolder,
        )

    override suspend fun pressBack(): Boolean =
        rootShell.execute(PressBackKey).succeeded

    private suspend fun executeBackup(label: String, isTarget: Boolean, baseFolder: String): String? {
        val idResult = rootShell.execute(ReadRerollUserGameId)
        val userGameId = sanitizeUserGameId(idResult.output)
            ?: "noid${nowTime().format(TIME_FORMAT)}"
        val cleanLabel = label.replace(Regex("[^A-Za-z0-9_-]"), "-").trim('-').ifBlank {
            if (isTarget) "target" else "non-target"
        }
        val folder = "$userGameId-$cleanLabel-${today().format(DATE_FORMAT)}"
        val safeBase = baseFolder.trimEnd('/').takeIf {
            it.matches(Regex("^/sdcard/[A-Za-z0-9][A-Za-z0-9._/-]*$")) && !it.contains("..")
        } ?: "/sdcard/BackupLR"
        val result = rootShell.execute(BackupRerollAccount(folder, isTarget = isTarget, baseDir = safeBase))
        if (!result.succeeded) return null
        return result.output.trim().lines().lastOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: folder
    }

    companion object {
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("dd-MM")
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("HHmmss")

        /** Hanya terima ID alfanumerik pendek; jangan pernah log isi pref. */
        fun sanitizeUserGameId(raw: String?): String? {
            val candidate = raw?.trim()?.lines()?.firstOrNull()?.trim().orEmpty()
            return candidate.takeIf {
                !it.contains("..") && it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}"))
            }
        }
    }
}

data class RerollConfig(
    val maxAttempts: Int = 20,
    val maxStepsPerAttempt: Int = 2_500,
    val attemptTimeoutMs: Long = 30 * 60_000L,
    val noRuleTimeoutMs: Long = 90_000L,
    val loadingBudgetMs: Long = 120_000L,
    val pollIntervalMs: Long = 60L,
    val postTapDelayMs: Long = 120L,
    val fastPostTapDelayMs: Long = 40L,
    val requireVpn: Boolean = true,
    val vpnWaitTimeoutMs: Long = 10_000L,
    val vpnPollIntervalMs: Long = 300L,
    val continueAfterTargetFound: Boolean = true,
    val backupNonTargetAccounts: Boolean = true,
    val noRuleRepairMs: Long = 4_000L,
    val gachaRevealTapIntervalMs: Long = 200L,
    val gachaRevealMaxTaps: Int = 45,
    val dontShowTodayEnabled: Boolean = true,
    val dontShowTodayCheckboxOffsetX: Int = 48,
    val pullMode: PullMode = PullMode.MULTI,
    val backupFolder: String = "/sdcard/BackupLR",
    val resetSession: Boolean = true,
)

/** Penanda kemajuan yang dipertahankan saat relog dalam satu akun yang sama. */
data class CarriedAttemptState(
    val rubiGachaSelesai: Boolean = false,
    val ticketsClaimed: Boolean = false,
    val sevenDayOpened: Boolean = false,
    val sevenDayStatus: SevenDayTicketStatus = SevenDayTicketStatus.BELUM_DICEK,
    val tiketDitarik: Boolean = false,
    val gachaDone: Boolean = false,
)

/** Keadaan rule dan fase selama satu percobaan reroll. */
class RerollRuleState(carried: CarriedAttemptState = CarriedAttemptState()) {
    val lastFiredAtMs = mutableMapOf<Int, Long>()
    val firedCount = mutableMapOf<Int, Int>()
    var lastFiredIndex: Int? = null
    var lastFiredTemplateId: String? = null
    var sameRuleRepeats: Int = 0
    var deploySlot: Int = 0
    var pulled: Boolean = false

    var rubiGachaSelesai: Boolean = carried.rubiGachaSelesai
    var postRestartDone: Boolean = false
    var postStageCleared: Boolean = false
    var ticketsClaimed: Boolean = carried.ticketsClaimed
    var pakaiTiket: Boolean = false
    var tiketDitarik: Boolean = carried.tiketDitarik
    var gachaDone: Boolean = carried.gachaDone
    var sevenDayOpened: Boolean = carried.sevenDayOpened
    var sevenDayStatus: SevenDayTicketStatus = carried.sevenDayStatus
    var sevenDayInside: Boolean = false
    var sevenDayClaimTapCount: Int = 0
    var sevenDayRecheckCycles: Int = 0
    var sevenDayOcrLastAtMs: Long = 0L
    var sevenDayUnverifiedLogged: Boolean = false
    var giftboxChecked: Boolean = false
    val awareness = RerollAwareness().apply {
        markVerified(RerollStage.RESET)
        markInProgress(RerollStage.LOGIN)
        if (carried.sevenDayStatus.terverifikasi) markVerified(RerollStage.EVENT_7D)
    }
    var sevenDayAttempts: Int = 0
    var sevenDayHomeFirstSeenAtMs: Long? = null
    var sevenDayGaveUpLogged: Boolean = false
    var warnNoTicketLogged: Boolean = false
    var giftboxAccepted: Boolean = false
    var emptyGachaExits: Int = 0

    var inGachaReveal: Boolean = false
    var revealTapCount: Int = 0
    var lastRevealTapAtMs: Long = 0L

    var shopCount: Int = 0
    var pullCount: Int = 0
    var retryCount: Int = 0
    var retryLastAtMs: Long = 0L
    var retryStreakStartMs: Long = 0L
    var repairCount: Int = 0
    var tutupXCount: Int = 0
    var muatBuntuCount: Int = 0
    var blankCount: Int = 0
    var noGuestCount: Int = 0
    var liappCount: Int = 0
    var relaunchCount: Int = 0

    var loadingStartedAtMs: Long? = null
    var sorotAnchor: ScreenPoint? = null
    var lastSorotFiredAtMs: Long = 0L

    val skippedMissingTemplates = mutableSetOf<String>()
    var pendingFixedTapRuleIndex: Int? = null
    var pendingFixedTapReadyAtMs: Long = 0L
    var dontShowCheckedForPopup: Boolean = false
    val popupTracker = PopupDismissTracker()
    val termsTapCounts = mutableMapOf<String, Int>()
    var termsAgreeTapCount: Int = 0
    var lastVpnCheckAtMs: Long = 0L
    var termsAgreeTappedAtMs: Long = 0L
    var portraitNullStreak: Int = 0
    var cycleAborted: Boolean = false
    var abortReason: String? = null

    fun canFire(rule: RerollRule, nowMs: Long): Boolean {
        if (rule.once && (firedCount[rule.index] ?: 0) > 0) return false
        val last = lastFiredAtMs[rule.index]
        if (last != null && nowMs - last < rule.cooldownMs) return false
        return true
    }

    fun recordFired(rule: RerollRule, nowMs: Long) {
        lastFiredAtMs[rule.index] = nowMs
        firedCount[rule.index] = (firedCount[rule.index] ?: 0) + 1
        sameRuleRepeats = if (!rule.repeatable && lastFiredTemplateId == rule.templateId) {
            sameRuleRepeats + 1
        } else {
            0
        }
        lastFiredIndex = rule.index
        lastFiredTemplateId = rule.templateId
    }

    fun toCarried(): CarriedAttemptState = CarriedAttemptState(
        rubiGachaSelesai = rubiGachaSelesai,
        ticketsClaimed = ticketsClaimed,
        sevenDayOpened = sevenDayOpened,
        sevenDayStatus = sevenDayStatus,
        tiketDitarik = tiketDitarik,
        gachaDone = gachaDone,
    )
}

/**
 * Pilih rule prioritas tertinggi yang template-nya cocok dan boleh menembak.
 * Overload publik ini dipertahankan untuk pemanggil/test sederhana tanpa predikat fase.
 */
fun selectRerollRule(
    rules: List<RerollRule>,
    matches: Map<Int, MatchResult>,
    state: RerollRuleState,
    nowMs: Long,
): RerollRule? = rules.firstOrNull { rule ->
    rule.hasTemplate &&
        matches[rule.index]?.let { it.found && it.bounds != null } == true &&
        state.canFire(rule, nowMs)
}

val DONT_SHOW_POPUP_TEMPLATES: Set<String> = setOf("tutup_popup", "tutup_popup_sorot")

internal fun pointTouchesOccluded(
    point: ScreenPoint,
    regions: List<ScreenRegion>,
    marginPx: Int = 16,
): Boolean = regions.any { region ->
    point.x >= region.left - marginPx &&
        point.x < region.right + marginPx &&
        point.y >= region.top - marginPx &&
        point.y < region.bottom + marginPx
}

internal fun segmentTouchesOccluded(
    from: ScreenPoint,
    to: ScreenPoint,
    regions: List<ScreenRegion>,
    marginPx: Int = 16,
): Boolean = regions.any { region ->
    segmentIntersectsAabb(
        x0 = from.x,
        y0 = from.y,
        x1 = to.x,
        y1 = to.y,
        minX = region.left - marginPx,
        minY = region.top - marginPx,
        maxX = region.right + marginPx - 1,
        maxY = region.bottom + marginPx - 1,
    )
}

private fun segmentIntersectsAabb(
    x0: Int,
    y0: Int,
    x1: Int,
    y1: Int,
    minX: Int,
    minY: Int,
    maxX: Int,
    maxY: Int,
): Boolean {
    if (minX > maxX || minY > maxY) return false
    val dx = (x1 - x0).toDouble()
    val dy = (y1 - y0).toDouble()
    var t0 = 0.0
    var t1 = 1.0
    val p = doubleArrayOf(-dx, dx, -dy, dy)
    val q = doubleArrayOf(
        (x0 - minX).toDouble(),
        (maxX - x0).toDouble(),
        (y0 - minY).toDouble(),
        (maxY - y0).toDouble(),
    )
    for (i in 0 until 4) {
        if (p[i] == 0.0) {
            if (q[i] < 0.0) return false
        } else {
            val r = q[i] / p[i]
            if (p[i] < 0.0) {
                if (r > t1) return false
                if (r > t0) t0 = r
            } else {
                if (r < t0) return false
                if (r < t1) t1 = r
            }
        }
    }
    return t0 <= t1
}

val PENDING_FIXED_TAP_TRIGGERS: Map<String, String> = mapOf(
    "select_language" to "download_data",
    "giftbox_accept_all" to "accept_all_confirm",
    "accept_all_confirm" to "all_gifts_accepted",
    "team_add_hint" to "save_team",
)

/** Target ranger yang terbaca OCR (tahan salah baca angka/huruf), atau null. */
fun judgeRerollTarget(ocrText: String?, targets: List<String>): String? =
    RerollJudge.matchTarget(ocrText, targets)

/**
 * Abort hanya boleh dilanjutkan (relog akun yang sama) untuk alasan yang
 * dikenal aman. Alasan tak dikenal = tidak resumable, jangan menebak.
 */
internal fun isResumableAbortReason(reason: String?): Boolean = when (reason) {
    "muat_buntu", "shop", "jaringan", "layar_kosong", "liapp", "team_ocr_empty" -> true
    else -> false
}

/**
 * Sesudah tiket ditarik / gacha selesai, akun tidak boleh di-reset oleh
 * percobaan berikutnya sebelum diarsip needs-review: hasil gacha belum
 * dinilai, membuangnya bisa membuang target.
 */
internal fun rerollAbortNeedsReview(carried: CarriedAttemptState): Boolean =
    carried.tiketDitarik || carried.gachaDone

/**
 * Engine mode REROLL:
 *   1. Pastikan VPN tersambung (`CheckVpnTunnel`)
 *   2. Stop game -> `external_swap` (`mv` aset -> `pm clear` -> `mv` balik + fix UID)
 *   3. Verifikasi ulang VPN aktif sebelum `am start`
 *   4. Jalankan 54 rules + tutorial/gacha tiket/Terms landscape/recovery
 *   5. Evaluasi OCR layar TEAM: target -> `/sdcard/BackupLR/`, zonk -> `/sdcard/BackupLRS/`
 *   6. Lanjut otomatis ke percobaan berikutnya sampai `maxAttempts` atau tombol Stop
 */
class RerollEngine(
    private val preflight: RunnerPreflight,
    private val gameController: GameProcessController,
    private val frameSource: ScreenCapture,
    private val inputController: InputController,
    private val matcher: TemplateMatcher,
    private val ocr: OcrEngine,
    private val templateResolver: TemplateResolver,
    private val sessionGateway: RerollSessionGateway,
    private val packProvider: () -> RerollPack,
    /**
     * Target aktif dari catatan pengguna di aplikasi; menerima target
     * bawaan pack. Daftar kosong menolak run sebelum sesi di-reset.
     */
    private val targetsProvider: (List<String>) -> List<String> = { it },
    private val ensureTemplatesInstalled: () -> Unit = {},
    private val config: RerollConfig = RerollConfig(),
    private val configProvider: (() -> RerollConfig)? = null,
    private val failureCaptureDirectory: java.io.File? = null,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val termsDetector: (Bitmap) -> TermsOfUseLayout? = ::detectTermsOfUse,
    private val ticketPullDetector: (Bitmap, RerollPack) -> Boolean = { frame, pack ->
        val box = pack.box("TICKET_BTN_ICON_ROI")
        val roi = pack.rect("TICKET_BTN_ICON_ROI") ?: box?.let { Rect(it.left, it.top, it.right, it.bottom) }
        val minPx = pack.value("TICKET_BTN_MIN_BLUE_PX") ?: 338
        RerollVision.hasTicketPullButton(frame, roi = roi, minBluePx = minPx)
    },
    private val sevenDayBadgeDetector: (Bitmap, ScreenPoint?) -> Boolean = { frame, center ->
        RerollVision.has7dNewBadge(frame, cx = center?.x ?: -1, cy = center?.y ?: -1)
    },
    private val frameSizeProvider: (Bitmap) -> Pair<Int, Int> = { it.width to it.height },
) : TaskRunner {
    @Volatile private var activeConfig: RerollConfig? = null
    private val cfg: RerollConfig get() = activeConfig ?: config

    override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
        var state = AutomationState.CHECK_ROOT
        suspend fun transition(next: AutomationState) {
            state = next
            emit(RunEvent.StateChanged(next))
        }
        activeConfig = configProvider?.invoke() ?: config
        try {
            ensureTemplatesInstalled()
            if (!preflight.checkRoot()) fail("ROOT_DENIED")
            transition(AutomationState.CHECK_PERMISSIONS)
            if (!preflight.checkPermissions()) fail("PERMISSION_DENIED")
            val pack = packProvider().let { loaded ->
                val activeTargets = RerollTargetNames.normalize(targetsProvider(loaded.targets))
                if (activeTargets.isEmpty()) {
                    BotLog.error(
                        "REROLL",
                        "Target reroll kosong; isi dulu di Kontrol > TARGET REROLL. " +
                            "Run ditolak sebelum reset sesi.",
                    )
                    fail("REROLL_TARGET_EMPTY")
                }
                BotLog.log("REROLL", "Target aktif: ${activeTargets.joinToString(", ")}")
                loaded.copy(targets = activeTargets)
            }
            if (pack.rules.isEmpty()) fail("REROLL_PACK_EMPTY")

            var savedCount = 0
            var attempt = 0
            while (attempt < cfg.maxAttempts) {
                attempt++
                BotActivity.updateLive { it.copy(feature = com.finals.lr.domain.model.BotMode.REROLL, stage = "Reset", attempt = attempt, maxAttempts = cfg.maxAttempts) }
                if (cfg.requireVpn && !ensureVpnConnected()) {
                    fail("VPN_NOT_CONNECTED")
                }

                transition(AutomationState.STOP_GAME)
                gameController.stop()

                transition(AutomationState.SWAP_PROFILE)
                if (cfg.resetSession) {
                    BotLog.log("REROLL", "Percobaan $attempt/${cfg.maxAttempts}: external_swap reset")
                    if (!sessionGateway.resetSession()) fail("REROLL_SESSION_RESET_FAILED")
                } else {
                    BotLog.log("REROLL", "Percobaan $attempt/${cfg.maxAttempts}: reset sesi MATI di Setting REROLL, sesi saat ini dipakai lagi")
                }

                if (cfg.requireVpn && !ensureVpnConnected()) {
                    fail("VPN_NOT_CONNECTED_POST_RESET")
                }

                transition(AutomationState.LAUNCH_GAME)
                gameController.launch()
                transition(AutomationState.WAIT_FOR_HOME)

                when (val outcome = runAttemptWithRelogs(pack)) {
                    is AttemptOutcome.TargetFound -> {
                        transition(AutomationState.SAVE_RUN)
                        stopGameBeforeBackup()
                        val folder = sessionGateway.backupAccount(outcome.ranger, cfg.backupFolder)
                            ?: fail("REROLL_BACKUP_FAILED")
                        check(folder.isNotBlank())
                        savedCount++
                        BotLog.log("REROLL", "SIMPAN target ${outcome.ranger} -> ${cfg.backupFolder}/$folder (plaintext di /sdcard, jaga folder ini)")
                        if (!cfg.continueAfterTargetFound || attempt >= cfg.maxAttempts) {
                            transition(AutomationState.FINISHED)
                            emit(RunEvent.Completed(profileId))
                            return@flow
                        }
                        transition(AutomationState.NEXT_PROFILE)
                    }
                    is AttemptOutcome.NotTarget -> {
                        if (cfg.backupNonTargetAccounts) {
                            transition(AutomationState.SAVE_RUN)
                            stopGameBeforeBackup()
                            val folder = sessionGateway.backupDiscardAccount(outcome.label, cfg.backupFolder)
                                ?: fail("REROLL_DISCARD_BACKUP_FAILED")
                            BotLog.log("REROLL", "ARSIP zonk ${outcome.label} -> /sdcard/BackupLRS/$folder")
                        } else {
                            BotLog.log("REROLL", "BUANG zonk ${outcome.label} (tanpa arsip)")
                        }
                        if (attempt >= cfg.maxAttempts) {
                            if (savedCount > 0) {
                                transition(AutomationState.FINISHED)
                                emit(RunEvent.Completed(profileId))
                                return@flow
                            }
                            fail("REROLL_TARGET_NOT_FOUND")
                        }
                        transition(AutomationState.NEXT_PROFILE)
                    }
                    is AttemptOutcome.NeedsReview -> {
                        // UNKNOWN quarantine: arsipkan akun apa adanya lalu
                        // berhenti; attempt berikutnya akan me-reset sesi,
                        // jadi melanjutkan = membuang akun yang belum terbaca.
                        transition(AutomationState.SAVE_RUN)
                        saveNeedsReviewScreenshot(outcome.reason)
                        stopGameBeforeBackup()
                        val folder = sessionGateway.backupDiscardAccount("needs-review", cfg.backupFolder)
                            ?: fail("REROLL_NEEDS_REVIEW_ARCHIVE_FAILED")
                        BotLog.log("REROLL", BotContract.transitionLog(
                            mode = "REROLL",
                            from = "TEAM_UNKNOWN",
                            to = "QUARANTINE_NEEDS_REVIEW",
                            action = "arsip-needs-review",
                            evidence = "reason=${outcome.reason} names=${outcome.seenNames.joinToString(",")}",
                            result = "folder=$folder",
                        ))
                        fail("REROLL_NEEDS_REVIEW")
                    }
                    is AttemptOutcome.Aborted, is AttemptOutcome.TimedOut -> {
                        val abortCarried = when (outcome) {
                            is AttemptOutcome.Aborted -> outcome.carried
                            is AttemptOutcome.TimedOut -> outcome.carried
                            else -> CarriedAttemptState()
                        }
                        val abortReason = when (outcome) {
                            is AttemptOutcome.Aborted -> outcome.reason
                            is AttemptOutcome.TimedOut -> outcome.reason
                            else -> "tidak_dikenal"
                        }
                        if (rerollAbortNeedsReview(abortCarried)) {
                            // Tiket sudah ditarik/gacha selesai tapi hasil
                            // belum dinilai: arsip needs-review DULU, lalu
                            // berhenti. Reset percobaan berikutnya tidak
                            // boleh membuang akun ini.
                            transition(AutomationState.SAVE_RUN)
                            saveNeedsReviewScreenshot(abortReason)
                            stopGameBeforeBackup()
                            val folder = sessionGateway.backupDiscardAccount("needs-review", cfg.backupFolder)
                                ?: fail("REROLL_NEEDS_REVIEW_ARCHIVE_FAILED")
                            BotLog.log("REROLL", BotContract.transitionLog(
                                mode = "REROLL",
                                from = "ABORT_SESUDAH_GACHA",
                                to = "QUARANTINE_NEEDS_REVIEW",
                                action = "arsip-needs-review",
                                evidence = "reason=$abortReason tiketDitarik=${abortCarried.tiketDitarik} " +
                                    "gachaDone=${abortCarried.gachaDone}",
                                result = "folder=$folder",
                            ))
                            fail("REROLL_NEEDS_REVIEW")
                        }
                        if (attempt >= cfg.maxAttempts) {
                            if (savedCount > 0) {
                                transition(AutomationState.FINISHED)
                                emit(RunEvent.Completed(profileId))
                                return@flow
                            }
                            fail("REROLL_TARGET_NOT_FOUND")
                        }
                        transition(AutomationState.NEXT_PROFILE)
                    }
                }
            }
            if (savedCount > 0) {
                transition(AutomationState.FINISHED)
                emit(RunEvent.Completed(profileId))
            } else {
                fail("REROLL_TARGET_NOT_FOUND")
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: RerollFailure) {
            emit(
                RunEvent.Failed(
                    profileId = profileId,
                    state = state,
                    errorCode = failure.errorCode,
                    rollbackRequired = false,
                ),
            )
        } catch (error: Exception) {
            BotLog.error("REROLL", "Error tak terduga state=$state", error)
            emit(
                RunEvent.Failed(
                    profileId = profileId,
                    state = state,
                    errorCode = "REROLL_FAILED",
                    rollbackRequired = false,
                ),
            )
        }
    }

    /** Stop game + settle sebelum backup agar pref tidak berubah di tengah salin. */
    private suspend fun stopGameBeforeBackup() {
        runCatching { gameController.stop() }
        sleeper(1_000L)
    }

    private suspend fun saveNeedsReviewScreenshot(reason: String) {
        val dir = failureCaptureDirectory ?: return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val frame = captureCleanFrame()
            try {
                val file = java.io.File(dir, "needs-review-${System.currentTimeMillis()}-${reason.replace(Regex("[^a-z0-9_-]"), "_")}.png")
                java.io.FileOutputStream(file).use { out ->
                    check(frame.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out))
                    out.fd.sync()
                }
                BotLog.log("REROLL", "screenshot-needs-review berkas=${file.name} alasan=$reason")
                // Simpan 20 screenshot gagal terakhir saja.
                dir.listFiles()?.filter { it.isFile && it.name.endsWith(".png") }
                    ?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
            } finally {
                if (!frame.isRecycled) frame.recycle()
            }
        }
    }

    private suspend fun ensureVpnConnected(): Boolean {
        val pollMs = cfg.vpnPollIntervalMs.coerceAtLeast(1L)
        val maxChecks = maxOf(1, (cfg.vpnWaitTimeoutMs / pollMs).toInt() + 1)
        val deadline = clockMillis() + cfg.vpnWaitTimeoutMs.coerceAtLeast(0L)
        for (checkIdx in 0 until maxChecks) {
            if (sessionGateway.isVpnConnected()) return true
            if (checkIdx + 1 >= maxChecks || clockMillis() >= deadline) break
            sleeper(pollMs)
        }
        return false
    }

    private suspend fun runAttemptWithRelogs(pack: RerollPack): AttemptOutcome {
        var carried = CarriedAttemptState()
        for (relog in 0..MAX_RELOGS_PER_ATTEMPT) {
            val outcome = runAttempt(pack, carried)
            if (outcome is AttemptOutcome.Aborted && outcome.resumable && relog < MAX_RELOGS_PER_ATTEMPT) {
                BotLog.log("REROLL", "Relog ke-${relog + 1} (${outcome.reason}); mempertahankan progres akun")
                if (cfg.requireVpn && !ensureVpnConnected()) {
                    fail("VPN_NOT_CONNECTED")
                }
                gameController.stop()
                gameController.launch()
                carried = outcome.carried
                continue
            }
            if (outcome is AttemptOutcome.Aborted && outcome.reason == "team_ocr_empty") {
                return AttemptOutcome.NeedsReview("team_ocr_empty")
            }
            return outcome
        }
        return AttemptOutcome.Aborted("relog_exhausted", resumable = false, carried = carried)
    }

    private sealed interface AttemptOutcome {
        data class TargetFound(val ranger: String, val seenNames: List<String> = emptyList()) : AttemptOutcome
        data class NotTarget(val label: String, val seenNames: List<String> = emptyList()) : AttemptOutcome
        /** Hasil belum terbaca: quarantine, jangan reset/buang akun. */
        data class NeedsReview(val reason: String, val seenNames: List<String> = emptyList()) : AttemptOutcome
        data class Aborted(
            val reason: String,
            val resumable: Boolean,
            val carried: CarriedAttemptState,
        ) : AttemptOutcome
        data class TimedOut(
            val reason: String = "batas_waktu",
            val carried: CarriedAttemptState = CarriedAttemptState(),
        ) : AttemptOutcome
    }

    private suspend fun runAttempt(
        pack: RerollPack,
        carried: CarriedAttemptState = CarriedAttemptState(),
    ): AttemptOutcome {
        val ruleState = RerollRuleState(carried)
        val startedAt = clockMillis()
        var lastActionAt = startedAt
        var lastProgressAt = startedAt
        var lastIdleLogAt = 0L
        var steps = 0

        val templateCache = HashMap<String, Template?>()
        fun resolveTemplateCached(id: String): Template? {
            if (templateCache.containsKey(id)) return templateCache[id]
            val resolved = templateResolver.resolve(id)
            templateCache[id] = resolved
            return resolved
        }

        val aboveOverlayRules = pack.rules.filter { it.hasTemplate && it.aboveOverlay }
        val normalRules = pack.rules.filter { it.hasTemplate && !it.aboveOverlay }
        val teamRule = pack.rules.firstOrNull { it.templateId == "team_header" }
        val battleHudRule = pack.rules.firstOrNull { it.templateId == "battle_hud" }
        val home7dRule = pack.rules.firstOrNull { it.templateId == "home_7d" }
        val arrowUpRule = pack.rules.firstOrNull { it.templateId == "arrow_up" }
        val arrowRule = pack.rules.firstOrNull { it.templateId == "tutorial_arrow" }
        val loginGuestRule = pack.rules.firstOrNull { it.templateId == "login_guest" }
        val ruleByIndex = pack.rules.associateBy { it.index }

        while (steps < cfg.maxStepsPerAttempt) {
            steps++
            val stepNow = clockMillis()
            if (stepNow - startedAt > cfg.attemptTimeoutMs) {
                return AttemptOutcome.TimedOut("batas_waktu", ruleState.toCarried())
            }
            if (ruleState.cycleAborted) {
                val reason = ruleState.abortReason ?: "nyangkut"
                return AttemptOutcome.Aborted(reason, isResumableAbort(reason), ruleState.toCarried())
            }

            if (stepNow - ruleState.lastVpnCheckAtMs >= VPN_PERIODIC_CHECK_MS) {
                BotActivity.updateLive { it.copy(stage = ruleState.awareness.currentGoal()?.label ?: it.stage) }
            }
            if (cfg.requireVpn && stepNow - ruleState.lastVpnCheckAtMs >= VPN_PERIODIC_CHECK_MS) {
                ruleState.lastVpnCheckAtMs = stepNow
                if (!sessionGateway.isVpnConnected()) {
                    abortAttempt(ruleState, "vpn_putus", "VPN putus di tengah percobaan; berhenti aman")
                    return AttemptOutcome.Aborted("vpn_putus", resumable = false, carried = ruleState.toCarried())
                }
            }
            val frame = captureCleanFrame()
            try {
                val now = clockMillis()
                val (fw, fh) = frameSizeProvider(frame)

                // Layar Terms portrait: template landscape tidak cocok, tangani langsung.
                if (fw == DisplayProfiles.PORTRAIT_WIDTH &&
                    fh == DisplayProfiles.PORTRAIT_HEIGHT
                ) {
                    if (handleTerms(frame, pack, ruleState, allowPortraitFallback = true, now = now)) {
                        lastActionAt = clockMillis()
                        lastProgressAt = lastActionAt
                        sleeper(cfg.postTapDelayMs)
                    } else {
                        sleeper(cfg.pollIntervalMs)
                    }
                    continue
                }
                ruleState.portraitNullStreak = 0
                if (fw > 0 &&
                    (fw != DisplayProfiles.LANDSCAPE_WIDTH ||
                        fh != DisplayProfiles.LANDSCAPE_HEIGHT)
                ) {
                    sleeper(cfg.pollIntervalMs)
                    continue
                }

                val matchCache = HashMap<Int, MatchResult>()
                fun matchRuleLazy(rule: RerollRule): MatchResult? {
                    if (!rule.hasTemplate) return null
                    matchCache[rule.index]?.let { cached ->
                        return cached.takeIf { it.found && it.bounds != null }
                    }
                    val template = resolveTemplateCached(rule.templateId)
                    val result = if (template != null) {
                        matcher.findInRegion(frame, template, rule.threshold, rule.roi)
                    } else {
                        NO_MATCH
                    }
                    matchCache[rule.index] = result
                    return result.takeIf { it.found && it.bounds != null }
                }

                // Evaluasi layar TEAM hanya setelah gacha TIKET ditarik.
                if (ruleState.gachaDone && teamRule != null && matchRuleLazy(teamRule) != null) {
                    if (!ruleState.tiketDitarik) {
                        abortAttempt(ruleState, "tanpa_tiket", "gacha_done menyala tanpa tarikan tiket")
                        return AttemptOutcome.Aborted("tanpa_tiket", resumable = false, carried = ruleState.toCarried())
                    }
                    return evaluateTeamScreen(frame, pack)
                }

                // 1. Rule prioritas di atas sorot tutorial (`aboveOverlay = true`), lazy stop-on-first-match
                val aboveHit = selectFirstMatchingRule(
                    rules = aboveOverlayRules,
                    state = ruleState,
                    nowMs = now,
                    frame = frame,
                    pack = pack,
                    matchLookup = ::matchRuleLazy,
                    templateLookup = ::resolveTemplateCached,
                )
                if (aboveHit != null) {
                    val (aboveRule, aboveMatch) = aboveHit
                    ruleState.sorotAnchor = null
                    val firedNow = dispatchMatchedRule(
                        rule = aboveRule,
                        match = aboveMatch,
                        matchLookup = ::matchRuleLazy,
                        frame = frame,
                        pack = pack,
                        state = ruleState,
                        templateLookup = ::resolveTemplateCached,
                    )
                    if (ruleState.cycleAborted) continue
                    if (firedNow) {
                        val updatedProgress = shouldAdvanceProgressAfterRule(
                            rule = aboveRule,
                            frame = frame,
                            pack = pack,
                            state = ruleState,
                            matchLookup = ::matchRuleLazy,
                            templateLookup = ::resolveTemplateCached,
                            arrowUpRule = arrowUpRule,
                            arrowRule = arrowRule,
                            battleHudRule = battleHudRule,
                            loginGuestRule = loginGuestRule,
                        )
                        lastActionAt = clockMillis()
                        if (updatedProgress) {
                            lastProgressAt = lastActionAt
                        }
                    } else {
                        sleeper(cfg.pollIntervalMs)
                    }
                    continue
                }

                // 1b. Di dalam layar 7D tanpa glow/popup hadiah: baca teksnya
                // agar bot tahu tiket bisa/sudah/belum bisa di-claim. Tanpa
                // bukti teks, status tetap TIDAK_TERBACA (belum terverifikasi).
                if (ruleState.sevenDayInside && !ruleState.sevenDayStatus.terverifikasi &&
                    now - ruleState.sevenDayOcrLastAtMs >= SEVEN_DAY_OCR_INTERVAL_MS &&
                    !seesTemplate(frame, pack, "new_players_glow", ::resolveTemplateCached) &&
                    !seesTemplate(frame, pack, "rewards_obtained", ::resolveTemplateCached)
                ) {
                    ruleState.sevenDayOcrLastAtMs = now
                    val ocrText = extractOcrStrings(ocr.read(frame, null)).joinToString(" ")
                    val ocrStatus = SevenDayTicketChecklist.classifyOcrText(ocrText)
                    if (ocrStatus != null && ocrStatus != ruleState.sevenDayStatus) {
                        ruleState.sevenDayStatus = ocrStatus
                        if (ocrStatus.terverifikasi) {
                            ruleState.awareness.markVerified(RerollStage.EVENT_7D)
                        }
                        BotLog.log(
                            "REROLL",
                            "7D status=${ocrStatus.name} dari teks layar; " +
                                "terverifikasi=${ocrStatus.terverifikasi}",
                        )
                    } else if (ocrStatus == null &&
                        ruleState.sevenDayStatus == SevenDayTicketStatus.BELUM_DICEK
                    ) {
                        ruleState.sevenDayStatus = SevenDayTicketStatus.TIDAK_TERBACA
                        BotLog.log(
                            "REROLL",
                            "7D BELUM TERVERIFIKASI: tidak ada glow claim dan teks " +
                                "claim/terkunci tidak terbaca; cek ulang terbatas",
                        )
                    }
                }

                // 2. Spinner loading aktif -> tunggu tanpa memicu repair / sorot palsu
                if (frame.width > 0 && frame.height > 0 && RerollVision.hasLoadingSpinner(frame)) {
                    ruleState.sorotAnchor = null
                    val loadingStart = ruleState.loadingStartedAtMs ?: now.also { ruleState.loadingStartedAtMs = it }
                    if (now - loadingStart > cfg.loadingBudgetMs) {
                        ruleState.muatBuntuCount++
                        abortAttempt(ruleState, "muat_buntu", "spinner memuat melebihi batas")
                        continue
                    }
                    lastProgressAt = now
                    sleeper(cfg.pollIntervalMs)
                    continue
                }

                // 3. Sorot tutorial cincin kuning stabil 2 frame berturut-turut
                if (frame.width > 0 && frame.height > 0) {
                    val sorot = RerollVision.detectTutorialHighlight(
                        frame = frame,
                        minArea = pack.value("SOROT_MIN_LUAS") ?: 1350,
                        maxArea = pack.value("SOROT_MAX_LUAS") ?: 27_000,
                        maxSide = pack.value("SOROT_MAX_SISI") ?: 240,
                        skipSpinnerCheck = true,
                        isBattleHudVisible = {
                            battleHudRule?.let { matchRuleLazy(it) != null } ?: false
                        },
                    )
                    if (sorot != null) {
                        ruleState.loadingStartedAtMs = null
                        val prev = ruleState.sorotAnchor
                        ruleState.sorotAnchor = sorot
                        if (prev != null &&
                            abs(sorot.x - prev.x) + abs(sorot.y - prev.y) <= SOROT_MAX_JITTER &&
                            now - ruleState.lastSorotFiredAtMs >= SOROT_COOLDOWN_MS
                        ) {
                            ruleState.lastSorotFiredAtMs = now
                            ruleState.sorotAnchor = null
                            BotLog.log("REROLL", "Sorot tutorial di (${sorot.x},${sorot.y})")
                            tap(sorot, frame)
                            lastActionAt = clockMillis()
                            lastProgressAt = lastActionAt
                            sleeper(cfg.postTapDelayMs)
                        } else {
                            sleeper(cfg.pollIntervalMs)
                        }
                        continue
                    }
                    ruleState.sorotAnchor = null
                }

                // 4. Rule biasa (`aboveOverlay = false`), lazy stop-on-first-match
                val normalHit = selectFirstMatchingRule(
                    rules = normalRules,
                    state = ruleState,
                    nowMs = now,
                    frame = frame,
                    pack = pack,
                    matchLookup = ::matchRuleLazy,
                    templateLookup = ::resolveTemplateCached,
                )
                if (normalHit != null) {
                    val (normalRule, normalMatch) = normalHit
                    val isLoadingRule = normalRule.actionName == "_waiting"
                    if (isLoadingRule) {
                        val loadingStart = ruleState.loadingStartedAtMs ?: now.also { ruleState.loadingStartedAtMs = it }
                        if (now - loadingStart > cfg.loadingBudgetMs) {
                            ruleState.muatBuntuCount++
                            abortAttempt(ruleState, "muat_buntu", "layar loading buntu (${normalRule.templateId})")
                            continue
                        }
                    } else {
                        ruleState.loadingStartedAtMs = null
                    }

                    dispatchMatchedRule(
                        rule = normalRule,
                        match = normalMatch,
                        matchLookup = ::matchRuleLazy,
                        frame = frame,
                        pack = pack,
                        state = ruleState,
                        templateLookup = ::resolveTemplateCached,
                    )
                    if (ruleState.cycleAborted) continue

                    val updatedProgress = shouldAdvanceProgressAfterRule(
                        rule = normalRule,
                        frame = frame,
                        pack = pack,
                        state = ruleState,
                        matchLookup = ::matchRuleLazy,
                        templateLookup = ::resolveTemplateCached,
                        arrowUpRule = arrowUpRule,
                        arrowRule = arrowRule,
                        battleHudRule = battleHudRule,
                        loginGuestRule = loginGuestRule,
                    )
                    lastActionAt = clockMillis()
                    if (updatedProgress) {
                        lastProgressAt = lastActionAt
                    }
                    continue
                }

                ruleState.loadingStartedAtMs = null

                // 5. Pending fixedTap dari rule pendahulu
                val pending = ruleState.pendingFixedTapRuleIndex?.let { idx -> ruleByIndex[idx] }
                if (pending != null &&
                    pending.fixedTap != null &&
                    now >= ruleState.pendingFixedTapReadyAtMs &&
                    ruleState.canFire(pending, now)
                ) {
                    ruleState.pendingFixedTapRuleIndex = null
                    executeRule(pending, null, frame, pack, ruleState, ::matchRuleLazy, ::resolveTemplateCached)
                    ruleState.recordFired(pending, clockMillis())
                    queuePendingFixedTap(pending, pack, ruleState)
                    lastActionAt = clockMillis()
                    lastProgressAt = lastActionAt
                    sleeper(cfg.postTapDelayMs)
                    continue
                }

                // 6. Fast reveal spam-tap saat animasi gacha (sebelum/tanpa gacha_skip)
                if (ruleState.inGachaReveal) {
                    if (ruleState.revealTapCount < cfg.gachaRevealMaxTaps) {
                        var tappedReveal = false
                        if (now - ruleState.lastRevealTapAtMs >= cfg.gachaRevealTapIntervalMs) {
                            val revealPt = pack.point("GACHA_REVEAL") ?: ScreenPoint(1210, 1035)
                            ruleState.lastRevealTapAtMs = now
                            ruleState.revealTapCount++
                            BotLog.log("REROLL", "Lewati kapsul gacha (${revealPt.x},${revealPt.y}) #${ruleState.revealTapCount}")
                            tap(revealPt, frame)
                            lastActionAt = clockMillis()
                            lastProgressAt = lastActionAt
                            tappedReveal = true
                        }
                        sleeper(
                            if (tappedReveal) minOf(cfg.pollIntervalMs, cfg.fastPostTapDelayMs) else cfg.pollIntervalMs,
                        )
                        continue
                    }
                    ruleState.inGachaReveal = false
                }

                recordSkippedMissing(pack, ruleState)

                // Heartbeat idle: titik diam terlihat di bot.log, bukan senyap.
                if (now - lastActionAt >= IDLE_LOG_INTERVAL_MS &&
                    now - lastIdleLogAt >= IDLE_LOG_INTERVAL_MS
                ) {
                    lastIdleLogAt = now
                    BotLog.log(
                        "REROLL",
                        "Idle ${(now - lastActionAt) / 1000}s tanpa rule cocok " +
                            "(terakhir=${ruleState.lastFiredTemplateId ?: "-"}, " +
                            "repair=${ruleState.repairCount}) " +
                            ruleState.awareness.decisionLog("idle", event = "heartbeat"),
                    )
                }

                // 7. Penjaga no-match timeout & auto-repair setelah noRuleRepairMs
                if (now - lastProgressAt > cfg.noRuleTimeoutMs) {
                    return AttemptOutcome.TimedOut("tanpa_rule", ruleState.toCarried())
                }
                if (now - lastActionAt >= cfg.noRuleRepairMs) {
                    BotLog.log("REROLL", "${cfg.noRuleRepairMs / 1000}s tanpa rule cocok -> repair")
                    repairStuckScreen(
                        frame = frame,
                        pack = pack,
                        state = ruleState,
                        matchLookup = ::matchRuleLazy,
                        templateLookup = ::resolveTemplateCached,
                        arrowUpRule = arrowUpRule,
                        arrowRule = arrowRule,
                        battleHudRule = battleHudRule,
                        loginGuestRule = loginGuestRule,
                    )
                    lastActionAt = clockMillis()
                    // Repair tidak menggeser lastProgressAt: layar tak dikenal
                    // tetap dibatasi noRuleTimeoutMs, bukan berputar selamanya.
                    sleeper(cfg.postTapDelayMs)
                    continue
                }
                sleeper(cfg.pollIntervalMs)
            } finally {
                if (!frame.isRecycled) frame.recycle()
            }
        }
        return AttemptOutcome.TimedOut("batas_langkah", ruleState.toCarried())
    }

    private suspend fun shouldAdvanceProgressAfterRule(
        rule: RerollRule,
        frame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
        matchLookup: (RerollRule) -> MatchResult?,
        templateLookup: (String) -> Template?,
        arrowUpRule: RerollRule?,
        arrowRule: RerollRule?,
        battleHudRule: RerollRule?,
        loginGuestRule: RerollRule?,
    ): Boolean {
        if (!rule.repeatable && state.sameRuleRepeats >= MAX_RULE_REPEAT) {
            BotLog.log("REROLL", "Rule ${rule.templateId} berulang ${state.sameRuleRepeats}x -> repair")
            repairStuckScreen(
                frame = frame,
                pack = pack,
                state = state,
                matchLookup = matchLookup,
                templateLookup = templateLookup,
                arrowUpRule = arrowUpRule,
                arrowRule = arrowRule,
                battleHudRule = battleHudRule,
                loginGuestRule = loginGuestRule,
            )
            state.sameRuleRepeats = 0
            sleeper(cfg.postTapDelayMs)
            return true
        }
        sleeper(postRuleDelayMs(rule))
        return rule.actionName == "_waiting" || rule.repeatable || state.sameRuleRepeats == 0
    }

    private fun postRuleDelayMs(rule: RerollRule): Long = when {
        rule.actionName == "_waiting" -> cfg.pollIntervalMs
        rule.actionName == "_deploy" ||
            rule.actionName == "_gacha_skip" ||
            rule.templateId == "touch_screen" ||
            rule.templateId == "touch_screen_bawah" ->
            minOf(cfg.postTapDelayMs, cfg.fastPostTapDelayMs)
        else -> cfg.postTapDelayMs
    }

    private suspend fun dispatchMatchedRule(
        rule: RerollRule,
        match: MatchResult,
        matchLookup: (RerollRule) -> MatchResult?,
        frame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
        templateLookup: (String) -> Template?,
    ): Boolean {
        if (rule.templateId !in DONT_SHOW_POPUP_TEMPLATES) state.popupTracker.observe(null)
        val popupSignature = if (rule.templateId in DONT_SHOW_POPUP_TEMPLATES) {
            val c = match.bounds?.centerPointSafe()
            PopupDismissTracker.signature(rule.templateId, c?.x ?: 0, c?.y ?: 0, frame)
        } else {
            null
        }
        if (popupSignature != null) state.popupTracker.observe(popupSignature)
        if (cfg.dontShowTodayEnabled && popupSignature != null &&
            state.popupTracker.shouldCheckCheckbox(popupSignature)
        ) {
            val (fw, fh) = resolvedSize(frame)
            val ocrRegion = if (frame.width > 0 && frame.height > 0) {
                Rect(0, (fh * 0.55f).toInt(), fw, fh)
            } else {
                null
            }
            val points = DontShowToday.findCheckboxPoints(
                ocr.read(frame, ocrRegion),
                cfg.dontShowTodayCheckboxOffsetX,
                fw,
                fh,
            )
            if (points.isNotEmpty()) {
                for (point in points) {
                    BotLog.log("REROLL", "Centang don't-show checkbox di (${point.x},${point.y})")
                    tap(point, frame)
                    sleeper(cfg.postTapDelayMs)
                }
                state.popupTracker.markCheckboxChecked(popupSignature)
                state.dontShowCheckedForPopup = true
                return true
            }
        }

        executeRule(rule, match, frame, pack, state, matchLookup, templateLookup)
        if (popupSignature != null) {
            // Popup sama yang belum hilang tidak boleh dicentang lagi
            // (toggle lepas); tracker hanya reset saat popup berganti/hilang.
            state.popupTracker.markCloseAttempt(popupSignature)
        }
        state.recordFired(rule, clockMillis())
        queuePendingFixedTap(rule, pack, state)
        return true
    }

    private fun selectFirstMatchingRule(
        rules: List<RerollRule>,
        state: RerollRuleState,
        nowMs: Long,
        frame: Bitmap,
        pack: RerollPack,
        matchLookup: (RerollRule) -> MatchResult?,
        templateLookup: (String) -> Template?,
    ): Pair<RerollRule, MatchResult>? {
        for (rule in rules) {
            if (!rule.hasTemplate) continue
            if (!state.canFire(rule, nowMs)) continue
            if (!isRulePhaseEligibleBeforeMatch(rule, state)) continue
            val match = matchLookup(rule) ?: continue
            if (isRuleConditionMet(rule, match, matchLookup, state, nowMs, frame, pack, templateLookup)) {
                return rule to match
            }
        }
        return null
    }

    private fun isRulePhaseEligibleBeforeMatch(
        rule: RerollRule,
        state: RerollRuleState,
    ): Boolean = when (rule.templateId) {
        // Kondisi di isRuleConditionMet yang menegakkan gerbang checklist;
        // fase di sini sengaja longgar agar evaluasi/abort tetap tercapai.
        "home_7d" -> !state.gachaDone && !state.sevenDayStatus.terverifikasi
        "home_giftbox" -> !state.giftboxChecked && !state.gachaDone
        "home_gacha" -> state.gachaDone || !state.rubiGachaSelesai ||
            SevenDayTicketChecklist.canProceedToTicketGacha(
                state.sevenDayStatus, state.giftboxChecked, state.ticketsClaimed,
            )
        "team_header" -> !state.gachaDone
        else -> true
    }

    private fun isRuleConditionMet(
        rule: RerollRule,
        match: MatchResult,
        matchLookup: (RerollRule) -> MatchResult?,
        state: RerollRuleState,
        nowMs: Long,
        frame: Bitmap,
        pack: RerollPack,
        templateLookup: (String) -> Template?,
    ): Boolean {
        return when (rule.templateId) {
            "home_7d" -> {
                if (!hasPostTutorialHome(frame, pack, state, templateLookup) ||
                    state.gachaDone || state.sevenDayStatus.terverifikasi
                ) {
                    return false
                }
                val center = match.bounds?.centerPointSafe()
                val badge = sevenDayBadgeDetector(frame, center)
                if (state.sevenDayInside) {
                    // Baru kembali ke Home dari layar 7D: nilai hasilnya.
                    state.sevenDayInside = false
                    val status = SevenDayTicketChecklist.classify(
                        SevenDayEvidence(
                            home7dVisible = true,
                            newBadgeVisible = badge,
                            claimTapDone = state.sevenDayClaimTapCount > 0,
                            returnedHomeAfterClaimTap = state.sevenDayClaimTapCount > 0,
                        ),
                    )
                    state.sevenDayStatus = status
                    BotLog.log(
                        "REROLL",
                        "7D kembali ke Home: badge=${if (badge) "masih ada" else "hilang"} " +
                            "claimTap=${state.sevenDayClaimTapCount} status=${status.name} " +
                            "terverifikasi=${status.terverifikasi}",
                    )
                    if (status.terverifikasi) {
                        state.awareness.markVerified(RerollStage.EVENT_7D)
                        state.awareness.markInProgress(RerollStage.TIKET)
                        return false
                    }
                }
                if (!SevenDayTicketChecklist.shouldCheckSevenDayAgain(
                        state.sevenDayAttempts, state.sevenDayStatus,
                    )
                ) {
                    abortAttempt(
                        state,
                        "7d_belum_terverifikasi",
                        "status tiket 7D ${state.sevenDayStatus.name} setelah " +
                            "${state.sevenDayAttempts}x cek; berhenti aman, tidak lanjut Gift Box/gacha",
                    )
                    return false
                }
                if (badge) state.sevenDayStatus = SevenDayTicketStatus.BISA_DI_CLAIM
                true
            }
            "home_giftbox" -> {
                if (!hasPostTutorialHome(frame, pack, state, templateLookup) ||
                    state.giftboxChecked || state.gachaDone
                ) {
                    return false
                }
                if (SevenDayTicketChecklist.canProceedToGiftBox(state.sevenDayStatus)) {
                    BotLog.log(
                        "REROLL",
                        "Gift Box dibuka: 7D terverifikasi status=${state.sevenDayStatus.name}",
                    )
                    return true
                }
                // 7D belum terverifikasi: Gift Box TIDAK boleh jadi jalan pintas.
                if (!state.sevenDayUnverifiedLogged) {
                    state.sevenDayUnverifiedLogged = true
                    BotLog.log(
                        "REROLL",
                        "Gift Box ditahan: 7D BELUM TERVERIFIKASI " +
                            "status=${state.sevenDayStatus.name} cek=${state.sevenDayAttempts}x; " +
                            "wajib cek 7D dulu",
                    )
                }
                hasSevenDayTimedOut(homeGiftboxMatched = true, state = state, nowMs = nowMs)
                false
            }
            "home_gacha" -> {
                state.gachaDone || !state.rubiGachaSelesai ||
                    SevenDayTicketChecklist.canProceedToTicketGacha(
                        state.sevenDayStatus, state.giftboxChecked, state.ticketsClaimed,
                    )
            }
            "team_header" -> !state.gachaDone
            else -> true
        }
    }

    private fun hasPostTutorialHome(
        frame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
        templateLookup: (String) -> Template?,
    ): Boolean {
        if (state.postStageCleared) {
            state.awareness.markVerified(RerollStage.LOGIN)
            state.awareness.markVerified(RerollStage.TUTORIAL)
            state.awareness.markVerified(RerollStage.STAGE)
            return true
        }
        if (seesTemplate(frame, pack, "home_quest_2_3", templateLookup) ||
            seesTemplate(frame, pack, "home_level_3", templateLookup)
        ) {
            state.postRestartDone = true
            state.postStageCleared = true
            return true
        }
        return false
    }

    private fun hasSevenDayTimedOut(
        homeGiftboxMatched: Boolean,
        state: RerollRuleState,
        nowMs: Long,
    ): Boolean {
        if (state.sevenDayStatus.terverifikasi || !homeGiftboxMatched) return false
        val firstSeen = state.sevenDayHomeFirstSeenAtMs ?: nowMs.also { state.sevenDayHomeFirstSeenAtMs = it }
        if (nowMs - firstSeen < SEVEN_DAY_WAIT_MS) return false
        if (!state.sevenDayGaveUpLogged) {
            state.sevenDayGaveUpLogged = true
            if (state.sevenDayAttempts == 0) {
                state.sevenDayStatus = SevenDayTicketStatus.TIDAK_DITEMUKAN
            }
            abortAttempt(
                state,
                "7d_belum_terverifikasi",
                "ikon/status 7D tidak terverifikasi setelah ${(nowMs - firstSeen) / 1000}s di Home " +
                    "(status=${state.sevenDayStatus.name}); berhenti aman, tidak lanjut Gift Box/gacha",
            )
        }
        return false
    }

    private fun seesTemplate(
        frame: Bitmap,
        pack: RerollPack,
        templateId: String,
        templateLookup: (String) -> Template? = { templateResolver.resolve(it) },
    ): Boolean {
        val template = templateLookup(templateId) ?: return false
        val spec = pack.templateSpec(templateId)
        val ruleSpec = pack.rules.firstOrNull { it.templateId == templateId }
        val threshold = spec?.threshold ?: ruleSpec?.threshold ?: 0.85f
        val roi = spec?.roi ?: ruleSpec?.roi
        val result = matcher.findInRegion(frame, template, threshold, roi)
        return result.found && result.bounds != null
    }

    private fun recordSkippedMissing(pack: RerollPack, state: RerollRuleState) {
        for (rule in pack.rules) {
            if (!rule.hasTemplate && rule.templateId !in PENDING_FIXED_TAP_TRIGGERS.values) {
                state.skippedMissingTemplates += rule.templateId
            }
        }
    }

    private fun queuePendingFixedTap(rule: RerollRule, pack: RerollPack, state: RerollRuleState) {
        val pendingId = PENDING_FIXED_TAP_TRIGGERS[rule.templateId] ?: return
        val pending = pack.rules.firstOrNull { it.templateId == pendingId } ?: return
        if (pending.fixedTap != null) {
            state.pendingFixedTapRuleIndex = pending.index
            state.pendingFixedTapReadyAtMs = clockMillis() + PENDING_FIXED_TAP_DELAY_MS
        }
    }

    private suspend fun handleTerms(
        initialFrame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
        allowPortraitFallback: Boolean,
        now: Long,
    ): Boolean {
        // Disiplin sama dengan NEW: satu tap checkbox, settle 900ms,
        // verifikasi frame segar, maks 2 tap/checkbox, Agree maks 2.
        // Fallback tap portrait hanya bila template terms_page terbukti.
        var frame = initialFrame
        var ownsFrame = false
        var verifiedLayout: TermsOfUseLayout? = null
        suspend fun freshFrame(): Bitmap {
            val next = captureCleanFrame()
            if (ownsFrame && !frame.isRecycled) frame.recycle()
            frame = next; ownsFrame = true
            return frame
        }
        try {
            for (round in 0 until MAX_TERMS_SCROLL_ROUNDS) {
                val (fw, fh) = frameSizeProvider(frame)
                val layout = verifiedLayout ?: runCatching { termsDetector(frame) }.getOrNull()
                verifiedLayout = null
                if (layout == null) {
                    if (round == 0 && allowPortraitFallback && fw <= fh &&
                        pack.termsFallbackTaps.isNotEmpty() && seesTemplate(frame, pack, "terms_page")
                    ) {
                        state.portraitNullStreak++
                        val cooldownElapsed = state.termsAgreeTappedAtMs == 0L ||
                            now - state.termsAgreeTappedAtMs >= PORTRAIT_FALLBACK_COOLDOWN_AFTER_AGREE_MS
                        if (state.portraitNullStreak >= PORTRAIT_FALLBACK_NULL_STREAK && cooldownElapsed &&
                            state.termsAgreeTapCount < 2
                        ) {
                            state.portraitNullStreak = 0
                            BotLog.log("REROLL", "Terms portrait fallback terbukti terms_page (${pack.termsFallbackTaps.size} tap)")
                            for (point in pack.termsFallbackTaps) { tap(point, frame); sleeper(TERMS_SETTLE_MS) }
                            state.termsAgreeTappedAtMs = clockMillis()
                            state.termsAgreeTapCount++
                            return true
                        }
                    }
                    return false
                }
                state.portraitNullStreak = 0
                val unchecked = layout.uncheckedCheckboxes
                BotLog.log("REROLL", "Terms (${fw}x${fh}): ${layout.checkboxes.size} kotak, ${unchecked.size} belum")
                if (unchecked.isNotEmpty()) {
                    val box = unchecked.first()
                    val key = termsCheckboxKey(box)
                    val taps = state.termsTapCounts[key] ?: 0
                    if (taps >= 2) {
                        BotLog.error("REROLL", "TERMS_CHECKBOX_NOT_VERIFIED kotak=$key sudah 2 tap")
                        abortAttempt(state, "terms_checkbox", "checkbox Terms tidak terverifikasi sesudah 2 tap")
                        return true
                    }
                    tap(box.center, frame)
                    state.termsTapCounts[key] = taps + 1
                    sleeper(TERMS_SETTLE_MS)
                    val verify = freshFrame()
                    val after = runCatching { termsDetector(verify) }.getOrNull()
                    val stillUnchecked = after?.uncheckedCheckboxes?.any { termsCheckboxKey(it) == key } == true
                    BotLog.log("REROLL", "terms-centang kotak=$key tap=${taps + 1} terverifikasi=${!stillUnchecked}")
                    // Frame segar sudah membuktikan semua tercentang + Agree
                    // terlihat: lanjut Agree dari frame itu, bukan tap buta.
                    if (after != null && after.uncheckedCheckboxes.isEmpty() && after.agreeCenter != null) {
                        verifiedLayout = after
                        continue
                    }
                    return true
                }
                val agree = layout.agreeCenter
                if (agree != null) {
                    if (state.termsAgreeTapCount >= 2) {
                        BotLog.error("REROLL", "TERMS_AGREE_NOT_CONFIRMED sudah 2 tap Agree")
                        abortAttempt(state, "terms_agree", "Agree Terms tidak terkonfirmasi sesudah 2 tap")
                        return true
                    }
                    BotLog.log("REROLL", "Tekan Agree di (${agree.x},${agree.y})")
                    tap(agree, frame)
                    state.termsAgreeTapCount++
                    state.termsAgreeTappedAtMs = clockMillis()
                    sleeper(TERMS_SETTLE_MS)
                    return true
                }
                val w = fw.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_WIDTH
                val h = fh.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_HEIGHT
                BotLog.log("REROLL", "Tombol Agree belum terlihat -> gulir ke bawah")
                swipe(ScreenPoint(w / 2, (h * 0.78f).toInt()), ScreenPoint(w / 2, (h * 0.25f).toInt()), frame, durationMs = 350L)
                sleeper(300L)
                freshFrame()
            }
        } finally {
            if (ownsFrame && !frame.isRecycled) frame.recycle()
        }
        return true
    }

    private suspend fun executeRule(
        rule: RerollRule,
        match: MatchResult?,
        frame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
        matchLookup: (RerollRule) -> MatchResult?,
        templateLookup: (String) -> Template?,
    ) {
        val previousScreen = state.awareness.observeScreen(
            RerollAwareness.classifyScreen(rule.templateId),
        )
        BotLog.log(
            "REROLL",
            state.awareness.decisionLog(
                action = "${rule.templateId}/${rule.actionName}",
                evidence = "${rule.templateId}:${match?.confidence}",
                transition = if (previousScreen != state.awareness.screen) {
                    "${previousScreen.name}->${state.awareness.screen.name}"
                } else {
                    null
                },
            ),
        )
        when (rule.templateId) {
            "tap_to_start", "home_quest_2_3", "home_level_3" -> {
                state.awareness.markVerified(RerollStage.LOGIN)
            }
            "tutorial_arrow", "arrow_up", "skip_tutorial" ->
                state.awareness.markInProgress(RerollStage.TUTORIAL)
            "stage_satu", "stage_start", "battle_hud" -> {
                state.awareness.markVerified(RerollStage.TUTORIAL)
                state.awareness.markInProgress(RerollStage.STAGE)
            }
            "rewards_obtained", "beginner_bonus" -> {
                if (state.sevenDayInside || state.sevenDayClaimTapCount > 0) {
                    state.sevenDayStatus = SevenDayTicketStatus.SUDAH_DI_CLAIM
                    state.awareness.markVerified(RerollStage.EVENT_7D)
                    state.awareness.markInProgress(RerollStage.TIKET)
                    BotLog.log(
                        "REROLL",
                        state.awareness.decisionLog(
                            "verifikasi-7D", "popup hadiah -> status=SUDAH_DI_CLAIM",
                        ),
                    )
                }
            }
        }
        val center = match?.bounds?.centerPointSafe()
        suspend fun tapFixedOrCenter() {
            val point = rule.fixedTap ?: center ?: return
            tap(point, frame)
        }
        suspend fun tapCenterOrFixed() {
            val point = center ?: rule.fixedTap ?: return
            tap(point, frame)
        }

        when (rule.actionName) {
            "_waiting" -> Unit
            "_deploy" -> {
                val slots = pack.pointList("RANGER_SLOTS")
                if (slots.isNotEmpty()) {
                    tap(slots[state.deploySlot % slots.size], frame)
                    state.deploySlot++
                }
            }
            "_drag_add" -> {
                val from = pack.point("TEAM_CARD_FROM")
                val to = pack.point("TEAM_SLOT_TO")
                if (from != null && to != null) swipe(from, to, frame, durationMs = 550L)
            }
            "_drag_remove" -> {
                val arrowRule = pack.rules.firstOrNull { it.templateId == "tutorial_arrow" }
                val arrowX = arrowRule?.let { matchLookup(it)?.bounds?.centerPointSafe()?.x }
                val fromX = arrowX ?: pack.point("TEAM_CARD_FROM")?.x ?: (frame.width / 2).takeIf { it > 0 } ?: 1208
                val rowY = pack.value("TEAM_ROW_Y") ?: return
                val dropY = pack.value("TEAM_DROP_Y") ?: return
                swipe(ScreenPoint(fromX, rowY), ScreenPoint(fromX, dropY), frame, durationMs = 550L)
            }
            "_follow_arrow" -> {
                val pt = center ?: return
                val fallback = pack.value("ARROW_OFFSET_Y") ?: 338
                val target = if (frame.width > 0 && frame.height > 0) {
                    RerollVision.findArrowTarget(frame, pt, upward = false, fallbackOffsetY = fallback)
                } else {
                    clampLandscape(ScreenPoint(pt.x, pt.y + fallback))
                }
                tap(target, frame)
            }
            "_follow_arrow_up" -> {
                val pt = center ?: return
                val fallback = pack.value("ARROW_OFFSET_Y") ?: 338
                val target = if (frame.width > 0 && frame.height > 0) {
                    RerollVision.findArrowTarget(frame, pt, upward = true, fallbackOffsetY = fallback)
                } else {
                    clampLandscape(ScreenPoint(pt.x, pt.y - fallback))
                }
                tap(target, frame)
            }
            "_allow_notifikasi" -> {
                val (_, fh) = frameSizeProvider(frame)
                val point = if (center != null && fh > 0) {
                    val offset = (127f * fh / 720f).roundToInt()
                    ScreenPoint(center.x, center.y + offset)
                } else {
                    rule.fixedTap ?: center ?: return
                }
                tap(point, frame)
            }
            "_gacha_confirm" -> {
                if (seesTemplate(frame, pack, "gacha_ticket_cost", templateLookup)) {
                    state.pakaiTiket = true
                    state.tiketDitarik = true
                    state.ticketsClaimed = true
                    state.postStageCleared = true
                    state.sevenDayStatus = SevenDayTicketStatus.TIKET_SUDAH_ADA
                    state.awareness.markVerified(RerollStage.EVENT_7D)
                    state.awareness.markVerified(RerollStage.TIKET)
                    state.awareness.markVerified(RerollStage.GIFT_BOX)
                    state.awareness.markInProgress(RerollStage.GACHA)
                }
                state.inGachaReveal = true
                state.revealTapCount = 0
                state.lastRevealTapAtMs = 0L
                val point = rule.fixedTap ?: center ?: return
                tap(point, frame)
                sleeper(250L)
            }
            "_pull" -> handlePullGacha(frame, pack, state)
            "_go_to_team" -> {
                state.inGachaReveal = false
                val target = center ?: rule.fixedTap ?: return
                if (state.tiketDitarik) {
                    state.gachaDone = true
                    state.awareness.markVerified(RerollStage.GACHA)
                    state.awareness.markInProgress(RerollStage.CEK_TEAM)
                    BotLog.log("REROLL", "Hasil gacha TIKET -> menuju TEAM untuk dinilai")
                    tap(target, frame)
                } else {
                    state.rubiGachaSelesai = true
                    val okOffset = pack.value("OK_DARI_PUSAT") ?: 680
                    val okX = max(20, target.x - okOffset)
                    BotLog.log("REROLL", "Hasil gacha rubi tutorial -> tekan OK ($okX,${target.y})")
                    tap(ScreenPoint(okX, target.y), frame)
                }
            }
            "_gacha_skip" -> {
                state.inGachaReveal = true
                state.revealTapCount = 0
                val point = center ?: pack.point("GACHA_REVEAL") ?: rule.fixedTap ?: return
                tap(point, frame)
            }
            "_open_gacha" -> {
                state.inGachaReveal = false
                if (state.gachaDone) {
                    pack.point("HOME_MYTEAM")?.let { tap(it, frame) }
                } else if (state.rubiGachaSelesai &&
                    !SevenDayTicketChecklist.canProceedToTicketGacha(
                        state.sevenDayStatus, state.giftboxChecked, state.ticketsClaimed,
                    )
                ) {
                    val missed = state.awareness.detectMissedBefore(RerollStage.GACHA)
                    BotLog.log(
                        "REROLL",
                        state.awareness.decisionLog(
                            "tahan-gacha",
                            "terlewat=${missed.joinToString(",") { it.label }} " +
                                "status7D=${state.sevenDayStatus.name}; kembali cek tahap itu",
                        ),
                    )
                } else {
                    tapCenterOrFixed()
                }
            }
            "_open_7d" -> {
                state.postRestartDone = true
                state.postStageCleared = true
                state.awareness.markVerified(RerollStage.LOGIN)
                state.awareness.markVerified(RerollStage.TUTORIAL)
                state.awareness.markVerified(RerollStage.STAGE)
                state.awareness.markInProgress(RerollStage.EVENT_7D)
                state.sevenDayAttempts++
                state.sevenDayInside = true
                state.sevenDayOpened = true
                state.sevenDayHomeFirstSeenAtMs = null
                BotLog.log(
                    "REROLL",
                    state.awareness.decisionLog(
                        "buka-7D", "cek ke-${state.sevenDayAttempts} status=${state.sevenDayStatus.name}",
                    ),
                )
                tapCenterOrFixed()
            }
            "_klaim_attendance" -> {
                // Glow = tiket/hadiah bisa di-claim. Tap saja belum verifikasi:
                // verifikasi dari popup hadiah / badge hilang / tiket terbukti.
                state.sevenDayOpened = true
                state.sevenDayInside = true
                state.sevenDayStatus = SevenDayTicketStatus.BISA_DI_CLAIM
                state.sevenDayClaimTapCount++
                state.awareness.markInProgress(RerollStage.EVENT_7D)
                state.awareness.markInProgress(RerollStage.TIKET)
                BotLog.log(
                    "REROLL",
                    state.awareness.decisionLog(
                        "claim-7D", "glow terlihat -> BISA_DI_CLAIM tap#${state.sevenDayClaimTapCount}",
                    ),
                )
                tapCenterOrFixed()
            }
            "_open_giftbox" -> {
                if (!SevenDayTicketChecklist.canProceedToGiftBox(state.sevenDayStatus)) {
                    val missed = state.awareness.detectMissedBefore(RerollStage.GIFT_BOX)
                    BotLog.log(
                        "REROLL",
                        state.awareness.decisionLog(
                            "tahan-giftbox",
                            "TERLEWAT ${missed.joinToString(",") { it.label }} " +
                                "status7D=${state.sevenDayStatus.name}; kembali cek 7D",
                        ),
                    )
                    return
                }
                state.postRestartDone = true
                state.postStageCleared = true
                state.awareness.markInProgress(RerollStage.GIFT_BOX)
                tapCenterOrFixed()
            }
            "_giftbox_accept_all" -> {
                state.giftboxAccepted = true
                state.awareness.markInProgress(RerollStage.GIFT_BOX)
                BotLog.log(
                    "REROLL",
                    state.awareness.decisionLog("giftbox-accept-all", "menunggu konfirmasi"),
                )
                tapCenterOrFixed()
            }
            "_all_gifts_accepted" -> {
                if (state.giftboxAccepted) state.ticketsClaimed = true
                state.giftboxChecked = true
                state.postRestartDone = true
                state.postStageCleared = true
                state.awareness.markVerified(RerollStage.GIFT_BOX)
                BotLog.log(
                    "REROLL",
                    state.awareness.decisionLog(
                        "giftbox-selesai", "acceptAll=${state.giftboxAccepted}",
                    ),
                )
                tapFixedOrCenter()
            }
            "_giftbox_header" -> {
                // Menutup Gift Box bukan bukti tiket didapat.
                state.giftboxChecked = true
                if (state.giftboxAccepted) state.ticketsClaimed = true
                state.postRestartDone = true
                state.postStageCleared = true
                state.awareness.markVerified(RerollStage.GIFT_BOX)
                BotLog.log(
                    "REROLL",
                    state.awareness.decisionLog(
                        "tutup-giftbox",
                        "acceptAll=${state.giftboxAccepted} ticketsClaimed=${state.ticketsClaimed}",
                    ),
                )
                val point = pack.point("GIFTBOX_CLOSE") ?: rule.fixedTap ?: center ?: return
                tap(point, frame)
            }
            "_pilih_stage_satu" -> {
                if (seesTemplate(frame, pack, "quest_1_3", templateLookup)) {
                    state.postRestartDone = true
                }
                if (state.postStageCleared || seesTemplate(frame, pack, "quest_2_3", templateLookup)) {
                    state.postRestartDone = true
                    state.postStageCleared = true
                    val back = pack.point("BACK_BUTTON") ?: rule.fixedTap ?: return
                    tap(back, frame)
                } else {
                    tapCenterOrFixed()
                }
            }
            "_restart_check" -> {
                state.rubiGachaSelesai = true
                state.postRestartDone = true
                state.inGachaReveal = false
                tapFixedOrCenter()
            }
            "_level_up", "_clear_bonus" -> {
                if (state.postRestartDone) state.postStageCleared = true
                tapFixedOrCenter()
            }
            "_pick_language" -> {
                state.relaunchCount = 0
                (pack.point("LANG_ENGLISH") ?: rule.fixedTap)?.let { tap(it, frame) }
                sleeper(200L)
                pack.point("LANG_OK")?.let { tap(it, frame) }
            }
            "_accept_terms" -> {
                val (fw, fh) = frameSizeProvider(frame)
                handleTerms(frame, pack, state, allowPortraitFallback = fw <= fh, now = clockMillis())
            }
            "_leave_team" -> {
                if (!state.gachaDone) {
                    val point = pack.point("BACK_BUTTON") ?: rule.fixedTap
                    if (point != null) tap(point, frame)
                }
            }
            "_keluar_shop" -> {
                state.shopCount++
                state.rubiGachaSelesai = true
                if (state.shopCount >= 6) {
                    abortAttempt(state, "shop", "layar SHOP tidak mau ditutup setelah 6 kali")
                } else {
                    val point = pack.point("BACK_BUTTON") ?: rule.fixedTap
                    if (point != null) tap(point, frame)
                }
            }
            "_close_oauth_webview" -> {
                if (!sessionGateway.pressBack()) {
                    val point = pack.point("POJOK_KIRI_ATAS") ?: rule.fixedTap
                    if (point != null) tap(point, frame)
                }
            }
            "_retry_network" -> {
                val now = clockMillis()
                if (state.retryLastAtMs > 0L && now - state.retryLastAtMs > NETWORK_STREAK_RESET_MS) {
                    state.retryCount = 0
                    state.retryStreakStartMs = 0L
                }
                state.retryLastAtMs = now
                state.retryCount++
                if (state.retryCount == 1 || state.retryStreakStartMs == 0L) {
                    state.retryStreakStartMs = now
                }
                val elapsed = now - state.retryStreakStartMs
                if (state.retryCount >= NETWORK_MAX_HITS && elapsed >= NETWORK_STREAK_MIN_MS) {
                    abortAttempt(state, "jaringan", "koneksi gagal ${state.retryCount}x selama ${elapsed / 1000}s")
                } else {
                    tapFixedOrCenter()
                }
            }
            "_go_to_team", "_open_7d", "_open_giftbox", "_open_gacha",
            "_klaim_attendance", "_giftbox_accept_all", "_pilih_stage_satu",
            "tap_match_center",
            -> tapCenterOrFixed()
            else -> tapFixedOrCenter()
        }
    }

    private suspend fun handlePullGacha(frame: Bitmap, pack: RerollPack, state: RerollRuleState) {
        state.inGachaReveal = false
        val backPoint = pack.point("BACK_BUTTON") ?: ScreenPoint(196, 57)
        if (state.gachaDone) {
            tap(backPoint, frame)
            return
        }
        if (ticketPullDetector(frame, pack)) {
            state.pakaiTiket = true
            state.tiketDitarik = true
            state.ticketsClaimed = true
            state.postStageCleared = true
            state.sevenDayStatus = SevenDayTicketStatus.TIKET_SUDAH_ADA
            state.awareness.markVerified(RerollStage.EVENT_7D)
            state.awareness.markVerified(RerollStage.TIKET)
            state.awareness.markVerified(RerollStage.GIFT_BOX)
            state.awareness.markInProgress(RerollStage.GACHA)
            val single = pack.point("PULL_SINGLE") ?: pack.point("PULL_MULTI") ?: return
            BotLog.log("REROLL", "Tarik gacha TIKET di (${single.x},${single.y})")
            tap(single, frame)
            return
        }
        if (state.pakaiTiket) {
            state.gachaDone = true
            state.awareness.markVerified(RerollStage.GACHA)
            state.awareness.markInProgress(RerollStage.CEK_TEAM)
            BotLog.log("REROLL", "Tiket gacha habis dipakai -> kembali ke Home menuju TEAM")
            tap(backPoint, frame)
            return
        }
        if (state.rubiGachaSelesai) {
            // Tiket tidak terbukti ada di gacha: bot sadar ada tahap terlewat.
            // Wajib kembali mengecek 7D dulu (bukan Gift Box saja), terbatas.
            state.emptyGachaExits++
            if (SevenDayTicketChecklist.shouldRecheckSevenDay(state.sevenDayRecheckCycles)) {
                state.sevenDayRecheckCycles++
                state.ticketsClaimed = false
                state.giftboxChecked = false
                state.giftboxAccepted = false
                state.sevenDayStatus = SevenDayTicketStatus.BELUM_DICEK
                state.sevenDayInside = false
                state.sevenDayClaimTapCount = 0
                state.sevenDayAttempts = 0
                state.sevenDayHomeFirstSeenAtMs = null
                state.sevenDayUnverifiedLogged = false
                state.sevenDayGaveUpLogged = false
                state.awareness.reopen(RerollStage.EVENT_7D)
                state.awareness.reopen(RerollStage.TIKET)
                state.awareness.reopen(RerollStage.GIFT_BOX)
                BotLog.log(
                    "REROLL",
                    state.awareness.decisionLog(
                        "cek-ulang-7D",
                        "tiket tidak terlihat di gacha; siklus ${state.sevenDayRecheckCycles}/" +
                            "${SevenDayTicketChecklist.MAX_TICKET_RECHECK_CYCLES}",
                    ),
                )
            } else {
                abortAttempt(
                    state, "tanpa_tiket",
                    "tiket tidak tersedia setelah cek ulang 7D " +
                        "${state.sevenDayRecheckCycles}x; berhenti aman",
                )
            }
            tap(backPoint, frame)
            return
        }
        val n = state.pullCount
        state.pullCount = n + 1
        val point = when (cfg.pullMode) {
            PullMode.SATUAN -> pack.point("PULL_SINGLE") ?: pack.point("PULL_MULTI")
            PullMode.MULTI -> if (n % 3 == 2) {
                pack.point("PULL_SINGLE") ?: pack.point("PULL_MULTI")
            } else {
                pack.point("PULL_MULTI") ?: pack.point("PULL_SINGLE")
            }
        } ?: return
        BotLog.log("REROLL", "Pull rubi mode=${cfg.pullMode.label} ke-${n + 1}")
        tap(point, frame)
        state.pulled = true
    }

    private suspend fun evaluateTeamScreen(
        initialFrame: Bitmap,
        pack: RerollPack,
    ): AttemptOutcome {
        val roi = pack.rect("ROI_KARTU1")
        val seenTexts = mutableListOf<String>()
        var currentFrame = initialFrame
        var ownsCurrentFrame = false

        try {
            var prevSimple: String? = null
            for (attempt in 0 until KARTU_STABIL_TRIES) {
                if (attempt > 0) {
                    sleeper(KARTU_STABIL_DELAY_MS)
                    val captured = captureCleanFrame()
                    if (ownsCurrentFrame && !currentFrame.isRecycled) currentFrame.recycle()
                    currentFrame = captured
                    ownsCurrentFrame = true
                }
                if (currentFrame.width > 0 && currentFrame.height > 0 &&
                    RerollVision.detectTutorialHighlight(currentFrame) != null
                ) {
                    continue
                }
                val ocrResult = ocr.read(currentFrame, roi)
                val candidates = extractOcrStrings(ocrResult)
                    .filter { RerollJudge.isRangerCardCandidate(it, pack.targets) }
                if (candidates.isEmpty()) {
                    prevSimple = null
                    continue
                }
                candidates.forEach { if (it !in seenTexts) seenTexts += it }
                val firstText = candidates.first()
                RerollJudge.matchAnyTarget(candidates, pack.targets)?.let { hit ->
                    BotLog.log("REROLL", "TARGET terbaca dari kandidat TEAM -> $hit")
                    BotActivity.updateLive { it.copy(lastCard = hit, stage = "Backup") }
                    return AttemptOutcome.TargetFound(hit, RerollJudge.extractRangerNames(seenTexts))
                }
                val simple = RerollJudge.simplifyText(firstText)
                if (prevSimple != null && prevSimple == simple) {
                    val cleanNames = RerollJudge.extractRangerNames(seenTexts)
                    val label = RerollJudge.sanitizeDiscardLabel(cleanNames)
                    BotLog.log("REROLL", "Non-target konsisten '$firstText' -> $label")
                    return AttemptOutcome.NotTarget(label, cleanNames)
                }
                prevSimple = simple
            }

            // Fallback: geser baris Ranger horizontal bila kartu 1 tertutup / gagal dibaca
            for (swipeIdx in 0..MAX_TEAM_SWIPES) {
                val frameForBand = if (swipeIdx == 0) {
                    currentFrame
                } else {
                    val w = currentFrame.width.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_WIDTH
                    val h = currentFrame.height.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_HEIGHT
                    val y = (h * 0.78f).toInt()
                    swipe(ScreenPoint((w * 0.80f).toInt(), y), ScreenPoint((w * 0.25f).toInt(), y), currentFrame, 350L)
                    sleeper(500L)
                    val captured = captureCleanFrame()
                    if (ownsCurrentFrame && !currentFrame.isRecycled) currentFrame.recycle()
                    currentFrame = captured
                    ownsCurrentFrame = true
                    currentFrame
                }
                val bandTexts = readTeamNameBand(frameForBand)
                var fresh = 0
                for (text in bandTexts) {
                    if (text !in seenTexts) {
                        seenTexts += text
                        fresh++
                    }
                    RerollJudge.matchTarget(text, pack.targets)?.let { hit ->
                        BotLog.log("REROLL", "TARGET (swipe #$swipeIdx) '$text' -> $hit")
                        return AttemptOutcome.TargetFound(hit, RerollJudge.extractRangerNames(seenTexts))
                    }
                }
                if (swipeIdx > 0 && fresh == 0) break
            }
        } finally {
            if (ownsCurrentFrame && !currentFrame.isRecycled) currentFrame.recycle()
        }

        val cleanNames = RerollJudge.extractRangerNames(seenTexts)
        if (seenTexts.isEmpty()) {
            return AttemptOutcome.Aborted("team_ocr_empty", resumable = true, carried = CarriedAttemptState(tiketDitarik = true))
        }
        // Ada teks OCR tapi kartu pertama tidak pernah konsisten non-target:
        // roster belum terbaca utuh, bukan bukti akun jelek.
        val verdict = RerollVerdictPolicy.verdict(
            targetFound = false,
            firstCardConsistentNonTarget = false,
            seenNames = cleanNames,
        )
        BotLog.log("REROLL", BotContract.transitionLog(
            mode = "REROLL",
            from = "TEAM",
            to = verdict.name,
            action = "judge-team",
            evidence = "names=${cleanNames.joinToString(",")}",
            result = "quarantine=${RerollVerdictPolicy.mustQuarantine(verdict)}",
        ))
        return AttemptOutcome.NeedsReview("team_ocr_inconsistent", cleanNames)
    }

    private suspend fun readTeamNameBand(frame: Bitmap): List<String> {
        if (frame.width <= 0 || frame.height <= 0) {
            return extractOcrStrings(ocr.read(frame, null))
        }
        val w = frame.width
        val h = frame.height
        val y0 = (h * 0.66f).toInt()
        val y1 = (h * 0.92f).toInt()
        val half = w / 2
        val pad = (half * 0.15f).toInt()
        val leftRoi = Rect(0, y0, (half + pad).coerceAtMost(w), y1)
        val rightRoi = Rect((half - pad).coerceAtLeast(0), y0, w, y1)
        val out = mutableListOf<String>()
        for (region in listOf(leftRoi, rightRoi)) {
            for (t in extractOcrStrings(ocr.read(frame, region))) {
                if (t !in out) out += t
            }
        }
        return out
    }

    private suspend fun repairStuckScreen(
        frame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
        matchLookup: (RerollRule) -> MatchResult?,
        templateLookup: (String) -> Template?,
        arrowUpRule: RerollRule?,
        arrowRule: RerollRule?,
        battleHudRule: RerollRule?,
        loginGuestRule: RerollRule?,
    ) {
        if (frame.width > 0 && frame.height > 0 && RerollVision.isBlankScreen(frame)) {
            state.blankCount++
            if (state.blankCount in listOf(BLANK_RELAUNCH_THRESHOLD, BLANK_RELAUNCH_THRESHOLD * 2)) {
                gameController.launch()
            } else if (state.blankCount >= BLANK_RELAUNCH_THRESHOLD * 3) {
                abortAttempt(state, "layar_kosong", "layar kosong berkepanjangan")
            }
            return
        }
        state.blankCount = 0

        if (frame.width > 0 && frame.height > 0 && RerollVision.hasLoadingSpinner(frame)) {
            return
        }

        // 1. Cek panah tutorial / sorot kuning
        if (frame.width > 0 && frame.height > 0) {
            val fallbackOffset = pack.value("ARROW_OFFSET_Y") ?: 338
            val arrowUpCenter = arrowUpRule?.let { r -> matchLookup(r)?.bounds?.centerPointSafe() }
            if (arrowUpCenter != null) {
                tap(RerollVision.findArrowTarget(frame, arrowUpCenter, upward = true, fallbackOffsetY = fallbackOffset), frame)
                return
            }
            val arrowCenter = arrowRule?.let { r -> matchLookup(r)?.bounds?.centerPointSafe() }
            if (arrowCenter != null) {
                tap(RerollVision.findArrowTarget(frame, arrowCenter, upward = false, fallbackOffsetY = fallbackOffset), frame)
                return
            }
            val sorot = RerollVision.detectTutorialHighlight(
                frame = frame,
                minArea = pack.value("SOROT_MIN_LUAS") ?: 1350,
                maxArea = pack.value("SOROT_MAX_LUAS") ?: 27_000,
                maxSide = pack.value("SOROT_MAX_SISI") ?: 240,
                skipSpinnerCheck = true,
                isBattleHudVisible = { battleHudRule?.let { matchLookup(it) != null } ?: false },
            )
            if (sorot != null) {
                tap(sorot, frame)
                return
            }
        }

        // 2. OCR penuh untuk deteksi LIAPP ALERT, Apple OAuth, tanpa_guest, SHOP, dan tombol maju
        val fullOcr = ocr.read(frame, null)
        val keys = RerollJudge.collectOcrKeys(fullOcr)

        if (RerollJudge.isLiappAlert(keys)) {
            RerollJudge.findOkLine(fullOcr)?.let { tap(it, frame) }
            state.liappCount++
            abortAttempt(state, "liapp", "LIAPP ALERT terdeteksi")
            return
        }

        if (RerollJudge.isAppleOauthScreen(keys)) {
            if (!sessionGateway.pressBack()) {
                pack.point("POJOK_KIRI_ATAS")?.let { tap(it, frame) }
            }
            return
        }

        if (RerollJudge.isOauthOnlyLoginScreen(keys)) {
            val seesGuest = loginGuestRule?.let { matchLookup(it) != null } ?: false
            if (!seesGuest) {
                state.noGuestCount++
                if (state.noGuestCount == 1) {
                    BotLog.log("REROLL", "Layar login tanpa Guest Login -> restart game sekali")
                    gameController.stop()
                    gameController.launch()
                    return
                }
                abortAttempt(state, "tanpa_guest", "Guest Login tidak tersedia di layar login")
                return
            }
        }

        if (frame.width > 0 && frame.height > 0 && keys.contains("shop")) {
            val shopRule = pack.rules.firstOrNull { it.templateId == "shop_header" }
            if (shopRule != null) {
                executeRule(shopRule, null, frame, pack, state, matchLookup, templateLookup)
                return
            }
        }

        RerollJudge.findForwardButton(fullOcr)?.let { (label, pt) ->
            BotLog.log("REROLL", "Repair OCR tekan '$label' di (${pt.x},${pt.y})")
            tap(pt, frame)
            return
        }

        // 3. Tombol tutup X kuning pojok kanan atas
        if (frame.width > 0 && frame.height > 0) {
            val tutupBox = pack.box("TUTUP_ROI")
            val tutupRoi = pack.rect("TUTUP_ROI") ?: tutupBox?.let { Rect(it.left, it.top, it.right, it.bottom) }
            val luas = pack.point("TUTUP_LUAS")
            val sisi = pack.point("TUTUP_SISI")
            val xBtn = RerollVision.findYellowCloseButton(
                frame = frame,
                roi = tutupRoi,
                minX = pack.value("TUTUP_X_MIN") ?: -1,
                minArea = luas?.x ?: 2700,
                maxArea = luas?.y ?: 11_250,
                minSide = sisi?.x ?: 51,
                maxSide = sisi?.y ?: 120,
            )
            if (xBtn != null && state.tutupXCount < 4) {
                state.tutupXCount++
                BotLog.log("REROLL", "Repair tekan X kuning (${xBtn.x},${xBtn.y}) #${state.tutupXCount}")
                tap(xBtn, frame)
                return
            }
        }

        // 4. Titik cadangan bergantian dari geometri pack
        val backups = pack.pointList("TITIK_CADANGAN")
        if (backups.isNotEmpty()) {
            val pt = backups[state.repairCount % backups.size]
            state.repairCount++
            BotLog.log("REROLL", "Repair titik cadangan (${pt.x},${pt.y})")
            tap(pt, frame)
        }
    }

    private fun extractOcrStrings(ocrResult: OcrResult): List<String> {
        val out = mutableListOf<String>()
        if (ocrResult.lines.isNotEmpty()) {
            ocrResult.lines.forEach { line ->
                val t = line.text.trim()
                if (t.isNotEmpty() && t !in out) out += t
            }
        }
        ocrResult.text?.lines()?.forEach { part ->
            val t = part.trim()
            if (t.isNotEmpty() && t !in out) out += t
        }
        ocrResult.candidates.forEach { cand ->
            val t = cand.trim()
            if (t.isNotEmpty() && t !in out) out += t
        }
        return out
    }

    private fun abortAttempt(state: RerollRuleState, reason: String, message: String) {
        state.cycleAborted = true
        state.abortReason = reason
        BotLog.log("REROLL", "Putaran diakhiri ($reason): $message")
        BotLog.log("REROLL", state.awareness.summaryLog(reason = reason))
    }

    private fun isResumableAbort(reason: String?): Boolean =
        isResumableAbortReason(reason)

    private fun clampLandscape(point: ScreenPoint): ScreenPoint = ScreenPoint(
        point.x.coerceIn(0, DisplayProfiles.LANDSCAPE_WIDTH - 1),
        point.y.coerceIn(0, DisplayProfiles.LANDSCAPE_HEIGHT - 1),
    )

    private fun Rect.centerPointSafe(): ScreenPoint =
        ScreenPoint((left + right) / 2, (top + bottom) / 2)

    private fun resolvedSize(frame: Bitmap): Pair<Int, Int> {
        val (fw, fh) = frameSizeProvider(frame)
        return (fw.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_WIDTH) to
            (fh.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_HEIGHT)
    }

    private suspend fun captureCleanFrame(): Bitmap = frameSource.capture()
    // Tanpa hide tiap capture (kedip overlay): matcher REROLL kini
    // OcclusionAware seperti NEW, match di bawah overlay ditolak.

    private suspend fun tap(point: ScreenPoint, frame: Bitmap) {
        val (width, height) = resolvedSize(frame)
        val clamped = ScreenPoint(
            point.x.coerceIn(0, width - 1),
            point.y.coerceIn(0, height - 1),
        )
        if (pointTouchesOccluded(clamped, OverlayOcclusion.regions())) {
            OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
                inputController.tap(clamped, width, height)
            }
        } else {
            inputController.tap(clamped, width, height)
        }
    }

    private suspend fun swipe(
        from: ScreenPoint,
        to: ScreenPoint,
        frame: Bitmap,
        durationMs: Long = 600L,
    ) {
        val (width, height) = resolvedSize(frame)
        val clampedFrom = ScreenPoint(
            from.x.coerceIn(0, width - 1),
            from.y.coerceIn(0, height - 1),
        )
        val clampedTo = ScreenPoint(
            to.x.coerceIn(0, width - 1),
            to.y.coerceIn(0, height - 1),
        )
        if (segmentTouchesOccluded(clampedFrom, clampedTo, OverlayOcclusion.regions())) {
            OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
                inputController.swipe(clampedFrom, clampedTo, durationMs, width, height)
            }
        } else {
            inputController.swipe(clampedFrom, clampedTo, durationMs, width, height)
        }
    }

    private fun fail(errorCode: String): Nothing = throw RerollFailure(errorCode)

    private class RerollFailure(val errorCode: String) : IllegalStateException(errorCode)

    private companion object {
        val NO_MATCH = MatchResult(found = false, confidence = 0f, bounds = null)
        const val MAX_RELOGS_PER_ATTEMPT = 2
        const val MAX_TERMS_SCROLL_ROUNDS = 4
        const val PORTRAIT_FALLBACK_NULL_STREAK = 3
        const val PORTRAIT_FALLBACK_COOLDOWN_AFTER_AGREE_MS = 4_000L
        const val PENDING_FIXED_TAP_DELAY_MS = 250L
        const val MAX_RULE_REPEAT = 12
        const val MAX_TEAM_SWIPES = 6
        const val KARTU_STABIL_TRIES = 4
        const val KARTU_STABIL_DELAY_MS = 350L
        const val SOROT_COOLDOWN_MS = 200L
        const val SOROT_MAX_JITTER = 25
        const val SEVEN_DAY_WAIT_MS = 6_000L
        const val SEVEN_DAY_OCR_INTERVAL_MS = 1_500L
        const val BLANK_RELAUNCH_THRESHOLD = 5
        const val NETWORK_STREAK_MIN_MS = 90_000L
        const val NETWORK_STREAK_RESET_MS = 120_000L
        const val NETWORK_MAX_HITS = 4
        const val IDLE_LOG_INTERVAL_MS = 2_000L
        const val VPN_PERIODIC_CHECK_MS = 5_000L
        const val TERMS_SETTLE_MS = 900L
    }
}

/** Arahkan start ke engine sesuai mode; MID/PROGRES tetap ditolak bot NEW. */
class ModeRoutingTaskRunner(
    private val newRunner: TaskRunner,
    private val rerollRunner: TaskRunner,
    private val modeProvider: () -> com.finals.lr.domain.model.BotMode,
) : TaskRunner {
    override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> {
        val mode = modeProvider()
        val delegate = if (mode == com.finals.lr.domain.model.BotMode.REROLL) rerollRunner else newRunner
        return kotlinx.coroutines.flow.flow {
            BotLog.log("BOT", "Start mode=${mode.label} profil=${profileId.value}")
            try {
                delegate.run(profileId, definitions).collect { event ->
                    when (event) {
                        is RunEvent.StateChanged -> BotLog.log("BOT", "State=${event.state}")
                        is RunEvent.TaskCompleted -> BotLog.log("BOT", "Task selesai: ${event.taskType}")
                        is RunEvent.TaskSkipped -> BotLog.log("BOT", "Task dilewati: ${event.taskType}")
                        is RunEvent.Completed -> BotLog.log("BOT", "Selesai profil=${event.profileId.value}")
                        is RunEvent.AlreadyComplete -> BotLog.log("BOT", "Sudah selesai hari ini profil=${event.profileId.value}")
                        is RunEvent.Failed -> BotLog.error(
                            "BOT",
                            "Gagal profil=${event.profileId.value} state=${event.state} kode=${event.errorCode} rollback=${event.rollbackRequired}",
                        )
                    }
                    emit(event)
                }
                BotLog.log("BOT", "Stop mode=${mode.label} profil=${profileId.value}")
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                BotLog.log("BOT", "Dibatalkan mode=${mode.label} profil=${profileId.value}")
                throw cancelled
            } catch (error: Exception) {
                BotLog.error("BOT", "Error mode=${mode.label} profil=${profileId.value}", error)
                throw error
            }
        }
    }
}
