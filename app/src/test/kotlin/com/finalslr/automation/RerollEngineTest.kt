package com.finals.lr.automation

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.bot.ModeRoutingTaskRunner
import com.finals.lr.automation.bot.RerollConfig
import com.finals.lr.automation.bot.RerollEngine
import com.finals.lr.automation.bot.RerollPack
import com.finals.lr.automation.bot.RerollRule
import com.finals.lr.automation.bot.RerollRuleState
import com.finals.lr.automation.bot.RootRerollSessionGateway
import com.finals.lr.automation.bot.judgeRerollTarget
import com.finals.lr.automation.bot.selectRerollRule
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.domain.model.BotMode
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
import com.finals.lr.platform.root.RootCommand
import com.finals.lr.platform.root.RootCommandEncoder
import com.finals.lr.platform.root.RootResult
import com.finals.lr.platform.root.RootShell
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RerollEngineTest {
    private fun rule(
        index: Int,
        templateId: String,
        action: String = "tap_match_center",
        cooldownMs: Long = 1_000L,
        once: Boolean = false,
        repeatable: Boolean = false,
        hasTemplate: Boolean = true,
        fixedTap: ScreenPoint? = null,
    ) = RerollRule(index, templateId, hasTemplate, action, cooldownMs, once, repeatable, 0.85f, null, fixedTap)

    private fun match() = MatchResult(true, 0.95f, rect(100, 100, 200, 200))

    @Test
    fun selectsHighestPriorityMatchedRule() {
        val rules = listOf(rule(0, "popup_ok"), rule(1, "tap_to_start"), rule(2, "tutup_popup"))
        val state = RerollRuleState()
        val selected = selectRerollRule(
            rules,
            mapOf(1 to match(), 2 to match()),
            state,
            nowMs = 10_000L,
        )
        assertEquals("tap_to_start", selected?.templateId)
    }

    @Test
    fun cooldownOnceAndNonRepeatableBlockRefire() {
        val popup = rule(0, "popup_ok", cooldownMs = 1_000L)
        val other = rule(1, "tap_to_start")
        val state = RerollRuleState()
        state.recordFired(popup, 10_000L)
        // Cooldown + non-repeatable berturut-turut: popup dilewati.
        assertEquals(
            "tap_to_start",
            selectRerollRule(listOf(popup, other), mapOf(0 to match(), 1 to match()), state, 10_500L)?.templateId,
        )
        // Setelah rule lain jalan dan cooldown lewat, popup boleh lagi.
        state.recordFired(other, 10_600L)
        assertEquals(
            "popup_ok",
            selectRerollRule(listOf(popup, other), mapOf(0 to match(), 1 to match()), state, 11_500L)?.templateId,
        )
        val onceRule = rule(2, "login_guest", once = true)
        state.recordFired(onceRule, 12_000L)
        state.recordFired(other, 12_100L)
        assertNull(selectRerollRule(listOf(onceRule), mapOf(2 to match()), state, 99_000L))
    }

    @Test
    fun missingTemplateRulesAreNeverSelectedDirectly() {
        val missing = rule(0, "shop_header", action = "_keluar_shop", hasTemplate = false)
        assertNull(
            selectRerollRule(listOf(missing), mapOf(0 to match()), RerollRuleState(), 10_000L),
        )
    }

    @Test
    fun judgeFindsTargetFromOcrText() {
        val targets = listOf("izuku", "katsuki", "shoto")
        assertEquals("izuku", judgeRerollTarget("IZUKU MIDORIYA", targets))
        assertEquals("shoto", judgeRerollTarget("Todoroki Shoto", targets))
        assertNull(judgeRerollTarget("Leonard", targets))
        assertNull(judgeRerollTarget("", targets))
        assertNull(judgeRerollTarget(null, targets))
    }

    @Test
    fun packParsesRulesGeometryAndTargets() {
        val pack = RerollPack.parse(
            rulesJson = """{"rules":[{"index":0,"templateId":"popup_ok","hasTemplate":true,
                "actionName":"tap_match_center","cooldownMs":1000,"once":false,
                "repeatable":false,"threshold":0.85,"roi":[1000,600,620,330],"fixedTap":null},
                {"index":1,"templateId":"download_data","hasTemplate":false,
                "actionName":"action","cooldownMs":2000,"once":false,"repeatable":false,
                "threshold":0.85,"roi":null,"fixedTap":[1356,771]}]}""",
            geometriJson = """{"items":[
                {"nama":"PULL_MULTI","nilai":[1073,900]},
                {"nama":"ARROW_OFFSET_Y","nilai":338},
                {"nama":"ROI_KARTU1","nilai":[443,802,322,90]},
                {"nama":"RANGER_SLOTS","nilai":[[804,952],[1010,952]]}],
                "termsFallbackPortrait":{"taps":[[996,445],[404,1334]]}}""",
            manifestJson = """{"targets":["izuku","katsuki","shoto"]}""",
        )
        assertEquals(2, pack.rules.size)
        assertEquals(ScreenPoint(1356, 771), pack.rules[1].fixedTap)
        assertEquals(ScreenPoint(1073, 900), pack.point("PULL_MULTI"))
        assertEquals(338, pack.value("ARROW_OFFSET_Y"))
        assertTrue(pack.rect("ROI_KARTU1") != null)
        assertEquals(2, pack.pointList("RANGER_SLOTS").size)
        assertEquals(listOf("izuku", "katsuki", "shoto"), pack.targets)
        assertEquals(2, pack.termsFallbackTaps.size)
    }

    @Test
    fun enginePullsJudgesOcrAndBacksUpTarget() = runBlocking {
        val frames = ArrayDeque(
            listOf(
                setOf("gacha_header"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        val taps = mutableListOf<ScreenPoint>()
        var resets = 0
        var backedUpRanger: String? = null
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "gacha_header", action = "_pull"),
                rule(1, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku", "katsuki", "shoto"),
            geometryPoints = mapOf("PULL_MULTI" to ScreenPoint(1073, 900)),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
        )
        val engine = RerollEngine(
            preflight = object : RunnerPreflight {
                override suspend fun checkRoot() = true
                override suspend fun checkPermissions() = true
            },
            gameController = object : GameProcessController {
                override suspend fun stop() = Unit
                override suspend fun launch() = Unit
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture(): Bitmap {
                    currentVisible = if (frames.isEmpty()) emptySet() else frames.removeFirst()
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = object : InputController {
                override suspend fun tap(point: ScreenPoint) {
                    taps += point
                }

                override suspend fun tap(point: ScreenPoint, displayWidth: Int, displayHeight: Int) {
                    taps += point
                }

                override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) = Unit
                override suspend fun swipe(
                    from: ScreenPoint,
                    to: ScreenPoint,
                    durationMs: Long,
                    displayWidth: Int,
                    displayHeight: Int,
                ) = Unit
            },
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult =
                    if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)

                override fun findInRegion(
                    frame: Bitmap,
                    template: Template,
                    minConfidence: Float,
                    region: Rect?,
                ): MatchResult = find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, "Izuku Midoriya")
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : com.finals.lr.automation.bot.RerollSessionGateway {
                override suspend fun resetSession(): Boolean {
                    resets++
                    return true
                }

                override suspend fun backupAccount(ranger: String): String {
                    backedUpRanger = ranger
                    return "123-izuku-09-12"
                }
            },
            packProvider = { pack },
            config = RerollConfig(maxAttempts = 3, pollIntervalMs = 1L, postTapDelayMs = 1L),
            clockMillis = { clock += 1_000L; clock },
            sleeper = {},
        )
        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertEquals(1, resets)
        assertEquals("izuku", backedUpRanger)
        assertEquals(listOf(ScreenPoint(1073, 900)), taps)
    }

    @Test
    fun rootCommandsForResetAndBackupAreAllowlisted() {
        val reset = RootCommandEncoder.encode(ResetRerollSession)
        assertTrue(reset.contains("_LINE_COCOS_PREF_KEY.xml"))
        assertTrue(reset.contains("trident.preferences.xml"))
        assertTrue(reset.contains("Cocos2dxPrefsFile.xml"))
        assertTrue(reset.contains("USER_GAME_ID"))
        val backup = RootCommandEncoder.encode(BackupRerollAccount("12345-izuku-09-12"))
        assertTrue(backup.contains("/sdcard/BackupLR/12345-izuku-09-12"))
        val readId = RootCommandEncoder.encode(ReadRerollUserGameId)
        assertTrue(readId.contains("USER_GAME_ID"))
        assertFalse(readId.contains("thirdPartyToken"))
        // Nama folder berbahaya ditolak sebelum jadi perintah.
        assertTrue(runCatching { BackupRerollAccount("../izuku-09-12") }.isFailure)
        assertTrue(runCatching { BackupRerollAccount("123-unknown-09-12") }.isFailure)
    }

    @Test
    fun gatewayBuildsBackupFolderFromUserGameIdAndDate() = runBlocking {
        val commands = mutableListOf<RootCommand>()
        val shell = object : RootShell {
            override suspend fun execute(command: RootCommand): RootResult {
                commands += command
                return if (command is ReadRerollUserGameId) {
                    RootResult(exitCode = 0, output = "98765\n", timedOut = false)
                } else {
                    RootResult(exitCode = 0, output = "", timedOut = false)
                }
            }
        }
        val gateway = RootRerollSessionGateway(shell) { LocalDate.of(2026, 12, 9) }
        assertTrue(gateway.resetSession())
        assertEquals("98765-katsuki-09-12", gateway.backupAccount("katsuki"))
        assertEquals(ResetRerollSession, commands[0])
        assertEquals(BackupRerollAccount("98765-katsuki-09-12"), commands[2])
        assertNull(RootRerollSessionGateway.sanitizeUserGameId("../etc"))
        assertNull(RootRerollSessionGateway.sanitizeUserGameId(""))
    }

    @Test
    fun modeRoutingSendsRerollToRerollRunnerOnly() = runBlocking {
        var mode = BotMode.NEW
        val newRunner = markerRunner("new")
        val rerollRunner = markerRunner("reroll")
        val routing = ModeRoutingTaskRunner(newRunner, rerollRunner) { mode }
        val newEvents = routing.run(ProfileId("reroll"), emptyList()).toList()
        mode = BotMode.REROLL
        val rerollEvents = routing.run(ProfileId("reroll"), emptyList()).toList()
        assertEquals("new", (newEvents.single() as RunEvent.Completed).profileId.value)
        assertEquals("reroll", (rerollEvents.single() as RunEvent.Completed).profileId.value)
    }

    private fun markerRunner(marker: String): TaskRunner = object : TaskRunner {
        override fun run(profileId: ProfileId, definitions: List<TaskDefinition>): Flow<RunEvent> =
            flowOf(RunEvent.Completed(ProfileId(marker)))
    }

    private fun rect(left: Int, top: Int, right: Int, bottom: Int): Rect {
        val rect = allocateStub(Rect::class.java) as Rect
        rect.left = left
        rect.top = top
        rect.right = right
        rect.bottom = bottom
        return rect
    }

    private companion object {
        fun allocateStub(type: Class<*>): Any {
            val unsafeClass = Class.forName("sun.misc.Unsafe")
            val field = unsafeClass.getDeclaredField("theUnsafe")
            field.isAccessible = true
            val unsafe = field.get(null)
            return unsafeClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, type)
        }
    }
}
