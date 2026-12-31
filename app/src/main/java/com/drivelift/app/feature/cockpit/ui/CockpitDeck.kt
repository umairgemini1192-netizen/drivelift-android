package com.drivelift.app.feature.cockpit.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.min
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsState
import com.drivelift.app.feature.cockpit.hardware.CockpitRingerMode
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.TorchUiState
import com.drivelift.app.feature.cockpit.widget.CockpitSignalModel
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.ui.AppMotion
import com.drivelift.app.ui.CockpitLivePalette
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlobeFace
import com.drivelift.app.ui.LIVE_GLOBE
import com.drivelift.app.ui.LIVE_LAMP
import com.drivelift.app.ui.LIVE_ORBITS
import com.drivelift.app.ui.LIVE_ROAD
import com.drivelift.app.ui.LIVE_SHIELD
import com.drivelift.app.ui.LIVE_SOUND
import com.drivelift.app.ui.LampFace
import com.drivelift.app.ui.LiveShader
import com.drivelift.app.ui.LivingFitText
import com.drivelift.app.ui.LivingLightBar
import com.drivelift.app.ui.LivingPalette
import com.drivelift.app.ui.LivingSign
import com.drivelift.app.ui.LivingSwitch
import com.drivelift.app.ui.LocalMotionLevel
import com.drivelift.app.ui.MotionLevel
import com.drivelift.app.ui.OrbitsFace
import com.drivelift.app.ui.RoadFace
import com.drivelift.app.ui.SoundFace
import com.drivelift.app.ui.TABULAR_DIGITS
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.arrives
import com.drivelift.app.ui.drawnAtHalfSize
import com.drivelift.app.ui.livingBars
import com.drivelift.app.ui.livingFace
import com.drivelift.app.ui.livingSign
import com.drivelift.app.ui.livingSlab
import com.drivelift.app.ui.livingWifi
import com.drivelift.app.ui.pressSpring
import com.drivelift.app.ui.rememberAppHaptics
import com.drivelift.app.ui.rememberLiveShader
import com.drivelift.app.ui.shadersRun
import com.drivelift.app.ui.shimmer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/*
 * The open Cockpit's own parts (owner's go, 31 December 2026): the two networks, the switches, the
 * torch's bar of light, Private DNS and the pinned apps, on the shared living glass. The order is
 * the order of use: first the network, then the switches, then Private DNS, then the apps.
 */

/**
 * The one clock for everything that moves in an open panel. It runs at [Tokens.Living.LIVE_FPS]
 * and slows to [Tokens.Living.REST_FPS] a while after the last touch ([touches] counts them), so
 * the panel keeps living at a third of the cost. In Battery Saver, on a warm phone, with "Remove
 * animations" on or with the screen off it stands still.
 */
@Composable
internal fun rememberLivingClock(touches: Int = 0): State<Long> {
    var resting by remember(touches) { mutableStateOf(false) }
    LaunchedEffect(touches) {
        delay(Tokens.Living.REST_AFTER_MS)
        resting = true
    }
    return rememberIslandTicker(
        active = LocalMotionLevel.current == MotionLevel.FULL,
        fps = if (resting) Tokens.Living.REST_FPS else Tokens.Living.LIVE_FPS,
    )
}

// ---------------------------------------------------------------------------------------------
// Readings
// ---------------------------------------------------------------------------------------------

/** The last minute of upload and download, kept in memory only. */
internal class RateHistory(val now: () -> Long = SystemClock::elapsedRealtime) {
    private val times = LongArray(SIZE)
    private val ups = FloatArray(SIZE)
    private val downs = FloatArray(SIZE)
    private var count = 0

    fun push(up: Long, down: Long, at: Long = now()) {
        if (count == SIZE) {
            times.copyInto(times, 0, 1)
            ups.copyInto(ups, 0, 1)
            downs.copyInto(downs, 0, 1)
            count--
        }
        times[count] = at
        ups[count] = up.toFloat()
        downs[count] = down.toFloat()
        count++
    }

    /** The rate [ago] milliseconds back, on a line between the readings round it. */
    fun rate(up: Boolean, ago: Long): Float {
        val values = if (up) ups else downs
        val at = now() - ago
        if (count == 0 || at < times[0]) return 0f
        var i = count - 1
        while (i > 0 && times[i] > at) i--
        if (i == count - 1) return values[i]
        val span = (times[i + 1] - times[i]).coerceAtLeast(1L)
        // Readings come when a rate changes; a long gap means it stayed as it was until just before.
        val near = max(0f, 1f - (times[i + 1] - at) / span.coerceAtMost(STEP_MS).toFloat())
        return values[i] + (values[i + 1] - values[i]) * near
    }

    fun peak(up: Boolean): Float {
        val values = if (up) ups else downs
        var top = Tokens.Living.CHART_FLOOR
        for (i in 0 until count) if (now() - times[i] < Tokens.Living.CHART_SECONDS * 1_000L) top = max(top, values[i])
        return top
    }

    private companion object {
        const val SIZE = 90
        const val STEP_MS = 1_000L
    }
}

/** The phone's own history, filled by the pill and the panel from the reading they already share. */
internal val IslandRateHistory = RateHistory()

/** Previews and tests put a fixed minute here. */
internal val LocalRateHistory = compositionLocalOf { IslandRateHistory }

/** Previews and tests provide a fixed mobile reading here. */
val LocalIslandMobileSignalOverride = compositionLocalOf<MobileSignal?> { null }

