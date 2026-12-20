package com.example.glyphcharge

import com.example.glyphcharge.glyph.TriggerMode
import com.example.glyphcharge.sensor.FaceDownState
import com.example.glyphcharge.sensor.MotionAction
import com.example.glyphcharge.sensor.MotionTriggerStateMachine
import org.junit.Assert.assertEquals
import org.junit.Test

class MotionTriggerStateMachineTest {

    private fun armFaceDown(sm: MotionTriggerStateMachine, flipToPeek: Boolean = false): Long {
        var t = 1_000L
        sm.onSample(
            0f, 0f, -9.8f, t,
            mode = TriggerMode.DOUBLE_TAP,
            tapThresholdMs2 = 1.35f,
            nudgeThresholdMs2 = 1.15f,
            flipPeekDelayMs = if (flipToPeek) 1_000L else null,
            isShowing = false,
            isPending = false,
            lastHideMs = 0L,
            lastExplicitShowMs = -1L,
        )
        repeat(45) {
            t += 20L
            sm.onSample(
                0f, 0f, -9.8f, t,
                mode = TriggerMode.DOUBLE_TAP,
                tapThresholdMs2 = 1.35f,
                nudgeThresholdMs2 = 1.15f,
                flipPeekDelayMs = if (flipToPeek) 1_000L else null,
                isShowing = false,
                isPending = false,
                lastHideMs = 0L,
                lastExplicitShowMs = -1L,
            )
        }
        return t
    }

    @Test
    fun protectsActiveDialOnInitialFaceDownSample() {
        val sm = MotionTriggerStateMachine()
        val action = sm.onSample(
            x = 0f, y = 0f, z = -9.6f,
            nowMs = 3_000L,
            mode = TriggerMode.DOUBLE_TAP,
            tapThresholdMs2 = 1.35f,
            nudgeThresholdMs2 = 1.15f,
            flipPeekDelayMs = 1_000L,
            isShowing = true,
            isPending = false,
            lastHideMs = 0L,
            lastExplicitShowMs = 1_000L,
        )
        assertEquals(MotionAction.None, action)
        assertEquals(FaceDownState.SETTLING_AFTER_FLIP, sm.state)
    }

    @Test
    fun triggersFlipToPeekAfterShortSettle() {
        val sm = MotionTriggerStateMachine()
        var t = 0L
        var gotFlipPeek = false
        repeat(60) {
            val a = sm.onSample(
                0f, 0f, -9.8f, t,
                mode = TriggerMode.DOUBLE_TAP,
                tapThresholdMs2 = 1.35f,
                nudgeThresholdMs2 = 1.15f,
                flipPeekDelayMs = 1_000L,
                isShowing = false,
                isPending = false,
                lastHideMs = 0L,
                lastExplicitShowMs = -1L,
            )
            if (a == MotionAction.TriggerFlipPeek) gotFlipPeek = true
            t += 20L
        }
        assertEquals(true, gotFlipPeek)
        assertEquals(FaceDownState.ARMED_WAIT_MOTION, sm.state)
    }

    @Test
    fun doubleTapTriggersPeekWhileSingleTapDoesNot() {
        val sm = MotionTriggerStateMachine()
        var t = armFaceDown(sm)
        assertEquals(FaceDownState.ARMED_WAIT_MOTION, sm.state)

        // First tap
        t += 100L
        val first = sm.onSample(0f, 0f, -7.2f, t, TriggerMode.DOUBLE_TAP, 1.35f, 1.15f, null, false, false, 0L, -1L)
        assertEquals(MotionAction.None, first)

        // Settle back
        repeat(10) {
            t += 20L
            assertEquals(
                MotionAction.None,
                sm.onSample(0f, 0f, -9.8f, t, TriggerMode.DOUBLE_TAP, 1.35f, 1.15f, null, false, false, 0L, -1L),
            )
        }

        // Second tap (300 ms later) -> triggers peek
        t += 20L
        val second = sm.onSample(0f, 0f, -7.2f, t, TriggerMode.DOUBLE_TAP, 1.35f, 1.15f, null, false, false, 0L, -1L)
        assertEquals(MotionAction.TriggerPeek, second)
    }

    @Test
    fun nudgeModeRespectsCooldown() {
        val sm = MotionTriggerStateMachine()
        val t = armFaceDown(sm)
        val blocked = sm.onSample(2.5f, 0f, -9.8f, t + 100L, TriggerMode.NUDGE, 1.35f, 1.15f, null, false, false, t, -1L)
        assertEquals(MotionAction.None, blocked)

        val peek = sm.onSample(2.5f, 0f, -9.8f, t + 2_000L, TriggerMode.NUDGE, 1.35f, 1.15f, null, false, false, t, -1L)
        assertEquals(MotionAction.TriggerPeek, peek)
    }

    @Test
    fun liftingPhoneCancelsActiveDisplay() {
        val sm = MotionTriggerStateMachine()
        var t = armFaceDown(sm)
        var lastAction: MotionAction = MotionAction.None
        repeat(20) {
            t += 20L
            val a = sm.onSample(0f, 0f, 9.8f, t, TriggerMode.DOUBLE_TAP, 1.35f, 1.15f, null, true, false, 0L, -1L)
            if (a != MotionAction.None) lastAction = a
        }
        assertEquals(MotionAction.CancelActive, lastAction)
        assertEquals(FaceDownState.NOT_FACE_DOWN, sm.state)
    }

    private fun faceDownSample(sm: MotionTriggerStateMachine, t: Long, delay: Long?, z: Float = -9.8f) =
        sm.onSample(0f, 0f, z, t, TriggerMode.DOUBLE_TAP, 1.35f, 1.15f, delay, false, false, 0L, -1L)

    @Test
    fun beforeSystemShowsImmediatelyOnFlip() {
        val sm = MotionTriggerStateMachine()
        assertEquals(MotionAction.None, faceDownSample(sm, 0L, 0L, z = 9.8f)) // face up first
        var t = 0L
        var action: MotionAction = MotionAction.None
        while (action == MotionAction.None && t < 1_000L) {
            t += 20L
            action = faceDownSample(sm, t, 0L)
        }
        assertEquals(MotionAction.TriggerFlipPeek, action)
        assert(t < 300L) { "flip peek should fire as soon as face down is detected, got ${t}ms" }
    }

    @Test
    fun afterSystemWaitsForDelay() {
        val sm = MotionTriggerStateMachine()
        faceDownSample(sm, 0L, 3_000L, z = 9.8f)
        var t = 0L
        var firedAt = -1L
        while (t < 5_000L) {
            t += 20L
            if (faceDownSample(sm, t, 3_000L) == MotionAction.TriggerFlipPeek) {
                firedAt = t
                break
            }
        }
        assert(firedAt in 3_000L..3_400L) { "expected ~3 s after flip, got ${firedAt}ms" }
    }

    @Test
    fun offNeverShowsOnFlip() {
        val sm = MotionTriggerStateMachine()
        faceDownSample(sm, 0L, null, z = 9.8f)
        var t = 0L
        while (t < 5_000L) {
            t += 20L
            assert(faceDownSample(sm, t, null) != MotionAction.TriggerFlipPeek)
        }
    }
}
