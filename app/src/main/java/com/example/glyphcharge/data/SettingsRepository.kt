package com.example.glyphcharge.data

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.example.glyphcharge.glyph.GlyphSettings
import com.example.glyphcharge.glyph.NudgeSensitivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        // Settings that no longer exist: drop them so nothing stale lingers in the prefs file.
        if (OBSOLETE_KEYS.any(prefs::contains)) prefs.edit { OBSOLETE_KEYS.forEach(::remove) }
    }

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
        return GlyphSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            dayBrightnessPct = prefs.getInt(KEY_DAY_BRIGHTNESS, 75),
            nightModeEnabled = prefs.getBoolean(KEY_NIGHT_ENABLED, true),
            nightBrightnessPct = prefs.getInt(KEY_NIGHT_BRIGHTNESS, 20),
            nightStartHour = prefs.getInt(KEY_NIGHT_START, 23),
            nightEndHour = prefs.getInt(KEY_NIGHT_END, 7),
            displayDurationSec = prefs.getInt(KEY_DURATION_SEC, 4),
            nudgeSensitivity = sensitivity,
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
            putString(KEY_SENSITIVITY, s.nudgeSensitivity.name)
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
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_NOTIFY_COMPLETE = "notify_complete"
        private const val KEY_BG_START_ERROR = "bg_start_error"

        private val OBSOLETE_KEYS = listOf(
            "milestone_step", "trigger_mode", "flip_to_peek",
            "flip_peek_mode", "sweep", "pulse_tip", "fast_accent",
        )

        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository =
            instance ?: synchronized(this) {
                instance ?: SettingsRepository(context).also { instance = it }
            }
    }
}
