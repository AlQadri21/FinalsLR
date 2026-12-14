package com.finals.lr.automation

import android.graphics.Bitmap
import android.graphics.Rect
import com.finals.lr.automation.bot.ModeRoutingTaskRunner
import com.finals.lr.automation.bot.PixelBox
import com.finals.lr.automation.bot.CarriedAttemptState
import com.finals.lr.automation.bot.RerollConfig
import com.finals.lr.automation.bot.isResumableAbortReason
import com.finals.lr.automation.bot.rerollAbortNeedsReview
import com.finals.lr.automation.bot.RerollEngine
import com.finals.lr.automation.bot.RerollPack
import com.finals.lr.automation.bot.RerollRule
import com.finals.lr.automation.bot.RerollRuleState
import com.finals.lr.automation.bot.RerollSessionGateway
import com.finals.lr.automation.bot.RerollTemplateSpec
import com.finals.lr.automation.bot.RootRerollSessionGateway
import com.finals.lr.automation.bot.TermsCheckbox
import com.finals.lr.automation.bot.TermsOfUseLayout
import com.finals.lr.automation.bot.judgeRerollTarget
import com.finals.lr.automation.bot.pointTouchesOccluded
import com.finals.lr.automation.bot.segmentTouchesOccluded
import com.finals.lr.automation.bot.selectRerollRule
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.automation.ocr.OcrResult
import com.finals.lr.automation.ocr.OcrStatus
import com.finals.lr.automation.ocr.OcrTextLine
import com.finals.lr.automation.template.MatchResult
import com.finals.lr.automation.template.Template
import com.finals.lr.automation.template.TemplateMatcher
import com.finals.lr.domain.model.BotMode
import com.finals.lr.domain.model.ProfileId
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.ui.overlay.ScreenRegion
import com.finals.lr.update.MinimalJson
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.time.LocalTime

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
        aboveOverlay: Boolean = false,
    ) = RerollRule(
        index = index,
        templateId = templateId,
        hasTemplate = hasTemplate,
        actionName = action,
        cooldownMs = cooldownMs,
        once = once,
        repeatable = repeatable,
        threshold = 0.85f,
        roi = null,
        fixedTap = fixedTap,
        aboveOverlay = aboveOverlay,
    )

    private fun match(
        left: Int = 100,
        top: Int = 100,
        right: Int = 200,
        bottom: Int = 200,
    ) = MatchResult(true, 0.95f, rect(left, top, right, bottom))

    private fun passingPreflight() = object : RunnerPreflight {
        override suspend fun checkRoot() = true
        override suspend fun checkPermissions() = true
    }

    private fun stubInput(
        taps: MutableList<ScreenPoint> = mutableListOf(),
        swipes: MutableList<Pair<ScreenPoint, ScreenPoint>> = mutableListOf(),
    ) = object : InputController {
        override suspend fun tap(point: ScreenPoint) {
            taps += point
        }

        override suspend fun tap(point: ScreenPoint, displayWidth: Int, displayHeight: Int) {
            taps += point
        }

        override suspend fun swipe(from: ScreenPoint, to: ScreenPoint, durationMs: Long) {
            swipes += from to to
        }

        override suspend fun swipe(
            from: ScreenPoint,
            to: ScreenPoint,
            durationMs: Long,
            displayWidth: Int,
            displayHeight: Int,
        ) {
            swipes += from to to
        }
    }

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
        assertEquals(
            "tap_to_start",
            selectRerollRule(listOf(popup, other), mapOf(0 to match(), 1 to match()), state, 10_500L)?.templateId,
        )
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
    fun defaultConfigBoundsIdleAndLoadingWaits() {
        val config = RerollConfig()
        // Layar tak dikenal harus direpair cepat dan dibatasi, bukan diam menit-menitan.
        assertTrue(config.noRuleRepairMs <= 4_000L)
        assertTrue(config.noRuleTimeoutMs <= 90_000L)
        assertTrue(config.loadingBudgetMs <= 120_000L)
        assertTrue(config.vpnPollIntervalMs <= 300L)
        assertTrue(config.pollIntervalMs <= 60L)
    }

    @Test
    fun missingTemplateRulesAreNeverSelectedDirectly() {
        val missing = rule(0, "shop_header", action = "_keluar_shop", hasTemplate = false)
        assertNull(
            selectRerollRule(listOf(missing), mapOf(0 to match()), RerollRuleState(), 10_000L),
        )
    }

    @Test
    fun judgeFindsTargetFromOcrTextIncludingFuzzyMatches() {
        val targets = listOf("izuku", "katsuki", "shoto")
        assertEquals("izuku", judgeRerollTarget("IZUKU MIDORIYA", targets))
        assertEquals("izuku", judgeRerollTarget("1zuku", targets))
        assertEquals("izuku", judgeRerollTarget("lzuku", targets))
        assertEquals("shoto", judgeRerollTarget("Todoroki Sh0to", targets))
        assertEquals("katsuki", judgeRerollTarget("UA High 1-A Katsuki", targets))
        assertNull(judgeRerollTarget("Leonard", targets))
        assertNull(judgeRerollTarget("", targets))
        assertNull(judgeRerollTarget(null, targets))
    }

    @Test
    fun packParsesRulesAboveOverlayManifestSpecsAndBackupPolicy() {
        val pack = RerollPack.parse(
            rulesJson = """{"rules":[{"index":0,"templateId":"popup_ok","hasTemplate":true,
                "actionName":"tap_match_center","cooldownMs":1000,"once":false,
                "repeatable":false,"aboveOverlay":true,"threshold":0.85,"roi":[1000,600,620,330],"fixedTap":null},
                {"index":1,"templateId":"download_data","hasTemplate":false,
                "actionName":"action","cooldownMs":2000,"once":false,"repeatable":false,
                "aboveOverlay":true,"threshold":0.85,"roi":null,"fixedTap":[1356,771]}]}""",
            geometriJson = """{"items":[
                {"nama":"PULL_MULTI","nilai":[1073,900]},
                {"nama":"ARROW_OFFSET_Y","nilai":338},
                {"nama":"ROI_KARTU1","nilai":[443,802,322,90]},
                {"nama":"RANGER_SLOTS","nilai":[[804,952],[1010,952]]}],
                "termsFallbackPortrait":{"taps":[[996,445],[404,1334]]}}""",
            manifestJson = """{"targets":["izuku","katsuki","shoto"],
                "backupPolicy":{"targetRemoteDir":"/sdcard/BackupLR","discardRemoteDir":"/sdcard/BackupLRS"},
                "templates":[{"id":"gacha_ticket_cost","threshold":0.92,"roi":[549,388,102,91]}]}""",
        )
        assertEquals(2, pack.rules.size)
        assertTrue(pack.rules[0].aboveOverlay)
        assertEquals(ScreenPoint(1356, 771), pack.rules[1].fixedTap)
        assertEquals(ScreenPoint(1073, 900), pack.point("PULL_MULTI"))
        assertEquals(338, pack.value("ARROW_OFFSET_Y"))
        assertEquals(PixelBox(443, 802, 765, 892), pack.box("ROI_KARTU1"))
        assertEquals("/sdcard/BackupLR", pack.targetBackupDir)
        assertEquals("/sdcard/BackupLRS", pack.discardBackupDir)
        assertNotNull(pack.templateSpec("gacha_ticket_cost"))
        assertEquals(0.92f, pack.templateSpec("gacha_ticket_cost")!!.threshold)
        assertEquals(listOf("izuku", "katsuki", "shoto"), pack.targets)
        assertEquals(2, pack.termsFallbackTaps.size)
    }

    @Test
    fun emptyCustomTargetsRejectRunBeforeReset() = runBlocking {
        var resets = 0
        var launches = 0
        val pack = RerollPack(
            rules = listOf(rule(0, "team_header")),
            targets = listOf("izuku", "katsuki", "shoto"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = emptyMap(),
            termsFallbackTaps = emptyList(),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
            gameController = object : GameProcessController {
                override suspend fun stop() = Unit
                override suspend fun launch() { launches++ }
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture() = allocateStub(Bitmap::class.java) as Bitmap
            },
            inputController = stubInput(),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    MatchResult(false, 0f, null)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.EMPTY, null)
            },
            templateResolver = TemplateResolver { null },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun resetSession(): Boolean { resets++; return true }
                override suspend fun backupAccount(ranger: String): String? = null
            },
            packProvider = { pack },
            targetsProvider = { emptyList() },
            sleeper = {},
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        val failed = events.filterIsInstance<RunEvent.Failed>().single()
        assertEquals("REROLL_TARGET_EMPTY", failed.errorCode)
        assertEquals(0, resets)
        assertEquals(0, launches)
    }

    @Test
    fun preResetVpnFailureAbortsWithoutResetOrLaunch() = runBlocking {
        var resets = 0
        var stops = 0
        var launches = 0
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(rule(0, "team_header")),
            targets = listOf("izuku"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = emptyMap(),
            termsFallbackTaps = emptyList(),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
            gameController = object : GameProcessController {
                override suspend fun stop() { stops++ }
                override suspend fun launch() { launches++ }
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture() = allocateStub(Bitmap::class.java) as Bitmap
            },
            inputController = stubInput(),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    MatchResult(false, 0f, null)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) = OcrResult(OcrStatus.EMPTY, null)
            },
            templateResolver = TemplateResolver { null },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = false
                override suspend fun resetSession(): Boolean { resets++; return true }
                override suspend fun backupAccount(ranger: String): String? = null
            },
            packProvider = { pack },
            config = RerollConfig(requireVpn = true, vpnWaitTimeoutMs = 2_000L, vpnPollIntervalMs = 500L),
            clockMillis = { clock += 1_000L; clock },
            sleeper = {},
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        val failed = events.filterIsInstance<RunEvent.Failed>().single()
        assertEquals("VPN_NOT_CONNECTED", failed.errorCode)
        assertEquals(0, resets)
        assertEquals(0, stops)
        assertEquals(0, launches)
    }

    @Test
    fun postResetVpnDropAbortsBeforeLaunch() = runBlocking {
        var vpnChecks = 0
        var resets = 0
        var launches = 0
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(rule(0, "team_header")),
            targets = listOf("izuku"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = emptyMap(),
            termsFallbackTaps = emptyList(),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
            gameController = object : GameProcessController {
                override suspend fun stop() = Unit
                override suspend fun launch() { launches++ }
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture() = allocateStub(Bitmap::class.java) as Bitmap
            },
            inputController = stubInput(),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    MatchResult(false, 0f, null)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) = OcrResult(OcrStatus.EMPTY, null)
            },
            templateResolver = TemplateResolver { null },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected(): Boolean {
                    vpnChecks++
                    return vpnChecks == 1
                }
                override suspend fun resetSession(): Boolean { resets++; return true }
                override suspend fun backupAccount(ranger: String): String? = null
            },
            packProvider = { pack },
            config = RerollConfig(requireVpn = true, vpnWaitTimeoutMs = 2_000L, vpnPollIntervalMs = 500L),
            clockMillis = { clock += 1_000L; clock },
            sleeper = {},
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        val failed = events.filterIsInstance<RunEvent.Failed>().single()
        assertEquals("VPN_NOT_CONNECTED_POST_RESET", failed.errorCode)
        assertEquals(1, resets)
        assertEquals(0, launches)
    }

    @Test
    fun rubyGachaTapsOkLeftAndTicketGachaBacksUpTargetThenContinues() = runBlocking {
        val trace = mutableListOf<String>()
        val taps = mutableListOf<ScreenPoint>()
        val backups = mutableListOf<String>()
        val frames = ArrayDeque<Set<String>>(
            listOf(
                // Attempt 1: tutorial ruby gacha -> OK left -> TEAM leave -> ticket confirm -> go_to_team -> TEAM judge
                setOf("gacha_header"),
                setOf("go_to_team"),
                setOf("team_header"),
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
                // Attempt 2: ticket confirm -> go_to_team -> TEAM judge
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        val ocrQueue = ArrayDeque(listOf("Izuku Midoriya", "Katsuki Bakugo"))
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(1, "go_to_team", action = "_go_to_team"),
                rule(2, "gacha_header", action = "_pull"),
                rule(3, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku", "katsuki", "shoto"),
            geometryPoints = mapOf(
                "PULL_MULTI" to ScreenPoint(1073, 900),
                "PULL_SINGLE" to ScreenPoint(713, 900),
                "BACK_BUTTON" to ScreenPoint(196, 57),
            ),
            geometryValues = mapOf("OK_DARI_PUSAT" to 680),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val customMatches = mapOf(
            "go_to_team" to match(1400, 870, 1600, 930),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
            gameController = object : GameProcessController {
                override suspend fun stop() { trace += "stop" }
                override suspend fun launch() { trace += "launch" }
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture(): Bitmap {
                    currentVisible = if (frames.isEmpty()) emptySet() else frames.removeFirst()
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = stubInput(taps = taps),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult =
                    if (template.id in currentVisible) {
                        customMatches[template.id] ?: match()
                    } else {
                        MatchResult(false, 0.1f, null)
                    }

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, ocrQueue.removeFirstOrNull() ?: "")
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected(): Boolean {
                    trace += "vpn"
                    return true
                }

                override suspend fun resetSession(): Boolean {
                    trace += "reset"
                    return true
                }

                override suspend fun backupAccount(ranger: String): String {
                    trace += "backup:$ranger"
                    backups += ranger
                    return "123-$ranger-10-12"
                }
            },
            packProvider = { pack },
            config = RerollConfig(
                maxAttempts = 2,
                continueAfterTargetFound = true,
                pollIntervalMs = 1L,
                postTapDelayMs = 1L,
            ),
            clockMillis = { clock += 2_000L; clock },
            sleeper = {},
            ticketPullDetector = { _, _ -> false },
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertEquals(listOf("izuku", "katsuki"), backups)
        // Lifecycle urutan: attempt 1 (vpn -> stop -> reset -> vpn -> launch -> backup:izuku) -> attempt 2 (...)
        assertEquals(
            listOf("vpn", "stop", "reset", "vpn", "launch", "vpn", "vpn", "vpn", "vpn", "vpn", "vpn", "stop", "backup:izuku", "vpn", "stop", "reset", "vpn", "launch", "vpn", "vpn", "vpn", "stop", "backup:katsuki"),
            trace,
        )
        // Tutorial ruby go_to_team (1500,900) taps OK left (1500 - 680 = 820, 900) & leaves TEAM via BACK (196,57)
        assertEquals(
            listOf(
                ScreenPoint(1073, 900),
                ScreenPoint(820, 900),
                ScreenPoint(196, 57),
                ScreenPoint(1356, 812),
                ScreenPoint(1500, 900),
                ScreenPoint(1356, 812),
                ScreenPoint(1500, 900),
            ),
            taps,
        )
    }

    @Test
    fun nonTargetConsistentReadArchivesToDiscardDirAndContinuesToTarget() = runBlocking {
        val discards = mutableListOf<String>()
        val targetsSaved = mutableListOf<String>()
        val frames = ArrayDeque<Set<String>>(
            listOf(
                // Attempt 1: ticket confirm -> go_to_team -> team_header (2 consistent Cony frames)
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
                setOf("team_header"),
                // Attempt 2: ticket confirm -> go_to_team -> team_header (Shoto)
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        val ocrQueue = ArrayDeque(listOf("CONY", "Cony", "Shoto Todoroki"))
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(1, "go_to_team", action = "_go_to_team"),
                rule(2, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku", "katsuki", "shoto"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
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
            inputController = stubInput(),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, ocrQueue.removeFirstOrNull() ?: "")
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession() = true
                override suspend fun backupAccount(ranger: String): String {
                    targetsSaved += ranger
                    return "20f-shoto-10-12"
                }

                override suspend fun backupDiscardAccount(rangerLabel: String): String {
                    discards += rangerLabel
                    return "10f-$rangerLabel-10-12"
                }
            },
            packProvider = { pack },
            config = RerollConfig(
                maxAttempts = 2,
                backupNonTargetAccounts = true,
                continueAfterTargetFound = true,
                pollIntervalMs = 1L,
                postTapDelayMs = 1L,
            ),
            clockMillis = { clock += 2_000L; clock },
            sleeper = {},
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertEquals(listOf("cony"), discards)
        assertEquals(listOf("shoto"), targetsSaved)
    }

    @Test
    fun landscapeTermsScrollsToAgreeAndNeverTapsPortraitFallback() = runBlocking {
        val taps = mutableListOf<ScreenPoint>()
        val swipes = mutableListOf<Pair<ScreenPoint, ScreenPoint>>()
        // Test 1: Landscape Terms scrolls when Agree is below fold, then taps Agree.
        // Test 2: Landscape Terms returning null NEVER taps portrait fallback taps.
        val frames = ArrayDeque<Set<String>>(
            listOf(
                // Attempt 1: terms_page -> detector round 0 (no Agree) -> scroll capture -> round 1 (Agree) -> pull + team
                setOf("terms_page"),
                setOf("terms_page"),
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
                // Attempt 2: terms_page where detector returns null -> must NOT tap portrait fallback (996, 445)
                setOf("terms_page"),
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        val detectorLayouts = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                TermsOfUseLayout(
                    headerBounds = PixelBox(0, 36, 2339, 100),
                    checkboxes = listOf(TermsCheckbox(PixelBox(2236, 420, 2270, 454), ScreenPoint(2253, 437), isChecked = false)),
                    agreeBounds = null,
                    agreeCenter = null,
                ),
                TermsOfUseLayout(
                    headerBounds = PixelBox(0, 0, 2339, 20),
                    checkboxes = emptyList(),
                    agreeBounds = PixelBox(280, 950, 420, 1010),
                    agreeCenter = ScreenPoint(350, 980),
                ),
                null,
            ),
        )
        val ocrQueue = ArrayDeque(listOf("Cony", "Cony", "Izuku"))
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "terms_page", action = "_accept_terms", aboveOverlay = true),
                rule(1, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(2, "go_to_team", action = "_go_to_team"),
                rule(3, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku", "katsuki", "shoto"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = listOf(ScreenPoint(996, 445), ScreenPoint(404, 1334)),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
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
            inputController = stubInput(taps = taps, swipes = swipes),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, ocrQueue.removeFirstOrNull() ?: "")
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession() = true
                override suspend fun backupAccount(ranger: String) = "id-izuku-10-12"
                override suspend fun backupDiscardAccount(rangerLabel: String) = "id-cony-10-12"
            },
            packProvider = { pack },
            config = RerollConfig(maxAttempts = 2, pollIntervalMs = 1L, postTapDelayMs = 1L),
            clockMillis = { clock += 3_000L; clock },
            sleeper = {},
            termsDetector = { if (detectorLayouts.isEmpty()) null else detectorLayouts.removeFirst() },
            frameSizeProvider = { 2340 to 1080 },
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertTrue(taps.contains(ScreenPoint(2253, 437)))
        assertTrue(taps.contains(ScreenPoint(350, 980)))
        // Agree terbukti di frame verifikasi sesudah checkbox: tidak perlu scroll.
        assertEquals(0, swipes.size)
        // Portrait fallback coords MUST NEVER be tapped on 2340x1080 landscape frames
        assertFalse(taps.contains(ScreenPoint(996, 445)))
        assertFalse(taps.contains(ScreenPoint(404, 1334)))
    }

    @Test
    fun allowNotifikasiGachaRevealSpamTapAndGachaSkipWorkAccurately() = runBlocking {
        val taps = mutableListOf<ScreenPoint>()
        val frames = ArrayDeque<Set<String>>(
            listOf(
                setOf("izin_notifikasi"),
                setOf("gacha_confirm", "gacha_ticket_cost"),
                emptySet(), // no gacha_skip yet -> fast reveal spam tap GACHA_REVEAL
                setOf("gacha_skip"), // button appeared -> tap gacha_skip match center!
                setOf("go_to_team"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "izin_notifikasi", action = "_allow_notifikasi", fixedTap = ScreenPoint(1207, 772), aboveOverlay = true),
                rule(1, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(2, "go_to_team", action = "_go_to_team"),
                rule(3, "team_header", action = "_leave_team"),
                rule(4, "gacha_skip", action = "_gacha_skip"),
            ),
            targets = listOf("izuku"),
            geometryPoints = mapOf("GACHA_REVEAL" to ScreenPoint(1210, 1035)),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val customMatches = mapOf(
            "izin_notifikasi" to match(800, 290, 1200, 364), // center = (1000, 327), +191 at 1080p -> (1000, 518)
            "gacha_skip" to match(1985, 950, 2185, 1028), // center = (2085, 989)
            "go_to_team" to match(1350, 860, 1650, 920), // center = (1500, 890)
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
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
            inputController = stubInput(taps = taps),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    if (template.id in currentVisible) customMatches[template.id] ?: match() else MatchResult(false, 0f, null)

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) =
                    OcrResult(OcrStatus.SUCCESS, "Izuku Midoriya")
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession() = true
                override suspend fun backupAccount(ranger: String) = "id-izuku-10-12"
            },
            packProvider = { pack },
            config = RerollConfig(
                maxAttempts = 1,
                continueAfterTargetFound = false,
                pollIntervalMs = 1L,
                postTapDelayMs = 1L,
            ),
            clockMillis = { clock += 1_000L; clock },
            sleeper = {},
            frameSizeProvider = { 2340 to 1080 },
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertEquals(
            listOf(
                ScreenPoint(1000, 518), // relative Allow below dialog title
                ScreenPoint(1356, 812), // gacha_confirm
                ScreenPoint(1210, 1035), // fast reveal spam tap while gacha_skip missing
                ScreenPoint(2085, 989), // actual gacha_skip button center
                ScreenPoint(1500, 890), // go_to_team after ticket pull
            ),
            taps,
        )
    }

    @Test
    fun unknownAbortReasonIsNotResumableAndPostPullNeedsReview() {
        assertFalse(isResumableAbortReason("alasan_baru_tidak_dikenal"))
        assertFalse(isResumableAbortReason(null))
        assertFalse(isResumableAbortReason("tanpa_tiket"))
        assertTrue(isResumableAbortReason("jaringan"))
        assertTrue(rerollAbortNeedsReview(CarriedAttemptState(tiketDitarik = true)))
        assertTrue(rerollAbortNeedsReview(CarriedAttemptState(gachaDone = true)))
        assertFalse(rerollAbortNeedsReview(CarriedAttemptState()))
    }

    @Test
    fun timeoutAfterTicketPullArchivesNeedsReviewBeforeAnyReset() = runBlocking {
        var resets = 0
        val discards = mutableListOf<String>()
        val frames = ArrayDeque<Set<String>>(
            listOf(setOf("gacha_confirm", "gacha_ticket_cost")) +
                List(30) { emptySet<String>() },
        )
        var currentVisible: Set<String> = emptySet()
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(1, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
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
            inputController = stubInput(),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)
                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) = OcrResult(OcrStatus.EMPTY, null)
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession(): Boolean { resets++; return true }
                override suspend fun backupAccount(ranger: String): String? = null
                override suspend fun backupDiscardAccount(rangerLabel: String): String {
                    discards += rangerLabel
                    return "id-$rangerLabel-10-12"
                }
            },
            packProvider = { pack },
            config = RerollConfig(
                maxAttempts = 3,
                attemptTimeoutMs = 5_000L,
                noRuleTimeoutMs = 600_000L,
                pollIntervalMs = 1L,
                postTapDelayMs = 1L,
            ),
            clockMillis = { clock += 1_000L; clock },
            sleeper = {},
            frameSizeProvider = { 2340 to 1080 },
        )
        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        val failed = events.filterIsInstance<RunEvent.Failed>().single()
        assertEquals("REROLL_NEEDS_REVIEW", failed.errorCode)
        assertEquals(listOf("needs-review"), discards)
        // Hanya reset percobaan pertama; tidak ada reset yang membuang akun.
        assertEquals(1, resets)
    }

    @Test
    fun rootCommandsForResetAndBackupAreAllowlisted() {
        val reset = RootCommandEncoder.encode(ResetRerollSession)
        assertTrue(reset.contains("/storage/emulated/0/Android/data/com.linecorp.LGRGS"))
        assertTrue(reset.contains(".rerollbak"))
        assertTrue(reset.contains("pm clear 'com.linecorp.LGRGS'"))
        assertTrue(reset.contains("chown -R"))
        val vpnCmd = RootCommandEncoder.encode(CheckVpnTunnel)
        assertTrue(vpnCmd.contains("ip -o link show"))
        assertEquals("input keyevent 4", RootCommandEncoder.encode(PressBackKey))
        val backup = RootCommandEncoder.encode(BackupRerollAccount("12345-izuku-09-12", isTarget = true))
        assertTrue(backup.contains("/sdcard/BackupLR/12345-izuku-09-12"))
        val discard = RootCommandEncoder.encode(BackupRerollAccount("12345-cony-09-12", isTarget = false))
        assertTrue(discard.contains("/sdcard/BackupLRS/12345-cony-09-12"))
        val readId = RootCommandEncoder.encode(ReadRerollUserGameId)
        assertTrue(readId.contains("USER_GAME_ID"))
        assertTrue(readId.contains("</string>"))
        assertFalse(readId.contains("thirdPartyToken"))
        assertTrue(runCatching { BackupRerollAccount("../izuku-09-12") }.isFailure)
        assertTrue(runCatching { BackupRerollAccount("123-unknown-09-12", isTarget = true) }.isFailure)
    }

    @Test
    fun gatewayChecksVpnBuildsBackupFolderAndHandlesDiscardAndFallback() = runBlocking {
        val commands = mutableListOf<RootCommand>()
        var nextUserIdOutput = "98765\n"
        var vpnOutput = "19: tun0: <POINTOPOINT,UP>\n"
        val shell = object : RootShell {
            override suspend fun execute(command: RootCommand): RootResult {
                commands += command
                return when (command) {
                    CheckVpnTunnel -> RootResult(exitCode = 0, output = vpnOutput, timedOut = false)
                    ReadRerollUserGameId -> RootResult(exitCode = 0, output = nextUserIdOutput, timedOut = false)
                    else -> RootResult(exitCode = 0, output = "", timedOut = false)
                }
            }
        }
        val gateway = RootRerollSessionGateway(
            shell,
            today = { LocalDate.of(2026, 12, 9) },
            nowTime = { LocalTime.of(6, 5, 4) },
        )
        assertTrue(gateway.isVpnConnected())
        vpnOutput = "1: lo: <LOOPBACK,UP>\n"
        assertFalse(gateway.isVpnConnected())

        assertTrue(gateway.resetSession())
        assertEquals("98765-katsuki-09-12", gateway.backupAccount("katsuki"))
        nextUserIdOutput = ""
        assertEquals("noid060504-cony-09-12", gateway.backupDiscardAccount("Cony!"))
        assertTrue(gateway.pressBack())

        assertTrue(commands.contains(ResetRerollSession))
        assertTrue(commands.contains(BackupRerollAccount("98765-katsuki-09-12", isTarget = true)))
        assertTrue(commands.contains(BackupRerollAccount("noid060504-cony-09-12", isTarget = false)))
        assertTrue(commands.contains(PressBackKey))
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

    @Test
    fun lazyMatchingShortCircuitsSkipsCooldownAndPhaseIneligibleRulesAndCachesTemplates() = runBlocking {
        val resolveCounts = mutableMapOf<String, Int>()
        val lookupsPerFrame = mutableListOf<List<String>>()
        var currentFrameLookups = mutableListOf<String>()
        val frames = ArrayDeque<Set<String>>(
            listOf(
                setOf("popup_ok", "tap_to_start"),
                setOf("popup_ok", "restart_check"),
                emptySet(), // after restart_check sets rubiGachaSelesai=true, home_gacha must be phase-skipped
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        var clock = 0L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "popup_ok", cooldownMs = 5_000L, aboveOverlay = true),
                rule(1, "restart_check", action = "_restart_check", cooldownMs = 5_000L, fixedTap = ScreenPoint(1204, 722), aboveOverlay = true),
                rule(2, "tap_to_start", cooldownMs = 500L, aboveOverlay = true),
                rule(3, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(4, "home_7d", action = "_open_7d", aboveOverlay = false),
                rule(5, "home_gacha", action = "_open_gacha", aboveOverlay = false),
                rule(6, "go_to_team", action = "_go_to_team", aboveOverlay = false),
                rule(7, "team_header", action = "_leave_team", aboveOverlay = false),
            ),
            targets = listOf("izuku"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
            gameController = object : GameProcessController {
                override suspend fun stop() = Unit
                override suspend fun launch() = Unit
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture(): Bitmap {
                    currentFrameLookups = mutableListOf<String>().also { lookupsPerFrame += it }
                    currentVisible = if (frames.isEmpty()) emptySet() else frames.removeFirst()
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = stubInput(),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float): MatchResult {
                    currentFrameLookups += template.id
                    return if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)
                }

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) = OcrResult(OcrStatus.SUCCESS, "Izuku Midoriya")
            },
            templateResolver = TemplateResolver { id ->
                resolveCounts[id] = (resolveCounts[id] ?: 0) + 1
                Template(id, "2340x1080", "/dummy/$id.png")
            },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession() = true
                override suspend fun backupAccount(ranger: String) = "id-izuku-10-12"
            },
            packProvider = { pack },
            config = RerollConfig(maxAttempts = 1, continueAfterTargetFound = false, pollIntervalMs = 1L, postTapDelayMs = 1L),
            clockMillis = { clock += 400L; clock },
            sleeper = {},
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        // Frame 0: stops immediately on popup_ok without checking subsequent rules
        assertEquals(listOf("popup_ok"), lookupsPerFrame[0])
        // Frame 1: popup_ok skipped due to 5_000ms cooldown; stops immediately on restart_check
        assertEquals(listOf("restart_check"), lookupsPerFrame[1])
        // Frame 2: empty frame -> popup_ok & restart_check skipped by cooldown; home_gacha skipped by rubiGachaSelesai phase gate
        assertFalse(lookupsPerFrame[2].contains("popup_ok"))
        assertFalse(lookupsPerFrame[2].contains("restart_check"))
        assertFalse(lookupsPerFrame[2].contains("home_gacha"))
        // Each template was resolved at most once across the entire attempt
        assertTrue(resolveCounts.values.all { it <= 1 })
    }

    @Test
    fun nonRepeatableRuleRefiresAfterCooldownAndTriggersRepairAtRepeatLimit() = runBlocking {
        val taps = mutableListOf<ScreenPoint>()
        // 13 consecutive clear_bonus frames: first 12 fire clear_bonus, 13th hits MAX_RULE_REPEAT -> OCR repair 'OK'
        val frames = ArrayDeque<Set<String>>(
            List(13) { setOf("clear_bonus") } + listOf(
                setOf("gacha_confirm", "gacha_ticket_cost"),
                setOf("go_to_team"),
                setOf("team_header"),
            ),
        )
        var currentVisible: Set<String> = emptySet()
        var clock = 0L
        var repairOcrCalls = 0
        val pack = RerollPack(
            rules = listOf(
                rule(0, "clear_bonus", action = "_clear_bonus", cooldownMs = 500L, fixedTap = ScreenPoint(1208, 920), aboveOverlay = true),
                rule(1, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(2, "go_to_team", action = "_go_to_team"),
                rule(3, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = emptyList(),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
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
            inputController = stubInput(taps = taps),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?): OcrResult =
                    if ("clear_bonus" in currentVisible) {
                        repairOcrCalls++
                        val okLine = OcrTextLine("OK", 1150, 900, 1266, 934)
                        OcrResult(OcrStatus.SUCCESS, "OK", lines = listOf(okLine))
                    } else {
                        OcrResult(OcrStatus.SUCCESS, "Izuku Midoriya")
                    }
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession() = true
                override suspend fun backupAccount(ranger: String) = "id-izuku-10-12"
            },
            packProvider = { pack },
            config = RerollConfig(maxAttempts = 1, continueAfterTargetFound = false, pollIntervalMs = 1L, postTapDelayMs = 1L),
            clockMillis = { clock += 1_000L; clock },
            sleeper = {},
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertEquals(13, taps.count { it == ScreenPoint(1208, 920) })
        assertEquals(1, repairOcrCalls)
        assertTrue(taps.contains(ScreenPoint(1208, 917)))
    }

    @Test
    fun occlusionHelpersAndPortraitTermsPostAgreeCooldownWorkAccurately() = runBlocking {
        val overlay = listOf(ScreenRegion(0, 0, 240, 100))
        assertFalse(pointTouchesOccluded(ScreenPoint(100, 50), emptyList()))
        assertFalse(segmentTouchesOccluded(ScreenPoint(0, 0), ScreenPoint(200, 100), emptyList()))
        assertTrue(pointTouchesOccluded(ScreenPoint(100, 50), overlay))
        assertTrue(pointTouchesOccluded(ScreenPoint(255, 115), overlay, marginPx = 16))
        assertFalse(pointTouchesOccluded(ScreenPoint(256, 50), overlay, marginPx = 16))
        assertFalse(pointTouchesOccluded(ScreenPoint(100, 116), overlay, marginPx = 16))
        assertTrue(segmentTouchesOccluded(ScreenPoint(0, 150), ScreenPoint(300, 0), overlay, marginPx = 16))
        assertFalse(segmentTouchesOccluded(ScreenPoint(300, 200), ScreenPoint(500, 400), overlay, marginPx = 16))

        val taps = mutableListOf<ScreenPoint>()
        // Portrait null frames: 2 nulls -> agree -> 3 nulls (<4s cooldown) -> 3 nulls (>=4s cooldown -> fallback) -> landscape finish
        val layouts = ArrayDeque<TermsOfUseLayout?>(
            listOf(
                null,
                null,
                TermsOfUseLayout(
                    headerBounds = PixelBox(0, 36, 1079, 120),
                    checkboxes = listOf(TermsCheckbox(PixelBox(880, 480, 920, 520), ScreenPoint(900, 500), isChecked = false)),
                    agreeBounds = PixelBox(350, 1160, 480, 1218),
                    agreeCenter = ScreenPoint(415, 1189),
                ),
                TermsOfUseLayout(
                    headerBounds = PixelBox(0, 36, 1079, 120),
                    checkboxes = listOf(TermsCheckbox(PixelBox(880, 480, 920, 520), ScreenPoint(900, 500), isChecked = true)),
                    agreeBounds = PixelBox(350, 1160, 480, 1218),
                    agreeCenter = ScreenPoint(415, 1189),
                ),
                null,
                null,
                null,
                null,
            ),
        )
        val landscapeFrames = ArrayDeque<Set<String>>(
            listOf(setOf("gacha_confirm", "gacha_ticket_cost"), setOf("go_to_team"), setOf("team_header")),
        )
        var currentVisible: Set<String> = emptySet()
        var currentIsPortrait = true
        var portraitFramesLeft = 8
        var clock = 10_000L
        val pack = RerollPack(
            rules = listOf(
                rule(0, "gacha_confirm", action = "_gacha_confirm", fixedTap = ScreenPoint(1356, 812), aboveOverlay = true),
                rule(1, "go_to_team", action = "_go_to_team"),
                rule(2, "team_header", action = "_leave_team"),
            ),
            targets = listOf("izuku"),
            geometryPoints = emptyMap(),
            geometryValues = emptyMap(),
            geometryPointLists = emptyMap(),
            geometryRects = mapOf("ROI_KARTU1" to rect(443, 802, 765, 892)),
            termsFallbackTaps = listOf(ScreenPoint(996, 445), ScreenPoint(404, 1334)),
            templateSpecs = mapOf("gacha_ticket_cost" to RerollTemplateSpec("gacha_ticket_cost", 0.92f, null, null)),
        )
        val engine = RerollEngine(
            preflight = passingPreflight(),
            gameController = object : GameProcessController {
                override suspend fun stop() = Unit
                override suspend fun launch() = Unit
                override suspend fun restart() = Unit
            },
            frameSource = object : ScreenCapture {
                override suspend fun capture(): Bitmap {
                    if (portraitFramesLeft > 0) {
                        currentIsPortrait = true
                        currentVisible = setOf("terms_page")
                        if (portraitFramesLeft == 1) {
                            // Advance past 4_000L post-Agree cooldown before final portrait null frame
                            clock += 5_000L
                        }
                        portraitFramesLeft--
                    } else {
                        currentIsPortrait = false
                        currentVisible = if (landscapeFrames.isEmpty()) emptySet() else landscapeFrames.removeFirst()
                    }
                    return allocateStub(Bitmap::class.java) as Bitmap
                }
            },
            inputController = stubInput(taps = taps),
            matcher = object : TemplateMatcher {
                override fun find(frame: Bitmap, template: Template, minConfidence: Float) =
                    if (template.id in currentVisible) match() else MatchResult(false, 0.1f, null)

                override fun findInRegion(frame: Bitmap, template: Template, minConfidence: Float, region: Rect?) =
                    find(frame, template, minConfidence)
            },
            ocr = object : OcrEngine {
                override suspend fun read(frame: Bitmap, region: Rect?) = OcrResult(OcrStatus.SUCCESS, "Izuku Midoriya")
            },
            templateResolver = TemplateResolver { id -> Template(id, "2340x1080", "/dummy/$id.png") },
            sessionGateway = object : RerollSessionGateway {
                override suspend fun isVpnConnected() = true
                override suspend fun resetSession() = true
                override suspend fun backupAccount(ranger: String) = "id-izuku-10-12"
            },
            packProvider = { pack },
            config = RerollConfig(maxAttempts = 1, continueAfterTargetFound = false, pollIntervalMs = 1L, postTapDelayMs = 1L),
            clockMillis = { clock += 200L; clock },
            sleeper = {},
            termsDetector = { layouts.removeFirstOrNull() },
            frameSizeProvider = { if (currentIsPortrait) 1080 to 2340 else 2340 to 1080 },
        )

        val events = engine.run(ProfileId("reroll"), emptyList()).toList()
        assertTrue(events.any { it is RunEvent.Completed })
        assertEquals(
            listOf(
                ScreenPoint(900, 500),
                ScreenPoint(415, 1189),
                ScreenPoint(996, 445),
                ScreenPoint(404, 1334),
                ScreenPoint(1356, 812),
                ScreenPoint(150, 150),
            ),
            taps,
        )
    }

    @Test
    fun bundledRerollAssetsContainAllManifestTemplatesWithValidChecksums() {
        val assetsRoot = listOf(File("src/main/assets"), File("app/src/main/assets"))
            .firstOrNull { File(it, "reroll/pack-manifest.json").isFile }
            ?: error("Cannot locate main assets directory")
        val manifestJson = File(assetsRoot, "reroll/pack-manifest.json").readText()
        val root = MinimalJson.asObject(MinimalJson.parse(manifestJson))!!
        val templates = MinimalJson.asArray(root["templates"]).orEmpty()
        assertEquals(51, templates.size)

        val ids = mutableSetOf<String>()
        val digest = MessageDigest.getInstance("SHA-256")
        for (entry in templates) {
            val obj = MinimalJson.asObject(entry)!!
            val id = obj["id"] as String
            val relPath = obj["file"] as String
            val expectedSha = obj["sha256"] as String
            ids += id
            val file = File(assetsRoot, relPath)
            assertTrue("Missing bundled template file: $relPath", file.isFile)
            val actualSha = digest.digest(file.readBytes()).joinToString("") { "%02x".format(it) }
            assertEquals("Checksum mismatch for $id", expectedSha, actualSha)
        }
        assertTrue(ids.contains("tutorial_arrow"))
        assertTrue(ids.contains("tutup_popup"))
        assertTrue(ids.contains("touch_screen_bawah"))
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
