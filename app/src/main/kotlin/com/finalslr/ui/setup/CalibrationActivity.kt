package com.finals.lr.ui.setup

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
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
    private var capturedFrame: Bitmap? = null
    private var selectedRect: Rect = Rect(340, 820, 740, 1020)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = UiKit.BG_CANVAS
        window.navigationBarColor = UiKit.BG_CANVAS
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
            setBackgroundColor(UiKit.BG_CANVAS)
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        UiKit.applySafeInsets(root)
        scroll.addView(root)
        setContentView(scroll)

        root.addView(UiKit.secondaryButton(this, "Kembali ke Setup") { finish() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        })
        root.addView(UiKit.pillBadge(this, "KALIBRASI 1080×1920"))
        root.addView(UiKit.heading(this, "Template & Alur Tugas", 24f).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) }
        })
        statusLabel = UiKit.subtitle(this, "Memuat ringkasan…", 4)
        root.addView(statusLabel)

        val captureCard = UiKit.card(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(14)
                bottomMargin = dp(14)
            }
            addView(UiKit.cardTitle(this@CalibrationActivity, "TANGKAP & PILIH AREA TOMBOL"))
            addView(UiKit.primaryButton(this@CalibrationActivity, "Ambil screenshot (jeda 3 detik)") {
                captureAfterDelay()
            })

            previewImage = ImageView(this@CalibrationActivity).apply {
                contentDescription = "Pratinjau screenshot untuk memilih area template"
                background = UiKit.roundedDrawable(UiKit.BG_SURFACE_ELEVATED, 12, this@CalibrationActivity, UiKit.BORDER_SUBTLE)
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
            addView(UiKit.secondaryButton(this@CalibrationActivity, "Simpan area terpilih sebagai template") {
                promptSaveTemplate()
            })
            addView(UiKit.secondaryButton(this@CalibrationActivity, "Daftar template tersimpan") {
                showTemplatesDialog()
            })
        }
        root.addView(captureCard)

        val taskCard = UiKit.card(this, bottomMarginDp = 4).apply {
            addView(UiKit.cardTitle(this@CalibrationActivity, "DEFINISI TUGAS OTOMASI"))
            addView(UiKit.secondaryButton(this@CalibrationActivity, "Tambah / perbarui definisi tugas") {
                promptAddTaskDefinition()
            })
            addView(UiKit.secondaryButton(this@CalibrationActivity, "Lihat & hapus definisi tugas") {
                showTaskDefinitionsDialog()
            })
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
                toast("Screenshot ${bitmap.width}x${bitmap.height} siap. Geser pada pratinjau untuk memilih tombol.")
            }.onFailure { error ->
                toast("Gagal menangkap layar: ${error.message ?: "periksa izin root Magisk"}")
            }
        }
    }

    private fun renderPreview() {
        val frame = capturedFrame ?: return
        val overlay = frame.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(overlay)
        val paint = Paint().apply {
            color = Color.rgb(67, 217, 195)
            style = Paint.Style.STROKE
            strokeWidth = 6f
        }
        canvas.drawRect(selectedRect, paint)
        previewImage.setImageBitmap(overlay)
    }

    private fun promptSaveTemplate() {
        val frame = capturedFrame
        if (frame == null || frame.isRecycled) {
            toast("Ambil screenshot terlebih dahulu")
            return
        }
        val container = (application as? FinalsLRApplication)?.container ?: return
        val stateInput = EditText(this).apply {
            hint = "Nama template (misal: daily-login-btn)"
        }
        val rectLabel = TextView(this).apply {
            text = "Area: [${selectedRect.left}, ${selectedRect.top}, ${selectedRect.right}, ${selectedRect.bottom}]"
            setPadding(0, dp(8), 0, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(stateInput)
            addView(rectLabel)
        }
        AlertDialog.Builder(this)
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
                container.templateRepository.list("1920x1080") +
                    container.templateRepository.list("1080x1920")
            }
            val message = if (templates.isEmpty()) {
                "Belum ada template tersimpan."
            } else {
                templates.joinToString("\n") { "• ${it.id} (${it.displayProfile})" }
            }
            AlertDialog.Builder(this@CalibrationActivity)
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
                container.templateRepository.list("1920x1080") +
                    container.templateRepository.list("1080x1920")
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
            }
            val templateSpinner = Spinner(this@CalibrationActivity).apply {
                adapter = ArrayAdapter(
                    this@CalibrationActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    templates.map { it.id },
                )
            }
            val confirmInput = EditText(this@CalibrationActivity).apply {
                hint = "Teks konfirmasi OCR (misal: CLAIMED)"
            }
            val timeoutInput = EditText(this@CalibrationActivity).apply {
                hint = "Timeout ms (default 8000)"
                setText("8000")
            }
            val box = LinearLayout(this@CalibrationActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(4))
                addView(typeSpinner)
                addView(templateSpinner)
                addView(confirmInput)
                addView(timeoutInput)
            }
            AlertDialog.Builder(this@CalibrationActivity)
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
            AlertDialog.Builder(this@CalibrationActivity)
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
                val totalTemplates = container.templateRepository.list("1920x1080").size +
                    container.templateRepository.list("1080x1920").size
                totalTemplates to container.configuredTaskDefinitions().size
            }
            statusLabel.text = "$templatesCount template (1920×1080 / 1080×1920) · $tasksCount definisi tugas aktif"
        }
    }

    private fun actionButton(text: String, emphasized: Boolean = false, action: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(if (emphasized) Color.rgb(17, 28, 36) else Color.rgb(241, 245, 242))
            setBackgroundColor(if (emphasized) Color.rgb(67, 217, 195) else Color.rgb(28, 43, 53))
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)).apply {
                topMargin = dp(8)
            }
        }

    private fun label(text: String, size: Float, color: Int, top: Int = 0): TextView =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(color)
            if (top > 0) {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(top) }
            }
        }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private var dragAnchorX = 0
    private var dragAnchorY = 0
}
