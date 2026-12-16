package com.drivelift.app.feature.cockpit.hardware

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.telephony.CellSignalStrength
import android.telephony.CellSignalStrengthCdma
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthTdscdma
import android.telephony.CellSignalStrengthWcdma
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.drivelift.app.feature.cockpit.widget.CellKind
import com.drivelift.app.feature.cockpit.widget.CellReading
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState

/**
 * Reads mobile and Wi-Fi signal once, when the widget or island updates. It never touches anything
 * Android counts as a location access, because this runs every few seconds while the screen is on
 * and each such access keeps "Location: In use by DriveLift" in the privacy panel. So it takes the
 * cells from SignalStrength (the cells the phone is attached to) rather than the location-guarded
 * cell list, and the Wi-Fi RSSI from the connected network's capabilities rather than
 * WifiManager.getConnectionInfo. Bars, dBm and network type come from one selected cell so they
 * always agree. Anything that cannot be read is reported as UNAVAILABLE and that half of the chip
 * is hidden; it never throws.
 */
object CockpitSignalReader {
    fun read(context: Context): WidgetSignalState = WidgetSignalState(
        mobile = readMobile(context),
        wifi = readWifi(context),
    )

    private fun readMobile(context: Context): MobileSignal = runCatching {
        if (isAirplaneModeOn(context)) return MobileSignal(MobileSignalState.AIRPLANE)
        val base = context.getSystemService(TelephonyManager::class.java)
            ?: return MobileSignal(MobileSignalState.UNAVAILABLE)
        val dataSubId = SubscriptionManager.getActiveDataSubscriptionId()
        val tm = if (dataSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            runCatching { base.createForSubscriptionId(dataSubId) }.getOrNull() ?: base
        } else {
            base
        }
        if (tm.simState == TelephonyManager.SIM_STATE_ABSENT) return MobileSignal(MobileSignalState.NO_SIM)
        // The data network type needs phone-state access DriveLift does not ask for; without it
        // the cell kind preference falls back to 5G first.
        val dataKind = runCatching { CockpitSignalModel.cellKindForNetworkType(tm.dataNetworkType) }.getOrNull()
        // Never TelephonyManager.getAllCellInfo: Android records it as a location access.
        val cells = servingCells(tm)
        CockpitSignalModel.mobileSignalFrom(CockpitSignalModel.selectServingCell(cells, dataKind))
    }.getOrElse { MobileSignal(MobileSignalState.UNAVAILABLE) }

    /** The serving cells SignalStrength reports; these are all cells the phone is attached to. */
    private fun servingCells(tm: TelephonyManager): List<CellReading> =
        tm.signalStrength?.cellSignalStrengths.orEmpty().map { reading(it, registered = true) }

    private fun reading(cell: CellSignalStrength, registered: Boolean) = CellReading(
        kind = cellKind(cell),
        registered = registered,
        level = cell.level,
        dbm = cell.dbm,
        asuLevel = cell.asuLevel,
    )

    /** Last Wi-Fi level shown, for hysteresis; cleared whenever Wi-Fi has no reading. */
    @Volatile
    private var lastWifiLevel: Int? = null

    private fun readWifi(context: Context): WifiSignal = runCatching {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            ?: return WifiSignal(WifiSignalState.UNAVAILABLE).also { lastWifiLevel = null }
        if (!wm.isWifiEnabled) return WifiSignal(WifiSignalState.OFF).also { lastWifiLevel = null }
        val rssi = CockpitSignalModel.validWifiRssi(connectedWifiRssi(context) ?: Int.MIN_VALUE)
        if (rssi == null) {
            lastWifiLevel = null
            return WifiSignal(WifiSignalState.NOT_CONNECTED)
        }
        val maxLevel = runCatching { wm.maxSignalLevel }.getOrNull()
        val level = maxLevel?.let {
            runCatching {
                CockpitSignalModel.wifiLevelWithHysteresis(rssi, lastWifiLevel) { r -> wm.calculateSignalLevel(r) }
            }.getOrNull()
        }
        lastWifiLevel = level
        WifiSignal(WifiSignalState.CONNECTED, rssi = rssi, level = level, maxLevel = maxLevel.takeIf { level != null })
    }.getOrElse { WifiSignal(WifiSignalState.UNAVAILABLE) }

    /**
     * RSSI of the connected Wi-Fi network, from its NetworkCapabilities. Unlike
     * WifiManager.getConnectionInfo, reading capabilities without FLAG_INCLUDE_LOCATION_INFO is not a
     * location access; the SSID and BSSID are redacted but the signal strength is kept. Looks past a
     * VPN to the Wi-Fi network underneath it.
     */
    @Suppress("DEPRECATION") // allNetworks is the only way to see a Wi-Fi network behind a VPN.
    internal fun connectedWifiRssi(context: Context): Int? {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return null
        val active = runCatching { cm.activeNetwork?.let { cm.getNetworkCapabilities(it) } }.getOrNull()
        wifiRssiFrom(active)?.let { return it }
        val all = runCatching { cm.allNetworks.toList() }.getOrNull().orEmpty()
        return all.asSequence()
            .mapNotNull { network -> runCatching { cm.getNetworkCapabilities(network) }.getOrNull() }
            .mapNotNull { wifiRssiFrom(it) }
            .firstOrNull()
    }

    internal fun wifiRssiFrom(caps: NetworkCapabilities?): Int? {
        if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return null
        if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return null
        val fromInfo = if (Build.VERSION.SDK_INT >= 29) (caps.transportInfo as? WifiInfo)?.rssi else null
        val strength = caps.signalStrength.takeIf { it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED }
        return fromInfo?.let { CockpitSignalModel.validWifiRssi(it) }
            ?: strength?.let { CockpitSignalModel.validWifiRssi(it) }
    }

    private fun isAirplaneModeOn(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0

    private fun cellKind(cell: CellSignalStrength): CellKind? = when (cell) {
        is CellSignalStrengthNr -> CellKind.NR
        is CellSignalStrengthLte -> CellKind.LTE
        is CellSignalStrengthWcdma -> CellKind.WCDMA
        is CellSignalStrengthTdscdma -> CellKind.TDSCDMA
        is CellSignalStrengthGsm -> CellKind.GSM
        is CellSignalStrengthCdma -> CellKind.CDMA
        else -> null
    }
}
