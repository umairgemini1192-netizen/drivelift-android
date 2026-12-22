package com.drivelift.app.feature.cockpit.hardware

import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Averages the battery's drain over time for the "time left" estimate (owner report,
 * 23 December 2026 PKT: time left jumped between 4 h and 15 h within two minutes). Each new reading
 * moves the average by how long it has been since the last one, with a five minute time constant,
 * so a short spike barely moves it and a lasting change shows within a few minutes. Plugging in
 * starts over. Pure, so it is unit tested.
 */
class BatteryDrainSmoother(private val timeConstantMs: Long = DEFAULT_TIME_CONSTANT_MS) {
    private var average: Double? = null
    private var lastMs: Long = 0L

    /** Feeds one reading and returns [details] with its averaged drain. */
    fun apply(nowMs: Long, details: BatteryDetails): BatteryDetails {
        val ma = details.currentMilliAmps
        if (details.isPluggedIn || ma == null || ma >= 0) {
            average = null
            return details.copy(averageDrainMilliAmps = null)
        }
        val prev = average
        average = if (prev == null || nowMs <= lastMs) {
            prev ?: ma.toDouble()
        } else {
            val weight = 1.0 - exp(-(nowMs - lastMs).toDouble() / timeConstantMs)
            prev + (ma - prev) * weight
        }
        lastMs = nowMs
        return details.copy(averageDrainMilliAmps = average?.roundToInt())
    }

    companion object {
        const val DEFAULT_TIME_CONSTANT_MS = 5L * 60_000L
    }
}
