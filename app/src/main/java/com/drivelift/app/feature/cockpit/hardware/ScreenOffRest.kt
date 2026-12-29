package com.drivelift.app.feature.cockpit.hardware

import android.content.Intent
import android.os.BatteryManager

/**
 * Which battery news is worth a full reading while the screen is off (owner report, 29 December 2026).
 *
 * Android sends the battery's state again and again, mostly for a changed voltage. Each one made DriveLift
 * read the battery, the memory, the signal and the alarm, for figures nobody could see. With the screen off
 * and no charger it now reads only when something changed that the record or an alert is about: the percent,
 * the charger, the battery's status, or a whole degree. From [HOT_TENTHS_C] up, and on a charger, it
 * follows every one, so the heat log and the charging record miss nothing.
 *
 * Alerts do not wait for this: low battery, full and charging are decided from the broadcast itself.
 */
class ScreenOffRest {
    private data class Seen(val percent: Int, val status: Int, val plugged: Int, val degrees: Int)

    private var seen: Seen? = null

    @Synchronized
    fun worthReading(intent: Intent, screenOn: Boolean): Boolean {
        if (intent.action != Intent.ACTION_BATTERY_CHANGED) return true
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val tenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val now = Seen(
            percent = level * 100 / scale,
            status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1),
            plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0),
            degrees = Math.floorDiv(tenths, 10),
        )
        val changed = now != seen
        seen = now
        return screenOn || changed || now.plugged != 0 || tenths >= HOT_TENTHS_C
    }

    companion object {
        /** One degree below the 40 degrees at which the heat log and the heat warning begin. */
        const val HOT_TENTHS_C = 390
    }
}

/**
 * Android reports a network again for every small change of its signal. While the screen is off only another
 * network counts: DriveLift reads the network afresh the moment the screen is on.
 */
internal class ScreenOffNetwork<T : Any> {
    private var seen: T? = null

    @Synchronized
    fun worthReading(network: T, screenOn: Boolean): Boolean {
        val another = network != seen
        seen = network
        return screenOn || another
    }

    @Synchronized
    fun lost() {
        seen = null
    }
}