/** The mobile half of the reading [rememberIslandWifiSignal] uses; it adds no sampling of its own. */
@Composable
internal fun rememberIslandMobileSignal(): MobileSignal? {
    val fixed = LocalIslandMobileSignalOverride.current
    val networkFixed = LocalIdleNetworkOverride.current != null
    val context = LocalContext.current
    val monitor = remember(context) { runCatching { Graph.get(context).cockpit.telemetryMonitor }.getOrNull() }
    val flow = remember(monitor) {
        monitor?.snapshot?.map { it.signal?.mobile }?.distinctUntilChanged() ?: flowOf<MobileSignal?>(null)
    }
    val live by flow.collectAsState(initial = monitor?.snapshot?.value?.signal?.mobile)
    return if (fixed != null || networkFixed) fixed else live
}

/** Distance covered at a speed that changes, added up as it is drawn. */
internal class Meter {
    private var last = 0f
    var distance = 0f
        private set

    fun advance(time: Float, speed: Float): Float {
        distance += (time - last).coerceIn(0f, 0.2f) * speed
        last = time
        return distance
    }
}

// ---------------------------------------------------------------------------------------------
// The networks
// ---------------------------------------------------------------------------------------------

/**
 * Wi-Fi and mobile data as two globes. The one the phone uses is the big one; when that changes
 * they trade places on two arcs. Beside them the live speeds, with the last minute under them.
 */
