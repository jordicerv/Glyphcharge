package com.example.glyphcharge.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.glyphcharge.glyph.FlipPeekMode
import com.example.glyphcharge.glyph.GlyphSettings
import com.example.glyphcharge.glyph.NudgeSensitivity
import com.example.glyphcharge.glyph.TriggerMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(loadSettings())
    val settings: StateFlow<GlyphSettings> = _settings.asStateFlow()

    private val _lastBgStartError = MutableStateFlow(prefs.getString(KEY_BG_START_ERROR, null))
    val lastBgStartError: StateFlow<String?> = _lastBgStartError.asStateFlow()

    fun update(transform: (GlyphSettings) -> GlyphSettings) {
        val next = transform(_settings.value).clamped()
        saveSettings(next)
        _settings.value = next
    }

    fun recordBgStartError(message: String?) {
        prefs.edit {
            if (message == null) remove(KEY_BG_START_ERROR) else putString(KEY_BG_START_ERROR, message)
        }
        _lastBgStartError.value = message
    }

    private fun loadSettings(): GlyphSettings {
        val sensitivityName = prefs.getString(KEY_SENSITIVITY, NudgeSensitivity.MEDIUM.name)
        val sensitivity = NudgeSensitivity.entries.firstOrNull { it.name == sensitivityName }
            ?: NudgeSensitivity.MEDIUM
        val modeName = prefs.getString(KEY_TRIGGER_MODE, TriggerMode.DOUBLE_TAP.name)
        val mode = TriggerMode.entries.firstOrNull { it.name == modeName }
            ?: TriggerMode.DOUBLE_TAP
        // Older versions stored a plain on/off switch; "on" meant "after the system animation".
        val flipPeek = prefs.getString(KEY_FLIP_PEEK_MODE, null)
            ?.let { name -> FlipPeekMode.entries.firstOrNull { it.name == name } }
            ?: if (prefs.getBoolean(KEY_FLIP_TO_PEEK_LEGACY, true)) FlipPeekMode.AFTER_SYSTEM else FlipPeekMode.OFF
        return GlyphSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            dayBrightnessPct = prefs.getInt(KEY_DAY_BRIGHTNESS, 75),
            nightModeEnabled = prefs.getBoolean(KEY_NIGHT_ENABLED, true),
            nightBrightnessPct = prefs.getInt(KEY_NIGHT_BRIGHTNESS, 20),
            nightStartHour = prefs.getInt(KEY_NIGHT_START, 23),
            nightEndHour = prefs.getInt(KEY_NIGHT_END, 7),
            displayDurationSec = prefs.getInt(KEY_DURATION_SEC, 4),
            milestoneStep = prefs.getInt(KEY_MILESTONE_STEP, 10),
            triggerMode = mode,
            flipPeek = flipPeek,
            nudgeSensitivity = sensitivity,
            sweepAnimation = prefs.getBoolean(KEY_SWEEP, true),
            pulseTip = prefs.getBoolean(KEY_PULSE_TIP, true),
            notifyOnComplete = prefs.getBoolean(KEY_NOTIFY_COMPLETE, true),
        ).clamped()
    }

    private fun saveSettings(s: GlyphSettings) {
        prefs.edit {
            putBoolean(KEY_ENABLED, s.enabled)
            putInt(KEY_DAY_BRIGHTNESS, s.dayBrightnessPct)
            putBoolean(KEY_NIGHT_ENABLED, s.nightModeEnabled)
            putInt(KEY_NIGHT_BRIGHTNESS, s.nightBrightnessPct)
            putInt(KEY_NIGHT_START, s.nightStartHour)
            putInt(KEY_NIGHT_END, s.nightEndHour)
            putInt(KEY_DURATION_SEC, s.displayDurationSec)
            putInt(KEY_MILESTONE_STEP, s.milestoneStep)
            putString(KEY_TRIGGER_MODE, s.triggerMode.name)
            putString(KEY_FLIP_PEEK_MODE, s.flipPeek.name)
            remove(KEY_FLIP_TO_PEEK_LEGACY)
            putString(KEY_SENSITIVITY, s.nudgeSensitivity.name)
            putBoolean(KEY_SWEEP, s.sweepAnimation)
            putBoolean(KEY_PULSE_TIP, s.pulseTip)
            remove(KEY_FAST_ACCENT_LEGACY)
            putBoolean(KEY_NOTIFY_COMPLETE, s.notifyOnComplete)
        }
    }

    companion object {
        private const val PREFS_NAME = "glyphcharge_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_DAY_BRIGHTNESS = "day_brightness"
        private const val KEY_NIGHT_ENABLED = "night_enabled"
        private const val KEY_NIGHT_BRIGHTNESS = "night_brightness"
        private const val KEY_NIGHT_START = "night_start"
        private const val KEY_NIGHT_END = "night_end"
        private const val KEY_DURATION_SEC = "duration_sec"
        private const val KEY_MILESTONE_STEP = "milestone_step"
        private const val KEY_TRIGGER_MODE = "trigger_mode"
        private const val KEY_FLIP_TO_PEEK_LEGACY = "flip_to_peek"
        private const val KEY_FLIP_PEEK_MODE = "flip_peek_mode"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_SWEEP = "sweep"
        private const val KEY_PULSE_TIP = "pulse_tip"
        private const val KEY_FAST_ACCENT_LEGACY = "fast_accent"
        private const val KEY_NOTIFY_COMPLETE = "notify_complete"
        private const val KEY_BG_START_ERROR = "bg_start_error"

        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context).also { instance = it }
            }
    }
}
