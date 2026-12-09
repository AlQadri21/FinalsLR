package com.finals.lr.ui.setup

import com.finals.lr.domain.model.DisplayProfiles

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.finals.lr.FinalsLRApplication
import com.finals.lr.automation.template.DEFAULT_MATCH_CONFIDENCE
import com.finals.lr.automation.template.PrivateTemplateRecorder
import com.finals.lr.automation.template.TemplateAction
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.domain.model.TaskType
import com.finals.lr.domain.runner.TaskDefinition
import com.finals.lr.platform.game.RootScreenCapture
import com.finals.lr.ui.common.UiKit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class CalibrationActivity : Activity() {
    private val screenScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var statusLabel: TextView
    private lateinit var previewImage: ImageView
    private lateinit var coordLabel: TextView
    private var capturedFrame: Bitmap? = null
    private var selectedRect: Rect = Rect(340, 1020, 740, 1220)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        refreshSummary()
    }

    override fun onDestroy() {
        capturedFrame?.let { if (!it.isRecycled) it.recycle() }
        capturedFrame = null
        screenScope.cancel()
        super.onDestroy()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this).apply {
            UiKit.applyCanvasBackground(this)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        UiKit.applySafeInsets(root)
        scroll.addView(root)
        setContentView(scroll)

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        topBar.addView(
            UiKit.compactButton(
                this,
                label = "← Kembali",
                bold = true,
                minHeightDp = 48,
            ) { finish() }.apply {
                setPadding(dp(16), dp(8), dp(16), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginEnd = dp(10) }
            },
        )
        topBar.addView(UiKit.pillBadge(this, "KALIBRASI ${DisplayProfiles.PORTRAIT_LABEL}"))
        root.addView(topBar)

        root.addView(UiKit.heading(this, "Template & Alur Tugas", 24f))
        statusLabel = UiKit.subtitle(this, "Memuat ringkasan…", 4)
        root.addView(statusLabel)

        val captureCard = UiKit.card(this, bottomMarginDp = 14).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(14)
                bottomMargin = dp(14)
            }
            addView(UiKit.cardHeader(this@CalibrationActivity, "TANGKAP & PILIH AREA TOMBOL"))
            addView(
                UiKit.primaryButton(this@CalibrationActivity, "Ambil screenshot (jeda 3 detik)") {
                    captureAfterDelay()
                }.apply {
                    (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
                },
            )

            previewImage = ImageView(this@CalibrationActivity).apply {
                contentDescription = "Pratinjau screenshot untuk memilih area template"
                background = UiKit.roundedDrawable(UiKit.SURFACE_2, 12, this@CalibrationActivity, UiKit.BORDER_SUBTLE)
                adjustViewBounds = true
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(260)).apply {
                    topMargin = dp(12)
                }
                setOnTouchListener { view, event ->
                    val frame = capturedFrame ?: return@setOnTouchListener false
                    if (view.width <= 0 || view.height <= 0) return@setOnTouchListener false
                    val fx = ((event.x / view.width) * frame.width).toInt().coerceIn(0, frame.width - 1)
                    val fy = ((event.y / view.height) * frame.height).toInt().coerceIn(0, frame.height - 1)
                    when (event.action) {
                        MotionEvent.ACTION_DOWN -> {
                            dragAnchorX = fx
                            dragAnchorY = fy
                            true
                        }
                        MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                            val left = minOf(dragAnchorX, fx)
                            val top = minOf(dragAnchorY, fy)
                            val right = maxOf(dragAnchorX, fx).coerceAtLeast(left + 12).coerceAtMost(frame.width)
                            val bottom = maxOf(dragAnchorY, fy).coerceAtLeast(top + 12).coerceAtMost(frame.height)
                            selectedRect = Rect(left, top, right, bottom)
                            renderPreview()
                            if (event.action == MotionEvent.ACTION_UP) view.performClick()
                            true
                        }
                        else -> false
                    }
                }
            }
            addView(previewImage)

            coordLabel = TextView(this@CalibrationActivity).apply {
                text = "Belum ada tangkapan — tekan Ambil screenshot lalu geser area tombol"
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(UiKit.TEXT_SECONDARY)
                background = UiKit.roundedDrawable(UiKit.SURFACE_2, 10, this@CalibrationActivity, UiKit.BORDER_SUBTLE)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) }
            }
            addView(coordLabel)

            addView(
                UiKit.buttonRow(
                    this@CalibrationActivity,
                    UiKit.compactButton(
                        this@CalibrationActivity,
                        label = "Simpan Template",
                        fillColor = UiKit.ACCENT_MUTED,
                        textColor = UiKit.ACCENT_PRIMARY,
                        strokeColor = UiKit.ACCENT_STROKE,
                    ) {
                        promptSaveTemplate()
                    },
                    UiKit.compactButton(this@CalibrationActivity, "Daftar Template", bold = false) {
                        showTemplatesDialog()
                    },
                    topMarginDp = 10,
                ),
            )
        }
        root.addView(captureCard)

        val taskCard = UiKit.card(this, bottomMarginDp = 4).apply {
            addView(UiKit.cardHeader(this@CalibrationActivity, "DEFINISI TUGAS OTOMASI"))
            addView(
                UiKit.buttonRow(
                    this@CalibrationActivity,
                    UiKit.compactButton(this@CalibrationActivity, "Tambah Tugas") {
                        promptAddTaskDefinition()
                    },
                    UiKit.compactButton(
                        this@CalibrationActivity,
                        label = "Lihat & Hapus",
                        fillColor = UiKit.DANGER_BG,
                        textColor = UiKit.DANGER_TEXT,
                        strokeColor = UiKit.DANGER_STROKE,
                        bold = false,
                    ) {
                        showTaskDefinitionsDialog()
                    },
                    topMarginDp = 2,
                ),
            )
        }
        root.addView(taskCard)
    }

    private fun captureAfterDelay() {
        val container = (application as? FinalsLRApplication)?.container ?: return
        toast("Pindah ke layar target, screenshot diambil dalam 3 detik…")
        screenScope.launch {
            delay(3_000L)
            val result = withContext(Dispatchers.IO) {
                runCatching { RootScreenCapture(this@CalibrationActivity, container.rootShell).capture() }
            }
            result.onSuccess { bitmap ->
                capturedFrame?.let { if (!it.isRecycled) it.recycle() }
                capturedFrame = bitmap
                selectedRect = Rect(
                    (bitmap.width * 0.30f).toInt(),
                    (bitmap.height * 0.40f).toInt(),
                    (bitmap.width * 0.70f).toInt(),
                    (bitmap.height * 0.55f).toInt(),
                )
                renderPreview()
                toast("Screenshot ${bitmap.width}×${bitmap.height} siap. Geser pada pratinjau untuk memilih tombol.")
            }.onFailure { error ->
                toast("Gagal menangkap layar: ${error.message ?: "periksa izin root Magisk"}")
            }
        }
    }

    private fun renderPreview() {
        val frame = capturedFrame ?: return
        val overlay = frame.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(overlay)
        val fillPaint = Paint().apply {
            color = Color.argb(40, Color.red(UiKit.ACCENT_PRIMARY), Color.green(UiKit.ACCENT_PRIMARY), Color.blue(UiKit.ACCENT_PRIMARY))
            style = Paint.Style.FILL
        }
        val strokePaint = Paint().apply {
            color = UiKit.ACCENT_PRIMARY
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRect(selectedRect, fillPaint)
        canvas.drawRect(selectedRect, strokePaint)
        previewImage.setImageBitmap(overlay)

        coordLabel.text = "Area: ${selectedRect.width()}×${selectedRect.height()} px " +
            "(${selectedRect.left}, ${selectedRect.top} → ${selectedRect.right}, ${selectedRect.bottom})"
        coordLabel.setTextColor(UiKit.ACCENT_PRIMARY)
    }

    private fun promptSaveTemplate() {
        val frame = capturedFrame
        if (frame == null || frame.isRecycled) {
            toast("Ambil screenshot terlebih dahulu")
            return
        }
        val container = (application as? FinalsLRApplication)?.container ?: return
        val (nameGroup, stateInput) = UiKit.labeledInput(
            this,
            label = "ID Template",
            hint = "Misal: daily-login-btn",
        )
        val rectLabel = TextView(this).apply {
            text = "Area terpilih: [${selectedRect.left}, ${selectedRect.top}, ${selectedRect.right}, ${selectedRect.bottom}]"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(UiKit.TEXT_SECONDARY)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(nameGroup)
            addView(rectLabel)
        }
        UiKit.dialogBuilder(this)
            .setTitle("Simpan template")
            .setView(box)
            .setNegativeButton("Batal", null)
            .setPositiveButton("Simpan") { _, _ ->
                val stateName = stateInput.text.toString().trim()
                if (stateName.isBlank()) {
                    toast("Nama template wajib diisi")
                    return@setPositiveButton
                }
                screenScope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        runCatching {
                            val profile = "${frame.width}x${frame.height}"
                            PrivateTemplateRecorder(container.templateRepository, displayProfile = profile)
                                .record(stateName, frame, selectedRect)
                        }
                    }
                    saved.onSuccess { tmpl ->
                        toast("Template tersimpan: ${tmpl.id} (${tmpl.displayProfile})")
                        refreshSummary()
                    }.onFailure { error ->
                        toast(error.message ?: "Gagal menyimpan template")
                    }
                }
            }
            .show()
    }

    private fun showTemplatesDialog() {
        val container = (application as? FinalsLRApplication)?.container ?: return
        screenScope.launch {
            val templates = withContext(Dispatchers.IO) {
                container.ensureBundledTemplatesInstalled()
                container.templateRepository.list(DisplayProfiles.LANDSCAPE_PROFILE) +
                    container.templateRepository.list(DisplayProfiles.PORTRAIT_PROFILE)
            }
            val message = if (templates.isEmpty()) {
                "Belum ada template tersimpan."
            } else {
                templates.joinToString("\n") { "• ${it.id} (${it.displayProfile})" }
            }
            UiKit.dialogBuilder(this@CalibrationActivity)
                .setTitle("Template tersimpan (${templates.size})")
                .setMessage(message)
                .setPositiveButton("Tutup", null)
                .show()
        }
    }

    private fun promptAddTaskDefinition() {
        val container = (application as? FinalsLRApplication)?.container ?: return
        screenScope.launch {
            val templates = withContext(Dispatchers.IO) {
                container.ensureBundledTemplatesInstalled()
                container.templateRepository.list(DisplayProfiles.LANDSCAPE_PROFILE) +
                    container.templateRepository.list(DisplayProfiles.PORTRAIT_PROFILE)
            }
            if (templates.isEmpty()) {
                toast("Simpan minimal satu template terlebih dahulu")
                return@launch
            }
            val typeSpinner = Spinner(this@CalibrationActivity).apply {
                adapter = ArrayAdapter(
                    this@CalibrationActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    TaskType.entries.map { it.name },
                )
                background = UiKit.roundedDrawable(UiKit.SURFACE_2, 10, this@CalibrationActivity, UiKit.BORDER_SUBTLE)
                minimumHeight = dp(48)
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
            val templateSpinner = Spinner(this@CalibrationActivity).apply {
                adapter = ArrayAdapter(
                    this@CalibrationActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    templates.map { it.id },
                )
                background = UiKit.roundedDrawable(UiKit.SURFACE_2, 10, this@CalibrationActivity, UiKit.BORDER_SUBTLE)
                minimumHeight = dp(48)
                setPadding(dp(8), dp(4), dp(8), dp(4))
            }
            val (confirmGroup, confirmInput) = UiKit.labeledInput(
                this@CalibrationActivity,
                label = "Teks Konfirmasi OCR",
                hint = "Misal: CLAIMED",
            )
            val (timeoutGroup, timeoutInput) = UiKit.labeledInput(
                this@CalibrationActivity,
                label = "Batas Waktu (ms)",
                hint = "Default 8000",
                initialValue = "8000",
                inputType = InputType.TYPE_CLASS_NUMBER,
            )

            val box = LinearLayout(this@CalibrationActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(4))
                addView(fieldLabel("Jenis Tugas"))
                addView(typeSpinner, spinnerParams())
                addView(fieldLabel("Template Target"))
                addView(templateSpinner, spinnerParams())
                addView(confirmGroup)
                addView(timeoutGroup)
            }
            UiKit.dialogBuilder(this@CalibrationActivity)
                .setTitle("Konfigurasi tugas")
                .setView(box)
                .setNegativeButton("Batal", null)
                .setPositiveButton("Simpan") { _, _ ->
                    val taskType = TaskType.valueOf(typeSpinner.selectedItem as String)
                    val templateId = templateSpinner.selectedItem as String
                    val confirmText = confirmInput.text.toString().trim()
                    val timeoutMs = timeoutInput.text.toString().toLongOrNull() ?: 8_000L
                    screenScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching {
                                val existing = container.taskDefinitionStore.load()
                                    .filterNot { it.taskType == taskType }
                                val updated = existing + TaskDefinition(
                                    taskType = taskType,
                                    actions = listOf(
                                        TemplateAction(
                                            id = "${taskType.name.lowercase()}-step-1",
                                            templateId = templateId,
                                            tapOffset = ScreenPoint(0, 0),
                                            minConfidence = DEFAULT_MATCH_CONFIDENCE,
                                            timeoutMs = timeoutMs,
                                            retryLimit = 3,
                                        ),
                                    ),
                                    expectedConfirmationText = confirmText,
                                )
                                container.taskDefinitionStore.save(updated)
                            }
                        }
                        saved.onSuccess {
                            toast("Definisi ${taskType.name} disimpan")
                            refreshSummary()
                        }.onFailure { error ->
                            toast(error.message ?: "Gagal menyimpan definisi tugas")
                        }
                    }
                }
                .show()
        }
    }

    private fun showTaskDefinitionsDialog() {
        val container = (application as? FinalsLRApplication)?.container ?: return
        screenScope.launch {
            val tasks = withContext(Dispatchers.IO) { container.configuredTaskDefinitions() }
            if (tasks.isEmpty()) {
                toast("Belum ada definisi tugas terkonfigurasi")
                return@launch
            }
            val summary = tasks.joinToString("\n\n") { task ->
                "${task.taskType.name}\nAksi: ${task.actions.joinToString { it.templateId }}\nKonfirmasi OCR: ${task.expectedConfirmationText}"
            }
            UiKit.dialogBuilder(this@CalibrationActivity)
                .setTitle("Definisi tugas (${tasks.size})")
                .setMessage(summary)
                .setNegativeButton("Hapus semua") { _, _ ->
                    screenScope.launch {
                        withContext(Dispatchers.IO) { container.taskDefinitionStore.save(emptyList()) }
                        toast("Semua definisi tugas dihapus")
                        refreshSummary()
                    }
                }
                .setPositiveButton("Tutup", null)
                .show()
        }
    }

    private fun refreshSummary() {
        val container = (application as? FinalsLRApplication)?.container ?: return
        screenScope.launch {
            val (templatesCount, tasksCount) = withContext(Dispatchers.IO) {
                container.ensureBundledTemplatesInstalled()
                val totalTemplates = container.templateRepository.list(DisplayProfiles.LANDSCAPE_PROFILE).size +
                    container.templateRepository.list(DisplayProfiles.PORTRAIT_PROFILE).size
                totalTemplates to container.configuredTaskDefinitions().size
            }
            statusLabel.text = "$templatesCount template (${DisplayProfiles.LANDSCAPE_LABEL} / ${DisplayProfiles.PORTRAIT_LABEL}) · $tasksCount definisi tugas aktif"
        }
    }

    private fun fieldLabel(text: String): View = TextView(this).apply {
        this.text = text
        textSize = 12f
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setTextColor(UiKit.TEXT_SECONDARY)
        setPadding(0, 0, 0, dp(6))
    }

    private fun spinnerParams() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ).apply { bottomMargin = dp(12) }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private var dragAnchorX = 0
    private var dragAnchorY = 0
}
