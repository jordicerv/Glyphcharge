package com.example.glyphcharge.glyph

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphException
import com.nothing.ketchum.GlyphManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Slow-changing state for the UI. Animation frames live apart in [GlyphController.frame]. */
data class GlyphUiStatus(
    val isBound: Boolean = false,
    val isRegistered: Boolean = false,
    val isShowing: Boolean = false,
    val isServiceRunning: Boolean = false,
    val activeLabel: String? = null,
    val lastError: String? = null,
    val lastTapPeakMs2: Float = 0f,
)

/**
 * Single owner of GlyphManager and frame animations for Nothing Phone (2a) (26 channels).
 * Everything that touches the SDK runs on one HandlerThread, so state needs no locks.
 * LEDs are zeroed before closeSession(), and the SDK is unbound when neither the service
 * nor a screen needs it.
 */
class GlyphController private constructor(private val appContext: Context) {

    private data class BatteryRequest(
        val pct: Int,
        val maxBrightness: Int,
        val durationMs: Long,
        val isFastCharging: Boolean,
        val isComplete: Boolean,
        val sweep: Boolean,
        val pulseTip: Boolean,
        val label: String,
    )

    private val animatorThread = HandlerThread("GlyphAnimator").apply { start() }
    private val animatorHandler = Handler(animatorThread.looper)

    // Keeps the CPU awake while a frame sequence is running, so the LEDs never freeze on.
    private val animWakeLock = appContext.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Glyphcharge:animation")
        .apply { setReferenceCounted(false) }

    private val _status = MutableStateFlow(GlyphUiStatus())
    val status: StateFlow<GlyphUiStatus> = _status.asStateFlow()

    private val _frame = MutableStateFlow(GlyphHardware.OFF_FRAME)
    /** Current LED frame (also mirrored in simulator mode), updated at ~25 fps while showing. */
    val frame: StateFlow<IntArray> = _frame.asStateFlow()

    // Fields below are only touched on animatorThread; @Volatile ones are also read elsewhere.
    private var gm: GlyphManager? = null
    private var initCalled = false
    private var serviceConnected = false
    private var sessionOpen = false
    private var uiAttachedCount = 0
    private var activeGeneration = 0L

    @Volatile
    private var serviceRegistered = false

    @Volatile
    private var lastHideMs = 0L

    /** Request waiting for the SDK connection; dropped when its simulated run ends. */
    @Volatile
    private var pendingRequest: BatteryRequest? = null

    val isShowing: Boolean get() = _status.value.isShowing
    val hasPending: Boolean get() = pendingRequest != null
    val lastHideElapsedMs: Long get() = lastHideMs

