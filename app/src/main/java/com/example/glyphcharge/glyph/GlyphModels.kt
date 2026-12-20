package com.example.glyphcharge.glyph

object GlyphHardware {
    const val CHANNEL_COUNT = 26
    const val ARC_START = 0
    const val ARC_COUNT = 24
    const val CHANNEL_B = 24
    const val CHANNEL_A = 25
    const val MAX_BRIGHTNESS = 4095
    const val MIN_VISIBLE_BRIGHTNESS = 220

    val OFF_FRAME = IntArray(CHANNEL_COUNT)
}

/** Minimum impulse (m/s², gravity removed) that counts as a nudge while lying face down. */
enum class NudgeSensitivity(val label: String, val nudgeThresholdMs2: Float) {
    LOW("Baja", 1.8f),
    MEDIUM("Media", 1.15f),
    HIGH("Alta", 0.7f),
}

data class GlyphSettings(
    val enabled: Boolean = true,
    val dayBrightnessPct: Int = 75,
    val nightModeEnabled: Boolean = true,
    val nightBrightnessPct: Int = 20,
    val nightStartHour: Int = 23,
    val nightEndHour: Int = 7,
    val displayDurationSec: Int = 4,
    val nudgeSensitivity: NudgeSensitivity = NudgeSensitivity.MEDIUM,
    val notifyOnComplete: Boolean = true,
) {
    fun clamped(): GlyphSettings = copy(
        dayBrightnessPct = dayBrightnessPct.coerceIn(10, 100),
        nightBrightnessPct = nightBrightnessPct.coerceIn(5, 60),
        nightStartHour = nightStartHour.coerceIn(0, 23),
        nightEndHour = nightEndHour.coerceIn(0, 23),
        displayDurationSec = displayDurationSec.coerceIn(2, 10),
    )
}