@Composable
internal fun NetworkStage(
    quickControls: CockpitQuickControlsState,
    net: IdleNetworkSnapshot,
    clock: State<Long>,
    opened: () -> Float,
    onTapWifi: () -> Unit,
    onLongPressWifi: () -> Unit,
    onTapMobileData: () -> Unit,
    onLongPressMobileData: () -> Unit,
    modifier: Modifier = Modifier,
    readout: Modifier = Modifier,
) {
    val wifiSignal = rememberIslandWifiSignal()
    val wifi = remember(net.kind, wifiSignal) { IdleWifiIndicatorModel.from(net.kind, wifiSignal) }
    val mobile = rememberIslandMobileSignal()?.takeIf { it.state == MobileSignalState.CONNECTED }
    val mobileInUse = net.kind == IdleNetworkKind.CELLULAR
    val swap by animateFloatAsState(if (mobileInUse) 1f else 0f, AppMotion.spec(Tokens.Living.SWAP_MS), label = "network-swap")
    // A live reading proves the radio is on, also while its switch state has not arrived yet.
    val wifiEnabled = quickControls.wifi.isEnabled || wifi != null
    val wifiLabel = if (wifi != null && !quickControls.wifi.isEnabled) "Connected" else quickControls.wifi.label
    val dataEnabled = quickControls.mobileData.isEnabled || mobileInUse
    val wifiOn by animateFloatAsState(if (wifiEnabled) 1f else 0f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = "wifi-on")
    val dataOn by animateFloatAsState(if (dataEnabled) 1f else 0f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = "data-on")
    val online by animateFloatAsState(if (net.kind == IdleNetworkKind.OFFLINE) 0f else 1f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = "online")
    val moving = LocalMotionLevel.current == MotionLevel.FULL
    val history = LocalRateHistory.current
    val globe = rememberLiveShader(LIVE_GLOBE)
    val downMeter = remember { Meter() }
    val upMeter = remember { Meter() }
    val wifiTone = when {
        wifi != null -> IdleWifiIndicatorModel.arcsColor(wifi.quality, MaterialTheme.colorScheme.primary)
        else -> MaterialTheme.colorScheme.primary
    }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val scale = livingScale(maxWidth)
        val big = Tokens.Living.NetworkBall * scale
        val small = Tokens.Living.NetworkBallSmall.coerceAtMost(big)
        val fontScale = LocalDensity.current.fontScale
        val words = 38.dp * fontScale
        val left = maxWidth - big - Tokens.Section
        // Too narrow for two figures side by side: one under the other, their arrows say which is which.
        val stacked = left / 2 < Tokens.Living.SpeedWidth * fontScale
        val figures = (if (stacked) 64.dp else 50.dp) * fontScale
        val row = max(small.value, words.value).dp.coerceAtLeast(Tokens.TouchTarget)
        // The chart always gets its room; on a small screen or with large text the stage grows for it.
        val height = maxOf(big + Tokens.Small + words, figures + Tokens.Tiny + Tokens.Living.ChartMin + 16.dp * fontScale + row)
        val chartFoot = height - row - 16.dp * fontScale

        // The last minute, and the light the balls stand in.
        Canvas(Modifier.fillMaxWidth().height(height).arrives(3f, opened)) {
            val chart = Rect(0f, (figures + Tokens.Tiny).toPx(), left.toPx(), chartFoot.toPx())
            if (chart.height > Tokens.Medium.toPx()) {
                val grown = ((opened() - 0.35f) / 0.8f).coerceIn(0f, 1f)
                drawRateChart(history, chart, clock.value / 1_000f, grown * grown * (3f - 2f * grown), online, moving)
            }
        }
        Box(Modifier.fillMaxWidth().height(height).arrives(2f, opened)) {
            fun DrawScope.seat(k: Float, lift: Float): Pair<Offset, Float> {
                val arc = sin(PI.toFloat() * k)
                val from = Offset(small.toPx() / 2f, height.toPx() - row.toPx() / 2f)
                val to = Offset(size.width - big.toPx() / 2f, big.toPx() / 2f)
                return from + (to - from) * k + Offset(0f, lift * arc * big.toPx() * 0.36f) to (small.toPx() + (big.toPx() - small.toPx()) * k) / 2f
            }
            Canvas(Modifier.fillMaxSize()) {
                for ((k, on) in listOf((1f - swap) to wifiOn, swap to dataOn)) {
                    val (at, r) = seat(k, if (k == swap) 1f else -1f)
                    val tone = GlassPalette.PrimaryCyan
                    drawCircle(
                        Brush.radialGradient(0.7f to tone.copy(alpha = 0.26f * k * on * online), 1f to tone.copy(alpha = 0f), center = at, radius = r * 1.34f),
                        r * 1.34f, at,
                    )
                }
            }
            Canvas(Modifier.fillMaxSize().drawnAtHalfSize()) {
                val time = clock.value / 1_000f
                val down = downMeter.advance(time, trafficSpeed(net.downloadBytesPerSec))
                val up = upMeter.advance(time, trafficSpeed(net.uploadBytesPerSec))
                fun ball(k: Float, on: Float, lift: Float) {
                    val from = Offset(small.toPx() / 4f, (height.toPx() - row.toPx() / 2f) / 2f)
                    val to = Offset(size.width - big.toPx() / 4f, big.toPx() / 4f)
                    val at = from + (to - from) * k + Offset(0f, lift * sin(PI.toFloat() * k) * big.toPx() * 0.18f)
                    livingFace(globe, GlobeFace(down, up, k * on * online), at, (small.toPx() + (big.toPx() - small.toPx()) * k) / 4f, time)
                }
                // The smaller one first, so the one in use passes in front.
                if (swap < 0.5f) {
                    ball(swap, dataOn, 1f)
                    ball(1f - swap, wifiOn, -1f)
                } else {
                    ball(1f - swap, wifiOn, -1f)
                    ball(swap, dataOn, 1f)
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val sweep = if (moving) (clock.value / 1_000f * 0.8f) % 1f else -1f
                val (wifiAt, wifiR) = seat(1f - swap, -1f)
                val (dataAt, dataR) = seat(swap, 1f)
                for ((seat, use) in listOf((dataAt to dataR) to swap * dataOn, (wifiAt to wifiR) to (1f - swap) * wifiOn)) {
                    drawCircle(
                        lerp(LivingPalette.Edge, GlassPalette.PrimaryCyan, use * online), seat.second - Tokens.Living.Rim.toPx() / 2f,
                        seat.first, 0.9f, Stroke(Tokens.Living.Rim.toPx()),
                    )
                }
                // In the big ball the sign makes room for the figure under it.
                val raised = { k: Float, r: Float, figure: Boolean -> if (figure) r * 0.24f * k else 0f }
                livingWifi(
                    wifiAt - Offset(0f, raised(1f - swap, wifiR, wifi != null)), wifiR * (0.98f - 0.36f * (1f - swap)), wifiTone,
                    lit = wifi?.arcs ?: CockpitSignalModel.MAX_WIFI_ARCS, on = wifiOn, sweep = sweep, alpha = 1f,
                )
                livingBars(
                    dataAt - Offset(0f, raised(swap, dataR, mobile?.dbm != null)), dataR * (0.98f - 0.36f * swap),
                    lerp(CockpitLivePalette.White, GlassPalette.SuccessGreen, swap),
                    lit = mobile?.level ?: CockpitSignalModel.MAX_LEVEL, on = dataOn, sweep = if (mobileInUse) sweep else -1f, alpha = 1f,
                )
            }

            // Each network is one button in the seat it has now. TalkBack always reads Wi-Fi first.
            NetworkButton(
                name = "Wi-Fi", value = wifiLabel, inUse = !mobileInUse, on = wifiEnabled,
                figure = wifi?.dbmText, reading = wifi?.contentDescription ?: net.label.takeIf { !mobileInUse },
                settled = { 1f - swap }, big = big, small = small, words = words, foot = height, row = row, left = left, order = 1f,
                clickLabel = "Open internet controls", longClickLabel = "Open Wi-Fi settings",
                onClick = onTapWifi, onLongClick = onLongPressWifi, tag = "cockpit-tile-wifi",
            )
            NetworkButton(
                name = "Mobile Data", value = quickControls.mobileData.label, inUse = mobileInUse, on = dataEnabled,
                figure = mobile?.dbm?.let { "$it dBm" },
                reading = if (mobileInUse) mobile?.let { CockpitSignalModel.mobileDescription(it) } ?: net.label else null,
                settled = { swap }, big = big, small = small, words = words, foot = height, row = row, left = left, order = 2f,
                clickLabel = "Open mobile data controls", longClickLabel = "Open data usage settings",
                onClick = onTapMobileData, onLongClick = onLongPressMobileData, tag = "cockpit-tile-data",
                loading = quickControls.mobileData.isLoadingInitial,
                warn = !quickControls.mobileData.hasUsageAccess,
            )
        }

        val speeds = Modifier.width(left).then(readout).testTag("cockpit-expanded-net-speeds").arrives(2.4f, opened)
        val readouts: @Composable (Modifier) -> Unit = { part ->
            SpeedReadout("Download", net.downloadRateText, GlassPalette.SuccessGreen, up = false, inline = stacked, part)
            SpeedReadout("Upload", net.uploadRateText, GlassPalette.PrimaryCyan, up = true, inline = stacked, part)
        }
        if (stacked) {
            Column(speeds.height(figures)) { readouts(Modifier.weight(1f)) }
        } else {
            Row(speeds, horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny)) { readouts(Modifier.weight(1f)) }
        }
        Text(
            "Last minute",
            style = MaterialTheme.typography.labelSmall,
            color = LivingPalette.Quiet,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.offset(y = chartFoot).width(left).arrives(3f, opened).graphicsLayer { alpha = 1f - sin(PI.toFloat() * swap) },
        )
    }
}