    private val callback = object : GlyphManager.Callback {
        override fun onServiceConnected(name: ComponentName?) {
            animatorHandler.post {
                serviceConnected = true
                val ok = tryRegisterLocked()
                if (ok) {
                    pendingRequest?.let { req ->
                        pendingRequest = null
                        startBatteryAnimation(req, allowRetry = true)
                    }
                } else {
                    pendingRequest = null
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            animatorHandler.post {
                Log.w(TAG, "GlyphService desconectado")
                activeGeneration++
                animatorHandler.removeCallbacksAndMessages(FRAME_TOKEN)
                serviceConnected = false
                serviceRegistered = false
                sessionOpen = false
                markHiddenLocked()
                _status.update { it.copy(isBound = false, isRegistered = false) }
            }
        }
    }

    fun attachUi() {
        animatorHandler.post {
            uiAttachedCount++
            ensureBoundLocked()
        }
    }

    fun detachUi() {
        animatorHandler.post {
            if (uiAttachedCount > 0) uiAttachedCount--
            unbindIfIdleLocked()
        }
    }

    fun ensureBound() {
        animatorHandler.post { ensureBoundLocked() }
    }

    fun setServiceRunning(running: Boolean) {
        _status.update { it.copy(isServiceRunning = running) }
    }

    fun updateLastTapPeak(peakMs2: Float) {
        _status.update { it.copy(lastTapPeakMs2 = peakMs2) }
    }

    fun playBatteryBar(
        pct: Int,
        settings: GlyphSettings,
        maxBrightness: Int,
        isFastCharging: Boolean,
        isComplete: Boolean,
        delayMs: Long = 0L,
        label: String = if (isComplete) "Carga completa ($pct%)" else "Batería $pct%",
        durationMs: Long = settings.displayDurationSec * 1_000L,
    ) {
        val req = BatteryRequest(
            pct = pct.coerceIn(0, 100),
            maxBrightness = maxBrightness.coerceIn(0, GlyphHardware.MAX_BRIGHTNESS),
            durationMs = durationMs.coerceAtLeast(MIN_DURATION_MS),
            isFastCharging = isFastCharging,
            isComplete = isComplete,
            sweep = settings.sweepAnimation && !isComplete,
            pulseTip = settings.pulseTip,
            label = label,
        )
        val run = Runnable {
            ensureBoundLocked()
            // Connected but not registered (e.g. debug mode was re-enabled): try again now.
            if (!serviceRegistered && serviceConnected) tryRegisterLocked()
            if (serviceRegistered) {
                pendingRequest = null
                startBatteryAnimation(req, allowRetry = true)
            } else {
                // Only wait for the SDK if it is still connecting; otherwise just simulate.
                pendingRequest = if (initCalled && !serviceConnected) req else null
                startSimulatorOnly(req)
            }
        }
        animatorHandler.removeCallbacksAndMessages(FRAME_TOKEN)
        animatorHandler.postAtTime(run, FRAME_TOKEN, SystemClock.uptimeMillis() + delayMs.coerceAtLeast(0L))
    }

    fun turnOffNow() {
        pendingRequest = null
        animatorHandler.post {
            activeGeneration++
            animatorHandler.removeCallbacksAndMessages(FRAME_TOKEN)
            turnOffAndCloseLocked()
            unbindIfIdleLocked()
        }
    }

    fun unbindIfIdle() {
        animatorHandler.post { unbindIfIdleLocked() }
    }

    private fun ensureBoundLocked() {
        if (initCalled) return
        try {
            val manager = GlyphManager.getInstance(appContext)
            gm = manager
            manager.init(callback)
            initCalled = true
            Log.i(TAG, "GlyphManager.init() lanzado")
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo iniciar GlyphManager", e)
            _status.update { it.copy(lastError = e.message ?: "Error al iniciar GlyphManager") }
        }
    }

    private fun tryRegisterLocked(): Boolean {
        val manager = gm ?: return false
        val ok = try {
            manager.register(Glyph.DEVICE_23111)
        } catch (e: Exception) {
            Log.e(TAG, "Error registrando Glyph SDK", e)
            false
        }
        Log.i(TAG, "register(DEVICE_23111)=$ok")
        serviceRegistered = ok
        _status.update {
            it.copy(
                isBound = true,
                isRegistered = ok,
                lastError = if (ok) null else REGISTER_FAILED_MSG,
            )
        }
        return ok
    }

    private fun unbindIfIdleLocked() {
        if (_status.value.isServiceRunning || uiAttachedCount > 0) return
        if (isShowing || pendingRequest != null) return // finish the current run first
        if (!initCalled) return
        activeGeneration++
        animatorHandler.removeCallbacksAndMessages(FRAME_TOKEN)
        turnOffAndCloseLocked()
        try {
            gm?.unInit()
            Log.i(TAG, "GlyphManager.unInit() completado")
        } catch (e: Exception) {
            Log.w(TAG, "Error en unInit()", e)
        }
        initCalled = false
        serviceConnected = false
        serviceRegistered = false
        _status.update { it.copy(isBound = false, isRegistered = false) }
    }

    private fun startBatteryAnimation(req: BatteryRequest, allowRetry: Boolean) {
        animatorHandler.removeCallbacksAndMessages(FRAME_TOKEN)
        val gen = ++activeGeneration
        val manager = gm ?: return

        if (!sessionOpen) {
            try {
                manager.openSession()
                sessionOpen = true
                Log.i(TAG, "Sesión Glyph abierta para '${req.label}'")
            } catch (e: GlyphException) {
                sessionOpen = false
                if (allowRetry) {
                    Log.w(TAG, "openSession() falló; reintentando en ${RETRY_DELAY_MS}ms", e)
                    animatorHandler.postAtTime(
                        { if (gen == activeGeneration) startBatteryAnimation(req, allowRetry = false) },
                        FRAME_TOKEN,
                        SystemClock.uptimeMillis() + RETRY_DELAY_MS,
                    )
                    return
                }
                Log.e(TAG, "openSession() falló tras reintento", e)
                markHiddenLocked()
                _status.update { it.copy(lastError = e.message ?: "No se pudo abrir sesión Glyph") }
                return
            }
        }

        animWakeLock.acquire(req.durationMs + WAKE_LOCK_MARGIN_MS)
        _status.update { it.copy(isShowing = true, activeLabel = req.label, lastError = null) }
        runFrames(req, gen, sendToHardware = { frame -> manager.setFrameColors(frame) })
    }

    private fun startSimulatorOnly(req: BatteryRequest) {
        animatorHandler.removeCallbacksAndMessages(FRAME_TOKEN)
        val gen = ++activeGeneration
        Log.i(TAG, "SDK no registrado: '${req.label}' solo se simula en pantalla")
        _status.update { it.copy(isShowing = true, activeLabel = "${req.label} (simulado)") }
        runFrames(req, gen, sendToHardware = null)
    }

    /**
     * Frame loop shared by the real LEDs and the on-screen simulator, in two phases:
     *
     * 1. Show (0 … durationMs): the entry sweep fills the C arc up to the level, then it holds.
     * 2. Exit (durationMs … + exitMs): the level retracts from the top down to C_1 with the same
     *    speed curve as the entry sweep. As soon as no whole segment is left, the LEDs are zeroed
     *    and the session is closed: the ease-out tail would otherwise keep a dim C_1 lit for a
     *    couple hundred ms. The SDK only offers setFrameColors(), so this is just more frames.
     *
     * Every frame is posted with FRAME_TOKEN and checks the generation, so turnOffNow() (lift,
     * unplug, flip, onDestroy), a new request or an SDK disconnect stop it at once, including in
     * the middle of the exit; no frame is ever sent on a closed session. isShowing stays true until
     * the LEDs are really off, so gestures stay blocked and the cooldown starts after the exit.
     */
    private fun runFrames(req: BatteryRequest, gen: Long, sendToHardware: ((IntArray) -> Unit)?) {
        val startMs = SystemClock.elapsedRealtime()
        val sweepMs = if (req.sweep) SWEEP_DURATION_MS.coerceAtMost(req.durationMs / 2) else 0L
        val exitMs = SWEEP_DURATION_MS.coerceAtMost(req.durationMs / 2)
        val animatePulse = req.pulseTip || req.isFastCharging || req.isComplete

        fun finish() {
            if (sendToHardware != null) {
                turnOffAndCloseLocked()
            } else {
                if (pendingRequest == req) pendingRequest = null
                markHiddenLocked()
            }
            unbindIfIdleLocked()
        }

        fun tick() {
            if (gen != activeGeneration) return
            val elapsed = SystemClock.elapsedRealtime() - startMs
            if (elapsed >= req.durationMs + exitMs) {
                finish()
                return
            }

            val shownPct = if (elapsed < req.durationMs) {
                GlyphFrameRenderer.computeSweepPct(elapsed, sweepMs, req.pct)
            } else {
                val retractPct = GlyphFrameRenderer.computeRetractPct(elapsed - req.durationMs, exitMs, req.pct)
                if (GlyphFrameRenderer.fullSegmentsFor(retractPct) == 0) {
                    finish()
                    return
                }
                retractPct
            }
            val frame = GlyphFrameRenderer.computeBatteryFrame(
                pct = shownPct,
                maxBrightness = req.maxBrightness,
                isComplete = req.isComplete,
                pulseFactor = if (animatePulse) {
                    GlyphFrameRenderer.computePulseFactor(elapsed, if (req.isFastCharging) 900L else 1_400L)
                } else {
                    1f
                },
                pulseTip = req.pulseTip,
            )

            if (sendToHardware != null) {
                if (!sessionOpen) return // never send a frame on a closed session
                try {
                    sendToHardware(frame)
                } catch (e: GlyphException) {
                    Log.e(TAG, "Error enviando frame Glyph", e)
                    _status.update { it.copy(lastError = e.message ?: "Error enviando frame") }
                    finish()
                    return
                }
            }
            _frame.value = frame
            animatorHandler.postAtTime({ tick() }, FRAME_TOKEN, SystemClock.uptimeMillis() + FRAME_INTERVAL_MS)
        }

        tick()
    }

    private fun turnOffAndCloseLocked() {
        val manager = gm
        if (sessionOpen && manager != null) {
            try {
                manager.setFrameColors(GlyphHardware.OFF_FRAME)
            } catch (e: Exception) {
                Log.e(TAG, "Error limpiando LEDs", e)
            }
            try {
                manager.closeSession()
                Log.i(TAG, "Sesión Glyph cerrada")
            } catch (e: Exception) {
                Log.e(TAG, "Error cerrando sesión", e)
            }
        }
        sessionOpen = false
        markHiddenLocked()
    }

    private fun markHiddenLocked() {
        if (animWakeLock.isHeld) animWakeLock.release()
        // Only a real hide starts the gesture cooldown; a no-op turn-off (e.g. on flip) must not.
        if (_status.value.isShowing) lastHideMs = SystemClock.elapsedRealtime()
        _frame.value = GlyphHardware.OFF_FRAME
        _status.update { it.copy(isShowing = false, activeLabel = null) }
    }

    companion object {
        private const val TAG = "GlyphController"
        private const val FRAME_INTERVAL_MS = 40L
        private const val SWEEP_DURATION_MS = 550L
        private const val RETRY_DELAY_MS = 300L
        private const val WAKE_LOCK_MARGIN_MS = 2_000L
        private const val MIN_DURATION_MS = 800L

        private val FRAME_TOKEN = Any()

        private const val REGISTER_FAILED_MSG =
            "El SDK de Glyph rechazó el registro. Con la clave 'test' hace falta el modo depuración " +
                "(adb shell settings put global nt_glyph_interface_debug_enable 1), que caduca a las 48 h."

        @Volatile
        private var instance: GlyphController? = null

        fun getInstance(context: Context): GlyphController =
            instance ?: synchronized(this) {
                instance ?: GlyphController(context.applicationContext).also { instance = it }
            }
    }
}
