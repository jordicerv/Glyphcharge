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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.glyphcharge.battery.BatteryReader
import com.example.glyphcharge.battery.BatterySnapshot
import com.example.glyphcharge.data.SettingsRepository
import com.example.glyphcharge.glyph.FlipPeekMode
import com.example.glyphcharge.glyph.GlyphController
import com.example.glyphcharge.glyph.GlyphFrameRenderer
import com.example.glyphcharge.glyph.GlyphSettings
import com.example.glyphcharge.glyph.GlyphUiStatus
import com.example.glyphcharge.glyph.NudgeSensitivity
import com.example.glyphcharge.glyph.TriggerMode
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
    private val glyphDebugEnabled = mutableStateOf<Boolean?>(null)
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
                    glyphDebugEnabled = glyphDebugEnabled.value,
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
                    onPreviewFull = { playFullPreview(settings) },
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
            isComplete = battery.pct >= 100 || battery.isFullOrLimit,
            label = "Prueba (${battery.pct}%)",
        )
    }

    private fun playFullPreview(settings: GlyphSettings) {
        glyphController.playBatteryBar(
            pct = 100,
            settings = settings,
            maxBrightness = GlyphFrameRenderer.pctToBrightness(settings.dayBrightnessPct),
            isFastCharging = false,
            isComplete = true,
            label = "Simulación 100%",
        )
    }

    private fun refreshSystemFlags() {
        hasNotifPerm.value = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        batteryExempt.value = getSystemService(PowerManager::class.java)
            .isIgnoringBatteryOptimizations(packageName)
        glyphDebugEnabled.value = readGlyphDebugEnabled()
    }

    /** Nothing's debug switch, required while the manifest uses NothingKey="test". Null if unreadable. */
    private fun readGlyphDebugEnabled(): Boolean? = try {
        Settings.Global.getString(contentResolver, GLYPH_DEBUG_SETTING)?.let { it == "1" } ?: false
    } catch (_: SecurityException) {
        null
    }

    companion object {
        private const val GLYPH_DEBUG_SETTING = "nt_glyph_interface_debug_enable"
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
    glyphDebugEnabled: Boolean?,
    bgStartError: String?,
    preview: @Composable () -> Unit,
    onSetEnabled: (Boolean) -> Unit,
    onUpdateSettings: ((GlyphSettings) -> GlyphSettings) -> Unit,
    onPreviewCurrent: () -> Unit,
    onPreviewFull: () -> Unit,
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

            // 1. The one switch that matters.
            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Indicador de carga", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = indicatorSummary(settings.enabled, status.isServiceRunning, battery),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = settings.enabled, onCheckedChange = onSetEnabled)
                }
            }

            // 2. Problems, only when there are any.
            val problems = buildList {
                if (glyphDebugEnabled == false && !status.isRegistered) {
                    add(
                        "Modo depuración Glyph desactivado: los LEDs no se encenderán (solo simulación). " +
                            "Actívalo con: adb shell settings put global nt_glyph_interface_debug_enable 1",
                    )
                }
                bgStartError?.let { add(it) }
                status.lastError?.takeIf { glyphDebugEnabled != false }?.let { add(it) }
            }
            if (problems.isNotEmpty() || !hasNotifPermission) {
                SectionCard {
                    problems.forEach {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                        Spacer(modifier = Modifier.height(4.dp))
                    }
                    if (!hasNotifPermission) {
                        Text(
                            "Sin permiso de notificaciones no verás el aviso del servicio (funciona igual).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = onRequestNotifPermission) { Text("Permitir notificaciones") }
                    }
                }
            }

            // 3. Live preview + quick tests.
            preview()
            Text(
                text = status.activeLabel ?: "${battery.pct}% · ${batteryLabel(battery)}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(onClick = onPreviewCurrent, modifier = Modifier.weight(1f)) {
                    Text("Probar ${battery.pct}%")
                }
                OutlinedButton(onClick = onPreviewFull, modifier = Modifier.weight(1f)) {
                    Text("Simular 100%")
                }
            }

            // 4. Settings, grouped by what they change.
            SectionCard(title = "Cuándo se enciende") {
                Text(
                    "Siempre al conectar el cargador. Además:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text("Cada vez que suba", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Nunca", 5 to "5%", 10 to "10%", 20 to "20%").forEach { (step, label) ->
                        FilterChip(
                            selected = settings.milestoneStep == step,
                            onClick = { onUpdateSettings { it.copy(milestoneStep = step) } },
                            label = { Text(label) },
                        )
                    }
                }
                SettingSwitch("Al llegar a 100% / límite de carga", settings.notifyOnComplete) { v ->
                    onUpdateSettings { it.copy(notifyOnComplete = v) }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text("Al dejarlo boca abajo", style = MaterialTheme.typography.labelLarge)
                Text(
                    "Nothing OS ya enciende sus Glyphs al girarlo; elige si la batería va antes, después o no se muestra.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FlipPeekMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.flipPeek == mode,
                            onClick = { onUpdateSettings { it.copy(flipPeek = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text("Gesto boca abajo (pantalla apagada)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TriggerMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.triggerMode == mode,
                            onClick = { onUpdateSettings { it.copy(triggerMode = mode) } },
                            label = { Text(mode.label) },
                        )
                    }
                }
                Text("Sensibilidad", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NudgeSensitivity.entries.forEach { level ->
                        FilterChip(
                            selected = settings.nudgeSensitivity == level,
                            onClick = { onUpdateSettings { it.copy(nudgeSensitivity = level) } },
                            label = { Text(level.label) },
                        )
                    }
                }
            }

            SectionCard(title = "Aspecto") {
                SettingSlider(
                    label = "Brillo: ${settings.dayBrightnessPct}%",
                    value = settings.dayBrightnessPct.toFloat(),
                    range = 10f..100f,
                ) { v -> onUpdateSettings { it.copy(dayBrightnessPct = v.roundToInt()) } }
                SettingSlider(
                    label = "Duración: ${settings.displayDurationSec} s",
                    value = settings.displayDurationSec.toFloat(),
                    range = 2f..10f,
                    steps = 7,
                ) { v -> onUpdateSettings { it.copy(displayDurationSec = v.roundToInt()) } }
                SettingSwitch("Barrido de entrada", settings.sweepAnimation) { v ->
                    onUpdateSettings { it.copy(sweepAnimation = v) }
                }
                SettingSwitch("Punta respirando (más rápida en carga rápida)", settings.pulseTip) { v ->
                    onUpdateSettings { it.copy(pulseTip = v) }
                }
            }

            SectionCard(title = "Modo noche") {
                SettingSwitch("Bajar brillo de noche o con poca luz", settings.nightModeEnabled) { v ->
                    onUpdateSettings { it.copy(nightModeEnabled = v) }
                }
                if (settings.nightModeEnabled) {
                    SettingSlider(
                        label = "Brillo nocturno: ${settings.nightBrightnessPct}%",
                        value = settings.nightBrightnessPct.toFloat(),
                        range = 5f..60f,
                    ) { v -> onUpdateSettings { it.copy(nightBrightnessPct = v.roundToInt()) } }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        HourStepper("Desde", settings.nightStartHour) { h ->
                            onUpdateSettings { it.copy(nightStartHour = h) }
                        }
                        HourStepper("Hasta", settings.nightEndHour) { h ->
                            onUpdateSettings { it.copy(nightEndHour = h) }
                        }
                    }
                }
            }

            // 5. Diagnostics, out of the way.
            SectionCard(title = "Diagnóstico") {
                val glyphText = when {
                    status.isRegistered -> "conectado (23111)"
                    status.isBound -> "enlazado, sin registrar"
                    else -> "sin enlazar (simulador)"
                }
                DiagLine("Glyph SDK: $glyphText")
                DiagLine("Servicio: ${if (status.isServiceRunning) "activo" else "detenido"}")
                DiagLine("${battery.currentMa} mA · ${"%.1f".format(battery.temperatureC)} °C")
                if (status.lastTapPeakMs2 > 0f) {
                    val threshold = if (settings.triggerMode == TriggerMode.DOUBLE_TAP) {
                        settings.nudgeSensitivity.tapThresholdMs2
                    } else {
                        settings.nudgeSensitivity.nudgeThresholdMs2
                    }
                    DiagLine("Último pico: %.2f m/s² (umbral %.2f)".format(status.lastTapPeakMs2, threshold))
                }
                DiagLine("Optimización de batería: ${if (isBatteryExempt) "sin restricciones" else "activa"}")
                if (!isBatteryExempt) {
                    OutlinedButton(onClick = onOpenBatterySettings) { Text("Quitar restricción de batería") }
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
private fun DiagLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun SettingSwitch(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(text = label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun SettingSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int = 0,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(text = label, style = MaterialTheme.typography.bodySmall)
        Slider(value = value, onValueChange = onValueChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun HourStepper(
    label: String,
    hour: Int,
    onHourChange: (Int) -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$label %02d:00".format(hour), style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { onHourChange((hour + 23) % 24) }) { Text("-") }
            OutlinedButton(onClick = { onHourChange((hour + 1) % 24) }) { Text("+") }
        }
    }
}

private fun batteryLabel(b: BatterySnapshot): String = when {
    !b.isPlugged -> "Sin cable"
    b.pct >= 100 -> "Completa"
    b.isFullOrLimit -> "Límite alcanzado"
    b.isFastCharging -> "Carga rápida"
    else -> "Cargando"
}
