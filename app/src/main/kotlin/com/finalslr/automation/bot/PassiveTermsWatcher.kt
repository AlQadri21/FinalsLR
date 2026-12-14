package com.finals.lr.automation.bot

import android.graphics.Bitmap
import com.finals.lr.automation.ocr.OcrEngine
import com.finals.lr.domain.model.ScreenPoint
import com.finals.lr.platform.game.InputController
import com.finals.lr.platform.game.ScreenCapture
import com.finals.lr.ui.overlay.OverlayVisibilityGate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

class PassiveTermsWatcher(
    private val isTermsWindowFocused: suspend () -> Boolean,
    private val frameSource: ScreenCapture,
    private val inputController: InputController,
    private val ocr: OcrEngine,
    private val isBotOrTaskBusy: () -> Boolean,
    private val configProvider: () -> AutoBotConfig,
    private val termsDetector: (Bitmap) -> TermsOfUseLayout? = ::detectTermsOfUse,
    private val withOverlayHidden: suspend (suspend () -> Unit) -> Unit = { block ->
        OverlayVisibilityGate.withOverlayHidden(forceHide = true) { block() }
    },
    private val pollIntervalMs: Long = 750L,
    private val initialRenderDelayMs: Long = 500L,
    private val retryWaitMs: Long = 350L,
    private val cooldownAfterAttemptMs: Long = 6_000L,
    private val maxSessionWaitPolls: Int = 25,
    private val clockMillis: () -> Long = { System.currentTimeMillis() },
) {
    suspend fun runLoop() {
        var cooldownUntilMs = 0L
        while (currentCoroutineContext().isActive) {
            try {
                val activeConfig = configProvider()
                val now = clockMillis()
                if (isBotOrTaskBusy() || !activeConfig.autoAcceptTerms || now < cooldownUntilMs) {
                    delay(pollIntervalMs)
                    continue
                }
                val focused = runCatching { isTermsWindowFocused() }.getOrDefault(false)
                if (!focused) {
                    delay(pollIntervalMs)
                    continue
                }
                if (initialRenderDelayMs > 0L) {
                    delay(initialRenderDelayMs)
                }
                if (isBotOrTaskBusy() || !configProvider().autoAcceptTerms) {
                    delay(pollIntervalMs)
                    continue
                }
                val handled = acceptCurrentTermsSession()
                if (!handled && !isBotOrTaskBusy() && configProvider().autoAcceptTerms) {
                    cooldownUntilMs = clockMillis() + cooldownAfterAttemptMs
                }
                delay(pollIntervalMs)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                delay(pollIntervalMs)
            }
        }
    }

    internal suspend fun acceptCurrentTermsSession(): Boolean {
        if (!runCatching { isTermsWindowFocused() }.getOrDefault(false)) {
            return true
        }
        if (isBotOrTaskBusy() || !configProvider().autoAcceptTerms) {
            return false
        }

        var completed = false
        var agreeTaps = 0
        var unverifiableCheckbox = false

        BotLog.log("TERMS", "terms-overlay-sembunyi overlay-disembunyikan-selama-terms")
        try {
            withOverlayHidden {
            var totalActions = 0
            var scrollAttempts = 0
            var emptyPolls = 0
            // Disiplin yang sama dengan bot utama (perbaikan log HP
            // 2026-12-12): satu tap per checkbox, verifikasi tercentang
            // dari frame segar sebelum tap berikut, tap ulang hanya
            // sesudah dua pengamatan segar belum tercentang, maks 2 tap,
            // Agree hanya sesudah semua terverifikasi. Tanpa ini, tap
            // kedua mematikan centang karena checkbox adalah toggle.
            val checkboxTapCounts = mutableMapOf<String, Int>()
            val verifiedChecked = mutableSetOf<String>()
            var pendingKey: String? = null
            var pendingCenter: ScreenPoint? = null
            var pendingUncheckedObservations = 0
            val unverifiedKeys = mutableSetOf<String>()

            while (
                currentCoroutineContext().isActive &&
                !isBotOrTaskBusy() &&
                configProvider().autoAcceptTerms &&
                totalActions < MAX_PASSIVE_TERMS_ACTIONS &&
                emptyPolls < maxSessionWaitPolls
            ) {
                if (!runCatching { isTermsWindowFocused() }.getOrDefault(false)) {
                    completed = true
                    break
                }

                val activeConfig = configProvider()
                val frame = runCatching { frameSource.capture() }.getOrNull()
                if (frame == null) {
                    emptyPolls++
                    delay(retryWaitMs)
                    continue
                }

                var delayAfterStepMs = retryWaitMs
                var hitMaxAgreeRetries = false
                unverifiableCheckbox = false
                try {
                    val layout = termsDetector(frame)
                    val verified = layout != null && isTermsOfUseVerifiedByOcr(frame, layout, ocr)
                    if (!verified || layout == null) {
                        emptyPolls++
                    } else {
                        emptyPolls = 0
                        val settleMs = activeConfig.termsCheckboxDelayMs
                            .coerceIn(TERMS_MIN_SETTLE_MS, TERMS_MAX_SETTLE_MS)
                        // 1. Verifikasi checkbox yang baru ditekan.
                        val pending = pendingKey
                        if (pending != null) {
                            val found = layout.checkboxes.firstOrNull { termsCheckboxKey(it) == pending }
                            if (found == null) {
                                val lostCenter = pendingCenter
                                unverifiedKeys += pending
                                pendingKey = null
                                pendingCenter = null
                                BotLog.log(
                                    "TERMS",
                                    "terms-tidak-terverifikasi titik=(${lostCenter?.x},${lostCenter?.y})",
                                )
                            } else if (found.isChecked) {
                                verifiedChecked += pending
                                pendingKey = null
                                pendingCenter = null
                                pendingUncheckedObservations = 0
                                BotLog.log(
                                    "TERMS",
                                    "terms-terverifikasi-tercentang titik=(${found.center.x},${found.center.y})",
                                )
                            } else {
                                pendingUncheckedObservations++
                                if (pendingUncheckedObservations < TERMS_UNCHECKED_OBSERVATIONS_TO_RETRY) {
                                    delayAfterStepMs = settleMs
                                } else {
                                    pendingUncheckedObservations = 0
                                    val taps = checkboxTapCounts[pending] ?: 0
                                    if (taps >= MAX_CHECKBOX_RETRIES) {
                                        BotLog.log(
                                            "TERMS",
                                            "terms-gagal TERMS_CHECKBOX_NOT_VERIFIED titik=(${found.center.x},${found.center.y}) tap=$taps",
                                        )
                                        unverifiableCheckbox = true
                                    } else {
                                        tapPoint(found.center, frame)
                                        checkboxTapCounts[pending] = taps + 1
                                        totalActions++
                                        delayAfterStepMs = settleMs
                                        BotLog.log(
                                            "TERMS",
                                            "terms-centang-ulang titik=(${found.center.x},${found.center.y}) tap=${taps + 1}",
                                        )
                                    }
                                }
                            }
                        }
                        if (!unverifiableCheckbox && pendingKey == null) {
                            // 2. Checkbox berikut yang belum terverifikasi.
                            val stuck = layout.checkboxes.firstOrNull { cb ->
                                !cb.isChecked &&
                                    (checkboxTapCounts[termsCheckboxKey(cb)] ?: 0) >= MAX_CHECKBOX_RETRIES
                            }
                            if (stuck != null) {
                                BotLog.log(
                                    "TERMS",
                                    "terms-gagal TERMS_CHECKBOX_NOT_VERIFIED titik=(${stuck.center.x},${stuck.center.y})",
                                )
                                unverifiableCheckbox = true
                            } else {
                                val targetCheckbox = layout.checkboxes.firstOrNull { cb ->
                                    !cb.isChecked && termsCheckboxKey(cb) !in verifiedChecked
                                }
                                if (targetCheckbox != null) {
                                    val key = termsCheckboxKey(targetCheckbox)
                                    tapPoint(targetCheckbox.center, frame)
                                    checkboxTapCounts[key] = (checkboxTapCounts[key] ?: 0) + 1
                                    pendingKey = key
                                    pendingCenter = targetCheckbox.center
                                    pendingUncheckedObservations = 0
                                    totalActions++
                                    delayAfterStepMs = settleMs
                                    BotLog.log(
                                        "TERMS",
                                        "terms-centang titik=(${targetCheckbox.center.x},${targetCheckbox.center.y}) tap=${checkboxTapCounts[key]}",
                                    )
                                } else if (unverifiedKeys.isNotEmpty()) {
                                    BotLog.log(
                                        "TERMS",
                                        "terms-gagal TERMS_CHECKBOX_NOT_VERIFIED belum-terverifikasi=${unverifiedKeys.size}",
                                    )
                                    unverifiableCheckbox = true
                                } else if (layout.agreeCenter != null && agreeTaps < MAX_AGREE_RETRIES) {
                                    tapPoint(layout.agreeCenter, frame)
                                    agreeTaps++
                                    totalActions++
                                    delayAfterStepMs = maxOf(activeConfig.postTapDelayMs, MIN_POST_AGREE_DELAY_MS)
                                    BotLog.log(
                                        "TERMS",
                                        "terms-agree titik=(${layout.agreeCenter.x},${layout.agreeCenter.y}) tap=$agreeTaps",
                                    )
                                    if (agreeTaps >= MAX_AGREE_RETRIES) {
                                        hitMaxAgreeRetries = true
                                    }
                                } else if (layout.agreeCenter == null && scrollAttempts < MAX_TERMS_SCROLLS) {
                                    val width = frame.width.takeIf { it > 0 } ?: PORTRAIT_WIDTH
                                    val height = frame.height.takeIf { it > 0 } ?: PORTRAIT_HEIGHT
                                    inputController.swipe(
                                        from = ScreenPoint(width / 2, (height * 0.75f).toInt()),
                                        to = ScreenPoint(width / 2, (height * 0.35f).toInt()),
                                        durationMs = 300L,
                                        displayWidth = width,
                                        displayHeight = height,
                                    )
                                    scrollAttempts++
                                    totalActions++
                                    delayAfterStepMs = activeConfig.postTapDelayMs
                                } else {
                                    emptyPolls++
                                }
                            }
                        }
                    }
                } finally {
                    if (!frame.isRecycled) {
                        frame.recycle()
                    }
                }

                if (unverifiableCheckbox) {
                    break
                }
                delay(delayAfterStepMs)
                if (hitMaxAgreeRetries) {
                    break
                }
            }
            }
        } finally {
            BotLog.log("TERMS", "terms-overlay-muncul overlay-ditampilkan-lagi")
        }
        if (unverifiableCheckbox) {
            return false
        }

        if (!completed && agreeTaps > 0) {
            if (!runCatching { isTermsWindowFocused() }.getOrDefault(true)) {
                completed = true
            }
        }
        return completed
    }

    private suspend fun tapPoint(point: ScreenPoint, frame: Bitmap) {
        val width = frame.width.takeIf { it > 0 } ?: PORTRAIT_WIDTH
        val height = frame.height.takeIf { it > 0 } ?: PORTRAIT_HEIGHT
        inputController.tap(point, width, height)
    }

    private companion object {
        const val PORTRAIT_WIDTH = LineRangersAutoBot.PORTRAIT_WIDTH
        const val PORTRAIT_HEIGHT = LineRangersAutoBot.PORTRAIT_HEIGHT
        const val MAX_PASSIVE_TERMS_ACTIONS = 16
        const val MAX_CHECKBOX_RETRIES = 2
        const val MAX_AGREE_RETRIES = 2
        const val MAX_TERMS_SCROLLS = 2
        const val MIN_POST_AGREE_DELAY_MS = 600L
        const val TERMS_MIN_SETTLE_MS = 600L
        const val TERMS_MAX_SETTLE_MS = 2_000L
        const val TERMS_UNCHECKED_OBSERVATIONS_TO_RETRY = 2
    }
}