/** How much smaller than designed the round parts are at [width]. */
internal fun livingScale(width: Dp): Float = (width / Tokens.Living.DesignWidth).coerceIn(Tokens.Living.MIN_SCALE, 1f)

/** Rates run from a few bytes to hundreds of megabytes; the light on the globe goes from a stroll to a run. */
private fun trafficSpeed(bytesPerSecond: Long): Float = 0.12f + 0.9f * (bytesPerSecond / 6_000_000f).coerceIn(0f, 1f).pow(0.4f)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NetworkButton(
    name: String,
    value: String,
    inUse: Boolean,
    on: Boolean,
    figure: String?,
    reading: String?,
    settled: () -> Float,
    big: Dp,
    small: Dp,
    words: Dp,
    foot: Dp,
    row: Dp,
    left: Dp,
    order: Float,
    clickLabel: String,
    longClickLabel: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    tag: String,
    loading: Boolean = false,
    warn: Boolean = false,
) {
    val haptics = rememberAppHaptics()
    val button = Modifier
        .combinedClickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            role = Role.Button,
            onClickLabel = clickLabel,
            onLongClickLabel = longClickLabel,
            onClick = {
                haptics.tick()
                onClick()
            },
            onLongClick = {
                haptics.confirm()
                onLongClick()
            },
        )
        .semantics(mergeDescendants = true) {
            contentDescription = "$name, $value"
            traversalIndex = order
        }
        .testTag(tag)
    // The words belong to a seat: they are there once the ball has reached it.
    val shown = Modifier.graphicsLayer {
        val at = if (inUse) settled() else 1f - settled()
        alpha = ((at - 0.75f) * 4f).coerceIn(0f, 1f)
    }
    val tone = if (warn) MaterialTheme.colorScheme.secondary else if (on) MaterialTheme.colorScheme.onSurface else LivingPalette.Quiet
    val title = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
    Box(Modifier.fillMaxWidth(), contentAlignment = if (inUse) Alignment.TopEnd else Alignment.TopStart) {
        if (inUse) {
            Column(Modifier.width(big + Tokens.Row).offset(x = Tokens.Row / 2).then(button), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(big)
                        .testTag("cockpit-expanded-net-connection")
                        .semantics { reading?.let { contentDescription = it } },
                    contentAlignment = Alignment.Center,
                ) {
                    if (figure != null && on) {
                        LivingFitText(
                            figure, MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS),
                            MaterialTheme.colorScheme.onSurface,
                            Modifier.offset(y = big * 0.22f).width(big * 0.80f).then(shown), TextAlign.Center, smallest = 0.5f,
                        )
                    }
                }
                Spacer(Modifier.height(Tokens.Small))
                Column(Modifier.height(words).then(shown), horizontalAlignment = Alignment.CenterHorizontally) {
                    LivingFitText(name, MaterialTheme.typography.labelSmall, LivingPalette.Quiet, Modifier.fillMaxWidth(), TextAlign.Center)
                    NetworkValue(value, title, tone, TextAlign.Center, loading)
                }
            }
        } else {
            Box(Modifier.padding(top = foot - row).width(left).height(row).then(button), contentAlignment = Alignment.CenterStart) {
                Column(Modifier.padding(start = small + Tokens.Small).then(shown)) {
                    LivingFitText(name, MaterialTheme.typography.labelSmall, LivingPalette.Quiet)
                    NetworkValue(value, title, tone, TextAlign.Start, loading)
                }
            }
        }
    }
}

@Composable
private fun NetworkValue(value: String, style: TextStyle, color: Color, align: TextAlign, loading: Boolean) {
    if (loading) {
        Box(
            Modifier.padding(top = Tokens.Tiny).fillMaxWidth(0.75f).height(Tokens.Small).clip(Tokens.PillShape)
                .background(GlassPalette.Well).shimmer(true),
        )
    } else {
        LivingFitText(value, style, color, Modifier.fillMaxWidth(), align)
    }
}

@Composable
private fun SpeedReadout(name: String, rate: String, tone: Color, up: Boolean, inline: Boolean, modifier: Modifier) {
    val figure = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR_DIGITS)
    val text = remember(rate, figure) { rateWithSmallUnit(rate, figure.fontSize * 0.54f) }
    val arrow: @Composable () -> Unit = {
        Canvas(Modifier.size(Tokens.Row)) {
            val w = Tokens.Stroke.toPx() * 0.9f
            val tip = if (up) 0f else size.height
            val wing = if (up) size.height * 0.42f else size.height * 0.58f
            val x = size.width / 2f
            drawLine(tone, Offset(x, 0f), Offset(x, size.height), w, StrokeCap.Round)
            drawLine(tone, Offset(x, tip), Offset(size.width * 0.1f, wing), w, StrokeCap.Round)
            drawLine(tone, Offset(x, tip), Offset(size.width * 0.9f, wing), w, StrokeCap.Round)
        }
    }
    if (inline) {
        Row(
            modifier.semantics(mergeDescendants = true) { contentDescription = name },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
        ) {
            arrow()
            LivingFitText(text, figure, MaterialTheme.colorScheme.onSurface, Modifier.fillMaxWidth())
        }
    } else {
        Column(modifier.semantics(mergeDescendants = true) {}) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
                arrow()
                LivingFitText(name, MaterialTheme.typography.labelSmall, LivingPalette.Quiet)
            }
            LivingFitText(text, figure, MaterialTheme.colorScheme.onSurface, Modifier.fillMaxWidth())
        }
    }
}

