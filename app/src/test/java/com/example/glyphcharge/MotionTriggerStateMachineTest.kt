package com.example.glyphcharge

import com.example.glyphcharge.sensor.FaceDownState
import com.example.glyphcharge.sensor.MotionAction
import com.example.glyphcharge.sensor.MotionTriggerStateMachine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionTriggerStateMachineTest {

    /** ~16 Hz, what SENSOR_DELAY_UI delivers. */
    private val stepMs = 60L
    private val threshold = 1.15f

    private fun sample(
        sm: MotionTriggerStateMachine,
        t: Long,
        x: Float = 0f,
        z: Float = -9.8f,
        isShowing: Boolean = false,
        lastHideMs: Long = 0L,
        lastExplicitShowMs: Long = -1L,
    ) = sm.onSample(x, 0f, z, t, threshold, isShowing, false, lastHideMs, lastExplicitShowMs)

    /** Lays the phone face down and lets it rest until armed; returns the current time. */
    private fun armFaceDown(sm: MotionTriggerStateMachine): Long {
        var t = 1_000L
        sample(sm, t, z = 9.8f) // face up first
        while (sm.state != FaceDownState.ARMED_WAIT_MOTION && t < 20_000L) {
            t += stepMs
            sample(sm, t)
        }
        return t
    }

    @Test
    fun protectsActiveDialOnInitialFaceDownSample() {
        val sm = MotionTriggerStateMachine()
        val action = sm.onSample(0f, 0f, -9.6f, 3_000L, threshold, true, false, 0L, 1_000L)
        assertEquals(MotionAction.None, action)
        assertEquals(FaceDownState.SETTLING_AFTER_FLIP, sm.state)
    }

    @Test
    fun flipClearsTheWayForTheSystemAnimation() {
        val sm = MotionTriggerStateMachine()
        sample(sm, 0L, z = 9.8f)
        var t = 0L
        var action: MotionAction = MotionAction.None
        while (action == MotionAction.None && t < 1_000L) {
            t += stepMs
            action = sample(sm, t)
        }
        assertEquals(MotionAction.CancelActive, action)
        assertEquals(FaceDownState.SETTLING_AFTER_FLIP, sm.state)
    }

    @Test
    fun nudgeIsIgnoredDuringTheFourSecondsAfterTheFlip() {
        val sm = MotionTriggerStateMachine()
        sample(sm, 0L, z = 9.8f)
        var t = 0L
        var flipAt = -1L
        var armedAt = -1L
        while (t < 6_000L) {
            t += stepMs
            val wasSettling = sm.state == FaceDownState.SETTLING_AFTER_FLIP
            // Nudges every ~half second, also in the middle of Nothing's Flip to Glyph animation.
            val nudge = t % 480L == 0L && t < 3_500L
            val a = sample(sm, t, x = if (nudge) 2.5f else 0f)
            if (flipAt < 0 && sm.state == FaceDownState.SETTLING_AFTER_FLIP) flipAt = t
            if (wasSettling && sm.state == FaceDownState.ARMED_WAIT_MOTION) armedAt = t
            assertTrue("no peek while settling (t=$t)", a != MotionAction.TriggerPeek || armedAt >= 0)
        }
        assertTrue("armed at $armedAt, flip at $flipAt", armedAt - flipAt >= MotionTriggerStateMachine.FLIP_SETTLE_MIN_MS)
    }

    @Test
    fun nudgeTriggersPeekOnceArmedAndRespectsCooldown() {
        val sm = MotionTriggerStateMachine()
        val t = armFaceDown(sm)
        assertEquals(FaceDownState.ARMED_WAIT_MOTION, sm.state)

        assertEquals(MotionAction.None, sample(sm, t + stepMs, x = 2.5f, lastHideMs = t))
        assertEquals(MotionAction.None, sample(sm, t + 2 * stepMs))
        assertEquals(MotionAction.TriggerPeek, sample(sm, t + 2_000L, x = 2.5f, lastHideMs = t))
    }

    @Test
    fun smallMovementBelowThresholdDoesNothing() {
        val sm = MotionTriggerStateMachine()
        var t = armFaceDown(sm)
        repeat(30) {
            t += stepMs
            assertEquals(MotionAction.None, sample(sm, t, x = if (it % 2 == 0) 0.6f else 0f))
        }
    }

    @Test
    fun slowTiltIsNotANudgeAtSixteenHertz() {
        // Tilting 3 m/s² over 600 ms is gravity moving, not a nudge. With the old fixed alpha
        // (0.85 per sample) the filter would lag ~3x more at 16 Hz and report ~2 m/s² here.
        val sm = MotionTriggerStateMachine()
        var t = armFaceDown(sm)
        val start = t
        var maxImpulse = 0f
        while (t < start + 600L) {
            t += stepMs
            assertEquals(MotionAction.None, sample(sm, t, x = 3f * (t - start) / 600f))
            maxImpulse = maxOf(maxImpulse, sm.takeArmedMaxImpulse())
        }
        assertTrue("slow tilt reported $maxImpulse m/s²", maxImpulse < threshold)
    }

    @Test
    fun liftingPhoneCancelsActiveDisplay() {
        val sm = MotionTriggerStateMachine()
        var t = armFaceDown(sm)
        var lastAction: MotionAction = MotionAction.None
        repeat(20) {
            t += stepMs
            val a = sample(sm, t, z = 9.8f, isShowing = true)
            if (a != MotionAction.None) lastAction = a
        }
        assertEquals(MotionAction.CancelActive, lastAction)
        assertEquals(FaceDownState.NOT_FACE_DOWN, sm.state)
    }
}
