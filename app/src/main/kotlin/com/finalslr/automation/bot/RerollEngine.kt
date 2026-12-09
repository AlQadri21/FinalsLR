package com.finals.lr.automation.bot

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.TemplateMatcher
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
import com.finals.lr.platform.root.ReadRerollUserGameId
import com.finals.lr.platform.root.ResetRerollSession
import com.finals.lr.platform.root.RootShell
import com.finals.lr.ui.overlay.OverlayVisibilityGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Gerbang sesi reroll: reset pref dan backup akun target, tanpa shell bebas. */
interface RerollSessionGateway {
    suspend fun resetSession(): Boolean

    /** Backup pref ke /sdcard/BackupLR/<USER_GAME_ID>-<ranger>-<DD-MM>; null bila gagal. */
    suspend fun backupAccount(ranger: String): String?
}

class RootRerollSessionGateway(
    private val rootShell: RootShell,
    private val today: () -> LocalDate = { LocalDate.now() },
) : RerollSessionGateway {
    override suspend fun resetSession(): Boolean =
        rootShell.execute(ResetRerollSession).succeeded

    override suspend fun backupAccount(ranger: String): String? {
        val idResult = rootShell.execute(ReadRerollUserGameId)
        val userGameId = sanitizeUserGameId(idResult.output) ?: return null
        val folder = "$userGameId-${ranger.lowercase()}-" +
            today().format(DateTimeFormatter.ofPattern("dd-MM"))
        return if (rootShell.execute(BackupRerollAccount(folder)).succeeded) folder else null
    }

    companion object {
        /** Hanya terima ID alfanumerik pendek; jangan pernah log isi pref. */
        fun sanitizeUserGameId(raw: String?): String? {
            val candidate = raw?.trim()?.lines()?.firstOrNull()?.trim().orEmpty()
            return candidate.takeIf { it.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")) }
        }
    }
}

data class RerollConfig(
    val maxAttempts: Int = 20,
    val maxStepsPerAttempt: Int = 900,
    val attemptTimeoutMs: Long = 15 * 60_000L,
    val pollIntervalMs: Long = 350L,
    val postTapDelayMs: Long = 450L,
    val dontShowTodayEnabled: Boolean = true,
    val dontShowTodayCheckboxOffsetX: Int = 48,
)

/** Keadaan rule selama satu percobaan reroll. */
class RerollRuleState {
    val lastFiredAtMs = mutableMapOf<Int, Long>()
    val firedCount = mutableMapOf<Int, Int>()
    var lastFiredIndex: Int? = null
    var deploySlot: Int = 0
    var pulled: Boolean = false
    val skippedMissingTemplates = mutableSetOf<String>()
    var pendingFixedTapRuleIndex: Int? = null
    var dontShowCheckedForPopup: Boolean = false

    fun canFire(rule: RerollRule, nowMs: Long): Boolean {
        if (rule.once && (firedCount[rule.index] ?: 0) > 0) return false
        val last = lastFiredAtMs[rule.index]
        if (last != null && nowMs - last < rule.cooldownMs) return false
        // Non-repeatable tidak boleh menembak dua kali berturut-turut tanpa
        // rule lain di antaranya; repeatable boleh.
        if (!rule.repeatable && lastFiredIndex == rule.index) return false
        return true
    }

    fun recordFired(rule: RerollRule, nowMs: Long) {
        lastFiredAtMs[rule.index] = nowMs
        firedCount[rule.index] = (firedCount[rule.index] ?: 0) + 1
        lastFiredIndex = rule.index
    }
}

/**
 * Pilih rule prioritas tertinggi yang template-nya cocok dan boleh menembak.
 * Rule tanpa template tidak dipilih di sini; fixedTap-nya hanya lewat antrean
 * pending setelah rule pendahulunya jalan (lihat [PENDING_FIXED_TAP_TRIGGERS]).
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

/** Rule tanpa template yang fixedTap-nya jelas dari pack, dipicu pendahulunya. */
val DONT_SHOW_POPUP_TEMPLATES: Set<String> = setOf("tutup_popup", "tutup_popup_sorot", "popup_ok")

val PENDING_FIXED_TAP_TRIGGERS: Map<String, String> = mapOf(
    // templateId pendahulu -> templateId rule tanpa template
    "login_guest" to "download_data",
    "giftbox_accept_all" to "accept_all_confirm",
    "accept_all_confirm" to "all_gifts_accepted",
    "team_add_hint" to "save_team",
)

/** Target ranger yang terbaca OCR, atau null. */
fun judgeRerollTarget(ocrText: String?, targets: List<String>): String? {
    val normalized = ocrText?.lowercase().orEmpty()
    if (normalized.isBlank()) return null
    return targets.firstOrNull { it.lowercase() in normalized }
}

/**
 * Engine mode REROLL: menjalankan rules pack 2340x1080 berurutan prioritas
 * sampai layar TEAM dinilai OCR. Target ketemu -> backup lalu selesai;
 * tidak ketemu -> reset sesi dan ulangi sampai batas percobaan.
 * Berhenti kapan pun lewat pembatalan coroutine (tombol stop overlay).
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
    private val ensureTemplatesInstalled: () -> Unit = {},
    private val config: RerollConfig = RerollConfig(),
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val termsDetector: (Bitmap) -> TermsOfUseLayout? = ::detectTermsOfUse,
) : TaskRunner {

    override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> = flow {
        var state = AutomationState.CHECK_ROOT
        suspend fun transition(next: AutomationState) {
            state = next
            emit(RunEvent.StateChanged(next))
        }
        try {
            ensureTemplatesInstalled()
            if (!preflight.checkRoot()) fail("ROOT_DENIED")
            transition(AutomationState.CHECK_PERMISSIONS)
            if (!preflight.checkPermissions()) fail("PERMISSION_DENIED")
            val pack = packProvider()
            if (pack.rules.isEmpty()) fail("REROLL_PACK_EMPTY")

            var attempt = 0
            while (attempt < config.maxAttempts) {
                attempt++
                transition(AutomationState.STOP_GAME)
                gameController.stop()
                transition(AutomationState.SWAP_PROFILE)
                BotLog.log("REROLL", "Percobaan $attempt/${config.maxAttempts}: reset sesi")
                if (!sessionGateway.resetSession()) fail("REROLL_SESSION_RESET_FAILED")
                transition(AutomationState.LAUNCH_GAME)
                gameController.launch()
                transition(AutomationState.WAIT_FOR_HOME)

                val outcome = runAttempt(pack)
                when (outcome) {
                    is AttemptOutcome.TargetFound -> {
                        transition(AutomationState.SAVE_RUN)
                        val folder = sessionGateway.backupAccount(outcome.ranger)
                            ?: fail("REROLL_BACKUP_FAILED")
                        check(folder.isNotBlank())
                        BotLog.log("REROLL", "Target ${outcome.ranger} backup ke folder $folder")
                        transition(AutomationState.FINISHED)
                        emit(RunEvent.Completed(profileId))
                        return@flow
                    }
                    AttemptOutcome.NotTarget, AttemptOutcome.TimedOut -> {
                        if (attempt >= config.maxAttempts) {
                            fail("REROLL_TARGET_NOT_FOUND")
                        }
                        transition(AutomationState.NEXT_PROFILE)
                    }
                }
            }
            fail("REROLL_TARGET_NOT_FOUND")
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

    private sealed interface AttemptOutcome {
        data class TargetFound(val ranger: String) : AttemptOutcome
        data object NotTarget : AttemptOutcome
        data object TimedOut : AttemptOutcome
    }

    private suspend fun runAttempt(pack: RerollPack): AttemptOutcome {
        val ruleState = RerollRuleState()
        val startedAt = clockMillis()
        var steps = 0
        while (steps < config.maxStepsPerAttempt) {
            steps++
            if (clockMillis() - startedAt > config.attemptTimeoutMs) {
                return AttemptOutcome.TimedOut
            }
            val frame = frameSource.capture()
            try {
                val now = clockMillis()

                // Layar Terms portrait: template pack landscape tidak akan
                // cocok, jadi tangani langsung dengan detector/fallback pack.
                if (frame.width == DisplayProfiles.PORTRAIT_WIDTH &&
                    frame.height == DisplayProfiles.PORTRAIT_HEIGHT
                ) {
                    if (handleTermsPortrait(frame, pack)) {
                        sleeper(config.postTapDelayMs)
                    } else {
                        sleeper(config.pollIntervalMs)
                    }
                    continue
                }
                if (frame.width > 0 &&
                    (frame.width != DisplayProfiles.LANDSCAPE_WIDTH ||
                        frame.height != DisplayProfiles.LANDSCAPE_HEIGHT)
                ) {
                    sleeper(config.pollIntervalMs)
                    continue
                }

                val matches = matchRules(frame, pack)

                // Penilaian akun di layar TEAM setelah gacha ditarik.
                val teamRule = pack.rules.firstOrNull { it.templateId == "team_header" }
                if (ruleState.pulled && teamRule != null &&
                    matches[teamRule.index]?.found == true
                ) {
                    val roi = pack.rect("ROI_KARTU1")
                    val ocrResult = ocr.read(frame, roi)
                    val text = ocrResult.text ?: ocrResult.candidates.joinToString(" ")
                    BotLog.log("REROLL", "OCR kartu Team: ${text.take(80)}")
                    val target = judgeRerollTarget(text, pack.targets)
                    if (target != null) return AttemptOutcome.TargetFound(target)
                    if (text.isNotBlank()) return AttemptOutcome.NotTarget
                    // OCR kosong: jangan menebak, tunggu frame berikutnya.
                    sleeper(config.pollIntervalMs)
                    continue
                }

                val rule = selectRerollRule(pack.rules, matches, ruleState, now)
                if (rule == null) {
                    val pending = ruleState.pendingFixedTapRuleIndex
                        ?.let { idx -> pack.rules.firstOrNull { it.index == idx } }
                    if (pending != null && pending.fixedTap != null &&
                        ruleState.canFire(pending, now)
                    ) {
                        ruleState.pendingFixedTapRuleIndex = null
                        executeRule(pending, null, frame, pack, ruleState)
                        ruleState.recordFired(pending, clockMillis())
                        queuePendingFixedTap(pending, pack, ruleState)
                        sleeper(config.postTapDelayMs)
                    } else {
                        recordSkippedMissing(pack, ruleState)
                        sleeper(config.pollIntervalMs)
                    }
                    continue
                }

                if (config.dontShowTodayEnabled && !ruleState.dontShowCheckedForPopup &&
                    rule.templateId in DONT_SHOW_POPUP_TEMPLATES
                ) {
                    val points = DontShowToday.findCheckboxPoints(
                        ocr.read(frame),
                        config.dontShowTodayCheckboxOffsetX,
                        frame.width,
                        frame.height,
                    )
                    if (points.isNotEmpty()) {
                        for (point in points) {
                            BotLog.log(
                                "REROLL",
                                "Centang don't-show checkbox di (${point.x},${point.y})",
                            )
                            tap(point, frame)
                            sleeper(config.postTapDelayMs)
                        }
                        ruleState.dontShowCheckedForPopup = true
                        continue
                    }
                }

                executeRule(rule, matches[rule.index], frame, pack, ruleState)
                if (rule.templateId in DONT_SHOW_POPUP_TEMPLATES) {
                    ruleState.dontShowCheckedForPopup = false
                }
                ruleState.recordFired(rule, clockMillis())
                queuePendingFixedTap(rule, pack, ruleState)
                sleeper(
                    if (rule.actionName == "_waiting") {
                        config.pollIntervalMs
                    } else {
                        config.postTapDelayMs
                    },
                )
            } finally {
                if (!frame.isRecycled) frame.recycle()
            }
        }
        return AttemptOutcome.TimedOut
    }

    private fun matchRules(frame: Bitmap, pack: RerollPack): Map<Int, MatchResult> {
        val matches = mutableMapOf<Int, MatchResult>()
        for (rule in pack.rules) {
            if (!rule.hasTemplate) continue
            val template = templateResolver.resolve(rule.templateId) ?: continue
            val result = matcher.findInRegion(frame, template, rule.threshold, rule.roi)
            if (result.found && result.bounds != null) {
                matches[rule.index] = result
            }
        }
        return matches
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
        }
    }

    private suspend fun handleTermsPortrait(frame: Bitmap, pack: RerollPack): Boolean {
        val layout = runCatching { termsDetector(frame) }.getOrNull()
        if (layout != null) {
            val unchecked = layout.uncheckedCheckboxes.firstOrNull()
            when {
                unchecked != null -> tap(unchecked.center, frame)
                layout.agreeCenter != null -> tap(layout.agreeCenter, frame)
                else -> return false
            }
            return true
        }
        // Fallback terukur dari pack: centang tiga kotak lalu Accept.
        if (pack.termsFallbackTaps.isEmpty()) return false
        for (point in pack.termsFallbackTaps) {
            tap(point, frame)
            sleeper(350L)
        }
        return true
    }

    private suspend fun executeRule(
        rule: RerollRule,
        match: MatchResult?,
        frame: Bitmap,
        pack: RerollPack,
        state: RerollRuleState,
    ) {
        BotLog.log(
            "REROLL",
            "Rule ${rule.templateId} aksi=${rule.actionName} match=${match?.found} skor=${match?.confidence}",
        )
        val center = match?.bounds?.let { ScreenPoint(it.centerX(), it.centerY()) }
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
                if (from != null && to != null) swipe(from, to, frame)
            }
            "_drag_remove" -> {
                val fromX = pack.point("TEAM_CARD_FROM")?.x ?: center?.x ?: return
                val rowY = pack.value("TEAM_ROW_Y") ?: return
                val dropY = pack.value("TEAM_DROP_Y") ?: return
                swipe(ScreenPoint(fromX, rowY), ScreenPoint(fromX, dropY), frame)
            }
            "_follow_arrow" -> {
                if (center != null) {
                    val offset = pack.value("ARROW_OFFSET_Y") ?: 338
                    tap(clampLandscape(ScreenPoint(center.x, center.y + offset)), frame)
                }
            }
            "_follow_arrow_up" -> {
                if (center != null) {
                    val offset = pack.value("ARROW_OFFSET_Y") ?: 338
                    tap(clampLandscape(ScreenPoint(center.x, center.y - offset)), frame)
                }
            }
            "_pull" -> {
                val point = pack.point("PULL_MULTI") ?: pack.point("PULL_SINGLE")
                if (point != null) {
                    tap(point, frame)
                    state.pulled = true
                }
            }
            "_giftbox_header" -> {
                val point = pack.point("GIFTBOX_CLOSE") ?: rule.fixedTap
                if (point != null) tap(point, frame)
            }
            "_pick_language" -> {
                pack.point("LANG_ENGLISH")?.let { tap(it, frame) }
                sleeper(350L)
                pack.point("LANG_OK")?.let { tap(it, frame) }
            }
            "_accept_terms" -> handleTermsPortrait(frame, pack)
            "_leave_team" -> {
                // Belum gacha: keluar dari TEAM lewat tombol kembali pack.
                val point = pack.point("BACK_BUTTON") ?: rule.fixedTap
                if (point != null) tap(point, frame)
            }
            "_gacha_skip" -> {
                val point = pack.point("GACHA_REVEAL") ?: center ?: rule.fixedTap
                if (point != null) tap(point, frame)
            }
            "_keluar_shop" -> {
                val point = pack.point("BACK_BUTTON") ?: rule.fixedTap
                if (point != null) tap(point, frame)
            }
            "_close_oauth_webview" -> {
                val point = pack.point("POJOK_KIRI_ATAS") ?: rule.fixedTap
                if (point != null) tap(point, frame)
            }
            // Aksi bernama lain yang sasarannya pusat match / fixedTap pack:
            // _go_to_team, _open_7d, _open_giftbox, _open_gacha,
            // _klaim_attendance, _giftbox_accept_all, _pilih_stage_satu.
            "_go_to_team", "_open_7d", "_open_giftbox", "_open_gacha",
            "_klaim_attendance", "_giftbox_accept_all", "_pilih_stage_satu",
            "tap_match_center",
            -> tapCenterOrFixed()
            // _allow_notifikasi, _gacha_confirm, _restart_check, _level_up,
            // _clear_bonus, _all_gifts_accepted, _retry_network, action generik.
            else -> tapFixedOrCenter()
        }
    }

    private fun clampLandscape(point: ScreenPoint): ScreenPoint = ScreenPoint(
        point.x.coerceIn(0, DisplayProfiles.LANDSCAPE_WIDTH - 1),
        point.y.coerceIn(0, DisplayProfiles.LANDSCAPE_HEIGHT - 1),
    )

    private suspend fun tap(point: ScreenPoint, frame: Bitmap) {
        val width = frame.width.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_WIDTH
        val height = frame.height.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_HEIGHT
        OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
            inputController.tap(
                ScreenPoint(
                    point.x.coerceIn(0, width - 1),
                    point.y.coerceIn(0, height - 1),
                ),
                width,
                height,
            )
        }
    }

    private suspend fun swipe(from: ScreenPoint, to: ScreenPoint, frame: Bitmap) {
        val width = frame.width.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_WIDTH
        val height = frame.height.takeIf { it > 0 } ?: DisplayProfiles.LANDSCAPE_HEIGHT
        OverlayVisibilityGate.withOverlayHidden(forceHide = true) {
            inputController.swipe(from, to, 600L, width, height)
        }
    }

    private fun fail(errorCode: String): Nothing = throw RerollFailure(errorCode)

    private class RerollFailure(val errorCode: String) : IllegalStateException(errorCode)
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