/** "1.4MB/s" with its unit at about half the size of the figure. */
private fun rateWithSmallUnit(rate: String, unit: TextUnit): AnnotatedString {
    val cut = rate.indexOfFirst { it.isLetter() }.takeIf { it > 0 } ?: return AnnotatedString(rate)
    return buildAnnotatedString {
        append(rate.substring(0, cut))
        withStyle(SpanStyle(color = LivingPalette.Quiet, fontSize = unit, fontWeight = FontWeight.Medium)) {
            append("\u2009")
            append(rate.substring(cut).trim())
        }
    }
}

/**
 * Download rises above the line and upload falls below it. The newest second is born at the big
 * ball on the right and drifts away to the left.
 */
private fun DrawScope.drawRateChart(history: RateHistory, box: Rect, time: Float, grown: Float, online: Float, moving: Boolean) {
    val middle = box.top + box.height * 0.60f
    val steps = 60
    for (up in listOf(false, true)) {
        val tone = if (up) GlassPalette.PrimaryCyan else GlassPalette.SuccessGreen
        val way = if (up) 1f else -1f
        val room = if (up) box.bottom - middle else middle - box.top
        val peak = history.peak(up)
        fun y(part: Float): Float {
            val born = ((part - (1f - grown)) * 6f).coerceIn(0f, 1f)
            val rate = history.rate(up, ((1f - part) * Tokens.Living.CHART_SECONDS * 1_000f).toLong())
            return middle + way * (Tokens.Hairline.toPx() * 2f + room * 0.92f * (rate / peak).coerceIn(0f, 1f).pow(0.55f) * born * online)
        }
        val line = Path()
        var lastY = 0f
        for (i in 0..steps) {
            val x = box.left + box.width * i / steps
            val now = y(i / steps.toFloat())
            if (i == 0) line.moveTo(x, now) else line.quadraticTo(x - box.width / steps, lastY, x - box.width / steps / 2f, (lastY + now) / 2f)
            lastY = now
        }
        line.lineTo(box.right, lastY)
        val fill = Path().apply {
            addPath(line)
            lineTo(box.right, middle)
            lineTo(box.left, middle)
            close()
        }
        val fade = { strength: Float -> Brush.horizontalGradient(0f to tone.copy(alpha = 0f), 0.25f to tone.copy(alpha = strength), startX = box.left, endX = box.right) }
        drawPath(fill, fade(0.22f))
        drawPath(line, fade(0.20f), style = Stroke(5.dp.toPx(), cap = StrokeCap.Round))
        drawPath(line, fade(1f), style = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round))
        if (!moving) continue
        // Light on the lines: download runs in from the ball, upload goes out to it.
        for (k in 0 until 3) {
            val u = (time * (if (up) 0.27f else 0.34f) + k / 3f) % 1f
            val part = if (up) u else 1f - u
            val strength = sin(PI.toFloat() * u) * online * grown
            drawCircle(CockpitLivePalette.White, 2.dp.toPx(), Offset(box.left + box.width * part, y(part)), 0.85f * strength)
            drawCircle(tone, 5.dp.toPx(), Offset(box.left + box.width * part, y(part)), 0.25f * strength)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Switches, torch bar and Private DNS
// ---------------------------------------------------------------------------------------------

/** The line under the networks when Android hides the Wi-Fi name from DriveLift. */
@Composable
internal fun WifiNameHint(hint: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Tokens.TouchTarget)
            .livingSlab(MaterialTheme.colorScheme.primary)
            .clickable(role = Role.Button, onClickLabel = hint, onClick = onClick)
            .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
            .testTag("cockpit-wifi-location-hint"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Snug),
    ) {
        Icon(Icons.Outlined.LocationOn, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(Tokens.IconSmall))
        LivingFitText(hint, MaterialTheme.typography.labelMedium, MaterialTheme.colorScheme.primary, Modifier.weight(1f))
    }
}

/** A light that runs once when [key] changes: 1 at the change, falling to 0. */
@Composable
private fun rememberHit(key: Any?): State<Float> {
    val hit = remember { Animatable(0f) }
    val level = LocalMotionLevel.current
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(key) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        if (level != MotionLevel.FULL) return@LaunchedEffect
        hit.snapTo(1f)
        hit.animateTo(0f, tween(Tokens.Living.SWITCH_MS))
    }
    return hit.asState()
}

@Composable
private fun on(value: Boolean, label: String): State<Float> =
    animateFloatAsState(if (value) 1f else 0f, AppMotion.spec(Tokens.Living.SWITCH_MS), label = label)

