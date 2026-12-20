package com.example.glyphcharge

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.glyphcharge.battery.BatteryReader
import com.example.glyphcharge.battery.BatterySnapshot
import com.example.glyphcharge.data.SettingsRepository
import com.example.glyphcharge.glyph.GlyphController
import com.example.glyphcharge.glyph.GlyphFrameRenderer
import com.example.glyphcharge.glyph.GlyphSettings
import com.example.glyphcharge.glyph.GlyphUiStatus
import com.example.glyphcharge.glyph.NudgeSensitivity
import com.example.glyphcharge.ui.GlyphPhone2aPreview
import java.util.Calendar
import kotlin.math.roundToInt

private val GlyphColorScheme = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    secondary = Color(0xFFD71921),
    onSecondary = Color.White,
    background = Color(0xFF0A0A0A),
    onBackground = Color.White,
    surface = Color(0xFF161616),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF222222),
    onSurfaceVariant = Color(0xFFB5B5B5),
)

class MainActivity : ComponentActivity() {

    private val hasNotifPerm = mutableStateOf(false)
    private val batteryExempt = mutableStateOf(false)
    private lateinit var settingsRepo: SettingsRepository
    private lateinit var glyphController: GlyphController

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotifPerm.value = granted
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        settingsRepo = SettingsRepository.getInstance(this)
        glyphController = GlyphController.getInstance(this)
        refreshSystemFlags()

