package com.drivelift.app.feature.cockpit.widget

import android.telephony.TelephonyManager
import com.drivelift.app.ui.Tokens

/** Signal quality bucket shared by the mobile and Wi-Fi halves of the widget signal chip. */
enum class SignalQuality { GOOD, FAIR, WEAK, NONE }

/** Why the mobile half shows no bars, or [CONNECTED] when it has a reading. */
enum class MobileSignalState { CONNECTED, NO_SERVICE, NO_SIM, AIRPLANE, UNAVAILABLE }

/** Why the Wi-Fi half shows no reading, or [CONNECTED] when it has one. */
enum class WifiSignalState { CONNECTED, NOT_CONNECTED, OFF, UNAVAILABLE }

/**
 * Mobile signal as Android reports it. [level] is Android's own 0 to 4 bar level, [dbm] the
 * strength of the serving cell, and [networkType] a short label such as 5G or LTE taken from the
 * kind of cell Android measured (no phone-state permission needed).
 */
data class MobileSignal(
    val state: MobileSignalState,
    val level: Int = 0,
    val dbm: Int? = null,
    val networkType: String? = null,
)

/**
 * Wi-Fi signal: [rssi] is the received strength of the connected access point in dBm. [level] and
 * [maxLevel] are Android's own signal level for that RSSI (WifiManager.calculateSignalLevel and
 * getMaxSignalLevel), so the arcs match the status bar; null when Android gave no level.
 */
data class WifiSignal(
    val state: WifiSignalState,
    val rssi: Int? = null,
    val level: Int? = null,
    val maxLevel: Int? = null,
)

/** Both halves of the widget signal chip, read together on the widget's normal update. */
data class WidgetSignalState(
    val mobile: MobileSignal,
    val wifi: WifiSignal,
)

/**
 * Pure mapping from signal readings to what the widget signal chip shows: bar level, quality
 * colour bucket, text and spoken description. Small widget sizes show only the coloured icons;
 * larger sizes add the numbers and the network type.
 */
object CockpitSignalModel {
    /** Wi-Fi RSSI at or above this is good (dBm). */
    const val WIFI_GOOD_DBM = -60

    /** Wi-Fi RSSI at or above this (and below good) is fair (dBm). */
    const val WIFI_FAIR_DBM = -70

    /** Android reports this RSSI when there is no Wi-Fi reading. */
    const val WIFI_NO_READING_DBM = -127

    const val MAX_LEVEL = 4

    /** Arcs on the Wi-Fi icon when the signal is good; see [wifiArcs]. */
    const val MAX_WIFI_ARCS = 3

    fun mobileQuality(signal: MobileSignal): SignalQuality = when {
        signal.state != MobileSignalState.CONNECTED -> SignalQuality.NONE
        signal.level >= 3 -> SignalQuality.GOOD
        signal.level == 2 -> SignalQuality.FAIR
        else -> SignalQuality.WEAK
    }

    fun wifiQuality(signal: WifiSignal): SignalQuality = when (wifiArcs(signal)) {
        3 -> SignalQuality.GOOD
        2 -> SignalQuality.FAIR
        1 -> SignalQuality.WEAK
        else -> SignalQuality.NONE
    }

    /** Bars drawn on the mobile icon: Android's level when connected, none otherwise. */
    fun mobileBars(signal: MobileSignal): Int =
        if (signal.state == MobileSignalState.CONNECTED) signal.level.coerceIn(0, MAX_LEVEL) else 0

    /**
     * Arcs drawn on the Wi-Fi icon, 0 to 3. With Android's level they scale it to three arcs,
     * rounding to the nearest arc (at least one while connected): on the usual 0 to 4 scale, level
     * 4 is three arcs, levels 3 and 2 are two, and levels 1 and 0 are one. Rounding up would draw
     * level 3 as full strength too, so the arcs would not drop until the status bar showed half.
     * Without a level they fall back to the fixed dBm bands. [wifiQuality] is derived from this,
     * so colour and arcs always agree.
     */
    fun wifiArcs(signal: WifiSignal): Int {
        val rssi = signal.rssi
        if (signal.state != WifiSignalState.CONNECTED || rssi == null) return 0
        val level = signal.level
        val max = signal.maxLevel
        if (level != null && max != null && max > 0) {
            val scaled = (level.coerceIn(0, max) * MAX_WIFI_ARCS * 2 + max) / (max * 2)
            return scaled.coerceIn(1, MAX_WIFI_ARCS)
        }
        return when {
            rssi >= WIFI_GOOD_DBM -> 3
            rssi >= WIFI_FAIR_DBM -> 2
            else -> 1
        }
    }

    /** How far the RSSI must move past a level boundary before the shown level changes (dB). */
    const val WIFI_LEVEL_HYSTERESIS_DB = Tokens.Cockpit.WIFI_LEVEL_HYSTERESIS_DB

