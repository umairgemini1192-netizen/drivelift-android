package com.drivelift.app.feature.edgelight

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.PowerManager
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Wake screen for alerts (owner request, 23 December 2026: "add it"). When the switch is on and a
 * call or message alert arrives with the screen off, the screen turns on for a few seconds so the
 * edge light can draw, then Android lets it sleep again. It never wakes the phone face down, in a
 * pocket (proximity near) or during Do Not Disturb. Nothing else is shown beyond what Android's own
 * lock screen already shows.
 */
object EdgeLightWakePolicy {
    /** A phone lying face down has gravity pulling out of the screen (z strongly negative). */
    const val FACE_DOWN_Z = -7f

    fun shouldWake(
        enabled: Boolean,
        screenOn: Boolean,
        dndQuiet: Boolean,
        proximityNear: Boolean?,
        gravityZ: Float?,
    ): Boolean {
        if (!enabled || screenOn || dndQuiet) return false
        if (proximityNear == true) return false
        if (gravityZ != null && gravityZ <= FACE_DOWN_Z) return false
        return true
    }

    /** A proximity reading counts as near when it is below the sensor's own range (most report 0 or 5 cm). */
    fun isNear(distanceCm: Float, maxRangeCm: Float): Boolean = distanceCm < maxRangeCm && distanceCm < 5f
}

class EdgeLightWaker(context: Context) {
    private val app = context.applicationContext
    private val sensors = app.getSystemService(SensorManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)

    /** Reads the sensors once and wakes the screen if [EdgeLightWakePolicy] allows. Returns true if it woke. */
    suspend fun wakeIfAllowed(enabled: Boolean, dndQuiet: Boolean): Boolean {
        val screenOn = power?.isInteractive ?: true
        if (!EdgeLightWakePolicy.shouldWake(enabled, screenOn, dndQuiet, proximityNear = null, gravityZ = null)) return false
        val near = readOnce(Sensor.TYPE_PROXIMITY)?.let { (v, range) -> EdgeLightWakePolicy.isNear(v, range) }
        val z = readOnce(Sensor.TYPE_ACCELEROMETER, axis = 2)?.first
        if (!EdgeLightWakePolicy.shouldWake(enabled, power?.isInteractive ?: true, dndQuiet, near, z)) return false
        return runCatching {
            @Suppress("DEPRECATION")
            val lock = power?.newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
                "DriveLift:EdgeLightAlert",
            ) ?: return false
            lock.acquire(Tokens.EdgeLight.WAKE_HOLD_MS)
            true
        }.getOrDefault(false)
    }

    /** One reading of [type] (value on [axis] and the sensor's max range), or null with no sensor or no reading in time. */
    private suspend fun readOnce(type: Int, axis: Int = 0): Pair<Float, Float>? {
        val manager = sensors ?: return null
        val sensor = manager.getDefaultSensor(type) ?: return null
        return withTimeoutOrNull(Tokens.EdgeLight.WAKE_SENSOR_TIMEOUT_MS) {
            suspendCancellableCoroutine { cont ->
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        manager.unregisterListener(this)
                        if (cont.isActive) cont.resume(event.values.getOrElse(axis) { 0f } to sensor.maximumRange)
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_FASTEST)
                cont.invokeOnCancellation { manager.unregisterListener(listener) }
            }
        }
    }
}
