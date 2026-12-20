package com.example.glyphcharge

import com.example.glyphcharge.sensor.AmbientLightTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmbientLightTrackerTest {

    @Test
    fun faceDownKeepsBrightestReadingBeforeFlip() {
        val t = AmbientLightTracker(windowMs = 2_000L)
        t.onLux(300f, 0L)
        t.onLux(40f, 1_500L) // sensor darkening while flipping
        t.onLux(0.5f, 1_700L)
        t.onFaceDownChanged(true, 1_800L)
        t.onLux(0f, 2_500L) // ignored while face down
        assertEquals(300f, t.currentLux!!, 0.001f)
    }

    @Test
    fun oldSteadyReadingStillCountsForOnChangeSensor() {
        val t = AmbientLightTracker(windowMs = 2_000L)
        t.onLux(120f, 0L)
        t.onLux(2f, 9_800L)
        t.onFaceDownChanged(true, 10_000L)
        assertEquals(120f, t.currentLux!!, 0.001f)
    }

    @Test
    fun faceUpAgainUsesLiveReadings() {
        val t = AmbientLightTracker()
        t.onLux(300f, 0L)
        t.onFaceDownChanged(true, 100L)
        t.onFaceDownChanged(false, 5_000L)
        assertNull(t.currentLux)
        t.onLux(3f, 5_100L)
        assertEquals(3f, t.currentLux!!, 0.001f)
    }

    @Test
    fun faceDownWithoutSamplesIsUnknown() {
        val t = AmbientLightTracker()
        t.onFaceDownChanged(true, 0L)
        assertNull(t.currentLux)
    }
}
