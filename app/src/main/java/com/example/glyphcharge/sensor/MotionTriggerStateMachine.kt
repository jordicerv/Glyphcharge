package com.example.glyphcharge.sensor

import com.example.glyphcharge.glyph.TriggerMode
import kotlin.math.sqrt

enum class FaceDownState {
    NOT_FACE_DOWN,
    SETTLING_AFTER_FLIP,
    ARMED_WAIT_MOTION,
}

sealed interface MotionAction {
    data object None : MotionAction
    data object CancelActive : MotionAction
    data object TriggerFlipPeek : MotionAction
    data object TriggerPeek : MotionAction
}

/**
 * Pure Kotlin face-down detector designed for ~50 Hz (SENSOR_DELAY_GAME):
 * - Low-pass filter isolates gravity Z (face-down orientation) from short tap/motion impulses.
 * - Flip-to-peek fires [flipPeekDelayMs] after the phone is detected face down: 0 shows it right
 *   away (before Nothing's own flip animation), a larger value waits until that animation is over,
 *   null never shows it.
 * - Supports crisp double-tap on the casing (two short spikes 120–650 ms apart) or single nudge.
 */
class MotionTriggerStateMachine {
    var state: FaceDownState = FaceDownState.NOT_FACE_DOWN
        private set

    var lastPeakMs2: Float = 0f
        private set

    /** Largest impulse seen while armed, threshold or not; for tuning. Cleared by [takeArmedMaxImpulse]. */
    private var armedMaxImpulseMs2 = 0f

    fun takeArmedMaxImpulse(): Float = armedMaxImpulseMs2.also { armedMaxImpulseMs2 = 0f }

    private var hasGravity = false
    private var gravX = 0f
    private var gravY = 0f
    private var gravZ = 0f

    private var flipDetectedMs = 0L
    private var quietSinceMs = 0L
    private var flipPeekPending = false

    private var firstTapMs = 0L
    private var lastSpikeMs = 0L
    private var prevAboveTap = false

    fun reset() {
        state = FaceDownState.NOT_FACE_DOWN
        hasGravity = false
        gravX = 0f
        gravY = 0f
        gravZ = 0f
        flipDetectedMs = 0L
        quietSinceMs = 0L
        flipPeekPending = false
        firstTapMs = 0L
        lastSpikeMs = 0L
        prevAboveTap = false
        armedMaxImpulseMs2 = 0f
    }

    fun onSample(
        x: Float,
        y: Float,
        z: Float,
        nowMs: Long,
        mode: TriggerMode,
        tapThresholdMs2: Float,
        nudgeThresholdMs2: Float,
        flipPeekDelayMs: Long?,
        isShowing: Boolean,
        isPending: Boolean,
        lastHideMs: Long,
        lastExplicitShowMs: Long,
    ): MotionAction {
        if (!hasGravity) {
            gravX = x
            gravY = y
            gravZ = z
            hasGravity = true
            if (z < FACE_DOWN_ENTER_Z) {
                return enterFaceDown(nowMs, flipPeekDelayMs, isShowing, isPending, lastExplicitShowMs)
            }
            state = FaceDownState.NOT_FACE_DOWN
            return MotionAction.None
        }

        // Compute linear impulse against previous gravity BEFORE updating gravity,
        // so sharp taps aren't attenuated by the filter.
        val lx = x - gravX
        val ly = y - gravY
        val lz = z - gravZ
        val linearSq = lx * lx + ly * ly + lz * lz

        // Track slow gravity vector (~120 ms time constant at 50 Hz).
        gravX = GRAVITY_ALPHA * gravX + (1f - GRAVITY_ALPHA) * x
        gravY = GRAVITY_ALPHA * gravY + (1f - GRAVITY_ALPHA) * y
        gravZ = GRAVITY_ALPHA * gravZ + (1f - GRAVITY_ALPHA) * z

        when (state) {
            FaceDownState.NOT_FACE_DOWN -> {
                if (gravZ < FACE_DOWN_ENTER_Z) {
                    return enterFaceDown(nowMs, flipPeekDelayMs, isShowing, isPending, lastExplicitShowMs)
                }
            }

            FaceDownState.SETTLING_AFTER_FLIP -> {
                if (gravZ > FACE_DOWN_EXIT_Z) {
                    state = FaceDownState.NOT_FACE_DOWN
                    quietSinceMs = 0L
                    flipPeekPending = false
                    clearTaps()
                    return MotionAction.None
                }

                if (linearSq < STILL_THRESHOLD_SQ) {
                    if (quietSinceMs == 0L) quietSinceMs = nowMs
                } else {
                    quietSinceMs = 0L
                }

                val flipElapsed = nowMs - flipDetectedMs
                val quietElapsed = if (quietSinceMs > 0L) nowMs - quietSinceMs else 0L
                if (flipElapsed >= FLIP_SETTLE_MIN_MS && quietElapsed >= STILL_DURATION_MS) {
                    state = FaceDownState.ARMED_WAIT_MOTION
                    clearTaps()
                    armedMaxImpulseMs2 = 0f
                }
            }

            FaceDownState.ARMED_WAIT_MOTION -> {
                if (gravZ > FACE_DOWN_EXIT_Z) {
                    state = FaceDownState.NOT_FACE_DOWN
                    quietSinceMs = 0L
                    flipPeekPending = false
                    clearTaps()
                    return MotionAction.CancelActive
                }

                // Delayed flip-to-peek, once Nothing's own flip animation is over.
                if (flipPeekPending && flipPeekDelayMs != null && nowMs - flipDetectedMs >= flipPeekDelayMs) {
                    flipPeekPending = false
                    if (!isShowing && !isPending) return MotionAction.TriggerFlipPeek
                }

                val impulse = sqrt(linearSq)
                if (impulse > armedMaxImpulseMs2) armedMaxImpulseMs2 = impulse

                // Clear stale first tap after the double-tap window expires.
                if (firstTapMs > 0L && nowMs - firstTapMs > DOUBLE_TAP_MAX_GAP_MS) {
                    firstTapMs = 0L
                }

                if (isShowing || isPending) {
                    prevAboveTap = false
                    return MotionAction.None
                }
                if (lastHideMs > 0L && nowMs - lastHideMs < COOLDOWN_AFTER_HIDE_MS) {
                    prevAboveTap = false
                    return MotionAction.None
                }

                return when (mode) {
                    TriggerMode.DOUBLE_TAP -> handleDoubleTap(linearSq, nowMs, tapThresholdMs2)
                    TriggerMode.NUDGE -> handleNudge(linearSq, nudgeThresholdMs2)
                }
            }
        }
        return MotionAction.None
    }

