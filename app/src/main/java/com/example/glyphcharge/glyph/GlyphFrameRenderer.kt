package com.example.glyphcharge.glyph

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt

object GlyphFrameRenderer {

    fun pctToBrightness(pct: Int): Int =
        ((pct.coerceIn(0, 100) / 100f) * GlyphHardware.MAX_BRIGHTNESS)
            .roundToInt()
            .coerceIn(0, GlyphHardware.MAX_BRIGHTNESS)

    fun isNightHour(hour: Int, startHour: Int, endHour: Int): Boolean {
        val h = hour.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return false
        return if (s < e) h in s until e else (h >= s || h < e)
    }

    fun effectiveBrightness(
        settings: GlyphSettings,
        hourOfDay: Int,
        ambientLux: Float? = null,
    ): Int {
        val day = pctToBrightness(settings.dayBrightnessPct)
        if (!settings.nightModeEnabled) return day
        val night = pctToBrightness(settings.nightBrightnessPct)
        val bySchedule = isNightHour(hourOfDay, settings.nightStartHour, settings.nightEndHour)
        val byAmbient = ambientLux != null && ambientLux < DARK_LUX_THRESHOLD
        return if (bySchedule || byAmbient) min(day, night) else day
    }

    fun easeOutCubic(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        val inv = 1f - c
        return 1f - inv * inv * inv
    }

    fun computeSweepPct(elapsedMs: Long, sweepDurationMs: Long, targetPct: Int): Int {
        if (sweepDurationMs <= 0L || elapsedMs >= sweepDurationMs) return targetPct.coerceIn(0, 100)
        val progress = easeOutCubic(elapsedMs.toFloat() / sweepDurationMs.toFloat())
        return (targetPct.coerceIn(0, 100) * progress).roundToInt().coerceIn(0, targetPct.coerceIn(0, 100))
    }

    /**
     * Exit retract: the level drops from [targetPct] to 0 with exactly the same speed profile as
     * the entry sweep ([computeSweepPct]): fast at first, easing out at the end, same duration.
     * At any moment, how much has gone down equals how much the entry had gone up.
     */
    fun computeRetractPct(elapsedMs: Long, retractDurationMs: Long, targetPct: Int): Int {
        val target = targetPct.coerceIn(0, 100)
        return target - computeSweepPct(elapsedMs, retractDurationMs, target)
    }

    /** How many C segments a level fills completely (100% fills all 24; 99% keeps the last partial). */
    fun fullSegmentsFor(pct: Int): Int {
        val p = pct.coerceIn(0, 100)
        return if (p >= 100) GlyphHardware.ARC_COUNT else ((p / 100f) * 23.95f).toInt()
    }

    /** Smooth cosine wave oscillating in [0f, 1f]. */
    fun computePulseFactor(elapsedMs: Long, periodMs: Long = 1_400L): Float {
        if (periodMs <= 0L) return 1f
        val phase = (elapsedMs.coerceAtLeast(0L) % periodMs).toDouble() / periodMs.toDouble()
        return (0.5 - 0.5 * cos(2.0 * PI * phase)).toFloat().coerceIn(0f, 1f)
    }

    /**
     * Battery level on the C arc only (C_1 bottom-left … C_24 top-right). Channels A and B are
     * never touched: they stay free for Nothing OS and other apps.
     *
     * - Charging: filled segments at full brightness, the partial tip breathes with [pulseFactor]
     *   (the controller makes it breathe faster while fast charging).
     * - Complete (100% or charge limit reached): the lit part breathes as a whole, no moving tip.
     */
    fun computeBatteryFrame(
        pct: Int,
        maxBrightness: Int,
        isComplete: Boolean = false,
        pulseFactor: Float = 1f,
        pulseTip: Boolean = true,
    ): IntArray {
        val frame = IntArray(GlyphHardware.CHANNEL_COUNT)
        val peak = maxBrightness.coerceIn(0, GlyphHardware.MAX_BRIGHTNESS)
        if (peak == 0) return frame

        val p = pct.coerceIn(0, 100)
        val pulse = pulseFactor.coerceIn(0f, 1f)
        val minVisible = min(peak, GlyphHardware.MIN_VISIBLE_BRIGHTNESS)

        if (p == 0) {
            val breath = if (pulseTip) (0.35f + 0.65f * pulse) else 1f
            frame[GlyphHardware.ARC_START] = (peak * 0.5f * breath).roundToInt().coerceAtLeast(minVisible)
            return frame
        }

        // 100% fills all 24 segments; anything below keeps the 24th partial so 99% ≠ 100%.
        val exactSegments = if (p >= 100) GlyphHardware.ARC_COUNT.toFloat() else (p / 100f) * 23.95f
        val fullSegments = exactSegments.toInt().coerceIn(0, GlyphHardware.ARC_COUNT)
        val fractional = exactSegments - fullSegments

        val body = if (isComplete || p >= 100) (peak * (0.65f + 0.35f * pulse)).roundToInt() else peak
        for (i in 0 until fullSegments) {
            frame[GlyphHardware.ARC_START + i] = body
        }

        if (fractional > 0f && fullSegments < GlyphHardware.ARC_COUNT) {
            val baseTip = (body * fractional).roundToInt().coerceAtLeast(minVisible)
            val tipValue = if (pulseTip && !isComplete) {
                (baseTip * (0.5f + 0.5f * pulse)).roundToInt().coerceAtLeast(minVisible)
            } else {
                baseTip
            }
            frame[GlyphHardware.ARC_START + fullSegments] = tipValue.coerceAtMost(peak)
        }
        return frame
    }

    private const val DARK_LUX_THRESHOLD = 5f
}
