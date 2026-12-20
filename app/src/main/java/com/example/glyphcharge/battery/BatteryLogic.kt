package com.example.glyphcharge.battery

import android.content.Intent
import android.os.BatteryManager
import kotlin.math.abs

data class BatterySnapshot(
    val pct: Int = 0,
    val plugged: Int = 0,
    val status: Int = BatteryManager.BATTERY_STATUS_UNKNOWN,
    val currentUa: Int = 0,
    val temperatureTenthsC: Int = 0,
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
    val temperatureC: Float get() = temperatureTenthsC / 10f
    val currentMa: Int get() = abs(currentUa) / 1000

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
                temperatureTenthsC = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0),
            )
        }
    }
}

enum class BatteryTrigger {
    NONE,
    MILESTONE,
    COMPLETE,
}

class BatteryEventTracker {
    private var lastPct = -1
    private var lastMilestone = -1
    private var completionNotified = false

    fun seed(snapshot: BatterySnapshot, milestoneStep: Int) {
        lastPct = snapshot.pct
        lastMilestone = if (milestoneStep > 0) snapshot.pct / milestoneStep else -1
        completionNotified = snapshot.pct >= 100 || snapshot.isFullOrLimit
    }

    fun onUpdate(snapshot: BatterySnapshot, milestoneStep: Int): BatteryTrigger {
        val isComplete = snapshot.pct >= 100 || snapshot.isFullOrLimit
        val pctChanged = snapshot.pct != lastPct
        lastPct = snapshot.pct

        if (isComplete) {
            return if (!completionNotified) {
                completionNotified = true
                BatteryTrigger.COMPLETE
            } else {
                BatteryTrigger.NONE
            }
        }

        completionNotified = false
        if (!pctChanged || milestoneStep <= 0) return BatteryTrigger.NONE

        val milestone = snapshot.pct / milestoneStep
        return if (milestone > lastMilestone) {
            lastMilestone = milestone
            BatteryTrigger.MILESTONE
        } else {
            BatteryTrigger.NONE
        }
    }
}
