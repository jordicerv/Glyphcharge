package com.example.glyphcharge

import com.example.glyphcharge.glyph.GlyphFrameRenderer
import com.example.glyphcharge.glyph.GlyphHardware
import com.example.glyphcharge.glyph.GlyphSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlyphFrameRendererTest {

    @Test
    fun zeroPercentLightsOnlyFirstSegment() {
        val frame = GlyphFrameRenderer.computeBatteryFrame(
            pct = 0,
            maxBrightness = GlyphHardware.MAX_BRIGHTNESS,
            pulseFactor = 1f,
        )
        assertEquals(GlyphHardware.CHANNEL_COUNT, frame.size)
        assertTrue(frame[0] > 0)
        assertEquals(0, frame[1])
        assertEquals(0, frame[GlyphHardware.CHANNEL_A])
        assertEquals(0, frame[GlyphHardware.CHANNEL_B])
    }

    private fun assertOnlyArc(frame: IntArray) {
        assertEquals(0, frame[GlyphHardware.CHANNEL_A])
        assertEquals(0, frame[GlyphHardware.CHANNEL_B])
    }

    @Test
    fun ninetyNineIsDistinctFromHundred() {
        val f99 = GlyphFrameRenderer.computeBatteryFrame(
            pct = 99,
            maxBrightness = GlyphHardware.MAX_BRIGHTNESS,
            pulseTip = false,
        )
        val f100 = GlyphFrameRenderer.computeBatteryFrame(
            pct = 100,
            maxBrightness = GlyphHardware.MAX_BRIGHTNESS,
            pulseFactor = 1f,
        )
        assertTrue(f99[GlyphHardware.ARC_COUNT - 1] < f100[GlyphHardware.ARC_COUNT - 1])
        assertEquals(GlyphHardware.MAX_BRIGHTNESS, f100[GlyphHardware.ARC_COUNT - 1])
        assertOnlyArc(f99)
        assertOnlyArc(f100)
    }

    @Test
    fun chargeLimitKeepsRealArcAndNeverUsesAB() {
        val frame = GlyphFrameRenderer.computeBatteryFrame(
            pct = 90,
            maxBrightness = GlyphHardware.MAX_BRIGHTNESS,
            isComplete = true,
            pulseFactor = 0f,
        )
        assertOnlyArc(frame)
        assertEquals(0, frame[GlyphHardware.ARC_COUNT - 1])
        // Whole lit part breathes: at pulse 0 it sits below full brightness.
        assertTrue(frame[10] in 1 until GlyphHardware.MAX_BRIGHTNESS)
    }

    @Test
    fun anyLevelLeavesABDark() {
        for (pct in listOf(0, 1, 37, 50, 99, 100)) {
            for (complete in listOf(false, true)) {
                assertOnlyArc(
                    GlyphFrameRenderer.computeBatteryFrame(
                        pct = pct,
                        maxBrightness = 3000,
                        isComplete = complete,
                        pulseFactor = 0.6f,
                    ),
                )
            }
        }
    }

    @Test
    fun retractHasSameSpeedsAsEntrySweep() {
        val duration = 550L
        for (target in listOf(1, 37, 68, 100)) {
            assertEquals(target, GlyphFrameRenderer.computeRetractPct(0L, duration, target))
            assertEquals(0, GlyphFrameRenderer.computeRetractPct(duration, duration, target))
            var t = 0L
            while (t <= duration) {
                val risen = GlyphFrameRenderer.computeSweepPct(t, duration, target)
                val dropped = target - GlyphFrameRenderer.computeRetractPct(t, duration, target)
                assertEquals("t=$t target=$target", risen, dropped)
                t += 40L
            }
        }
    }

    @Test
    fun exitEndsWhenNoWholeSegmentIsLeft() {
        // The controller turns off once fullSegmentsFor() hits 0, so it must happen before the
        // ease-out tail, while the drop is still clearly moving.
        val duration = 550L
        val target = 68
        var t = 0L
        while (GlyphFrameRenderer.fullSegmentsFor(GlyphFrameRenderer.computeRetractPct(t, duration, target)) > 0) {
            t += 10L
        }
        assertTrue("exit should end before the slow tail, ended at ${t}ms", t < duration - 100L)
        assertEquals(0, GlyphFrameRenderer.fullSegmentsFor(4))
        assertEquals(1, GlyphFrameRenderer.fullSegmentsFor(5))
        assertEquals(23, GlyphFrameRenderer.fullSegmentsFor(99))
        assertEquals(24, GlyphFrameRenderer.fullSegmentsFor(100))
    }

    @Test
    fun nightScheduleHandlesWrapAround() {
        assertTrue(GlyphFrameRenderer.isNightHour(23, 23, 7))
        assertTrue(GlyphFrameRenderer.isNightHour(3, 23, 7))
        assertFalse(GlyphFrameRenderer.isNightHour(7, 23, 7))
        assertFalse(GlyphFrameRenderer.isNightHour(12, 23, 7))
    }

    @Test
    fun effectiveBrightnessDimsByScheduleOrLux() {
        val settings = GlyphSettings(dayBrightnessPct = 80, nightBrightnessPct = 20, nightModeEnabled = true)
        val day = GlyphFrameRenderer.effectiveBrightness(settings, hourOfDay = 12, ambientLux = 100f)
        val night = GlyphFrameRenderer.effectiveBrightness(settings, hourOfDay = 2, ambientLux = 100f)
        val darkRoom = GlyphFrameRenderer.effectiveBrightness(settings, hourOfDay = 12, ambientLux = 1f)
        assertTrue(night < day)
        assertEquals(night, darkRoom)
    }
}
