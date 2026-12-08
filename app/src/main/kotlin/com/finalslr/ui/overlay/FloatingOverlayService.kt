package com.finals.lr.ui.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import com.finals.lr.R
import com.finals.lr.domain.model.AutomationState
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

    private var rootPanel: FrameLayout? = null
    private var miniPillView: LinearLayout? = null
    private var hudView: LinearLayout? = null
    private var expandedCardView: LinearLayout? = null
    private var pillDotView: TextView? = null
    private var pillLabelView: TextView? = null
    private var profileView: TextView? = null
    private var statusDetailView: TextView? = null

    // HUD and Panel each carry their own copy of these, so renders fan out to
    // every level that is currently built rather than to one hard-coded card.
    private val badgeViews = mutableListOf<TextView>()
    private val titleViews = mutableListOf<TextView>()
    private val progressBars = mutableListOf<ProgressBar>()
    private val botToggles = mutableListOf<Button>()
    private val gatedControls = mutableListOf<Pair<Button, String>>()

    private var stateJob: Job? = null
    private var termsWatcherJob: Job? = null
    private var density = OverlayDensity.PANEL
    private var mascotWindow: MascotWindow? = null
    private var mascotEnabled = true
    private var lastPhase: RunPhase? = null
    private var wasBotActive = false
    private var layoutParams: WindowManager.LayoutParams? = null

    inner class LocalBinder : android.os.Binder() {
        val service: FloatingOverlayService
            get() = this@FloatingOverlayService
    }

    override fun onCreate() {
        super.onCreate()
        haptics = OverlayHaptics(this)
        createNotificationChannel()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        mascotEnabled = getSharedPreferences(PREFS, MODE_PRIVATE)
            .getBoolean(KEY_MASCOT_ENABLED, true)
        try {
            val deps = OverlayRuntime.create(serviceScope)
            overlayDependencies = deps
            controller = OverlayController(deps)
        } catch (_: IllegalStateException) {
            stopSelf()
            return
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (controller == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        if (Settings.canDrawOverlays(this)) attachPanel()
        observeState()
        startPassiveTermsWatcher()
        serviceScope.launch { controller?.initialize() }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (controller?.state?.value?.isBotActive == true && isInTopLeftSafeZone()) {
            val root = rootPanel ?: return
            val params = layoutParams ?: return
            params.x = dp(SAFE_PARK_MARGIN_DP)
            params.y = dp(SAFE_PARK_MARGIN_DP)
            runCatching { windowManager?.updateViewLayout(root, params) }
        } else {
            clampPanelToScreen()
        }
    }

    override fun onBind(intent: Intent?): IBinder = LocalBinder()

    override fun onDestroy() {
        OverlayVisibilityGate.unregister()
        OverlayOcclusion.unregister()
        mascotWindow?.detach()
        mascotWindow = null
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
        badgeViews.clear()
        titleViews.clear()
        progressBars.clear()
        botToggles.clear()
        gatedControls.clear()
        pillDotView = null
        pillLabelView = null
        profileView = null
        statusDetailView = null
        miniPillView = null
        hudView = null
        expandedCardView = null
        rootPanel?.let { root -> runCatching { windowManager?.removeView(root) } }
        rootPanel = null
    }

    private fun attachPanel() {
        if (rootPanel != null) return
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
        val root = buildRootContainer()
        layoutParams = params
        runCatching { windowManager?.addView(root, params) }
            .onSuccess {
                rootPanel = root
                if (mascotEnabled) attachMascot()
                OverlayOcclusion.register(::occludedRegions)
                OverlayVisibilityGate.register(isObstructing = ::obstructsCapture) { visible ->
                    mainHandler.post {
                        rootPanel?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
                        // R5: the mascot moves, so he cannot be left in a
                        // capture as a masked static region.
                        mascotWindow?.setVisible(visible)
                    }
                }
                controller?.state?.value?.let(::renderOverlayState)
            }
            .onFailure { stopSelf() }
    }

    private fun buildRootContainer(): FrameLayout {
        val wrapper = FrameLayout(this)
        val pill = buildMiniPill()
        val hud = buildHud()
        val card = buildExpandedCard()
        miniPillView = pill
        hudView = hud
        expandedCardView = card
        wrapper.addView(
            pill,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        wrapper.addView(
            hud,
            FrameLayout.LayoutParams(dp(HUD_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        wrapper.addView(
            card,
            FrameLayout.LayoutParams(dp(PANEL_WIDTH_DP), ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        applyDensityVisibility()
        return wrapper
    }

    /**
     * The middle density: "how far along is it?" and nothing else. It carries a
     * status line, the phase bar, and Stop, because Stop must stay reachable at
     * every level (docs/design/05-maskot-brown.md rule R3).
     */
    private fun buildHud(): LinearLayout {
        val hud = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = UiKit.roundedDrawable(
                fillColor = UiKit.OVERLAY_BG,
                radiusDp = 14,
                context = this@FloatingOverlayService,
                strokeColor = UiKit.BORDER_SUBTLE,
            )
            elevation = dp(10).toFloat()
        }

        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(32)
        }
        val dragArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(2), dp(4), dp(4), dp(4))
            contentDescription = "Seret untuk memindahkan, ketuk untuk panel lengkap"
        }
        val title = TextView(this).apply {
            text = "Belum ada profil"
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val badge = phaseBadge()
        titleViews += title
        dragArea.addView(title)
        attachDragAndTap(dragArea) { setDensity(OverlayDensity.PANEL) }

        val shrinkBtn = headerIconButton("—", "Perkecil ke kapsul mini") {
            setDensity(OverlayDensity.BUBBLE)
        }
        statusRow.addView(dragArea)
        statusRow.addView(badge)
        statusRow.addView(shrinkBtn)
        hud.addView(statusRow)
        hud.addView(phaseProgressBar())

        row(hud).apply {
            addView(
                gated(
                    control(
                        text = "‹",
                        fillColor = UiKit.BG_SURFACE_ELEVATED,
                        textColor = UiKit.TEXT_PRIMARY,
                        hint = "Pilih profil sebelumnya",
                    ) { dispatch(OverlayAction.Previous) },
                    "Pilih profil sebelumnya",
                ),
                squareNavParams(),
            )
            val stop = control(
                text = "▶  Bot: OFF",
                fillColor = UiKit.ACCENT_MUTED,
                textColor = UiKit.ACCENT_PRIMARY,
                bold = true,
                hint = "Nyalakan bot otomatis berurutan ke akun berikutnya",
            ) { dispatch(OverlayAction.ToggleBot) }
            botToggles += stop
            addView(stop, weightedParams())
            addView(
                gated(
                    control(
                        text = "›",
                        fillColor = UiKit.BG_SURFACE_ELEVATED,
                        textColor = UiKit.TEXT_PRIMARY,
                        hint = "Pilih profil berikutnya",
                    ) { dispatch(OverlayAction.Next) },
                    "Pilih profil berikutnya",
                ),
                squareNavParams(),
            )
        }
        return hud
    }

    private fun phaseBadge(): TextView = TextView(this).apply {
        text = getString(R.string.badge_idle)
        textSize = 10f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(UiKit.TEXT_SECONDARY)
        background = UiKit.roundedDrawable(UiKit.BG_SURFACE_ELEVATED, 999, this@FloatingOverlayService)
        setPadding(dp(8), dp(2), dp(8), dp(2))
        badgeViews += this
    }

    private fun phaseProgressBar(): ProgressBar = ProgressBar(
        this,
        null,
        0,
        android.R.style.Widget_Material_ProgressBar_Horizontal,
    ).apply {
        max = 100
        progress = 0
        progressDrawable = getDrawable(R.drawable.grad_progress)
        isIndeterminate = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(3),
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(2)
        }
        progressBars += this
    }

    /** Registers a control that a safety rule can lock. */
    private fun gated(button: Button, hint: String): Button {
        gatedControls += button to hint
        return button
    }

    private fun buildMiniPill(): LinearLayout {
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPadding(dp(12), dp(8), dp(14), dp(8))
            background = UiKit.roundedDrawable(
                fillColor = UiKit.OVERLAY_BG,
                radiusDp = 999,
                context = this@FloatingOverlayService,
                strokeColor = UiKit.ACCENT_PRIMARY,
            )
            elevation = dp(8).toFloat()
            contentDescription = "Buka panel kontrol FinalsLR"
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
            setTextColor(UiKit.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(136)
        }
        pillDotView = dot
        pillLabelView = label
        pill.addView(dot)
        pill.addView(label)

        attachDragAndTap(pill) {
            setDensity(OverlayDensity.HUD)
        }
        return pill
    }

    private fun buildExpandedCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
            background = UiKit.roundedDrawable(
                fillColor = UiKit.OVERLAY_BG,
                radiusDp = 14,
                context = this@FloatingOverlayService,
                strokeColor = UiKit.BORDER_SUBTLE,
            )
            elevation = dp(10).toFloat()
        }

        // Row 1: Compact draggable header + status pill + minimize (—) + close (✕)
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(36)
            setPadding(dp(2), 0, 0, dp(4))
        }
        val dragArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            setPadding(dp(2), dp(4), dp(4), dp(4))
        }
        val brand = TextView(this).apply {
            text = "FinalsLR"
            textSize = 12f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.ACCENT_PRIMARY)
            setPadding(0, 0, dp(6), 0)
        }
        val badge = phaseBadge()
        dragArea.addView(brand)
        dragArea.addView(badge)
        attachDragAndTap(dragArea, onTap = null)

        val restartBtn = headerIconButton("↻", "Restart LINE Rangers") {
            dispatch(OverlayAction.Restart)
        }
        val mascotBtn = headerIconButton("◉", "Tampilkan atau sembunyikan maskot Brown") {
            setMascotEnabled(!mascotEnabled)
        }
        val minimizeBtn = headerIconButton("—", "Perkecil ke HUD ringkas") {
            setDensity(OverlayDensity.HUD)
        }
        val closeBtn = headerIconButton("✕", "Matikan kontrol mengambang", textColor = UiKit.DANGER_TEXT) {
            stopSelf()
        }
        headerRow.addView(dragArea)
        headerRow.addView(restartBtn)
        headerRow.addView(mascotBtn)
        headerRow.addView(minimizeBtn)
        headerRow.addView(closeBtn)
        card.addView(headerRow)

        // Row 2: Active account single-line + readable status line
        val profileBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = UiKit.roundedDrawable(
                fillColor = UiKit.SURFACE_2,
                radiusDp = 10,
                context = this@FloatingOverlayService,
            )
            setPadding(dp(8), dp(6), dp(8), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(6) }
        }
        val profileTitle = TextView(this).apply {
            text = "Belum ada profil"
            textSize = 12.5f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            setTextColor(UiKit.TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val detail = TextView(this).apply {
            text = "Siap dipilih"
            textSize = 11f
            setTextColor(UiKit.TEXT_SECONDARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(1), 0, 0)
        }
        profileView = profileTitle
        statusDetailView = detail
        profileBox.addView(profileTitle)
        profileBox.addView(detail)
        card.addView(profileBox)

        // One bar per card, driven by the phase index (docs/design/04 section 3).
        card.addView(phaseProgressBar())

        // Row 3: Profile selector & instant account switch (‹ | Pakai | ›)
        row(card).apply {
            addView(
                gated(
                    control(
                        text = "‹",
                        fillColor = UiKit.BG_SURFACE_ELEVATED,
                        textColor = UiKit.TEXT_PRIMARY,
                        hint = "Pilih profil sebelumnya",
                    ) { dispatch(OverlayAction.Previous) },
                    "Pilih profil sebelumnya",
                ),
                squareNavParams(),
            )
            addView(
                gated(
                    control(
                        text = "Pakai",
                        fillColor = UiKit.ACCENT_PRIMARY,
                        textColor = UiKit.ACCENT_ON_PRIMARY,
                        bold = true,
                        hint = "Tukar ke akun ini & buka LINE Rangers",
                    ) { dispatch(OverlayAction.SwitchProfile) },
                    "Tukar ke akun ini & buka LINE Rangers",
                ),
                weightedParams(),
            )
            addView(
                gated(
                    control(
                        text = "›",
                        fillColor = UiKit.BG_SURFACE_ELEVATED,
                        textColor = UiKit.TEXT_PRIMARY,
                        hint = "Pilih profil berikutnya",
                    ) { dispatch(OverlayAction.Next) },
                    "Pilih profil berikutnya",
                ),
                squareNavParams(),
            )
        }

        // Row 4: Single wide Bot ON/OFF toggle switch
        row(card).apply {
            val botToggleBtn = control(
                text = "▶  Bot: OFF",
                fillColor = UiKit.ACCENT_MUTED,
                textColor = UiKit.ACCENT_PRIMARY,
                bold = true,
                hint = "Nyalakan bot otomatis berurutan ke akun berikutnya",
            ) { dispatch(OverlayAction.ToggleBot) }
            botToggles += botToggleBtn
            addView(botToggleBtn, weightedParams())
        }

        return card
    }

    private fun setDensity(target: OverlayDensity) {
        density = target
        applyDensityVisibility()
        mainHandler.post(::clampPanelToScreen)
        keepMascotClearOfControls()
    }

    private fun applyDensityVisibility() {
        miniPillView?.visibility = visibilityFor(OverlayDensity.BUBBLE)
        hudView?.visibility = visibilityFor(OverlayDensity.HUD)
        expandedCardView?.visibility = visibilityFor(OverlayDensity.PANEL)
    }

    private fun visibilityFor(level: OverlayDensity): Int =
        if (density == level) View.VISIBLE else View.GONE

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
                    when {
                        state.isBotActive -> "Bot ON · ${readableState(state)}"
                        state.isRunning -> "Proses aktif · ${readableState(state)}"
                        else -> "Kontrol mengambang siap"
                    },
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
        val rawName = state.profileId?.value ?: "Belum ada profil"
        val numberedTitle = if (state.queuePosition > 0) {
            "#${state.queuePosition} · $rawName"
        } else {
            rawName
        }
        profileView?.text = numberedTitle
        titleViews.forEach { it.text = numberedTitle }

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
        badgeViews.forEach { view ->
            view.text = badgeText
            view.setTextColor(fgColor)
            view.background = UiKit.roundedDrawable(bgColor, 999, this)
        }
        // The capsule is the only thing on screen during a run, so it carries
        // the phase as well as the profile.
        pillLabelView?.text = if (phase == RunPhase.IDLE) numberedTitle else "$badgeText · $numberedTitle"
        pillDotView?.setTextColor(fgColor)
        botToggles.forEach { button -> button.apply {
            when {
                state.isBotActive -> {
                    text = "■  Bot: ON · Stop"
                    contentDescription = "Matikan bot otomatis"
                    setTextColor(UiKit.DANGER_TEXT)
                    background = UiKit.rippleDrawable(this@FloatingOverlayService, UiKit.DANGER_BG, 10)
                }
                state.isRunning -> {
                    text = "■  Batalkan Proses"
                    contentDescription = "Batalkan proses aktif"
                    setTextColor(UiKit.DANGER_TEXT)
                    background = UiKit.rippleDrawable(this@FloatingOverlayService, UiKit.DANGER_BG, 10)
                }
                else -> {
                    text = "▶  Bot: OFF"
                    contentDescription = "Nyalakan bot otomatis berurutan ke akun berikutnya"
                    setTextColor(UiKit.ACCENT_PRIMARY)
                    background = UiKit.rippleDrawable(this@FloatingOverlayService, UiKit.ACCENT_MUTED, 10)
                }
            }
        } }
        statusDetailView?.apply {
            text = readableState(state)
            setTextColor(if (state.lastError != null) UiKit.DANGER_TEXT else UiKit.TEXT_SECONDARY)
        }
        progressBars.forEach { bar ->
            bar.progress = state.progressPercent
            bar.visibility = if (phase == RunPhase.IDLE) View.INVISIBLE else View.VISIBLE
        }

        // AGENTS.md: no profile switching mid-run. The rule gets a visible form
        // here instead of only refusing after the button is pressed.
        val switchAllowed = state.canSwitchProfile
        gatedControls.forEach { (button, hint) -> setGated(button, switchAllowed, hint) }

        // AGENTS.md: a swap must not be cut in half. Say so on the Stop control
        // rather than letting the press look ignored while the step finishes.
        if (state.isRunning && state.stopIsDeferred) {
            val reason = getString(R.string.gate_stop_deferred)
            botToggles.forEach { it.contentDescription = reason }
        }

        reactMascotTo(phase)

        if (state.isBotActive && !wasBotActive) {
            parkMiniPillTopLeft()
        }
        wasBotActive = state.isBotActive
    }

    private fun parkMiniPillTopLeft() {
        setDensity(OverlayDensity.RUN_DEFAULT)
        val root = rootPanel ?: return
        val params = layoutParams ?: return
        params.x = dp(SAFE_PARK_MARGIN_DP)
        params.y = dp(SAFE_PARK_MARGIN_DP)
        runCatching { windowManager?.updateViewLayout(root, params) }
    }

    /**
     * Our own windows in screen pixels, for the capture consumers.
     *
     * An INVISIBLE window occupies no pixels in the framebuffer, so it is not
     * reported: otherwise every masked match would be rejected for a card that
     * is not actually on screen.
     */
    private fun occludedRegions(): List<ScreenRegion> {
        val root = rootPanel ?: return emptyList()
        if (root.visibility != View.VISIBLE) return emptyList()
        val location = IntArray(2)
        root.getLocationOnScreen(location)
        val width = root.width
        val height = root.height
        if (width <= 0 || height <= 0) return mascotRegions()
        return mascotRegions() + ScreenRegion(
            left = location[0],
            top = location[1],
            right = location[0] + width,
            bottom = location[1] + height,
        )
    }

    private fun mascotRegions(): List<ScreenRegion> =
        mascotWindow?.occupiedRegion()?.let(::listOf) ?: emptyList()

    private fun attachMascot() {
        if (mascotWindow?.isAttached == true) return
        val wm = windowManager ?: return
        val window = MascotWindow(this, wm)
        if (window.attach()) mascotWindow = window
    }

    private fun setMascotEnabled(enabled: Boolean) {
        mascotEnabled = enabled
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putBoolean(KEY_MASCOT_ENABLED, enabled)
            .apply()
        if (enabled) {
            attachMascot()
        } else {
            mascotWindow?.detach()
            mascotWindow = null
        }
    }

    /**
     * R1: Brown never sits on a control. Checked after the layout settles,
     * because the card's height is only known once it has been measured.
     */
    private fun keepMascotClearOfControls() {
        val root = rootPanel ?: return
        root.post {
            val location = IntArray(2)
            root.getLocationOnScreen(location)
            if (root.width <= 0 || root.height <= 0) return@post
            mascotWindow?.keepClearOf(
                ScreenRegion(
                    left = location[0],
                    top = location[1],
                    right = location[0] + root.width,
                    bottom = location[1] + root.height,
                ),
            )
        }
    }

    /**
     * Whether the overlay has to be hidden for a capture, rather than masked.
     *
     * Both conditions matter and neither replaces the other. The safe zone is
     * about *where* we sit: the top-left corner is the one area the game's own
     * landscape UI leaves alone, so a window parked there hides nothing the
     * matcher looks for. Coverage is about *how much* we sit on: past
     * OcclusionPolicy.COLLAPSE_THRESHOLD there is too much of the frame missing
     * for masking to be honest, wherever it is.
     */
    private fun obstructsCapture(): Boolean {
        if (!isInTopLeftSafeZone()) return true
        val (screenW, screenH) = currentScreenSize()
        return OcclusionPolicy.shouldCollapseBeforeCapture(occludedRegions(), screenW, screenH)
    }

    private fun isInTopLeftSafeZone(): Boolean {
        val root = rootPanel ?: return true
        val params = layoutParams ?: return true
        val (screenW, screenH) = currentScreenSize()
        if (screenH > screenW) return false
        val panelW = root.width.takeIf { it > 0 } ?: dp(
            when (density) {
                OverlayDensity.BUBBLE -> 140
                OverlayDensity.HUD -> HUD_WIDTH_DP
                OverlayDensity.PANEL -> PANEL_WIDTH_DP
            },
        )
        val panelH = root.height.takeIf { it > 0 } ?: dp(
            when (density) {
                OverlayDensity.BUBBLE -> 42
                OverlayDensity.HUD -> 104
                OverlayDensity.PANEL -> 175
            },
        )
        val right = params.x + panelW
        val bottom = params.y + panelH
        return right <= (screenW * 0.46f) && bottom <= (screenH * 0.48f)
    }

    private fun readableState(state: OverlayState): String {
        state.lastError?.let { code ->
            return when (code) {
                "TASKS_NOT_CONFIGURED" -> "Belum ada template (pakai tombol 'Pakai')"
                "TASK_RUNNING" -> "Tunggu proses selesai dulu"
                "NO_PROFILE_SELECTED" -> "Belum ada profil di brankas"
                "ROOT_DENIED" -> "Izin root Magisk ditolak"
                "PERMISSION_DENIED" -> "Izin overlay belum aktif"
                "RUN_CANCELLED" -> "Proses dihentikan manual"
                "PROFILE_SWAP_FAILED" -> "Tukar gagal (akun lama dipulihkan)"
                "PROFILE_ROLLBACK_REQUIRED" -> "Tukar gagal — perlu cek pemulihan"
                "NETWORK_ERROR" -> "Error jaringan — skip akun"
                "NETWORK_RATE_LIMITED" -> "Limit server (3× error) — ganti IP/tunggu"
                "GAME_BOOT_TIMEOUT" -> "Game terlalu lama terbuka"
                "POPUP_STUCK_TIMEOUT" -> "Popup tidak dikenal — dilewati"
                "GIFTBOX_OPEN_TIMEOUT" -> "Gift Box gagal terbuka"
                else -> "Gagal: $code"
            }
        }
        if (!state.isRunning && state.state == AutomationState.CHECK_ROOT) {
            return "Siap — Pakai akun atau nyalakan Bot"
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
            AutomationState.LOGIN_DAILY -> "Menjalankan login harian…"
            AutomationState.OPEN_EVENT -> "Membuka event…"
            AutomationState.CLAIM_TASKS -> "Mengklaim hadiah/misi…"
            AutomationState.VERIFY_RESULTS -> "Memverifikasi hasil OCR…"
            AutomationState.SAVE_RUN -> "Menyimpan catatan…"
            AutomationState.MARK_PROFILE_COMPLETE -> "Menandai akun selesai…"
            AutomationState.NEXT_PROFILE -> "Jeda aman → lanjut akun berikutnya…"
            AutomationState.FINISHED -> "Selesai — akun siap dimainkan"
            AutomationState.FAILED -> "Berhenti dengan aman"
        }
    }

    /**
     * R6: every reaction has a counterpart in the badge and the notification,
     * so Brown is never the only thing that reports a result.
     */
    private fun reactMascotTo(phase: RunPhase) {
        if (phase == lastPhase) return
        lastPhase = phase
        val window = mascotWindow ?: return
        when (phase) {
            RunPhase.FINISHING -> window.playCheer()
            RunPhase.FAILED -> window.playSad()
            RunPhase.LAUNCHING -> window.sayLaunching()
            else -> Unit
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

    private fun phaseColor(phase: RunPhase): Int = when (phase) {
        RunPhase.IDLE -> UiKit.STATE_IDLE
        RunPhase.FINISHING -> UiKit.STATE_OK
        RunPhase.FAILED -> UiKit.STATE_FAIL
        RunPhase.SKIPPED -> UiKit.STATE_WARN
        else -> UiKit.STATE_RUNNING
    }

    /**
     * A control locked by a safety rule stays in place at 30% opacity and says
     * why when pressed. It is never hidden and never moves: the thumb already
     * knows where it is. See docs/design/03-komponen.md, ControlButton.
     */
    private fun setGated(button: Button, allowed: Boolean, hint: String) {
        val target = button
        target.alpha = if (allowed) 1f else GATED_ALPHA
        target.contentDescription = if (allowed) hint else getString(R.string.gate_task_running)
        target.tag = if (allowed) null else GATED_TAG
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
            val root = rootPanel ?: return@setOnTouchListener false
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
                        val panelW = root.width.takeIf { it > 0 } ?: dp(224)
                        val panelH = root.height.takeIf { it > 0 } ?: dp(60)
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
        val root = rootPanel ?: return
        val params = layoutParams ?: return
        val (screenW, screenH) = currentScreenSize()
        val panelW = root.width.takeIf { it > 0 } ?: dp(160)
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

    private fun headerIconButton(
        symbol: String,
        description: String,
        textColor: Int = UiKit.TEXT_SECONDARY,
        onClick: () -> Unit,
    ) = Button(this).apply {
        text = symbol
        contentDescription = description
        isAllCaps = false
        textSize = 12f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(textColor)
        background = UiKit.rippleDrawable(this@FloatingOverlayService, Color.TRANSPARENT, 8)
        stateListAnimator = null
        setPadding(0, 0, 0, 0)
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(32)).apply {
            marginStart = dp(1)
        }
        setOnClickListener { view ->
            haptics.click(view)
            onClick()
        }
        setOnLongClickListener { view ->
            haptics.hold(view)
            Toast.makeText(this@FloatingOverlayService, description, Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun row(parent: LinearLayout) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(4) }
    }.also { parent.addView(it) }

    private fun control(
        text: String,
        fillColor: Int,
        textColor: Int,
        bold: Boolean = false,
        hint: String,
        click: () -> Unit,
    ) = Button(this).apply {
        this.text = text
        contentDescription = hint
        isAllCaps = false
        textSize = 11.5f
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(textColor)
        background = UiKit.rippleDrawable(this@FloatingOverlayService, fillColor, 10)
        stateListAnimator = null
        setPadding(dp(4), dp(2), dp(4), dp(2))
        setOnClickListener { view ->
            haptics.click(view)
            if (view.tag == GATED_TAG) {
                Toast.makeText(
                    this@FloatingOverlayService,
                    getString(R.string.gate_task_running),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                click()
            }
        }
        setOnLongClickListener { view ->
            haptics.hold(view)
            val message = if (view.tag == GATED_TAG) {
                getString(R.string.gate_task_running)
            } else {
                hint
            }
            Toast.makeText(this@FloatingOverlayService, message, Toast.LENGTH_SHORT).show()
            true
        }
    }

    private fun squareNavParams() = LinearLayout.LayoutParams(dp(42), dp(40)).apply {
        setMargins(dp(2), dp(1), dp(2), dp(1))
    }

    private fun weightedParams() = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
        setMargins(dp(2), dp(1), dp(2), dp(1))
    }

    private fun buildNotification(content: String = "Kontrol otomatisasi FinalsLR"): Notification {
        return Notification.Builder(this, CHANNEL_ID)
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
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "FinalsLR controls", NotificationManager.IMPORTANCE_LOW),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        const val CHANNEL_ID = "finalslr_controls"
        const val NOTIFICATION_ID = 9401
        const val HOLD_VIBRATION_DELAY_MS = 320L
        const val SAFE_PARK_MARGIN_DP = 10
        const val GATED_ALPHA = 0.3f
        const val GATED_TAG = "gated"
        const val HUD_WIDTH_DP = 204
        const val PANEL_WIDTH_DP = 224
        const val PREFS = "finalslr_overlay"
        const val KEY_MASCOT_ENABLED = "mascot_enabled"
    }
}
