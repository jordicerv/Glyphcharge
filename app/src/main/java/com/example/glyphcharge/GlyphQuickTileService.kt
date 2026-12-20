package com.example.glyphcharge

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.glyphcharge.battery.BatteryReader
import com.example.glyphcharge.battery.BatterySnapshot
import com.example.glyphcharge.data.SettingsRepository
import com.example.glyphcharge.glyph.GlyphController
import com.example.glyphcharge.glyph.GlyphFrameRenderer
import java.util.Calendar

/**
 * Quick Settings tile: shows the battery on the Glyph once. GlyphController unbinds the SDK by
 * itself when the run ends and neither the service nor a screen is using it.
 */
class GlyphQuickTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile(BatteryReader.read(this))
    }

    override fun onClick() {
        super.onClick()
        val snapshot = BatteryReader.read(this) ?: return
        val settings = SettingsRepository.getInstance(this).settings.value
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        GlyphController.getInstance(this).playBatteryBar(
            pct = snapshot.pct,
            settings = settings,
            maxBrightness = GlyphFrameRenderer.effectiveBrightness(settings, hour),
            isFastCharging = snapshot.isFastCharging,
            isComplete = snapshot.pct >= 100 || snapshot.isFullOrLimit,
            label = "Acceso rápido (${snapshot.pct}%)",
        )
        updateTile(snapshot)
    }

    private fun updateTile(snapshot: BatterySnapshot?) {
        val tile = qsTile ?: return
        if (snapshot == null) {
            tile.state = Tile.STATE_INACTIVE
            tile.subtitle = "Sin datos"
        } else {
            tile.state = if (snapshot.isPlugged) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.subtitle = when {
                snapshot.pct >= 100 -> "100% llena"
                snapshot.isFullOrLimit -> "${snapshot.pct}% límite"
                snapshot.isFastCharging -> "${snapshot.pct}% rápida"
                snapshot.isPlugged -> "${snapshot.pct}% cargando"
                else -> "${snapshot.pct}%"
            }
        }
        tile.updateTile()
    }
}