    private fun enterFaceDown(
        nowMs: Long,
        flipPeekDelayMs: Long?,
        isShowing: Boolean,
        isPending: Boolean,
        lastExplicitShowMs: Long,
    ): MotionAction {
        state = FaceDownState.SETTLING_AFTER_FLIP
        flipDetectedMs = nowMs
        quietSinceMs = 0L
        clearTaps()
        // Don't cut short something the user just asked for (plug-in, notification button…).
        val protectActive = isShowing || isPending ||
            (lastExplicitShowMs >= 0L && nowMs - lastExplicitShowMs < EXPLICIT_SHOW_GRACE_MS)
        if (protectActive) {
            flipPeekPending = false
            return MotionAction.None
        }
        if (flipPeekDelayMs == 0L) {
            flipPeekPending = false
            return MotionAction.TriggerFlipPeek
        }
        flipPeekPending = flipPeekDelayMs != null
        return MotionAction.CancelActive
    }

    private fun handleDoubleTap(
        linearSq: Float,
        nowMs: Long,
        tapThresholdMs2: Float,
    ): MotionAction {
        val thresholdSq = tapThresholdMs2 * tapThresholdMs2
        val above = linearSq >= thresholdSq
        val risingEdge = above && !prevAboveTap
        prevAboveTap = above

        if (above) {
            lastPeakMs2 = sqrt(linearSq)
        }
        if (!risingEdge) return MotionAction.None

        // Ignore bounce right after the previous spike.
        if (lastSpikeMs > 0L && nowMs - lastSpikeMs < TAP_DEBOUNCE_MS) {
            return MotionAction.None
        }
        lastSpikeMs = nowMs

        if (firstTapMs == 0L) {
            firstTapMs = nowMs
            return MotionAction.None
        }

        val gap = nowMs - firstTapMs
        return if (gap in DOUBLE_TAP_MIN_GAP_MS..DOUBLE_TAP_MAX_GAP_MS) {
            clearTaps()
            MotionAction.TriggerPeek
        } else {
            // Too late for the previous tap; start a new pair from this tap.
            firstTapMs = nowMs
            MotionAction.None
        }
    }

    private fun handleNudge(linearSq: Float, nudgeThresholdMs2: Float): MotionAction {
        val thresholdSq = nudgeThresholdMs2 * nudgeThresholdMs2
        if (linearSq > thresholdSq) {
            lastPeakMs2 = sqrt(linearSq)
            return MotionAction.TriggerPeek
        }
        return MotionAction.None
    }

    private fun clearTaps() {
        firstTapMs = 0L
        lastSpikeMs = 0L
        prevAboveTap = false
    }

    companion object {
        const val COOLDOWN_AFTER_HIDE_MS = 1_500L
        const val EXPLICIT_SHOW_GRACE_MS = 5_000L

        const val DOUBLE_TAP_MIN_GAP_MS = 110L
        const val DOUBLE_TAP_MAX_GAP_MS = 650L
        private const val TAP_DEBOUNCE_MS = 95L

        private const val GRAVITY_ALPHA = 0.85f
        private const val STILL_THRESHOLD_SQ = 0.55f * 0.55f
        private const val FLIP_SETTLE_MIN_MS = 700L
        private const val STILL_DURATION_MS = 450L
        private const val FACE_DOWN_ENTER_Z = -6.5f
        private const val FACE_DOWN_EXIT_Z = -4.2f
    }
}
