package com.drivelift.app.feature.cockpit.hardware

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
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
import androidx.core.content.ContextCompat
import com.drivelift.app.feature.cockpit.widget.CellKind
import com.drivelift.app.feature.cockpit.widget.CellReading
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState

/**
 * Reads mobile and Wi-Fi signal once, when the widget updates. It needs no new permission: it
 * reads the active data SIM, lists registered cells only when location access is already granted
 * (falling back to the serving cells SignalStrength reports), and takes bars, dBm and network type
 * from one selected cell so they always agree. The Wi-Fi RSSI uses the ACCESS_WIFI_STATE
 * permission DriveLift already declares. Anything that cannot be read is
 * reported as UNAVAILABLE and that half of the chip is hidden; it never throws.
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
        val cells = registeredCellInfo(context, tm) ?: servingCells(tm)
        CockpitSignalModel.mobileSignalFrom(CockpitSignalModel.selectServingCell(cells, dataKind))
    }.getOrElse { MobileSignal(MobileSignalState.UNAVAILABLE) }

    /** Cells with their registration flag, when location access lets Android list them. */
    private fun registeredCellInfo(context: Context, tm: TelephonyManager): List<CellReading>? {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) return null
        val infos = runCatching { tm.allCellInfo }.getOrNull().orEmpty()
        return infos
            .map { info -> reading(info.cellSignalStrength, registered = info.isRegistered) }
            .takeIf { list -> list.any { it.registered } }
    }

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

    @Suppress("DEPRECATION") // connectionInfo still reports RSSI without location access.
    private fun readWifi(context: Context): WifiSignal = runCatching {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            ?: return WifiSignal(WifiSignalState.UNAVAILABLE).also { lastWifiLevel = null }
        if (!wm.isWifiEnabled) return WifiSignal(WifiSignalState.OFF).also { lastWifiLevel = null }
        val info = wm.connectionInfo ?: return WifiSignal(WifiSignalState.NOT_CONNECTED).also { lastWifiLevel = null }
        val rssi = CockpitSignalModel.validWifiRssi(info.rssi)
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