        // Ask once per launch, not again on every rotation.
        if (savedInstanceState == null && !hasNotifPerm.value) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        setContent {
            MaterialTheme(colorScheme = GlyphColorScheme) {
                val settings by settingsRepo.settings.collectAsState()
                val glyphStatus by glyphController.status.collectAsState()
                val bgError by settingsRepo.lastBgStartError.collectAsState()
                val battery = rememberBatterySnapshot()

                GlyphControlScreen(
                    settings = settings,
                    status = glyphStatus,
                    battery = battery,
                    hasNotifPermission = hasNotifPerm.value,
                    isBatteryExempt = batteryExempt.value,
                    bgStartError = bgError,
                    preview = {
                        GlyphPhone2aPreview(
                            frameFlow = glyphController.frame,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp),
                        )
                    },
                    onSetEnabled = ::setIndicatorEnabled,
                    onUpdateSettings = settingsRepo::update,
                    onPreviewCurrent = { playPreview(settings, battery) },
                    onRequestNotifPermission = {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    },
                    onOpenBatterySettings = {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        glyphController.attachUi()
        // Idempotent and silent: never flashes the LEDs, only makes sure the watcher is running.
        GlyphChargeService.startIfEnabled(this)
    }

    override fun onStop() {
        glyphController.detachUi()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        refreshSystemFlags()
    }

    private fun setIndicatorEnabled(enabled: Boolean) {
        settingsRepo.update { it.copy(enabled = enabled) }
        // When disabled, the service sees the setting and stops itself.
        if (enabled) GlyphChargeService.startIfEnabled(this)
    }

    private fun playPreview(settings: GlyphSettings, battery: BatterySnapshot) {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        glyphController.playBatteryBar(
            pct = battery.pct,
            settings = settings,
            maxBrightness = GlyphFrameRenderer.effectiveBrightness(settings, hour),
            isFastCharging = battery.isFastCharging,
            isComplete = battery.isComplete,
            label = "Prueba (${battery.pct}%)",
        )
    }

    private fun refreshSystemFlags() {
        hasNotifPerm.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        batteryExempt.value = getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(packageName)
    }
}

/** Live battery state while the screen is visible. */
@Composable
private fun rememberBatterySnapshot(): BatterySnapshot {
    val context = LocalContext.current
    var battery by remember { mutableStateOf(BatteryReader.read(context) ?: BatterySnapshot()) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                intent?.let { BatteryReader.read(context, it) }?.let { battery = it }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose {
            try {
                context.unregisterReceiver(receiver)
            } catch (_: IllegalArgumentException) {
            }
        }
    }
    return battery
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GlyphControlScreen(
    settings: GlyphSettings,
    status: GlyphUiStatus,
    battery: BatterySnapshot,
    hasNotifPermission: Boolean,
    isBatteryExempt: Boolean,
    bgStartError: String?,
    preview: @Composable () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onUpdateSettings: ((GlyphSettings) -> GlyphSettings) -> Unit,
    onPreviewCurrent: () -> Unit,
    onRequestNotifPermission: () -> Unit,
    onOpenBatterySettings: () -> Unit,
) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Glyphcharge",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )

            // 1. The one switch that matters (whole row is tappable).
            SectionCard {
                SettingSwitch(
                    label = "Indicador de carga",
                    summary = indicatorSummary(settings.enabled, status.isServiceRunning, battery),
                    checked = settings.enabled,
                    onCheckedChange = onSetEnabled,
                    labelStyle = MaterialTheme.typography.titleMedium,
                )
            }

            // 2. Problems, only when there are any.
            val problems = listOfNotNull(bgStartError, status.lastError)
            if (problems.isNotEmpty() || !hasNotifPermission || !isBatteryExempt) {
                SectionCard {
                    problems.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    if (!hasNotifPermission) {
                        Hint("Sin permiso de notificaciones no verás el aviso del servicio (funciona igual).")
                        OutlinedButton(onClick = onRequestNotifPermission) { Text("Permitir notificaciones") }
                    }
                    if (!isBatteryExempt) {
                        Hint("Con la batería restringida, Android puede detener el indicador.")
                        OutlinedButton(onClick = onOpenBatterySettings) { Text("Quitar restricción de batería") }
                    }
                }
            }

            // 3. Live preview + one test button.
            preview()
            Text(
                text = status.activeLabel ?: "${battery.pct}% · ${batteryLabel(battery)}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Button(onClick = onPreviewCurrent, modifier = Modifier.fillMaxWidth()) {
                Text("Probar en los LEDs (${battery.pct}%)")
            }

            // 4. Settings.
            SectionCard(title = "Activación") {
                Hint("Al enchufar o al mover el móvil boca abajo con la pantalla apagada.")
                Spacer(modifier = Modifier.height(6.dp))
                Text("Sensibilidad del movimiento", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NudgeSensitivity.entries.forEach { level ->
                        FilterChip(
                            selected = settings.nudgeSensitivity == level,
                            onClick = { onUpdateSettings { it.copy(nudgeSensitivity = level) } },
                            label = { Text(level.label) },
                        )
                    }
                }
                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                SettingSwitch(
                    label = "Avisar al completar",
                    summary = "Al llegar al 100% o al límite de carga",
                    checked = settings.notifyOnComplete,
                ) { v -> onUpdateSettings { it.copy(notifyOnComplete = v) } }
            }

            SectionCard(title = "LEDs") {
                // Also used in daylight while night mode is off or the room is bright.
                SettingSlider(
                    label = { "Brillo normal: $it%" },
                    value = settings.dayBrightnessPct,
                    range = 10..100,
                ) { v -> onUpdateSettings { it.copy(dayBrightnessPct = v) } }
                SettingSlider(
                    label = { "Duración: $it s" },
                    value = settings.displayDurationSec,
                    range = 2..10,
                    stepEvery = 1,
                ) { v -> onUpdateSettings { it.copy(displayDurationSec = v) } }
            }

            SectionCard(title = "Modo noche") {
                SettingSwitch(
                    label = "Modo noche",
                    summary = "Baja el brillo por horario o con poca luz",
                    checked = settings.nightModeEnabled,
                ) { v -> onUpdateSettings { it.copy(nightModeEnabled = v) } }
                // Its brightness and schedule only mean something while it is on.
                if (settings.nightModeEnabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    SettingSlider(
                        label = { "Brillo nocturno: $it%" },
                        value = settings.nightBrightnessPct,
                        range = 5..60,
                    ) { v -> onUpdateSettings { it.copy(nightBrightnessPct = v) } }
                    NightScheduleSlider(
                        startHour = settings.nightStartHour,
                        endHour = settings.nightEndHour,
                    ) { start, end -> onUpdateSettings { it.copy(nightStartHour = start, nightEndHour = end) } }
                }
            }
        }
    }
}

