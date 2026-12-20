package com.example.glyphcharge.sensor

import kotlin.math.exp
import kotlin.math.sqrt

enum class FaceDownState {
    NOT_FACE_DOWN,
    SETTLING_AFTER_FLIP,
    ARMED_WAIT_MOTION,
}

sealed interface MotionAction {
    data object None : MotionAction
    data object CancelActive : MotionAction
    data object TriggerPeek : MotionAction
}

/**
 * Pure Kotlin face-down nudge detector.
 *
 * - A low-pass filter tracks gravity; its Z tells whether the phone lies face down, and the
 *   difference between each sample and gravity is the impulse of a nudge.
 * - The filter is time-based (fixed ~123 ms time constant), so it behaves the same whatever rate
 *   Android actually delivers (SENSOR_DELAY_UI asks for ~16 Hz, but it is only a hint).
 * - After a flip it stays in [FaceDownState.SETTLING_AFTER_FLIP] for at least [FLIP_SETTLE_MIN_MS]
 *   and until the phone is still: Nothing's own Flip to Glyph animation runs in that window
 *   (measured on a Phone (2a): it starts ~1.7 s after our detection and lasts ~2 s), and laying
 *   the phone down must not count as a nudge.
 */
class MotionTriggerStateMachine {
    var state: FaceDownState = FaceDownState.NOT_FACE_DOWN
        private set

    /** Impulse of the last nudge that went over the threshold, for the logs. */
    var lastPeakMs2: Float = 0f
        private set

    /** Largest impulse seen while armed, threshold or not; for tuning. Cleared by [takeArmedMaxImpulse]. */
    private var armedMaxImpulseMs2 = 0f

    fun takeArmedMaxImpulse(): Float = armedMaxImpulseMs2.also { armedMaxImpulseMs2 = 0f }

    private var hasGravity = false
    private var gravX = 0f
    private var gravY = 0f
    private var gravZ = 0f
    private var lastSampleMs = 0L

    private var flipDetectedMs = 0L
    private var quietSinceMs = 0L

    fun reset() {
        state = FaceDownState.NOT_FACE_DOWN
        hasGravity = false
        gravX = 0f
        gravY = 0f
        gravZ = 0f
        lastSampleMs = 0L
        flipDetectedMs = 0L
        quietSinceMs = 0L
        armedMaxImpulseMs2 = 0f
    }

    fun onSample(
        x: Float,
        y: Float,
        z: Float,
        nowMs: Long,
        nudgeThresholdMs2: Float,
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
            lastSampleMs = nowMs
            if (z < FACE_DOWN_ENTER_Z) {
                return enterFaceDown(nowMs, isShowing, isPending, lastExplicitShowMs)
            }
            state = FaceDownState.NOT_FACE_DOWN
            return MotionAction.None
        }

        // Impulse against the previous gravity, BEFORE updating it, so a nudge isn't attenuated.
        val lx = x - gravX
        val ly = y - gravY
        val lz = z - gravZ
        val linearSq = lx * lx + ly * ly + lz * lz

        val dtMs = (nowMs - lastSampleMs).coerceIn(MIN_DT_MS, MAX_DT_MS)
        lastSampleMs = nowMs
        val alpha = exp(-dtMs / GRAVITY_TAU_MS).toFloat()
        gravX = alpha * gravX + (1f - alpha) * x
        gravY = alpha * gravY + (1f - alpha) * y
        gravZ = alpha * gravZ + (1f - alpha) * z

        when (state) {
            FaceDownState.NOT_FACE_DOWN -> {
                if (gravZ < FACE_DOWN_ENTER_Z) {
                    return enterFaceDown(nowMs, isShowing, isPending, lastExplicitShowMs)
                }
            }

            FaceDownState.SETTLING_AFTER_FLIP -> {
                if (gravZ > FACE_DOWN_EXIT_Z) {
                    state = FaceDownState.NOT_FACE_DOWN
                    quietSinceMs = 0L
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
                    armedMaxImpulseMs2 = 0f
                }
            }

            FaceDownState.ARMED_WAIT_MOTION -> {
                if (gravZ > FACE_DOWN_EXIT_Z) {
                    state = FaceDownState.NOT_FACE_DOWN
                    quietSinceMs = 0L
                    return MotionAction.CancelActive
                }

                val impulse = sqrt(linearSq)
                if (impulse > armedMaxImpulseMs2) armedMaxImpulseMs2 = impulse

                if (isShowing || isPending) return MotionAction.None
                if (lastHideMs > 0L && nowMs - lastHideMs < COOLDOWN_AFTER_HIDE_MS) return MotionAction.None

                if (impulse > nudgeThresholdMs2) {
                    lastPeakMs2 = impulse
                    return MotionAction.TriggerPeek
                }
            }
        }
        return MotionAction.None
    }

    private fun enterFaceDown(
        nowMs: Long,
        isShowing: Boolean,
        isPending: Boolean,
        lastExplicitShowMs: Long,
    ): MotionAction {
        state = FaceDownState.SETTLING_AFTER_FLIP
        flipDetectedMs = nowMs
        quietSinceMs = 0L
        // Don't cut short something the user just asked for (plug-in, notification button…).
        val protectActive = isShowing || isPending ||
            (lastExplicitShowMs >= 0L && nowMs - lastExplicitShowMs < EXPLICIT_SHOW_GRACE_MS)
        // Otherwise clear the way for Nothing's Flip to Glyph animation.
        return if (protectActive) MotionAction.None else MotionAction.CancelActive
    }

    companion object {
        const val COOLDOWN_AFTER_HIDE_MS = 1_500L
        const val EXPLICIT_SHOW_GRACE_MS = 5_000L

        /** Gestures stay off this long after the flip, until Nothing's Flip to Glyph is over. */
        const val FLIP_SETTLE_MIN_MS = 4_000L
        private const val STILL_DURATION_MS = 450L

        // Same filter as the old fixed alpha 0.85 at 50 Hz: tau = -20 ms / ln(0.85) ≈ 123 ms.
        private const val GRAVITY_TAU_MS = 123.0
        private const val MIN_DT_MS = 1L
        private const val MAX_DT_MS = 200L

        private const val STILL_THRESHOLD_SQ = 0.55f * 0.55f
        private const val FACE_DOWN_ENTER_Z = -6.5f
        private const val FACE_DOWN_EXIT_Z = -4.2f
    }
}
