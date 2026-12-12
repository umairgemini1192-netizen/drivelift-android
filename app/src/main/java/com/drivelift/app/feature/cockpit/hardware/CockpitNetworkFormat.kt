package com.drivelift.app.feature.cockpit.hardware

/** The active connection, as the idle Dynamic Island pill names it. */
enum class IdleNetworkKind { WIFI, CELLULAR, OFFLINE }

/**
 * What the collapsed idle pill shows beside the camera cutout: the connection on the left and the
 * live upload and download rates on the right.
 */
data class IdleNetworkSnapshot(
    val kind: IdleNetworkKind = IdleNetworkKind.OFFLINE,
    /** `Wi-Fi`, `5G`, `4G`, `Data` or `Offline`. */
    val label: String = "Offline",
    val uploadBytesPerSec: Long = 0L,
    val downloadBytesPerSec: Long = 0L,
) {
    val uploadText: String get() = CockpitNetworkFormat.formatRate(uploadBytesPerSec)
    val downloadText: String get() = CockpitNetworkFormat.formatRate(downloadBytesPerSec)

    /** Upload rate with its unit, for example `12KB/s`, where there is room (expanded row, widget). */
    val uploadRateText: String get() = CockpitNetworkFormat.formatRatePerSecond(uploadBytesPerSec)

    /** Download rate with its unit, for example `1.4MB/s`. */
    val downloadRateText: String get() = CockpitNetworkFormat.formatRatePerSecond(downloadBytesPerSec)

    /** True only when upload throughput would format to at least `1K` (never `0K`). */
    val hasUploadTraffic: Boolean
        get() = kind != IdleNetworkKind.OFFLINE &&
            uploadBytesPerSec >= CockpitNetworkFormat.MIN_VISIBLE_RATE_BYTES_PER_SEC

    /** True only when download throughput would format to at least `1K` (never `0K`). */
    val hasDownloadTraffic: Boolean
        get() = kind != IdleNetworkKind.OFFLINE &&
            downloadBytesPerSec >= CockpitNetworkFormat.MIN_VISIBLE_RATE_BYTES_PER_SEC

    /** True when at least one direction has measurable throughput (`>= 1K`); false hides idle `0K`. */
    val hasActiveTraffic: Boolean get() = hasUploadTraffic || hasDownloadTraffic

    /** Spoken form for the pill, since the arrows and units are visual shorthand. */
    val contentDescription: String
        get() = when {
            kind == IdleNetworkKind.OFFLINE -> "Offline"
            !hasActiveTraffic -> label
            else -> {
                val parts = buildList {
                    if (hasUploadTraffic) add("uploading ${CockpitNetworkFormat.spokenRate(uploadBytesPerSec)}")
                    if (hasDownloadTraffic) add("downloading ${CockpitNetworkFormat.spokenRate(downloadBytesPerSec)}")
                }
                "$label, ${parts.joinToString(", ")}"
            }
        }
}

/** Pure formatting and arithmetic for the idle network readout. Nothing here touches Android. */
object CockpitNetworkFormat {
    /** One decimal kilobyte per second (see [CockpitUnits]); slower traffic shows as idle. */
    const val MIN_VISIBLE_RATE_BYTES_PER_SEC = CockpitUnits.BYTES_PER_KB
    private const val TELEPHONY_NR = 20
    private const val TELEPHONY_LTE = 13

    /**
     * Compact tabular rate: `0K`, `12K`, `999K`, `1.4M`, `35M`, `1.2G`. Bytes per second in decimal units
     * ([CockpitUnits]), so the text never grows past four characters.
     */
    fun formatRate(bytesPerSec: Long): String {
        val kb = CockpitUnits.wholeKilobytes(bytesPerSec)
        if (kb < CockpitUnits.KB_DISPLAY_LIMIT) return "${kb}K"
        if (bytesPerSec >= CockpitUnits.GB_DISPLAY_FROM) return "${CockpitUnits.gigabytesText(bytesPerSec)}G"
        return "${CockpitUnits.megabytesText(bytesPerSec)}M"
    }

    /**
     * The rate with its unit, for places with room: `0KB/s`, `12KB/s`, `1.4MB/s`, `1.2GB/s`.
     * Bytes per second in decimal units, like [formatRate].
     */
    fun formatRatePerSecond(bytesPerSec: Long): String = "${formatRate(bytesPerSec)}B/s"

    /**
     * The collapsed island's form with the byte unit: `12KB`, `1.4MB`. At most five characters,
     * so it is used only when the zone beside the camera has room (see `IdlePillLayoutMath`).
     */
    fun formatRateBytes(bytesPerSec: Long): String = "${formatRate(bytesPerSec)}B"

    /** `12 kilobytes per second` style text for screen readers. */
    fun spokenRate(bytesPerSec: Long): String {
        val kb = CockpitUnits.wholeKilobytes(bytesPerSec)
        if (kb < CockpitUnits.KB_DISPLAY_LIMIT) return "$kb kilobytes per second"
        if (bytesPerSec >= CockpitUnits.GB_DISPLAY_FROM) {
            return "${CockpitUnits.gigabytesText(bytesPerSec)} gigabytes per second"
        }
        return "${CockpitUnits.megabytesText(bytesPerSec)} megabytes per second"
    }

    /**
     * Bytes per second from two readings of `TrafficStats` totals. A reading below zero
     * (`TrafficStats.UNSUPPORTED`), a counter that went backwards (interface reset) or a
     * non-positive interval gives 0.
     */
    fun rate(previousBytes: Long, currentBytes: Long, elapsedMs: Long): Long {
        if (previousBytes < 0L || currentBytes < 0L || elapsedMs <= 0L) return 0L
        val delta = currentBytes - previousBytes
        if (delta <= 0L) return 0L
        return delta * 1000L / elapsedMs
    }

    /** `5G` or `4G` when the radio technology is known, otherwise plain `Data`. */
    fun cellularLabel(telephonyNetworkType: Int?): String = when (telephonyNetworkType) {
        TELEPHONY_NR -> "5G"
        TELEPHONY_LTE -> "4G"
        else -> "Data"
    }

    fun label(kind: IdleNetworkKind, telephonyNetworkType: Int? = null): String = when (kind) {
        IdleNetworkKind.WIFI -> "Wi-Fi"
        IdleNetworkKind.CELLULAR -> cellularLabel(telephonyNetworkType)
        IdleNetworkKind.OFFLINE -> "Offline"
    }
}
