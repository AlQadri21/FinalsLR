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

        withOverlayHidden {
            var totalActions = 0
            var scrollAttempts = 0
            var emptyPolls = 0
            val checkboxTapCounts = mutableMapOf<Int, Int>()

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
                try {
                    val layout = termsDetector(frame)
                    val verified = layout != null && isTermsOfUseVerifiedByOcr(frame, layout, ocr)
                    if (!verified || layout == null) {
                        emptyPolls++
                    } else {
                        emptyPolls = 0
                        val targetCheckbox = layout.checkboxes.firstOrNull { cb ->
                            val bucket = cb.center.y / 64
                            !cb.isChecked && (checkboxTapCounts[bucket] ?: 0) < MAX_CHECKBOX_RETRIES
                        }
                        if (targetCheckbox != null) {
                            tapPoint(targetCheckbox.center, frame)
                            val bucket = targetCheckbox.center.y / 64
                            checkboxTapCounts[bucket] = (checkboxTapCounts[bucket] ?: 0) + 1
                            totalActions++
                            delayAfterStepMs = activeConfig.termsCheckboxDelayMs
                        } else if (layout.agreeCenter != null && agreeTaps < MAX_AGREE_RETRIES) {
                            tapPoint(layout.agreeCenter, frame)
                            agreeTaps++
                            totalActions++
                            delayAfterStepMs = maxOf(activeConfig.postTapDelayMs, MIN_POST_AGREE_DELAY_MS)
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
                            checkboxTapCounts.clear()
                            scrollAttempts++
                            totalActions++
                            delayAfterStepMs = activeConfig.postTapDelayMs
                        } else {
                            emptyPolls++
                        }
                    }
                } finally {
                    if (!frame.isRecycled) {
                        frame.recycle()
                    }
                }

                delay(delayAfterStepMs)
                if (hitMaxAgreeRetries) {
                    break
                }
            }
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
    }
}
