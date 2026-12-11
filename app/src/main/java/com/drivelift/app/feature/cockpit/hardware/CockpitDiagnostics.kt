package com.drivelift.app.feature.cockpit.hardware

import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Plain-text, timestamped dump of one [TelemetryHudSnapshot] (B16a).
 *
 * Every line names the raw figure and where it came from, so two screenshots minutes apart
 * (for example -877 mA against -1,006 mA, or -63 dBm against -68 dBm) can be compared against
 * the exact readings behind them. Pure function: no Android calls, no UI, nothing persisted.
 */
object CockpitDiagnostics {

    private val UTC_STAMP: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC)

    fun format(
        snapshot: TelemetryHudSnapshot,
        wallClockMs: Long,
        buildLabel: String,
    ): String = buildString {
        appendLine("DriveLift cockpit diagnostics")
        appendLine("build: $buildLabel")
        appendLine("captured: ${UTC_STAMP.format(Instant.ofEpochMilli(wallClockMs))}")
        if (snapshot.isLoadingInitial) appendLine("state: initial reading not taken yet")

        val battery = snapshot.battery
        appendLine(
            "battery: ${battery.percent}% charging=${battery.isCharging} " +
                "current=${battery.current.milliAmps?.let { "$it mA" } ?: "unknown"} " +
                "charge=${battery.charge.milliAmpHours?.let { "$it mAh" } ?: "unknown"} " +
                "temp=${battery.temperatureTenthsC?.let { tenthsC(it) } ?: "unknown"} " +
                "alerts=${battery.alerts?.let { "hot=${it.hot} heavyDrain=${it.heavyDrain} low=${it.low}" } ?: "none"} " +
                "(source: BatteryManager)",
        )

        val ram = snapshot.ram
        appendLine(
            "ram: used=${ram.usedPercentText} ${ram.freeText} total=${"%.1f".format(java.util.Locale.ROOT, ram.totalGb)} GB " +
                "lowMemory=${ram.lowMemory} alert=${ram.alert ?: "none"} (source: ActivityManager.MemoryInfo)",
        )

        val signal = snapshot.signal
        if (signal == null) {
            appendLine("mobile: not read")
            appendLine("wifi: not read")
        } else {
            val mobile = signal.mobile
            appendLine(
                "mobile: ${mobile.state.name.lowercase()}" +
                    if (mobile.state == MobileSignalState.CONNECTED) {
                        " type=${mobile.networkType ?: "unknown"} level=${mobile.level}/4 " +
                            "dbm=${mobile.dbm ?: "unknown"} (source: serving cell)"
                    } else {
                        ""
                    },
            )
            val wifi = signal.wifi
            appendLine(
                "wifi: ${wifi.state.name.lowercase()}" +
                    if (wifi.state == WifiSignalState.CONNECTED) {
                        " rssi=${wifi.rssi?.let { "$it dBm" } ?: "unknown"} " +
                            "level=${wifi.level ?: "?"}/${wifi.maxLevel ?: "?"} (source: WifiManager)"
                    } else {
                        ""
                    },
            )
        }
        snapshot.alarmFormattedTime?.let { appendLine("alarm: $it") }
    }.trimEnd()

    private fun tenthsC(tenths: Int): String {
        val sign = if (tenths < 0) "-" else ""
        val abs = kotlin.math.abs(tenths)
        return "$sign${abs / 10}.${abs % 10} C"
    }
}
