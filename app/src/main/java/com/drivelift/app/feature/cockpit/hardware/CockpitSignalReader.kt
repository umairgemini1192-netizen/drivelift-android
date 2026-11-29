package com.drivelift.app.feature.cockpit.hardware

import android.content.Context
import android.net.wifi.WifiManager
import android.provider.Settings
import android.telephony.CellSignalStrength
import android.telephony.CellSignalStrengthCdma
import android.telephony.CellSignalStrengthGsm
import android.telephony.CellSignalStrengthLte
import android.telephony.CellSignalStrengthNr
import android.telephony.CellSignalStrengthTdscdma
import android.telephony.CellSignalStrengthWcdma
import android.telephony.TelephonyManager
import com.drivelift.app.feature.cockpit.widget.CellKind
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState

/**
 * Reads mobile and Wi-Fi signal once, when the widget updates. It needs no new permission:
 * TelephonyManager.getSignalStrength and the SIM state need none, the network type comes from the
 * kind of cell measured (so READ_PHONE_STATE is not required), and the Wi-Fi RSSI uses the
 * ACCESS_WIFI_STATE permission DriveLift already declares. Anything that cannot be read is
 * reported as UNAVAILABLE and that half of the chip is hidden; it never throws.
 */
object CockpitSignalReader {
    fun read(context: Context): WidgetSignalState = WidgetSignalState(
        mobile = readMobile(context),
        wifi = readWifi(context),
    )

    private fun readMobile(context: Context): MobileSignal = runCatching {
        if (isAirplaneModeOn(context)) return MobileSignal(MobileSignalState.AIRPLANE)
        val tm = context.getSystemService(TelephonyManager::class.java)
            ?: return MobileSignal(MobileSignalState.UNAVAILABLE)
        if (tm.simState == TelephonyManager.SIM_STATE_ABSENT) return MobileSignal(MobileSignalState.NO_SIM)
        val strength = tm.signalStrength ?: return MobileSignal(MobileSignalState.NO_SERVICE)
        val cells = strength.cellSignalStrengths
        val serving = cells.firstOrNull { it is CellSignalStrengthNr } ?: cells.firstOrNull()
            ?: return MobileSignal(MobileSignalState.NO_SERVICE)
        MobileSignal(
            state = MobileSignalState.CONNECTED,
            level = strength.level,
            dbm = CockpitSignalModel.validCellDbm(serving.dbm),
            networkType = CockpitSignalModel.networkTypeLabel(cellKind(serving)),
        )
    }.getOrElse { MobileSignal(MobileSignalState.UNAVAILABLE) }

    @Suppress("DEPRECATION") // connectionInfo still reports RSSI without location access.
    private fun readWifi(context: Context): WifiSignal = runCatching {
        val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            ?: return WifiSignal(WifiSignalState.UNAVAILABLE)
        if (!wm.isWifiEnabled) return WifiSignal(WifiSignalState.OFF)
        val info = wm.connectionInfo ?: return WifiSignal(WifiSignalState.NOT_CONNECTED)
        val rssi = CockpitSignalModel.validWifiRssi(info.rssi)
        if (info.networkId == -1 && rssi == null) return WifiSignal(WifiSignalState.NOT_CONNECTED)
        rssi?.let { WifiSignal(WifiSignalState.CONNECTED, it) } ?: WifiSignal(WifiSignalState.NOT_CONNECTED)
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