    /**
     * Android's level for [rssi] with hysteresis against [previous]: the level only rises once the
     * RSSI is [WIFI_LEVEL_HYSTERESIS_DB] past the boundary, and only falls once it is that far
     * below, so a reading that wobbles on a boundary does not flicker the arcs. [levelOf] is
     * Android's level function.
     */
    fun wifiLevelWithHysteresis(rssi: Int, previous: Int?, levelOf: (Int) -> Int): Int {
        val raw = levelOf(rssi)
        if (previous == null) return raw
        return when {
            raw > previous -> maxOf(previous, levelOf(rssi - WIFI_LEVEL_HYSTERESIS_DB))
            raw < previous -> minOf(previous, levelOf(rssi + WIFI_LEVEL_HYSTERESIS_DB))
            else -> raw
        }
    }

    /** Text beside the mobile icon on larger sizes, for example "5G -95 dBm" or "No SIM". */
    fun mobileText(signal: MobileSignal): String = when (signal.state) {
        MobileSignalState.CONNECTED -> listOfNotNull(
            signal.networkType?.takeIf { it.isNotBlank() },
            signal.dbm?.let { "$it dBm" },
        ).joinToString(" ").ifEmpty { "Mobile" }
        MobileSignalState.NO_SERVICE -> "No service"
        MobileSignalState.NO_SIM -> "No SIM"
        MobileSignalState.AIRPLANE -> "Airplane"
        MobileSignalState.UNAVAILABLE -> ""
    }

    /** Text beside the Wi-Fi icon on larger sizes, for example "-58 dBm" or "Off". */
    fun wifiText(signal: WifiSignal): String = when (signal.state) {
        WifiSignalState.CONNECTED -> signal.rssi?.let { "$it dBm" } ?: "Wi-Fi"
        WifiSignalState.NOT_CONNECTED -> "No Wi-Fi"
        WifiSignalState.OFF -> "Off"
        WifiSignalState.UNAVAILABLE -> ""
    }

    fun mobileDescription(signal: MobileSignal): String = when (signal.state) {
        MobileSignalState.CONNECTED -> buildString {
            append("Mobile signal ")
            append(qualityWord(mobileQuality(signal)))
            signal.networkType?.takeIf { it.isNotBlank() }?.let { append(", $it") }
            signal.dbm?.let { append(", $it dBm") }
        }
        MobileSignalState.NO_SERVICE -> "Mobile signal: no service"
        MobileSignalState.NO_SIM -> "Mobile signal: no SIM"
        MobileSignalState.AIRPLANE -> "Mobile signal: airplane mode on"
        MobileSignalState.UNAVAILABLE -> ""
    }

    fun wifiDescription(signal: WifiSignal): String = when (signal.state) {
        WifiSignalState.CONNECTED -> buildString {
            append("Wi-Fi signal ")
            append(qualityWord(wifiQuality(signal)))
            signal.rssi?.let { append(", $it dBm") }
        }
        WifiSignalState.NOT_CONNECTED -> "Wi-Fi: not connected"
        WifiSignalState.OFF -> "Wi-Fi: off"
        WifiSignalState.UNAVAILABLE -> ""
    }

    /**
     * At any system text size above this, the 4x2 and 4x3 widgets leave the signal chip out so they
     * look exactly as they did before it existed. Their rows are already full: measured on CircleCI,
     * the chip overlaps the rings on 4x2 and is squeezed to nothing on 4x3 from 1.15 up.
     */
    const val SMALL_WIDGET_CHIP_MAX_FONT_SCALE = 1.05f

    /** Network type and dBm are shown beside the icons on 4x4 and expanded up to this text size, icons only above. */
    const val NUMBERS_MAX_FONT_SCALE = 1.2f

    /** Whether the signal chip is drawn at all for this widget size and system text size. */
    fun chipShown(variant: WidgetSizeVariant, fontScale: Float): Boolean = when (variant) {
        WidgetSizeVariant.COMPACT, WidgetSizeVariant.NORMAL -> fontScale <= SMALL_WIDGET_CHIP_MAX_FONT_SCALE
        WidgetSizeVariant.TALL, WidgetSizeVariant.EXPANDED -> true
    }

    /** Whether the numbers and network type are drawn beside the icons (icons only otherwise). */
    fun numbersShown(variant: WidgetSizeVariant, fontScale: Float): Boolean =
        variant.showSignalNumbers && fontScale <= NUMBERS_MAX_FONT_SCALE

    /** A half is hidden only when its reading could not be taken at all. */
    fun showMobile(signal: MobileSignal): Boolean = signal.state != MobileSignalState.UNAVAILABLE

    fun showWifi(signal: WifiSignal): Boolean = signal.state != WifiSignalState.UNAVAILABLE

    /** Short network label from the kind of cell Android measured. */
    fun networkTypeLabel(cellKind: CellKind?): String? = when (cellKind) {
        CellKind.NR -> "5G"
        CellKind.LTE -> "LTE"
        CellKind.WCDMA, CellKind.TDSCDMA -> "3G"
        CellKind.GSM, CellKind.CDMA -> "2G"
        null -> null
    }

    /** RSSI Android reports as a real reading, or null for "no reading". */
    fun validWifiRssi(rssi: Int): Int? = rssi.takeIf { it > WIFI_NO_READING_DBM && it < 0 }

