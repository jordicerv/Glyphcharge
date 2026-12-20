package com.example.glyphcharge.sensor

/**
 * Keeps an ambient light reading that is still meaningful when the phone lies face down.
 *
 * The light sensor sits on the front, so face down it reads ~0 lux whatever the room is like.
 * While face up we remember the last [windowMs] of samples; when the phone turns face down we
 * freeze the brightest of them (the flip itself already darkens the sensor) and use it until
 * the phone is face up again.
 */
class AmbientLightTracker(private val windowMs: Long = 2_000L) {

    private val samples = ArrayDeque<Pair<Long, Float>>()
    private var faceDown = false
    private var frozenLux: Float? = null

    /** Lux to use for brightness decisions, or null when nothing trustworthy is known. */
    val currentLux: Float?
        get() = if (faceDown) frozenLux else samples.lastOrNull()?.second

    fun onLux(lux: Float, nowMs: Long) {
        if (faceDown) return
        samples.addLast(nowMs to lux)
        trim(nowMs)
    }

    fun onFaceDownChanged(isFaceDown: Boolean, nowMs: Long) {
        if (isFaceDown == faceDown) return
        if (isFaceDown) {
            trim(nowMs)
            frozenLux = samples.maxOfOrNull { it.second }
        } else {
            frozenLux = null
            samples.clear()
        }
        faceDown = isFaceDown
    }

    fun reset() {
        samples.clear()
        faceDown = false
        frozenLux = null
    }

    // The light sensor reports on change only, so keep the newest sample older than the window:
    // it is the value that was in effect when the window started.
    private fun trim(nowMs: Long) {
        while (samples.size > 1 && samples[1].first <= nowMs - windowMs) {
            samples.removeFirst()
        }
    }
}
