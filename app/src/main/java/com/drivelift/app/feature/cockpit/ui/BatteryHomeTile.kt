package com.drivelift.app.feature.cockpit.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsModel
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.ChargerCheckModel
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the Battery tile on the main screen says. */
data class BatteryTileText(
    val title: String,
    val subtitle: String,
    val isCharging: Boolean,
    /** Read out by TalkBack in place of the two short lines. */
    val spoken: String,
)

/**
 * The Battery tile on DriveLift's main screen (owner request, 17 December 2026: the battery area
 * belongs on the main screen, not only under Cockpit). The title keeps the level; the line under it
 * takes turns, every [SWAP_MS], between the live power and the charger check with the temperature.
 */
object BatteryTileModel {
    const val SWAP_MS = Tokens.Cockpit.BATTERY_TILE_SWAP_MS
    const val IDLE_LINE = "Charge, drain, apps"

    fun text(details: BatteryDetails, peakWatts: Double?, nowMs: Long): BatteryTileText {
        val percent = details.percent ?: return BatteryTileText("Battery", IDLE_LINE, false, "Battery, charge, drain and apps")
        val second = (nowMs / SWAP_MS) % 2L == 1L
        val temp = details.temperatureTenthsC?.let { "${(it / 10.0).roundToInt()}\u00B0C" }
        val title = "Battery $percent%"
        if (details.status == BatteryChargeStatus.FULL || (details.isPluggedIn && percent >= 100)) {
            return BatteryTileText(title, listOfNotNull("Full on the charger", temp).joinToString(" \u00B7 "), true, "Battery full, on the charger")
        }
        if (details.isPluggedIn || details.isCharging) {
            val check = ChargerCheckModel.check(details, peakWatts)
            val watts = ChargerCheckModel.nowWatts(details)
            val milliAmps = details.currentMilliAmps?.takeIf { details.isCharging && it > 0 }
            val power = listOfNotNull(
                watts?.let { ChargerCheckModel.watts(it) },
                milliAmps?.let { String.format(Locale.US, "%,d mA", it) },
            ).joinToString(" \u00B7 ").ifEmpty { if (details.isCharging) "Charging" else "Plugged in, paused" }
            val verdict = listOfNotNull(check?.let { ChargerCheckModel.badge(it.speed) }, temp).joinToString(" \u00B7 ")
            val spoken = buildString {
                append("Battery $percent percent, ")
                append(if (details.isCharging) "charging" else "plugged in, not charging")
                watts?.let { append(String.format(Locale.US, ", %.1f watts", it)) }
                check?.let { append(", ${ChargerCheckModel.badge(it.speed)}") }
            }
            return BatteryTileText(title, if (second && verdict.isNotEmpty()) verdict else power, details.isCharging, spoken)
        }
        val left = BatteryDetailsModel.minutesLeftOnBattery(details)?.let { "${BatteryDetailsModel.durationText(it)} left" }
        val drain = details.currentMilliAmps?.takeIf { it < 0 }?.let { String.format(Locale.US, "%,d mA", abs(it)) }
        val first = left ?: drain ?: "On battery"
        val other = listOfNotNull(drain, temp).joinToString(" \u00B7 ")
        val spoken = buildString {
            append("Battery $percent percent, on battery")
            left?.let { append(", $it") }
        }
        return BatteryTileText(title, if (second && other.isNotEmpty()) other else first, false, spoken)
    }
}

/** The tile's text, read again every couple of seconds while the screen is on. */
@Composable
fun rememberBatteryTileText(): State<BatteryTileText?> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cockpit = remember(context) { runCatching { Graph.get(context).cockpit }.getOrNull() }
    val sharedDetails by (cockpit?.liveBatteryDetails ?: remember { MutableStateFlow(BatteryDetails.Unknown) }).collectAsState()
    val state = remember(context) { mutableStateOf<BatteryTileText?>(null) }
    LaunchedEffect(lifecycleOwner, context, cockpit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val read = if (cockpit != null) {
                    withContext(Dispatchers.Default) { cockpit.refreshLiveBattery() }
                } else {
                    withContext(Dispatchers.Default) { runCatching { BatteryDetailsReader.read(context) }.getOrNull() }
                }
                if (read != null && read != BatteryDetails.Unknown) {
                    val peak = runCatching { cockpit?.batteryHistory?.state?.value?.open?.peakWatts }.getOrNull()
                    state.value = BatteryTileModel.text(read, peak, System.currentTimeMillis())
                }
                delay(Tokens.Cockpit.BATTERY_REFRESH_MS)
            }
        }
    }
    LaunchedEffect(sharedDetails) {
        if (sharedDetails != BatteryDetails.Unknown) {
            val peak = runCatching { cockpit?.batteryHistory?.state?.value?.open?.peakWatts }.getOrNull()
            state.value = BatteryTileModel.text(sharedDetails, peak, System.currentTimeMillis())
        }
    }
    return state
}

/** Live [BatteryDetails] refreshed while the main screen is resumed, for the Phone Battery hero card. */
@Composable
fun rememberBatteryHomeDetails(): State<BatteryDetails?> {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cockpit = remember(context) { runCatching { Graph.get(context).cockpit }.getOrNull() }
    val sharedDetails by (cockpit?.liveBatteryDetails ?: remember { MutableStateFlow(BatteryDetails.Unknown) }).collectAsState()
    val state = remember(context) { mutableStateOf<BatteryDetails?>(null) }
    LaunchedEffect(lifecycleOwner, context, cockpit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val read = if (cockpit != null) {
                    withContext(Dispatchers.Default) { cockpit.refreshLiveBattery() }
                } else {
                    withContext(Dispatchers.Default) { runCatching { BatteryDetailsReader.read(context) }.getOrNull() }
                }
                if (read != null && read != BatteryDetails.Unknown) state.value = read
                delay(Tokens.Cockpit.BATTERY_REFRESH_MS)
            }
        }
    }
    LaunchedEffect(sharedDetails) {
        if (sharedDetails != BatteryDetails.Unknown) state.value = sharedDetails
    }
    return state
}
