package com.finals.lr.ui.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ImageSpan
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.finals.lr.R
import com.finals.lr.automation.bot.BotActivity
import com.finals.lr.automation.bot.BotLog
import com.finals.lr.domain.model.AutomationState
import com.finals.lr.domain.model.BotMode
import com.finals.lr.ui.common.UiKit
import com.finals.lr.ui.setup.SetupActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.hypot

class FloatingOverlayService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayDependencies: OverlayDependencies? = null
    private var controller: OverlayController? = null
    private var windowManager: WindowManager? = null
    private lateinit var haptics: OverlayHaptics

    private var rootContainer: FrameLayout? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var miniPillView: LinearLayout? = null
    private var controlCardView: LinearLayout? = null

    private var pillDotView: TextView? = null
    private var pillLabelView: TextView? = null
    private var statusBadgeView: TextView? = null
    private var profileTitleView: TextView? = null
    private var statusLineView: TextView? = null
    private var progressBar: ProgressBar? = null
    private var botToggleBtn: Button? = null

    private val gatedControls = mutableListOf<Pair<View, String>>()

    private var stateJob: Job? = null
    private var termsWatcherJob: Job? = null
    private var isExpanded = true
    private var gateBlackoutHidden = false
    private var userHidden = false
    private var wasBotActive = false
    private var wasRunActive = false
    private var lastRenderedState: OverlayState? = null
    private var runStartedAtMs = 0L
    private var rerollConfirmArmedUntilMs = 0L
    private var pendingStartReroll = false

    private val timerTick = object : Runnable {
        override fun run() {
            controller?.state?.value?.let(::renderTimingViews)
            if (wasRunActive) {
                mainHandler.postDelayed(this, TIMER_TICK_MS)
            }
        }
    }

    inner class LocalBinder : android.os.Binder() {
        val service: FloatingOverlayService
            get() = this@FloatingOverlayService
    }

    override fun onCreate() {
        super.onCreate()
        BotLog.init(this)
        isRunning = true
        haptics = OverlayHaptics(this)
        createNotificationChannel()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        try {
            val deps = OverlayRuntime.create(serviceScope)
            overlayDependencies = deps
            controller = OverlayController(deps)
            BotActivity.registerStopHandler("overlay") {
                serviceScope.launch { controller?.dispatch(OverlayAction.Stop) }
            }
        } catch (_: IllegalStateException) {
            stopSelf()
            return
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_BOT) {
            BotActivity.requestStop("notifikasi")
            return START_NOT_STICKY
        }
        when (intent?.action) {
            ACTION_HIDE -> {
                userHidden = true
                rootContainer?.visibility = View.GONE
                BotLog.log("OVERLAY", "Overlay disembunyikan (OFF), bot tetap jalan bila aktif")
                return START_NOT_STICKY
            }
            ACTION_SHOW -> {
                userHidden = false
                // Jangan munculkan di tengah Terms (gate sedang menahan).
                rootContainer?.visibility = if (gateBlackoutHidden) View.INVISIBLE else View.VISIBLE
                BotLog.log("OVERLAY", "Overlay ditampilkan (ON)")
            }
            ACTION_START_REROLL -> pendingStartReroll = true
        }
        if (controller == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        if (Settings.canDrawOverlays(this)) attachOverlay()
        observeState()
        startPassiveTermsWatcher()
        serviceScope.launch {
            controller?.initialize()
            if (pendingStartReroll) {
                pendingStartReroll = false
                // Konfirmasi eksplisit sudah dilakukan di halaman Kontrol.
                controller?.dispatch(OverlayAction.ToggleBot)
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (controller?.state?.value?.isBotActive == true && !isExpanded) {
            parkMiniPillTopLeft()
        } else {
            clampPanelToScreen()
        }
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onDestroy() {
        BotActivity.unregisterStopHandler("overlay")
        isRunning = false
        BotLog.log("OVERLAY", "Layanan overlay berhenti")
        OverlayVisibilityGate.unregister()
        OverlayOcclusion.unregister()
        mainHandler.removeCallbacksAndMessages(null)
        termsWatcherJob?.cancel()
        stateJob?.cancel()
        clearViewReferences()
        controller?.let { activeController ->
            serviceScope.launch {
                try {
                    activeController.dispatch(OverlayAction.Stop)
                } catch (_: CancellationException) {
                    // Service teardown is already in progress.
                } finally {
                    serviceScope.cancel()
                }
            }
        } ?: serviceScope.cancel()
        super.onDestroy()
    }

    private fun clearViewReferences() {
        gatedControls.clear()
        pillDotView = null
        pillLabelView = null
        statusBadgeView = null
        profileTitleView = null
        statusLineView = null
        progressBar = null
        botToggleBtn = null
        miniPillView = null
        controlCardView = null
        rootContainer?.let { root -> runCatching { windowManager?.removeView(root) } }
        rootContainer = null
        layoutParams = null
    }

    private fun attachOverlay() {
        if (rootContainer != null) return
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(96)
        }
        val root = FrameLayout(this)
        val pill = buildMiniPill()
        val card = buildControlCard()
        miniPillView = pill
        controlCardView = card
        root.addView(
            pill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(
            card,
            FrameLayout.LayoutParams(
                dp(CARD_WIDTH_DP),
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        layoutParams = params
        applyModeVisibility()

        runCatching { windowManager?.addView(root, params) }
            .onSuccess {
                rootContainer = root
                OverlayOcclusion.register(::occludedRegions)
                OverlayVisibilityGate.register(isObstructing = ::obstructsCapture) { visible ->
                    mainHandler.post {
                        gateBlackoutHidden = !visible
                        rootContainer?.visibility = when { userHidden -> View.GONE; gateBlackoutHidden -> View.INVISIBLE; else -> View.VISIBLE }
                    }
                }
                controller?.state?.value?.let(::renderOverlayState)
            }
            .onFailure { stopSelf() }
    }

    private fun buildMiniPill(): LinearLayout {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            background = UiKit.roundedDrawable(
                fillColor = UiKit.OVERLAY_BG,
                radiusDp = 999,
                context = this@FloatingOverlayService,
                strokeColor = UiKit.ACCENT_STROKE,
            )
            elevation = dp(8).toFloat()
            contentDescription = "Ketuk untuk buka panel FinalsLR, seret untuk geser"
        }
        val dot = TextView(this).apply {
            text = "●"
            textSize = 11f
            setTextColor(UiKit.ACCENT_PRIMARY)
            setPadding(0, 0, dp(6), 0)
        }
        val label = TextView(this).apply {
            text = "#1 · Siap"
            textSize = 12.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            fontFeatureSettings = "tnum"
            setTextColor(UiKit.TEXT_PRIMARY)
            maxLines = 1
            maxWidth = dp(172)
            ellipsize = TextUtils.TruncateAt.END
        }
        pillDotView = dot
        pillLabelView = label
        pill.addView(dot)
        pill.addView(label)

        attachDragAndTap(pill) {
            setExpanded(true)
        }
        return pill
    }

    private fun buildControlCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = UiKit.roundedDrawable(
                fillColor = UiKit.OVERLAY_BG,
                radiusDp = 16,
                context = this@FloatingOverlayService,
                strokeColor = UiKit.BORDER_SUBTLE,
            )
            elevation = dp(10).toFloat()
        }

        // Row 1: Draggable Header (FinalsLR + status pill + minimize "—" + close "✕")
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }
        val dragArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(2), dp(4), dp(4), dp(4))
            contentDescription = "Seret bagian atas untuk memindahkan panel"
        }
        val brand = TextView(this).apply {
            text = "FinalsLR"
            textSize = 12.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.ACCENT_PRIMARY)
            setPadding(0, 0, dp(8), 0)
        }
        val badge = TextView(this).apply {
            text = getString(R.string.badge_idle)
            textSize = 11f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.TEXT_SECONDARY)
            background = UiKit.roundedDrawable(UiKit.BG_SURFACE_ELEVATED, 999, this@FloatingOverlayService)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        statusBadgeView = badge
        dragArea.addView(brand)
        dragArea.addView(badge)
        attachDragAndTap(dragArea, onTap = null)

        val minimizeBtn = headerActionButton("—", "Perkecil menjadi kapsul mini") {
            setExpanded(false)
        }
        val closeBtn = headerActionButton("✕", getString(R.string.action_close_overlay), UiKit.DANGER_TEXT) {
            userHidden = true
            rootContainer?.visibility = View.GONE
            getSharedPreferences("finalslr_local", MODE_PRIVATE)
                .edit().putBoolean("overlay_enabled", false).apply()
            BotLog.log("OVERLAY", "Overlay OFF dari tombol X, aplikasi dan bot tidak dimatikan")
            Toast.makeText(this, "Overlay OFF — nyalakan lagi di menu Kontrol", Toast.LENGTH_SHORT).show()
        }
        headerRow.addView(dragArea)
        headerRow.addView(minimizeBtn)
        headerRow.addView(closeBtn)
        card.addView(headerRow)
        card.addView(UiKit.hairlineView(this, topMarginDp = 4, bottomMarginDp = 8))

        // Row 2: Profile Switcher Box ([ ‹ ]  |  #1 · profile  /  status  |  [ › ])
        val profileBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiKit.roundedDrawable(
                fillColor = UiKit.SURFACE_2,
                radiusDp = 12,
                context = this@FloatingOverlayService,
                strokeColor = UiKit.BORDER_SUBTLE,
            )
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        val prevBtn = gated(
            navIconButton(R.drawable.ic_prev, getString(R.string.action_prev)) {
                dispatch(OverlayAction.Previous)
            },
            getString(R.string.action_prev),
        )
        val profileCenter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(8), 0, dp(8), 0)
        }
        val profileTitle = TextView(this).apply {
            text = getString(R.string.profile_none)
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        }
        val statusLine = TextView(this).apply {
            text = "Siap"
            textSize = 11f
            fontFeatureSettings = "tnum"
            setTextColor(UiKit.TEXT_SECONDARY)
            maxLines = 4
            setLineSpacing(0f, 1.15f)
            setPadding(0, dp(2), 0, 0)
        }
        profileTitleView = profileTitle
        statusLineView = statusLine
        profileCenter.addView(profileTitle)
        profileCenter.addView(statusLine)

        val nextBtn = gated(
            navIconButton(R.drawable.ic_next, getString(R.string.action_next)) {
                dispatch(OverlayAction.Next)
            },
            getString(R.string.action_next),
        )
        profileBox.addView(prevBtn)
        profileBox.addView(profileCenter)
        profileBox.addView(nextBtn)
        card.addView(profileBox)

        // Thin 3dp progress bar (only visible while running / active)
        val bar = ProgressBar(
            this,
            null,
            0,
            android.R.style.Widget_Material_ProgressBar_Horizontal,
        ).apply {
            max = 100
            progress = 0
            progressDrawable = getDrawable(R.drawable.grad_progress)
            isIndeterminate = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(3),
            ).apply {
                topMargin = dp(8)
            }
        }
        progressBar = bar
        card.addView(bar)

        // Row 3: Primary Action Row (Pakai | Bot: OFF / Stop Bot)
        val primaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        }
        val switchBtn = gated(
            Button(this).apply {
                text = "Pakai"
                contentDescription = "Tukar ke akun ini & buka LINE Rangers"
                isAllCaps = false
                textSize = 13f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                setTextColor(UiKit.ACCENT_ON_PRIMARY)
                val grad = UiKit.gradientAccent(this@FloatingOverlayService, 10)
                background = RippleDrawable(
                    ColorStateList.valueOf(Color.argb(56, 4, 21, 12)),
                    grad,
                    grad,
                )
                stateListAnimator = null
                setPadding(dp(8), 0, dp(8), 0)
                attachGatedClick(this, "Tukar ke akun ini & buka LINE Rangers") {
                    dispatch(OverlayAction.SwitchProfile)
                }
            },
            "Tukar ke akun ini & buka LINE Rangers",
        )
        val botBtn = Button(this).apply {
            isAllCaps = false
            textSize = 13f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            stateListAnimator = null
            setPadding(dp(8), 0, dp(8), 0)
            attachGatedClick(this, "Mulai atau hentikan bot sesuai mode", checkGate = false) {
                val st = controller?.state?.value
                val mode = st?.featureMode ?: overlayDependencies?.modeProvider?.invoke() ?: BotMode.NEW
                val running = st?.isRunning == true || st?.isBotActive == true
                if (!running && mode == BotMode.REROLL && SystemClock.elapsedRealtime() > rerollConfirmArmedUntilMs) {
                    rerollConfirmArmedUntilMs = SystemClock.elapsedRealtime() + 10_000L
                    Toast.makeText(this@FloatingOverlayService,
                        "REROLL akan reset sesi game saat ini. Ketuk Mulai REROLL sekali lagi untuk lanjut.",
                        Toast.LENGTH_LONG).show()
                    BotLog.log("REROLL", "Konfirmasi reset sesi diminta dari overlay")
                } else {
                    rerollConfirmArmedUntilMs = 0L
                    dispatch(OverlayAction.ToggleBot)
                }
            }
        }
        applyInlineIconButtonVisual(
            button = botBtn,
            iconResId = R.drawable.ic_play,
            iconSizeDp = 13,
            tintColor = UiKit.ACCENT_PRIMARY,
            fillColor = UiKit.ACCENT_MUTED,
            strokeColor = UiKit.ACCENT_STROKE,
            radiusDp = 10,
            label = FeatureOverlayState.startLabel(overlayDependencies?.modeProvider?.invoke() ?: BotMode.NEW, running = false),
            description = "Mulai bot sesuai mode yang dipilih",
        )
        botToggleBtn = botBtn
        primaryRow.addView(
            switchBtn,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) },
        )
        primaryRow.addView(
            botBtn,
            LinearLayout.LayoutParams(0, dp(48), 1.15f),
        )
        card.addView(primaryRow)

        // Row 4: Compact Utility Row (Restart | Setup)
        val utilityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        }
        val restartBtn = Button(this).apply {
            isAllCaps = false
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            stateListAnimator = null
            setPadding(dp(8), 0, dp(8), 0)
            attachGatedClick(this, "Restart LINE Rangers", checkGate = false) {
                dispatch(OverlayAction.Restart)
            }
        }
        applyInlineIconButtonVisual(
            button = restartBtn,
            iconResId = R.drawable.ic_restart,
            iconSizeDp = 13,
            tintColor = UiKit.TEXT_SECONDARY,
            fillColor = UiKit.SURFACE_2,
            strokeColor = UiKit.BORDER_SUBTLE,
            radiusDp = 10,
            label = "Restart",
            description = "Restart LINE Rangers",
        )
        val setupBtn = Button(this).apply {
            isAllCaps = false
            textSize = 12f
            setTextColor(UiKit.TEXT_SECONDARY)
            stateListAnimator = null
            setPadding(dp(8), 0, dp(8), 0)
            attachGatedClick(this, "Buka layar Setup FinalsLR", checkGate = false) {
                startActivity(
                    Intent(this@FloatingOverlayService, SetupActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        applyInlineIconButtonVisual(
            button = setupBtn,
            iconResId = R.drawable.ic_settings,
            iconSizeDp = 13,
            tintColor = UiKit.TEXT_SECONDARY,
            fillColor = UiKit.SURFACE_2,
            strokeColor = UiKit.BORDER_SUBTLE,
            radiusDp = 10,
            label = "Setup",
            description = "Buka layar Setup FinalsLR",
        )
        utilityRow.addView(
            restartBtn,
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) },
        )
        utilityRow.addView(
            setupBtn,
            LinearLayout.LayoutParams(0, dp(48), 1f),
        )
        card.addView(utilityRow)

        return card
    }

    private fun setExpanded(expanded: Boolean) {
        isExpanded = expanded
        applyModeVisibility()
        rootContainer?.post(::clampPanelToScreen)
    }

    private fun applyModeVisibility() {
        miniPillView?.visibility = if (isExpanded) View.GONE else View.VISIBLE
        controlCardView?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        if (rootContainer != null) {
            rootContainer?.visibility = when { userHidden -> View.GONE; gateBlackoutHidden -> View.INVISIBLE; else -> View.VISIBLE }
        }
    }

    private fun dispatch(action: OverlayAction) {
        serviceScope.launch {
            controller?.dispatch(action)
        }
    }

    private fun observeState() {
        if (stateJob?.isActive == true) return
        stateJob = serviceScope.launch {
            controller?.state?.collect { state ->
                renderOverlayState(state)
                val notification = buildNotification(
                    content = when {
                        state.isBotActive -> "Bot ON · ${readableState(state)}"
                        state.isRunning -> "Proses aktif · ${readableState(state)}"
                        else -> "Kontrol mengambang siap"
                    },
                    botRunning = state.isRunning || state.isBotActive,
                )
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification)
            }
        }
    }

    private fun startPassiveTermsWatcher() {
        if (termsWatcherJob?.isActive == true) return
        val factory = overlayDependencies?.passiveTermsWatcherFactory ?: return
        val watcher = factory {
            val current = controller?.state?.value
            current?.isRunning == true || current?.isBotActive == true
        }
        termsWatcherJob = serviceScope.launch(Dispatchers.Default) {
            watcher.runLoop()
        }
    }

    private fun renderOverlayState(state: OverlayState) {
        // State sama tidak di-render ulang: hindari relayout/redraw
        // berulang yang ikut membuat overlay terasa kedip.
        if (state == lastRenderedState) return
        lastRenderedState = state
        val rawName = state.profileId?.value ?: getString(R.string.profile_none)
        val numberedTitle = if (state.queuePosition > 0) {
            "#${state.queuePosition} · $rawName"
        } else {
            rawName
        }
        // Hierarki status > judul (v0.7.18): saat fitur jalan, judul panel
        // adalah status fitur (pill per fitur), bukan nama profil saja.
        profileTitleView?.text = if (state.featureMode != null && (state.isRunning || state.isBotActive)) {
            state.featurePillText()
        } else {
            numberedTitle
        }

        val phase = state.phase
        val badgeLabel = if (state.isBotActive && !state.isRunning) {
            getString(R.string.badge_bot_on)
        } else {
            badgeLabelFor(phase)
        }
        val badgeText = if (phase.isRunning) {
            getString(R.string.badge_with_step, badgeLabel, phase.step, RunPhase.PROGRESS_STEPS)
        } else {
            badgeLabel
        }
        val fgColor = phaseColor(phase)
        val bgColor = when (phase) {
            RunPhase.FAILED -> UiKit.DANGER_BG
            RunPhase.SKIPPED -> UiKit.WARNING_BG
            RunPhase.IDLE -> UiKit.BG_SURFACE_ELEVATED
            else -> UiKit.ACCENT_MUTED
        }
        statusBadgeView?.apply {
            text = badgeText
            setTextColor(fgColor)
            background = UiKit.roundedDrawable(bgColor, 999, this@FloatingOverlayService)
        }
        pillDotView?.setTextColor(fgColor)
        miniPillView?.background = UiKit.roundedDrawable(
            fillColor = UiKit.OVERLAY_BG,
            radiusDp = 999,
            context = this,
            strokeColor = if (phase == RunPhase.IDLE && !state.isBotActive) UiKit.ACCENT_STROKE else fgColor,
        )

        val activeNow = state.isRunning || state.isBotActive
        if (activeNow && !wasRunActive) {
            runStartedAtMs = SystemClock.elapsedRealtime()
            mainHandler.removeCallbacks(timerTick)
            mainHandler.post(timerTick)
        } else if (!activeNow && wasRunActive) {
            mainHandler.removeCallbacks(timerTick)
        }
        wasRunActive = activeNow
        if (!activeNow && state.state == AutomationState.CHECK_ROOT && state.lastError == null) {
            runStartedAtMs = 0L
        }

        renderTimingViews(state)

        botToggleBtn?.let { button ->
            when {
                state.isBotActive -> applyInlineIconButtonVisual(
                    button = button,
                    iconResId = R.drawable.ic_stop,
                    iconSizeDp = 13,
                    tintColor = UiKit.DANGER_TEXT,
                    fillColor = UiKit.DANGER_BG,
                    strokeColor = UiKit.DANGER_STROKE,
                    radiusDp = 10,
                    label = FeatureOverlayState.startLabel(state.featureMode ?: BotMode.NEW, running = true),
                    description = "Hentikan bot yang sedang jalan",
                )
                state.isRunning -> applyInlineIconButtonVisual(
                    button = button,
                    iconResId = R.drawable.ic_stop,
                    iconSizeDp = 13,
                    tintColor = UiKit.DANGER_TEXT,
                    fillColor = UiKit.DANGER_BG,
                    strokeColor = UiKit.DANGER_STROKE,
                    radiusDp = 10,
                    label = FeatureOverlayState.startLabel(state.featureMode ?: BotMode.NEW, running = true),
                    description = if (state.stopIsDeferred) getString(R.string.gate_stop_deferred) else "Batalkan proses aktif",
                )
                else -> applyInlineIconButtonVisual(
                    button = button,
                    iconResId = R.drawable.ic_play,
                    iconSizeDp = 13,
                    tintColor = UiKit.ACCENT_PRIMARY,
                    fillColor = UiKit.ACCENT_MUTED,
                    strokeColor = UiKit.ACCENT_STROKE,
                    radiusDp = 10,
                    label = FeatureOverlayState.startLabel(overlayDependencies?.modeProvider?.invoke() ?: BotMode.NEW, running = false),
                    description = "Mulai bot sesuai mode yang dipilih",
                )
            }
        }

        progressBar?.apply {
            progress = state.progressPercent
            visibility = if (activeNow) View.VISIBLE else View.GONE
        }

        val switchAllowed = state.canSwitchProfile
        gatedControls.forEach { (view, hint) -> setGated(view, switchAllowed, hint) }

        if (state.isBotActive && !wasBotActive) {
            parkMiniPillTopLeft()
        }
        wasBotActive = state.isBotActive
    }

    private fun renderTimingViews(state: OverlayState) {
        val rawName = state.profileId?.value ?: getString(R.string.profile_none)
        val numberedTitle = if (state.queuePosition > 0) {
            "#${state.queuePosition} · $rawName"
        } else {
            rawName
        }
        val activeNow = state.isRunning || state.isBotActive
        val elapsedSec = if (runStartedAtMs > 0L && activeNow) {
            (SystemClock.elapsedRealtime() - runStartedAtMs) / 1000L
        } else {
            0L
        }
        val elapsedText = OverlayTaskProgress.formatElapsed(elapsedSec)
        val phase = state.phase

        statusLineView?.apply {
            text = when {
                state.lastError != null -> readableError(state.lastError)
                // Panel expanded hanya menampilkan setting turunan fitur aktif.
                activeNow && state.featureMode != null -> state.featurePanelLines().joinToString("\n")
                activeNow -> "${readableState(state)} · $elapsedText"
                else -> readableState(state)
            }
            setTextColor(if (state.lastError != null) UiKit.DANGER_TEXT else UiKit.TEXT_SECONDARY)
        }

        val phaseWord = when {
            state.lastError != null -> "Gagal"
            phase == RunPhase.IDLE && state.isBotActive -> "Bot ON"
            else -> phaseShortLabelFor(phase)
        }
        pillLabelView?.text = when {
            state.lastError != null -> "Gagal · $numberedTitle"
            // Pill mini hanya menampilkan fitur aktif + tahapnya.
            activeNow && state.featureMode != null -> "${state.featurePillText()} · $elapsedText"
            activeNow -> "$phaseWord · $elapsedText · $numberedTitle"
            else -> numberedTitle
        }
    }

    private fun parkMiniPillTopLeft() {
        isExpanded = false
        applyModeVisibility()
        val root = rootContainer ?: return
        val params = layoutParams ?: return
        params.x = dp(SAFE_PARK_MARGIN_DP)
        params.y = dp(SAFE_PARK_MARGIN_DP)
        runCatching { windowManager?.updateViewLayout(root, params) }
    }

    private fun occludedRegions(): List<ScreenRegion> {
        val root = rootContainer ?: return emptyList()
        if (root.visibility != View.VISIBLE) return emptyList()
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val width = root.width
        val height = root.height
        if (width <= 0 || height <= 0) return emptyList()
        return listOf(
            ScreenRegion(
                left = location[0],
                top = location[1],
                right = location[0] + width,
                bottom = location[1] + height,
            ),
        )
    }

    private fun obstructsCapture(): Boolean {
        if (!isInTopLeftSafeZone()) return true
        val (screenW, screenH) = currentScreenSize()
        return OcclusionPolicy.shouldCollapseBeforeCapture(occludedRegions(), screenW, screenH)
    }

    private fun isInTopLeftSafeZone(): Boolean {
        if (isExpanded) return false
        val root = rootContainer ?: return true
        val params = layoutParams ?: return true
        val (screenW, screenH) = currentScreenSize()
        if (screenH > screenW) return false
        val pillW = root.width.takeIf { it > 0 } ?: dp(164)
        val pillH = root.height.takeIf { it > 0 } ?: dp(42)
        val right = params.x + pillW
        val bottom = params.y + pillH
        return right <= (screenW * 0.46f) && bottom <= (screenH * 0.48f)
    }

    private fun readableError(code: String): String = when (code) {
        "TASKS_NOT_CONFIGURED" -> "Belum ada template (coba klik Pakai)"
        "TASK_RUNNING" -> "Tunggu proses selesai dulu"
        "NO_PROFILE_SELECTED" -> "Belum ada profil di brankas"
        "ROOT_DENIED" -> "Izin root ditolak"
        "PERMISSION_DENIED" -> "Izin overlay belum aktif"
        "RUN_CANCELLED" -> "Proses dihentikan manual"
        "PROFILE_SWAP_FAILED" -> "Tukar gagal (akun lama dipulihkan)"
        "PROFILE_ROLLBACK_REQUIRED" -> "Tukar gagal — perlu cek pemulihan"
        "NETWORK_ERROR" -> "Error jaringan — skip akun"
        "NETWORK_RATE_LIMITED" -> "Limit server (3× error) — ganti IP/tunggu"
        "GAME_BOOT_TIMEOUT" -> "Game terlalu lama terbuka"
        "POPUP_STUCK_TIMEOUT" -> "Popup tidak dikenal — dilewati"
        "GIFTBOX_OPEN_TIMEOUT" -> "Gift Box gagal terbuka"
        "MID_TASK_LIST_NOT_CONFIGURED" -> "Mode MID belum siap: daftar tugas per hari belum diatur"
        "PROGRES_FLOW_NOT_CALIBRATED" -> "Mode PROGRES belum siap: alur belum terkalibrasi"
        "REROLL_TARGET_NOT_FOUND" -> "Reroll selesai tanpa target yang dicari"
        "REROLL_SESSION_RESET_FAILED" -> "Reset sesi reroll gagal"
        "REROLL_BACKUP_FAILED" -> "Backup akun reroll gagal"
        "REROLL_PACK_EMPTY" -> "Pack reroll kosong"
        "REROLL_FAILED" -> "Reroll gagal"
        "ACCOUNT_LEVEL_UNKNOWN" -> "Indikator level akun tidak terbaca — akun dilewati"
        "YELLOW_ACCOUNT_RESTRICTED" -> "Akun kuning hanya boleh mode NEW"
        else -> com.finals.lr.automation.bot.ErrorText.human(code)
    }

    private fun readableState(state: OverlayState): String {
        state.lastError?.let { return readableError(it) }
        if (!state.isRunning && state.state == AutomationState.CHECK_ROOT) {
            return "Siap · mode ${overlayDependencies?.modeProvider?.invoke()?.label ?: "NEW"} · pilih Pakai atau Mulai"
        }
        return when (state.state) {
            AutomationState.CHECK_ROOT -> "Memeriksa akses root…"
            AutomationState.CHECK_PERMISSIONS -> "Memeriksa izin overlay…"
            AutomationState.SELECT_PROFILE -> "Memilih profil…"
            AutomationState.STOP_GAME -> "Menutup LINE Rangers…"
            AutomationState.BACKUP_ACTIVE_PROFILE -> "Mem-backup akun aktif…"
            AutomationState.SWAP_PROFILE -> "Menukar file profil…"
            AutomationState.VERIFY_PROFILE -> "Verifikasi hash SHA-256…"
            AutomationState.LAUNCH_GAME -> "Membuka LINE Rangers…"
            AutomationState.WAIT_FOR_HOME -> "Menunggu layar game…"
            AutomationState.LOGIN_DAILY -> "Login harian…"
            AutomationState.OPEN_EVENT -> "Membuka event…"
            AutomationState.CLAIM_TASKS -> "Mengklaim hadiah/misi…"
            AutomationState.VERIFY_RESULTS -> "Verifikasi hasil OCR…"
            AutomationState.SAVE_RUN -> "Menyimpan catatan…"
            AutomationState.MARK_PROFILE_COMPLETE -> "Menandai akun selesai…"
            AutomationState.NEXT_PROFILE -> "Jeda → akun berikutnya…"
            AutomationState.FINISHED -> "Selesai — akun siap dimainkan"
            AutomationState.FAILED -> "Berhenti dengan aman"
        }
    }

    private fun badgeLabelFor(phase: RunPhase): String = getString(
        when (phase) {
            RunPhase.IDLE -> R.string.badge_idle
            RunPhase.PREFLIGHT -> R.string.badge_preflight
            RunPhase.SWITCHING -> R.string.badge_switching
            RunPhase.LAUNCHING -> R.string.badge_launching
            RunPhase.WORKING -> R.string.badge_working
            RunPhase.SAVING -> R.string.badge_saving
            RunPhase.FINISHING -> R.string.badge_finishing
            RunPhase.FAILED -> R.string.badge_failed
            RunPhase.SKIPPED -> R.string.badge_skipped
        },
    )

    private fun phaseShortLabelFor(phase: RunPhase): String = when (phase) {
        RunPhase.IDLE -> "Siap"
        RunPhase.PREFLIGHT -> "Cek"
        RunPhase.SWITCHING -> "Tukar"
        RunPhase.LAUNCHING -> "Buka"
        RunPhase.WORKING -> "Kerja"
        RunPhase.SAVING -> "Simpan"
        RunPhase.FINISHING -> "Selesai"
        RunPhase.FAILED -> "Gagal"
        RunPhase.SKIPPED -> "Lewat"
    }

    private fun phaseColor(phase: RunPhase): Int = when (phase) {
        RunPhase.IDLE -> UiKit.STATE_IDLE
        RunPhase.FINISHING -> UiKit.STATE_OK
        RunPhase.FAILED -> UiKit.STATE_FAIL
        RunPhase.SKIPPED -> UiKit.STATE_WARN
        else -> UiKit.STATE_RUNNING
    }

    private fun <T : View> gated(view: T, hint: String): T {
        gatedControls += view to hint
        return view
    }

    private fun setGated(view: View, allowed: Boolean, hint: String) {
        view.alpha = if (allowed) 1f else GATED_ALPHA
        view.contentDescription = if (allowed) hint else getString(R.string.gate_task_running)
        view.tag = if (allowed) null else GATED_TAG
    }

    private fun attachDragAndTap(target: View, onTap: (() -> Unit)?) {
        val touchSlop = ViewConfiguration.get(this).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startParamX = 0
        var startParamY = 0
        var dragging = false
        var holdFired = false

        val holdRunnable = Runnable {
            if (!dragging) {
                holdFired = true
                haptics.hold(target)
            }
        }

        target.setOnTouchListener { v, event ->
            val params = layoutParams ?: return@setOnTouchListener false
            val root = rootContainer ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startParamX = params.x
                    startParamY = params.y
                    dragging = false
                    holdFired = false
                    mainHandler.removeCallbacks(holdRunnable)
                    mainHandler.postDelayed(holdRunnable, HOLD_VIBRATION_DELAY_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                        mainHandler.removeCallbacks(holdRunnable)
                        if (!holdFired) {
                            holdFired = true
                            haptics.hold(v)
                        }
                    }
                    if (dragging) {
                        val (screenW, screenH) = currentScreenSize()
                        val panelW = root.width.takeIf { it > 0 } ?: dp(CARD_WIDTH_DP)
                        val panelH = root.height.takeIf { it > 0 } ?: dp(48)
                        val maxX = (screenW - panelW).coerceAtLeast(0)
                        val maxY = (screenH - panelH).coerceAtLeast(0)
                        params.x = (startParamX + dx.toInt()).coerceIn(0, maxX)
                        params.y = (startParamY + dy.toInt()).coerceIn(0, maxY)
                        runCatching { windowManager?.updateViewLayout(root, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    if (!dragging) {
                        if (!holdFired) haptics.click(v)
                        v.performClick()
                        onTap?.invoke()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(holdRunnable)
                    true
                }
                else -> false
            }
        }
    }

    private fun clampPanelToScreen() {
        val root = rootContainer ?: return
        val params = layoutParams ?: return
        val (screenW, screenH) = currentScreenSize()
        val panelW = root.width.takeIf { it > 0 } ?: dp(if (isExpanded) CARD_WIDTH_DP else 164)
        val panelH = root.height.takeIf { it > 0 } ?: dp(48)
        params.x = params.x.coerceIn(0, (screenW - panelW).coerceAtLeast(0))
        params.y = params.y.coerceIn(0, (screenH - panelH).coerceAtLeast(0))
        runCatching { windowManager?.updateViewLayout(root, params) }
    }

    private fun currentScreenSize(): Pair<Int, Int> {
        val wm = windowManager ?: return resources.displayMetrics.widthPixels to resources.displayMetrics.heightPixels
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            return bounds.width() to bounds.height()
        }
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(dm)
        return dm.widthPixels to dm.heightPixels
    }

    private fun headerActionButton(
        symbol: String,
        description: String,
        textColor: Int = UiKit.TEXT_SECONDARY,
        onClick: () -> Unit,
    ) = Button(this).apply {
        text = symbol
        contentDescription = description
        isAllCaps = false
        textSize = 13.5f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(textColor)
        background = UiKit.rippleDrawable(this@FloatingOverlayService, Color.TRANSPARENT, 8)
        stateListAnimator = null
        setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
            marginStart = dp(8)
        }
        attachGatedClick(this, description, checkGate = false, click = onClick)
    }

    private fun navIconButton(
        iconResId: Int,
        hint: String,
        click: () -> Unit,
    ): ImageButton = UiKit.vectorIconButton(
        context = this,
        iconResId = iconResId,
        tintColor = UiKit.TEXT_PRIMARY,
        description = hint,
        sizeDp = 48,
        iconPaddingDp = 14,
        fillColor = UiKit.BG_SURFACE_ELEVATED,
        strokeColor = UiKit.BORDER_SUBTLE,
        radiusDp = 10,
        onClick = {},
    ).apply {
        attachGatedClick(this, hint, checkGate = true, click = click)
    }

    private fun attachGatedClick(
        view: View,
        hint: String,
        checkGate: Boolean = true,
        click: () -> Unit,
    ) {
        view.setOnClickListener { target ->
            haptics.click(target)
            if (checkGate && target.tag == GATED_TAG) {
                Toast.makeText(this, getString(R.string.gate_task_running), Toast.LENGTH_SHORT).show()
            } else {
                click()
            }
        }
        view.setOnLongClickListener { target ->
            haptics.hold(target)
            val message = if (checkGate && target.tag == GATED_TAG) {
                getString(R.string.gate_task_running)
            } else {
                hint
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun applyInlineIconButtonVisual(
        button: Button,
        iconResId: Int,
        iconSizeDp: Int,
        tintColor: Int,
        fillColor: Int,
        strokeColor: Int?,
        radiusDp: Int,
        label: String,
        description: String,
    ) {
        button.contentDescription = description
        button.setTextColor(tintColor)
        button.background = UiKit.rippleDrawable(this, fillColor, radiusDp, strokeColor)
        val icon = getDrawable(iconResId)?.mutate()
        if (icon != null) {
            icon.setTint(tintColor)
            val iconPx = dp(iconSizeDp)
            icon.setBounds(0, 0, iconPx, iconPx)
            val span = ImageSpan(icon, ImageSpan.ALIGN_CENTER)
            val spanned = SpannableStringBuilder("  $label")
            spanned.setSpan(span, 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            button.text = spanned
        } else {
            button.text = label
        }
    }

    private fun buildNotification(
        content: String = "Kontrol otomatisasi FinalsLR",
        botRunning: Boolean = false,
    ): Notification {
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("FinalsLR")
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
        if (botRunning) {
            builder.addAction(
                Notification.Action.Builder(
                    android.graphics.drawable.Icon.createWithResource(this, R.drawable.ic_stop),
                    "Stop",
                    PendingIntent.getService(
                        this,
                        1,
                        Intent(this, FloatingOverlayService::class.java).setAction(ACTION_STOP_BOT),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build(),
            )
        }
        return builder.build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "FinalsLR controls", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val ACTION_HIDE = "com.finals.lr.overlay.HIDE"
        const val ACTION_SHOW = "com.finals.lr.overlay.SHOW"
        const val ACTION_STOP_BOT = "com.finals.lr.overlay.STOP_BOT"
        const val ACTION_START_REROLL = "com.finals.lr.overlay.START_REROLL"

        @Volatile
        var isRunning: Boolean = false
            private set

        private const val CHANNEL_ID = "finalslr_controls"
        const val NOTIFICATION_ID = 9401
        const val HOLD_VIBRATION_DELAY_MS = 320L
        const val TIMER_TICK_MS = 1000L
        const val SAFE_PARK_MARGIN_DP = 10
        const val GATED_ALPHA = 0.3f
        const val GATED_TAG = "gated"
        const val CARD_WIDTH_DP = 264
    }
}
