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

enum class TriggerMode(val label: String) {
    DOUBLE_TAP("Doble toque"),
    NUDGE("Movimiento"),
}

/**
 * What to do when the phone is laid face down while charging. Nothing OS plays its own
 * "Flip to Glyph" animation then, and it has priority over third-party apps.
 *
 * Measured on a Phone (2a): Nothing detects the flip ~1.7 s after we do and its animation lasts
 * ~2 s. So "before" shows a short bar right away that, with its reversed-sweep exit (capped at
 * half the display time, 500 ms here), is over (~1.5 s) before the system starts, and "after"
 * waits ~4 s so it starts once the system animation has finished.
 *
 * [delayMs] counts from our face-down detection (null = never); [durationMs] overrides the
 * configured display time (null = use the setting).
 */
enum class FlipPeekMode(val label: String, val delayMs: Long?, val durationMs: Long?) {
    OFF("No", null, null),
    BEFORE_SYSTEM("Antes del sistema", 0L, 1_000L),
    AFTER_SYSTEM("Después del sistema", 4_000L, null),
}

enum class NudgeSensitivity(
    val label: String,
    val tapThresholdMs2: Float,
    val nudgeThresholdMs2: Float,
) {
    LOW("Baja", 2.2f, 1.8f),
    MEDIUM("Media", 1.35f, 1.15f),
    HIGH("Alta", 0.85f, 0.7f),
}

data class GlyphSettings(
    val enabled: Boolean = true,
    val dayBrightnessPct: Int = 75,
    val nightModeEnabled: Boolean = true,
    val nightBrightnessPct: Int = 20,
    val nightStartHour: Int = 23,
    val nightEndHour: Int = 7,
    val displayDurationSec: Int = 4,
    val milestoneStep: Int = 10,
    val triggerMode: TriggerMode = TriggerMode.DOUBLE_TAP,
    val flipPeek: FlipPeekMode = FlipPeekMode.AFTER_SYSTEM,
    val nudgeSensitivity: NudgeSensitivity = NudgeSensitivity.MEDIUM,
    val sweepAnimation: Boolean = true,
    val pulseTip: Boolean = true,
    val notifyOnComplete: Boolean = true,
) {
    fun clamped(): GlyphSettings = copy(
        dayBrightnessPct = dayBrightnessPct.coerceIn(10, 100),
        nightBrightnessPct = nightBrightnessPct.coerceIn(5, 60),
        nightStartHour = nightStartHour.coerceIn(0, 23),
        nightEndHour = nightEndHour.coerceIn(0, 23),
        displayDurationSec = displayDurationSec.coerceIn(2, 10),
        milestoneStep = if (milestoneStep in setOf(0, 5, 10, 20)) milestoneStep else 10,
    )
}