/** Bluetooth, Sound, Torch and, where the phone has it, Android Auto: four across, or two and two. */
@Composable
internal fun SwitchDeck(
    quickControls: CockpitQuickControlsState,
    torchState: TorchUiState,
    clock: State<Long>,
    opened: () -> Float,
    onTapBluetooth: () -> Unit,
    onCycleRingerMode: () -> Unit,
    onToggleTorch: () -> Unit,
    onTapAndroidAuto: () -> Unit,
    onLongPressAndroidAuto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val moving = LocalMotionLevel.current == MotionLevel.FULL
    val quiet = LivingPalette.Quiet
    val words = MaterialTheme.colorScheme.onSurface

    val bluetooth = quickControls.bluetooth
    val btOn by on(bluetooth.isEnabled, "bluetooth")
    val btHeld by on(bluetooth.isEnabled && bluetooth.connectedCount > 0, "bluetooth-held")
    val btTone = { lerp(GlassPalette.SecondaryViolet, GlassPalette.PrimaryCyan, btHeld) }

    val mode = quickControls.ringer.mode
    val ringer by on(mode == CockpitRingerMode.NORMAL, "ringer")
    val vibrate by on(mode == CockpitRingerMode.VIBRATE, "vibrate")
    val silent by on(mode == CockpitRingerMode.SILENT, "silent")
    val soundHit by rememberHit(mode)
    val soundTone = {
        when {
            ringer > 0.5f -> GlassPalette.SuccessGreen
            vibrate > 0.5f -> GlassPalette.PrimaryCyan
            else -> GlassPalette.SecondaryViolet
        }
    }

    val torchReady = torchState.available
    val torchIsOn = torchState.isOn && torchReady
    val torch by on(torchIsOn, "torch")
    val lamp by animateFloatAsState(
        if (torchState.maxLevel <= 1) 1f else (torchState.brightnessLevel.toFloat() / torchState.maxLevel).coerceIn(0f, 1f),
        AppMotion.spec(Tokens.Living.BAR_MS), label = "lamp",
    )

    val auto = quickControls.androidAuto
    val autoOn by on(auto.enabled && !auto.busy, "auto")
    val autoBusy by on(auto.busy, "auto-busy")
    val road = remember { Meter() }

    BoxWithConstraints(modifier.fillMaxWidth()) {
        val count = if (auto.installed) 4 else 3
        val ball = Tokens.Living.SwitchBall * livingScale(maxWidth)
        val narrowest = Tokens.Living.SwitchColumnMin * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
        val columns = if (maxWidth / count >= narrowest) count else 2
        val cell = Modifier.width(maxWidth / columns)
        val switches: List<@Composable (Modifier) -> Unit> = buildList {
            add { m ->
                LivingSwitch(
                    name = "Bluetooth", value = bluetooth.label, source = LIVE_ORBITS, ball = ball, time = clock,
                    rim = { lerp(LivingPalette.Edge, btTone(), btOn) },
                    face = { OrbitsFace(btOn, btHeld, btTone()) },
                    over = { at, r -> livingSign(LivingSign.BLUETOOTH, at, r * 0.9f, lerp(LivingPalette.Quiet, CockpitLivePalette.White, btOn), cut = 1f - btOn) },
                    clickLabel = "Open Bluetooth settings", onClick = onTapBluetooth,
                    valueColor = if (!bluetooth.hasPermission) MaterialTheme.colorScheme.secondary else if (bluetooth.isEnabled) words else quiet,
                    modifier = m.testTag("cockpit-tile-bluetooth"),
                )
            }
            add { m ->
                LivingSwitch(
                    name = "Sound", value = quickControls.ringer.label, source = LIVE_SOUND, ball = ball, time = clock,
                    rim = { soundTone() },
                    face = { SoundFace(ringer, vibrate, silent, hit = soundHit) },
                    over = { at, r ->
                        val t = clock.value / 1_000f
                        val swing = if (moving) sin(t * 15f) * 9f * ringer * (0.35f + 0.65f * max(0f, sin(t * 2.64f)).pow(2)) else 0f
                        rotate(swing, at) {
                            livingSign(LivingSign.BELL, at, r * 0.86f, CockpitLivePalette.White, 1f - vibrate, cut = silent)
                        }
                        val shake = if (moving) sin(t * 70f) * r * 0.034f * vibrate else 0f
                        livingSign(LivingSign.VIBRATE, at + Offset(shake, 0f), r * 0.9f, CockpitLivePalette.White, vibrate)
                    },
                    clickLabel = "Cycle ringer mode", onClick = onCycleRingerMode,
                    modifier = m.testTag("cockpit-tile-ringer"),
                )
            }
            add { m ->
                LivingSwitch(
                    name = "Torch", value = if (!torchReady) "Cam Busy" else if (torchIsOn) "On" else "Off",
                    source = LIVE_LAMP, ball = ball, time = clock,
                    rim = { lerp(LivingPalette.Edge, GlassPalette.HudAmber, torch) },
                    face = { LampFace(torch, lamp, LivingPalette.Torch) },
                    over = { at, r ->
                        livingSign(LivingSign.TORCH, at, r * 0.86f, lerp(LivingPalette.Quiet, LivingPalette.LampInk, (torch * 1.6f - 0.3f).coerceIn(0f, 1f)), cut = 1f - torch)
                    },
                    clickLabel = if (!torchReady) "Torch unavailable while camera is in use" else if (torchIsOn) "Turn torch off" else "Turn torch on",
                    onClick = onToggleTorch, enabled = torchReady,
                    valueColor = if (torchIsOn) words else quiet,
                    spill = { LivingPalette.Torch to torch * (0.35f + 0.65f * lamp) },
                    modifier = m.graphicsLayer { alpha = if (torchReady) 1f else 0.6f }.testTag("cockpit-torch-toggle"),
                )
            }
            if (auto.installed) add { m ->
                LivingSwitch(
                    name = "Android Auto", value = auto.label, source = LIVE_ROAD, ball = ball, time = clock,
                    rim = { lerp(LivingPalette.Edge, GlassPalette.PrimaryCyan, max(autoOn, autoBusy)) },
                    face = { RoadFace(autoOn, road.advance(clock.value / 1_000f, autoOn * 0.55f), autoBusy, GlassPalette.PrimaryCyan) },
                    over = { at, r ->
                        val bump = if (moving) sin(clock.value / 1_000f * 9f) * r * 0.017f * autoOn else 0f
                        livingSign(LivingSign.CAR, at + Offset(0f, bump), r * 0.86f, lerp(LivingPalette.Quiet, CockpitLivePalette.White, autoOn), cut = (1f - autoOn) * (1f - autoBusy))
                    },
                    clickLabel = if (auto.enabled) "Turn Android Auto off" else "Turn Android Auto on",
                    onClick = onTapAndroidAuto, enabled = !auto.busy,
                    onLongClick = onLongPressAndroidAuto, longClickLabel = "Open Android Auto app info",
                    valueColor = if (auto.enabled) words else quiet,
                    modifier = m.testTag("cockpit-tile-android-auto"),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Tokens.Medium)) {
            switches.chunked(columns).forEachIndexed { row, group ->
                Row {
                    group.forEachIndexed { column, switch -> switch(cell.arrives(5f + row * columns + column, opened)) }
                }
            }
        }
    }
}

/** The lamp's light poured into a bar, with SOS beside it, for as long as the torch is on. */
@Composable
internal fun TorchBar(
    torchState: TorchUiState,
    clock: State<Long>,
    onBrightnessChange: (Int) -> Unit,
    onToggleSos: () -> Unit,
) {
    val still = LocalMotionLevel.current == MotionLevel.STILL
    AnimatedVisibility(
        visible = torchState.isOn,
        enter = if (still) fadeIn(snap()) else expandVertically(tween(Tokens.Living.SWITCH_MS)) + fadeIn(tween(Tokens.Living.SWITCH_MS)),
        exit = if (still) fadeOut(snap()) else shrinkVertically(tween(Tokens.Living.SWITCH_MS)) + fadeOut(tween(Tokens.Living.SWITCH_MS / 2)),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = Tokens.Medium).testTag("cockpit-torch-controls-row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            val top = torchState.maxLevel.coerceAtLeast(1)
            val steps = torchState.supportsBrightnessSlider && top > 1
            val set = { level: Int -> onBrightnessChange(level.coerceIn(1, top)) }
            LivingLightBar(
                level = if (top <= 1) 1f else ((torchState.brightnessLevel - 1f) / (top - 1f)),
                tone = GlassPalette.HudAmber,
                time = clock,
                sign = LivingSign.TORCH,
                label = "${torchState.brightnessPercent}%",
                onLevel = if (steps) {
                    { part -> set(1 + (part * (top - 1)).roundToInt()) }
                } else {
                    null
                },
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {
                        contentDescription = "Torch brightness"
                        progressBarRangeInfo = ProgressBarRangeInfo(torchState.brightnessLevel.toFloat(), 1f..top.toFloat())
                        if (steps) {
                            setProgress { target ->
                                set(target.roundToInt())
                                true
                            }
                        }
                    }
                    .testTag("cockpit-torch-slider"),
            )
            val tone = when {
                !torchState.available -> LivingPalette.Quiet
                torchState.sosActive -> MaterialTheme.colorScheme.error
                else -> MaterialTheme.colorScheme.onSurface
            }
            Row(
                Modifier
                    .defaultMinSize(minWidth = Tokens.Cockpit.SosPillMinWidth, minHeight = Tokens.Living.BarHeight)
                    .livingSlab(if (torchState.sosActive) GlassPalette.DestructiveRed else LivingPalette.Edge, Tokens.PillShape)
                    .background(if (torchState.sosActive) GlassPalette.DestructiveGlow else Color.Transparent)
                    .clickable(
                        enabled = torchState.available,
                        role = Role.Button,
                        onClickLabel = if (torchState.sosActive) "Stop flashlight SOS" else "Start flashlight SOS",
                        onClick = onToggleSos,
                    )
                    .padding(horizontal = Tokens.Medium)
                    .testTag("cockpit-torch-sos"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Outlined.Bolt, contentDescription = null, tint = tone, modifier = Modifier.size(Tokens.IconSmall))
                Text("SOS", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = tone, maxLines = 1)
            }
        }
    }
}

