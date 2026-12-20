package com.example.glyphcharge.battery

import android.content.Intent
import android.os.BatteryManager
import kotlin.math.abs

data class BatterySnapshot(
    val pct: Int = 0,
    val plugged: Int = 0,
    val status: Int = BatteryManager.BATTERY_STATUS_UNKNOWN,
    val currentUa: Int = 0,
) {
    val isPlugged: Boolean get() = plugged != 0
    val isCharging: Boolean get() = status == BatteryManager.BATTERY_STATUS_CHARGING
    val isFullOrLimit: Boolean
        get() = isPlugged && (
            status == BatteryManager.BATTERY_STATUS_FULL ||
                (status == BatteryManager.BATTERY_STATUS_NOT_CHARGING && pct >= CHARGE_LIMIT_MIN_PCT)
            )
    val isFastCharging: Boolean
        get() = isPlugged && isCharging && abs(currentUa) >= FAST_CHARGE_CURRENT_UA
    val isComplete: Boolean get() = pct >= 100 || isFullOrLimit

    companion object {
        const val CHARGE_LIMIT_MIN_PCT = 50
        const val FAST_CHARGE_CURRENT_UA = 1_800_000

        fun fromIntent(intent: Intent, currentUa: Int = 0): BatterySnapshot? {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (level < 0 || scale <= 0) return null
            val pct = (level * 100 / scale).coerceIn(0, 100)
            return BatterySnapshot(
                pct = pct,
                plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
                status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN),
                currentUa = currentUa,
            )
        }
    }
}

/**
 * Fires once when the battery reaches 100% or the charge limit, and re-arms only after it has
 * dropped below it again, so a battery hovering at the limit does not flash over and over.
 */
class ChargeCompleteTracker {
    private var completionNotified = false

    fun seed(snapshot: BatterySnapshot) {
        completionNotified = snapshot.isComplete
    }

    /** True exactly once per arrival at 100% / charge limit. */
    fun onUpdate(snapshot: BatterySnapshot): Boolean {
        if (!snapshot.isComplete) {
            completionNotified = false
            return false
        }
        if (completionNotified) return false
        completionNotified = true
        return true
    }
}
