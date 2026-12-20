package com.example.glyphcharge.battery

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** Single place that turns the system battery state into a [BatterySnapshot]. */
object BatteryReader {

    /** Reads the sticky ACTION_BATTERY_CHANGED, or parses [intent] when one is given. */
    fun read(context: Context, intent: Intent? = null): BatterySnapshot? {
        val batteryIntent = intent
            ?: context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: return null
        return BatterySnapshot.fromIntent(batteryIntent, currentNowUa(context))
    }

    private fun currentNowUa(context: Context): Int {
        val value = try {
            context.getSystemService(BatteryManager::class.java)
                .getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        } catch (_: Exception) {
            0
        }
        // getIntProperty() returns Integer.MIN_VALUE when the property is unsupported.
        return if (value == Int.MIN_VALUE) 0 else value
    }
}