    /** Cell strength in dBm, or null when Android reports "unavailable" (Int.MAX_VALUE) or nonsense. */
    fun validCellDbm(dbm: Int): Int? = dbm.takeIf { it in -160..-20 }

    /** ASU Android reports when a cell's strength is unknown. */
    const val ASU_UNKNOWN = 99

    /** GSM reports -51 dBm both for its strongest signal and, on some modems, for "no real reading". */
    const val GSM_CEILING_DBM = -51

    /**
     * The dBm figure to show for one cell, or null when the reading is not real: an unknown ASU
     * (99), Android's "unavailable" value, or GSM's -51 ceiling on a cell that is not registered or
     * reports level 0. A registered GSM cell with a real level keeps -51, because then it is a
     * genuinely strong signal.
     */
    fun cellDbm(cell: CellReading): Int? {
        if (cell.asuLevel == ASU_UNKNOWN) return null
        val dbm = validCellDbm(cell.dbm) ?: return null
        if (cell.kind == CellKind.GSM && dbm == GSM_CEILING_DBM && (!cell.registered || cell.level <= 0)) return null
        return dbm
    }

    /**
     * Picks the one cell the chip describes, so its bars, dBm and network type all come from the
     * same cell. Only registered cells count. A cell of the kind the data connection uses wins;
     * without that, 5G wins over others, and a cell with a real dBm wins over one without.
     */
    fun selectServingCell(cells: List<CellReading>, dataKind: CellKind?): CellReading? {
        val registered = cells.filter { it.registered }
        if (registered.isEmpty()) return null
        fun best(of: List<CellReading>): CellReading? = of.firstOrNull { cellDbm(it) != null } ?: of.firstOrNull()
        dataKind?.let { kind -> best(registered.filter { it.kind == kind })?.let { return it } }
        return best(registered.filter { it.kind == CellKind.NR }) ?: best(registered)
    }

    /** The mobile half of the chip for one selected cell, or "no service" when there is none. */
    fun mobileSignalFrom(cell: CellReading?): MobileSignal =
        if (cell == null) {
            MobileSignal(MobileSignalState.NO_SERVICE)
        } else {
            MobileSignal(
                state = MobileSignalState.CONNECTED,
                level = cell.level.coerceIn(0, MAX_LEVEL),
                dbm = cellDbm(cell),
                networkType = networkTypeLabel(cell.kind),
            )
        }

    /** Kind of cell a TelephonyManager data network type runs on, or null when unknown. */
    fun cellKindForNetworkType(networkType: Int): CellKind? = when (networkType) {
        TelephonyManager.NETWORK_TYPE_NR -> CellKind.NR
        TelephonyManager.NETWORK_TYPE_LTE, TelephonyManager.NETWORK_TYPE_IWLAN -> CellKind.LTE
        TelephonyManager.NETWORK_TYPE_UMTS,
        TelephonyManager.NETWORK_TYPE_HSDPA,
        TelephonyManager.NETWORK_TYPE_HSUPA,
        TelephonyManager.NETWORK_TYPE_HSPA,
        TelephonyManager.NETWORK_TYPE_HSPAP,
        -> CellKind.WCDMA
        TelephonyManager.NETWORK_TYPE_TD_SCDMA -> CellKind.TDSCDMA
        TelephonyManager.NETWORK_TYPE_GSM,
        TelephonyManager.NETWORK_TYPE_GPRS,
        TelephonyManager.NETWORK_TYPE_EDGE,
        -> CellKind.GSM
        TelephonyManager.NETWORK_TYPE_CDMA,
        TelephonyManager.NETWORK_TYPE_1xRTT,
        TelephonyManager.NETWORK_TYPE_EVDO_0,
        TelephonyManager.NETWORK_TYPE_EVDO_A,
        TelephonyManager.NETWORK_TYPE_EVDO_B,
        TelephonyManager.NETWORK_TYPE_EHRPD,
        -> CellKind.CDMA
        else -> null
    }

    private fun qualityWord(quality: SignalQuality): String = when (quality) {
        SignalQuality.GOOD -> "good"
        SignalQuality.FAIR -> "fair"
        SignalQuality.WEAK -> "weak"
        SignalQuality.NONE -> "none"
    }

    /** Preview and screenshot data: 5G at -95 dBm with three bars, Wi-Fi at -58 dBm. */
    val previewSignal = WidgetSignalState(
        mobile = MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = -95, networkType = "5G"),
        wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -58),
    )
}

/** Kind of serving cell, mapped from Android's CellSignalStrength subclasses. */
enum class CellKind { NR, LTE, WCDMA, TDSCDMA, GSM, CDMA }

/**
 * One cell as Android reports it, reduced to what the signal chip needs. [registered] is true for
 * the cell the phone is attached to; [asuLevel] is [CockpitSignalModel.ASU_UNKNOWN] when unknown.
 */
data class CellReading(
    val kind: CellKind?,
    val registered: Boolean,
    val level: Int,
    val dbm: Int,
    val asuLevel: Int = 0,
)
