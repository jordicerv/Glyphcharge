package com.example.glyphcharge

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.glyphcharge.battery.BatteryEventTracker
import com.example.glyphcharge.battery.BatteryReader
import com.example.glyphcharge.battery.BatterySnapshot
import com.example.glyphcharge.battery.BatteryTrigger
import com.example.glyphcharge.data.SettingsRepository
import com.example.glyphcharge.glyph.GlyphController
import com.example.glyphcharge.glyph.GlyphFrameRenderer
import com.example.glyphcharge.sensor.AmbientLightTracker
import com.example.glyphcharge.sensor.FaceDownState
import com.example.glyphcharge.sensor.MotionAction
import com.example.glyphcharge.sensor.MotionTriggerStateMachine
import java.util.Calendar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach

/**
 * Runs for as long as the indicator is enabled (started by the app, at boot and after updates).
 *
 * Android does not deliver ACTION_POWER_CONNECTED to manifest receivers, so the only reliable way
 * to react to the charger is a receiver registered here, at runtime. Plug/unplug is detected from
 * ACTION_BATTERY_CHANGED transitions. Sensors and the wake lock are used only while plugged in
 * with the screen off, so the idle cost of the service is one ongoing notification.
 */
class GlyphChargeService : Service(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private lateinit var settingsRepo: SettingsRepository
    private lateinit var glyphController: GlyphController
    private lateinit var powerManager: PowerManager
    private lateinit var sensorManager: SensorManager
    private lateinit var sensorWakeLock: PowerManager.WakeLock

    private var accelerometer: Sensor? = null
    private var lightSensor: Sensor? = null
    private var accelActive = false
    private var lightActive = false

    private val batteryTracker = BatteryEventTracker()
    private val motionMachine = MotionTriggerStateMachine()
    private val lightTracker = AmbientLightTracker()

    private var started = false
    private var isPlugged = false
    private var lastExplicitShowMs = -1L
    private var lastReportedPeak = 0f
    private var lastImpulseLogMs = 0L
    private var lastNotifText: String? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_ON, Intent.ACTION_SCREEN_OFF -> updateSensors()
                Intent.ACTION_BATTERY_CHANGED -> onBatteryChanged(intent)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepo = SettingsRepository.getInstance(this)
        glyphController = GlyphController.getInstance(this)
        powerManager = getSystemService(PowerManager::class.java)
        sensorManager = getSystemService(SensorManager::class.java)
        sensorWakeLock = powerManager
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Glyphcharge:sensors")
            .apply { setReferenceCounted(false) }
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        lightSensor = sensorManager.getDefaultSensor(Sensor.TYPE_LIGHT)

        createNotificationChannel()
        val snapshot = BatteryReader.read(this)
        if (!promoteToForeground(snapshot)) {
            Log.i(TAG, "stopSelf: promoteToForeground falló")
            stopSelf()
            return
        }
        started = true

        isPlugged = snapshot?.isPlugged == true
        snapshot?.let { batteryTracker.seed(it, settingsRepo.settings.value.milestoneStep) }

        glyphController.setServiceRunning(true)
        glyphController.ensureBound()
        settingsRepo.recordBgStartError(null)

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        // The sticky BATTERY_CHANGED is delivered right away; it matches isPlugged, so no flash.
        ContextCompat.registerReceiver(this, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

        settingsRepo.settings
            .onEach { settings ->
                if (!settings.enabled) {
                    Log.i(TAG, "stopSelf: indicador desactivado en ajustes")
                    stopSelf()
                } else {
                    updateSensors()
                }
            }
            .launchIn(scope)

        Log.i(TAG, "GlyphChargeService creado (enchufado=$isPlugged)")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!started) return START_NOT_STICKY
        when (intent?.action) {
            ACTION_DISABLE -> {
                // The settings flow stops the service.
                settingsRepo.update { it.copy(enabled = false) }
                return START_NOT_STICKY
            }

            ACTION_SHOW_NOW -> {
                BatteryReader.read(this)?.let { snapshot ->
                    lastExplicitShowMs = SystemClock.elapsedRealtime()
                    showBatteryIndicator(snapshot)
                }
            }
        }
        // Sticky: if the process is killed, Android brings the indicator back.
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Log.i(TAG, "GlyphChargeService destruido")
        scope.cancel()
        if (started) {
            setAccelActive(false)
            setLightActive(false)
            try {
                unregisterReceiver(systemReceiver)
            } catch (_: IllegalArgumentException) {
            }
            glyphController.turnOffNow()
            glyphController.setServiceRunning(false)
            glyphController.unbindIfIdle()
        }
        super.onDestroy()
    }

    private fun onBatteryChanged(intent: Intent) {
        val snapshot = BatteryReader.read(this, intent) ?: return
        val settings = settingsRepo.settings.value
        updateNotificationIfChanged(snapshot)

        if (snapshot.isPlugged != isPlugged) {
            isPlugged = snapshot.isPlugged
            Log.i(TAG, if (isPlugged) "Cargador conectado" else "Cargador desconectado")
            if (isPlugged) {
                batteryTracker.seed(snapshot, settings.milestoneStep)
                lastExplicitShowMs = SystemClock.elapsedRealtime()
                // Brief delay lets Nothing OS finish its own plug-in flash before we open a session.
                showBatteryIndicator(snapshot, delayMs = PLUG_IN_DELAY_MS)
            } else {
                glyphController.turnOffNow()
            }
            updateSensors()
            return
        }

        if (!isPlugged) return
        val trigger = batteryTracker.onUpdate(snapshot, settings.milestoneStep)
        if (powerManager.isInteractive) return
        if (motionMachine.state == FaceDownState.SETTLING_AFTER_FLIP) return

        when (trigger) {
            BatteryTrigger.COMPLETE -> if (settings.notifyOnComplete) showBatteryIndicator(snapshot)
            BatteryTrigger.MILESTONE -> showBatteryIndicator(snapshot)
            BatteryTrigger.NONE -> Unit
        }
    }

    private fun showBatteryIndicator(
        snapshot: BatterySnapshot,
        delayMs: Long = 0L,
        customPrefix: String? = null,
        durationMs: Long? = null,
    ) {
        val settings = settingsRepo.settings.value
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val brightness = GlyphFrameRenderer.effectiveBrightness(settings, hour, lightTracker.currentLux)
        val isComplete = snapshot.pct >= 100 || snapshot.isFullOrLimit
        val label = customPrefix ?: when {
            isComplete && snapshot.pct < 100 -> "Límite alcanzado (${snapshot.pct}%)"
            isComplete -> "Carga completa (100%)"
            snapshot.isFastCharging -> "Carga rápida (${snapshot.pct}%)"
            snapshot.isPlugged -> "Cargando (${snapshot.pct}%)"
            else -> "Batería (${snapshot.pct}%)"
        }
        glyphController.playBatteryBar(
            pct = snapshot.pct,
            settings = settings,
            maxBrightness = brightness,
            isFastCharging = snapshot.isFastCharging,
            isComplete = isComplete,
            delayMs = delayMs,
            label = label,
            durationMs = durationMs ?: (settings.displayDurationSec * 1_000L),
        )
    }

    private fun updateSensors() {
        val settings = settingsRepo.settings.value
        val active = started && settings.enabled && isPlugged
        val screenOff = !powerManager.isInteractive
        setAccelActive(active && screenOff)
        // Light runs with the screen on too, so a reading exists before the phone is turned over.
        setLightActive(active && settings.nightModeEnabled)
    }

    // Gestures need samples while the screen is off, and accelerometer events are not delivered
    // while the CPU is suspended. Held only while plugged in with the screen off.
    @SuppressLint("WakelockTimeout")
    private fun setAccelActive(enable: Boolean) {
        val sensor = accelerometer ?: return
        if (enable && !accelActive) {
            motionMachine.reset()
            sensorWakeLock.acquire()
            // ~50 Hz so crisp casing taps (15-50 ms) aren't missed.
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
            accelActive = true
            Log.i(TAG, "Acelerómetro activo (SENSOR_DELAY_GAME) + wake lock")
        } else if (!enable && accelActive) {
            sensorManager.unregisterListener(this, sensor)
            if (sensorWakeLock.isHeld) sensorWakeLock.release()
            motionMachine.reset()
            lightTracker.onFaceDownChanged(false, SystemClock.elapsedRealtime())
            accelActive = false
            Log.i(TAG, "Acelerómetro desactivado")
        }
    }

    private fun setLightActive(enable: Boolean) {
        val sensor = lightSensor ?: return
        if (enable && !lightActive) {
            sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
            lightActive = true
        } else if (!enable && lightActive) {
            sensorManager.unregisterListener(this, sensor)
            lightActive = false
            lightTracker.reset()
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_LIGHT -> lightTracker.onLux(event.values[0], SystemClock.elapsedRealtime())
            Sensor.TYPE_ACCELEROMETER -> onAccelerometer(event)
        }
    }

    private fun onAccelerometer(event: SensorEvent) {
        val settings = settingsRepo.settings.value
        if (!settings.enabled || !isPlugged) return
        val now = SystemClock.elapsedRealtime()
        val prevState = motionMachine.state
        val action = motionMachine.onSample(
            x = event.values[0],
            y = event.values[1],
            z = event.values[2],
            nowMs = now,
            mode = settings.triggerMode,
            tapThresholdMs2 = settings.nudgeSensitivity.tapThresholdMs2,
            nudgeThresholdMs2 = settings.nudgeSensitivity.nudgeThresholdMs2,
            flipPeekDelayMs = settings.flipPeek.delayMs,
            isShowing = glyphController.isShowing,
            isPending = glyphController.hasPending,
            lastHideMs = glyphController.lastHideElapsedMs,
            lastExplicitShowMs = lastExplicitShowMs,
        )
        if (motionMachine.state != prevState) {
            Log.i(TAG, "Estado orientación: $prevState -> ${motionMachine.state}")
            lightTracker.onFaceDownChanged(motionMachine.state != FaceDownState.NOT_FACE_DOWN, now)
        }
        if (motionMachine.lastPeakMs2 != lastReportedPeak) {
            lastReportedPeak = motionMachine.lastPeakMs2
            glyphController.updateLastTapPeak(lastReportedPeak)
            Log.i(TAG, "Golpe sobre umbral: %.2f m/s²".format(lastReportedPeak))
        }
        // At most once a second: the biggest impulse while armed, to tune tap thresholds.
        if (now - lastImpulseLogMs >= 1_000L) {
            lastImpulseLogMs = now
            val maxImpulse = motionMachine.takeArmedMaxImpulse()
            if (maxImpulse >= IMPULSE_LOG_MIN_MS2) {
                Log.i(TAG, "Impulso máx. último segundo: %.2f m/s² (umbral toque %.2f)"
                    .format(maxImpulse, settings.nudgeSensitivity.tapThresholdMs2))
            }
        }
        if (action != MotionAction.None) {
            Log.i(TAG, "Acción de movimiento: $action (showing=${glyphController.isShowing})")
        }
        when (action) {
            MotionAction.CancelActive -> glyphController.turnOffNow()
            MotionAction.TriggerFlipPeek -> {
                val snapshot = BatteryReader.read(this) ?: return
                lastExplicitShowMs = now
                showBatteryIndicator(
                    snapshot,
                    customPrefix = "Boca abajo (${snapshot.pct}%)",
                    durationMs = settings.flipPeek.durationMs,
                )
            }

            MotionAction.TriggerPeek -> {
                val snapshot = BatteryReader.read(this) ?: return
                showBatteryIndicator(snapshot)
            }

            MotionAction.None -> Unit
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun promoteToForeground(snapshot: BatterySnapshot?): Boolean {
        return try {
            val notification = buildNotification(snapshot)
            ServiceCompat.startForeground(
                this,
                NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
            lastNotifText = formatNotifText(snapshot)
            true
        } catch (e: IllegalStateException) {
            Log.e(TAG, "No se pudo promover a foreground service", e)
            settingsRepo.recordBgStartError("Android bloqueó el servicio (${e.message ?: "restringido"}). Abre la app para reactivarlo.")
            false
        } catch (e: SecurityException) {
            Log.e(TAG, "Permiso denegado para foreground service", e)
            settingsRepo.recordBgStartError("Permiso denegado para el servicio en primer plano.")
            false
        }
    }

    private fun updateNotificationIfChanged(snapshot: BatterySnapshot) {
        val text = formatNotifText(snapshot)
        if (text == lastNotifText) return
        lastNotifText = text
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(snapshot))
    }

    private fun formatNotifText(snapshot: BatterySnapshot?): String {
        if (snapshot == null) return "Listo para mostrar la carga en Glyph"
        return when {
            !snapshot.isPlugged -> "En espera · se mostrará al conectar el cargador"
            snapshot.pct >= 100 -> "100% · Carga completa"
            snapshot.isFullOrLimit -> "${snapshot.pct}% · Límite de carga alcanzado"
            snapshot.isFastCharging -> "${snapshot.pct}% · Carga rápida"
            else -> "${snapshot.pct}% · Cargando"
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Indicador de carga Glyph",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Necesaria para detectar el cargador con la app cerrada"
            setShowBadge(false)
            enableVibration(false)
            enableLights(false)
            setSound(null, null)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(snapshot: BatterySnapshot?): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val showIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, GlyphChargeService::class.java).setAction(ACTION_SHOW_NOW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disableIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, GlyphChargeService::class.java).setAction(ACTION_DISABLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_charging)
            .setContentTitle("Glyph Charge")
            .setContentText(formatNotifText(snapshot))
            .setContentIntent(openIntent)
            .addAction(0, "Mostrar", showIntent)
            .addAction(0, "Desactivar", disableIntent)
            .setOngoing(true)
            .setSilent(true)
            .build()
    }

    companion object {
        private const val TAG = "GlyphChargeService"
        private const val CHANNEL_ID = "glyph_charge_channel_v3"
        private const val NOTIF_ID = 2001
        private const val PLUG_IN_DELAY_MS = 250L
        private const val IMPULSE_LOG_MIN_MS2 = 0.3f

        const val ACTION_SHOW_NOW = "com.example.glyphcharge.ACTION_SHOW_NOW"
        const val ACTION_DISABLE = "com.example.glyphcharge.ACTION_DISABLE"

        /** Starts the service if the indicator is enabled. Safe to call repeatedly. */
        fun startIfEnabled(context: Context): Boolean {
            val repo = SettingsRepository.getInstance(context)
            if (!repo.settings.value.enabled) return false
            return try {
                ContextCompat.startForegroundService(context, Intent(context, GlyphChargeService::class.java))
                true
            } catch (e: IllegalStateException) {
                Log.e(TAG, "Android bloqueó el arranque del servicio", e)
                repo.recordBgStartError("Android bloqueó el arranque del servicio. Abre la app para reactivarlo.")
                false
            } catch (e: SecurityException) {
                Log.e(TAG, "Permiso denegado al arrancar el servicio", e)
                repo.recordBgStartError("Permiso denegado al arrancar el servicio.")
                false
            }
        }
    }
}