private fun indicatorSummary(enabled: Boolean, running: Boolean, battery: BatterySnapshot): String = when {
    !enabled -> "Desactivado"
    !running -> "Iniciando…"
    battery.isPlugged -> "Activo · cargando"
    else -> "Activo · se mostrará al conectar el cargador"
}

@Composable
private fun SectionCard(title: String? = null, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(6.dp))
            }
            content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Switch row: the whole row (label included) toggles, announced as a switch to TalkBack. */
@Composable
private fun SettingSwitch(
    label: String,
    summary: String? = null,
    checked: Boolean,
    labelStyle: TextStyle = MaterialTheme.typography.bodyMedium,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, style = labelStyle)
            if (summary != null) Hint(summary)
        }
        // The row handles the click; the switch only shows the state.
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Integer slider: the label follows the finger, but the value is only saved when released,
 * instead of writing the settings on every pixel of the drag.
 */
@Composable
private fun SettingSlider(
    label: (Int) -> String,
    value: Int,
    range: IntRange,
    stepEvery: Int = 0,
    onValueCommitted: (Int) -> Unit,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val shown = (dragging ?: value.toFloat()).roundToInt()
    val steps = if (stepEvery > 0) (range.last - range.first) / stepEvery - 1 else 0
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label(shown), style = MaterialTheme.typography.bodySmall)
        Slider(
            value = dragging ?: value.toFloat(),
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { onValueCommitted(it.roundToInt()) }
                dragging = null
            },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = steps,
        )
    }
}

private fun batteryLabel(b: BatterySnapshot): String = when {
    !b.isPlugged -> "Sin cable"
    b.pct >= 100 -> "Completa"
    b.isFullOrLimit -> "Límite alcanzado"
    b.isFastCharging -> "Carga rápida"
    else -> "Cargando"
}

/**
 * Night schedule as one bar. The axis runs from 12:00 to 12:00 the next day, so a night that
 * crosses midnight (the usual case) is a single continuous range. Saved when released.
 */
@Composable
private fun NightScheduleSlider(
    startHour: Int,
    endHour: Int,
    onCommitted: (startHour: Int, endHour: Int) -> Unit,
) {
    fun toPos(hour: Int) = ((hour - AXIS_START_HOUR + 24) % 24).toFloat()
    fun toHour(pos: Float) = (AXIS_START_HOUR + pos.roundToInt()) % 24

    val savedStart = toPos(startHour)
    var savedEnd = toPos(endHour)
    if (savedEnd <= savedStart) savedEnd = 24f // only for schedules that crossed noon
    var dragging by remember { mutableStateOf<ClosedFloatingPointRange<Float>?>(null) }
    val range = dragging ?: (savedStart..savedEnd)

    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            "Horario: %02d:00 – %02d:00".format(toHour(range.start), toHour(range.endInclusive)),
            style = MaterialTheme.typography.bodySmall,
        )
        RangeSlider(
            value = range,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { r ->
                    var start = r.start.roundToInt()
                    var end = r.endInclusive.roundToInt()
                    // At least one hour, and never the full 24 h (same start and end means off).
                    if (end - start < 1) if (end < 24) end = start + 1 else start = end - 1
                    if (end - start > 23) end = start + 23
                    onCommitted(toHour(start.toFloat()), toHour(end.toFloat()))
                }
                dragging = null
            },
            valueRange = 0f..24f,
            steps = 23,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("12:00", "18:00", "00:00", "06:00", "12:00").forEach { Hint(it) }
        }
    }
}

private const val AXIS_START_HOUR = 12