/**
 * Private DNS as a shield everything passes through: loose questions go in on the right, one calm
 * line comes out behind it. Off, the lines stand still and the shield is open.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ShieldStrip(
    label: String,
    isOn: Boolean,
    canSwitch: Boolean,
    clock: State<Long>,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = rememberAppHaptics()
    val lit by on(isOn, "dns")
    val shader = rememberLiveShader(LIVE_SHIELD)
    val tone = MaterialTheme.colorScheme.secondary
    val words = remember(label, canSwitch, tone) {
        buildAnnotatedString {
            append(label)
            if (!canSwitch) withStyle(SpanStyle(color = tone)) { append(" \u00B7 Set up") }
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .livingSlab(lerp(LivingPalette.Edge, GlassPalette.SecondaryViolet, lit), Tokens.Living.StripShape)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = when {
                    !canSwitch -> "Set up Private DNS switching"
                    isOn -> "Turn Private DNS off"
                    else -> "Turn Private DNS on"
                },
                onLongClickLabel = "Open network settings",
                onClick = {
                    haptics.tick()
                    onClick()
                },
                onLongClick = {
                    haptics.confirm()
                    onLongClick()
                },
            )
            .semantics(mergeDescendants = true) { contentDescription = "Private DNS, ${words.text}" }
            .testTag("cockpit-tile-dns"),
    ) {
        Canvas(Modifier.matchParentSize()) { drawShieldLines(shader, lit, clock.value / 1_000f) }
        Row(
            Modifier.fillMaxWidth().padding(Tokens.Tiny),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Row),
        ) {
            Canvas(Modifier.size(Tokens.EmptyState).pressSpring()) {
                val r = size.minDimension / 2f
                val rim = lerp(LivingPalette.Edge, GlassPalette.SecondaryViolet, lit)
                drawCircle(LivingPalette.Obsidian, r)
                drawCircle(rim, r - Tokens.Living.Rim.toPx() / 2f, alpha = 0.9f, style = Stroke(Tokens.Living.Rim.toPx()))
                livingSign(LivingSign.SHIELD, center, r * 1.12f, lerp(LivingPalette.Quiet, CockpitLivePalette.White, lit))
                livingSign(LivingSign.CLOSE, center, r * 0.56f, LivingPalette.Quiet, 1f - lit)
                val g = r * 1.12f
                val tick = Path().apply {
                    moveTo(center.x - g * 0.15f, center.y + g * 0.01f)
                    lineTo(center.x - g * 0.03f, center.y + g * 0.13f)
                    lineTo(center.x + g * 0.17f, center.y - g * 0.12f)
                }
                drawPath(tick, GlassPalette.SuccessGreen, lit, Stroke(g * 0.09f, cap = StrokeCap.Round))
            }
            Column(Modifier.weight(1f)) {
                LivingFitText("Private DNS", MaterialTheme.typography.labelSmall, LivingPalette.Quiet)
                LivingFitText(
                    words, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    if (isOn) MaterialTheme.colorScheme.onSurface else LivingPalette.Quiet,
                )
            }
        }
    }
}

private fun DrawScope.drawShieldLines(shader: LiveShader?, lit: Float, time: Float) {
    val sx = Tokens.Section.toPx()
    if (shader != null && shadersRun()) {
        // The program's own unit is a third of a dp.
        val unit = density / 3f
        shader.set("b", 0f, 0f, size.width / unit, size.height / unit)
        shader.set("sx", sx / unit)
        shader.set("on", lit)
        shader.set("time", time)
        shader.set("col", lerp(GlassPalette.SecondaryViolet, GlassPalette.PrimaryCyan, 0.35f))
        shader.set("txt", Tokens.TouchTarget.toPx() / unit, size.width * 0.62f / unit)
        shader.set("al", 1f)
        scale(unit, Offset.Zero) { drawRect(shader.brush, size = Size(size.width / unit, size.height / unit)) }
        return
    }
    val middle = size.height / 2f
    for (i in -3..3) {
        val from = Offset(size.width, middle + i * size.height * 0.13f)
        val line = Path().apply {
            moveTo(sx, middle)
            cubicTo(size.width * 0.55f, middle, size.width * 0.60f, from.y, from.x, from.y)
        }
        drawPath(
            line,
            Brush.horizontalGradient(
                0.60f to GlassPalette.SecondaryViolet.copy(alpha = 0f), 1f to GlassPalette.SecondaryViolet.copy(alpha = 0.16f + 0.30f * lit),
            ),
            style = Stroke(Tokens.Hairline.toPx()),
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Pinned apps
// ---------------------------------------------------------------------------------------------

/** Every pinned app in the switches' own columns, whole, on as many rows as it takes. */
@Composable
internal fun PinnedAppsDeck(
    apps: List<PinnedAppInfo>,
    icons: Map<String, ImageBitmap?>,
    opened: () -> Float,
    onLaunch: (PinnedAppInfo, Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
        Text(
            text = "Pinned Apps",
            style = MaterialTheme.typography.labelMedium,
            color = LivingPalette.Quiet,
            modifier = Modifier.arrives(10f, opened),
        )
        if (apps.isEmpty()) {
            Text(
                text = "Pin launcher apps in Cockpit Hub for 1-tap launch",
                style = MaterialTheme.typography.bodySmall,
                color = LivingPalette.Quiet,
                modifier = Modifier.arrives(11f, opened),
            )
            return@Column
        }
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("cockpit-pinned-apps-row")) {
            val columns = (maxWidth / Tokens.Cockpit.PinnedAppCell).toInt().coerceIn(2, 4)
            val cell = maxWidth / columns
            Column(verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                apps.chunked(columns).forEachIndexed { row, group ->
                    Row {
                        group.forEachIndexed { column, app ->
                            PinnedApp(app, icons[app.packageName], cell, onLaunch, Modifier.arrives(11f + 0.9f * (row * columns + column), opened))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PinnedApp(app: PinnedAppInfo, icon: ImageBitmap?, width: Dp, onLaunch: (PinnedAppInfo, Rect) -> Unit, modifier: Modifier) {
    var place by remember { mutableStateOf(Rect.Zero) }
    Column(
        modifier = modifier
            .width(width)
            .defaultMinSize(minHeight = Tokens.TouchTarget)
            .clip(Tokens.Living.SlabShape)
            .clickable(role = Role.Button, onClickLabel = "Open ${app.label}") { onLaunch(app, place) }
            .padding(vertical = Tokens.Tiny)
            .testTag("cockpit-pinned-${app.packageName}"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
    ) {
        Box(
            modifier = Modifier
                .pressSpring()
                .size(min(Tokens.Living.PinnedIcon, width - Tokens.Small))
                .onGloballyPositioned { place = it.boundsInWindow() }
                .clip(CircleShape)
                .background(LivingPalette.Obsidian)
                .border(Tokens.Hairline, LivingPalette.Edge.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (icon != null) {
                Image(bitmap = icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(CircleShape))
            } else {
                Icon(Icons.Outlined.Apps, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary, modifier = Modifier.size(Tokens.IconSmall))
            }
        }
        LivingFitText(app.label, MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurface, Modifier.fillMaxWidth().padding(horizontal = Tokens.GridGap), TextAlign.Center)
    }
}

/** The short confirmation at the foot of the panel, for one too long to stand in the header. */
@Composable
internal fun LongConfirmation(message: String, modifier: Modifier = Modifier) {
    Text(
        text = message,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
        color = GlassPalette.HudElectricCyan,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .fillMaxWidth()
            .livingSlab(GlassPalette.PrimaryCyan, Tokens.PillShape)
            .padding(horizontal = Tokens.Gutter, vertical = Tokens.Small)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag("cockpit-quick-status"),
    )
}
