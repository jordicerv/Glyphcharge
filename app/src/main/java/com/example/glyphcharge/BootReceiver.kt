package com.example.glyphcharge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Restarts the indicator service after a reboot or an app update.
 *
 * Both broadcasts reach manifest receivers on modern Android, and both allow starting a
 * foreground service from the background. ACTION_POWER_CONNECTED does neither, which is why
 * the charger is watched from inside [GlyphChargeService] instead.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                val started = GlyphChargeService.startIfEnabled(context)
                Log.i(TAG, "${intent.action}: servicio ${if (started) "arrancado" else "no arrancado"}")
            }
        }
    }

    companion object {
        private const val TAG = "GlyphCharge"
    }
}
