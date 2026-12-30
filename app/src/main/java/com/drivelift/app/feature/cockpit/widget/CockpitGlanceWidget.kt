package com.drivelift.app.feature.cockpit.widget

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import android.os.SystemClock
import android.provider.AlarmClock
import android.text.format.DateFormat
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.drivelift.app.Graph
import com.drivelift.app.R
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.cockpit.hardware.CockpitQuickControlsController
import com.drivelift.app.feature.cockpit.hardware.CockpitSignalReader
import com.drivelift.app.feature.cockpit.hardware.CockpitTelemetryMonitor
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.hardware.NextAlarmFormatter
import com.drivelift.app.feature.cockpit.hardware.NextAlarmUiModel
import com.drivelift.app.feature.cockpit.hardware.TelemetryHudSnapshot
import com.drivelift.app.feature.cockpit.notifications.DriveLiftTelemetrySummary
import com.drivelift.app.feature.desktopdrop.model.ConnectivityMode
import com.drivelift.app.feature.desktopdrop.model.ServerStatus
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.Tokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.time.ZoneId

/** Responsive size bucket for the Home Screen Master Widget (Android 12+ SizeF mapping). */
enum class WidgetSizeVariant(
    val layoutResId: Int,
    val largeFontLayoutResId: Int,
    val gaugeSizeDp: Float,
    val largeFontGaugeSizeDp: Float,
    val tileHeightDp: Float,
    val showAppLabels: Boolean,
    val showExtendedTelemetry: Boolean,
    val showTallNetworkRow: Boolean,
    /** Signal chip shows network type and dBm beside its icons (otherwise icons only). */
    val showSignalNumbers: Boolean = false,
) {
    COMPACT(
        layoutResId = R.layout.cockpit_widget_compact,
        largeFontLayoutResId = R.layout.cockpit_widget_compact_large,
        gaugeSizeDp = 30f,
        largeFontGaugeSizeDp = 18f,
        tileHeightDp = 36f,
        showAppLabels = false,
        showExtendedTelemetry = false,
        showTallNetworkRow = true,
    ),
    NORMAL(
        layoutResId = R.layout.cockpit_widget_master,
        largeFontLayoutResId = R.layout.cockpit_widget_master_large,
        gaugeSizeDp = 56f,
        largeFontGaugeSizeDp = 22f,
        tileHeightDp = 44f,
        showAppLabels = true,
        showExtendedTelemetry = true,
        showTallNetworkRow = true,
    ),
    TALL(
        layoutResId = R.layout.cockpit_widget_tall,
        largeFontLayoutResId = R.layout.cockpit_widget_tall_large,
        gaugeSizeDp = 60f,
        largeFontGaugeSizeDp = 22f,
        tileHeightDp = 44f,
        showAppLabels = true,
        showExtendedTelemetry = true,
        showTallNetworkRow = true,
        showSignalNumbers = true,
    ),
    EXPANDED(
        layoutResId = R.layout.cockpit_widget_expanded,
        largeFontLayoutResId = R.layout.cockpit_widget_expanded_large,
        // Same as TALL, so the two sizes share one gauge bitmap and the room goes to bigger dock icons.
        gaugeSizeDp = 60f,
        largeFontGaugeSizeDp = 42f,
        tileHeightDp = 46f,
        showAppLabels = true,
        showExtendedTelemetry = true,
        showTallNetworkRow = true,
        showSignalNumbers = true,
    ),
    ;

    fun resolveLayoutResId(fontScale: Float): Int =
        if (fontScale >= LARGE_FONT_LAYOUT_THRESHOLD) largeFontLayoutResId else layoutResId

    fun resolveGaugeSizeDp(fontScale: Float): Float =
        if (fontScale >= LARGE_FONT_LAYOUT_THRESHOLD) largeFontGaugeSizeDp else gaugeSizeDp

    /**
     * Explicit large-text trade-off: `4x2` (`COMPACT`) never shows secondary telemetry captions;
     * `4x3`/`5x3` (`NORMAL`) omits charge/temp and `X.XG free` from `1.15x` upward so true `sp`
     * primary clock and live readouts fit; `4x4` and `expanded` preserve all telemetry captions.
     */
    fun showsSecondaryTelemetry(fontScale: Float): Boolean = when (this) {
        COMPACT -> false
        NORMAL -> fontScale < LARGE_FONT_LAYOUT_THRESHOLD
        TALL, EXPANDED -> true
    }

    /** Dock app icon bitmap size. Tall sizes draw them about 1.5 times larger (owner request, 18 Dec 2026). */
    val dockHaloDp: Float
        get() = when (this) {
            COMPACT -> 24f
            NORMAL -> 28f
            TALL, EXPANDED -> 42f
        }

    /** Tall sizes have the next prayer, battery trend and media rows, and live speed in the signal chip. */
    val hasExtraRows: Boolean get() = this == TALL || this == EXPANDED

    /**
     * The smallest widget heights, in dp, at which the prayer and battery row and then also the
     * media row fit above the dock without clipping it. Checked by measuring the real layouts in
     * CockpitWidgetExtrasTest; below them the gaps stay plain spacing.
     */
    fun extraRowMinHeightsDp(fontScale: Float): Pair<Float, Float> {
        val large = fontScale >= LARGE_FONT_LAYOUT_THRESHOLD
        return when (this) {
            // The media row holds 48 dp touch targets, so it needs more room than the info row.
            TALL -> if (large) 364f to 412f else 312f to 348f
            EXPANDED -> if (large) 400f to 444f else 336f to 372f
            else -> Float.MAX_VALUE to Float.MAX_VALUE
        }
    }

    /** Which extra rows fit at [heightDp]; both when the launcher has not said (previews, tests). */
    fun extraRowsFit(heightDp: Float?, fontScale: Float): Pair<Boolean, Boolean> {
        if (!hasExtraRows) return false to false
        if (heightDp == null || heightDp <= 0f) return true to true
        val (info, media) = extraRowMinHeightsDp(fontScale)
        return (heightDp >= info) to (heightDp >= media)
    }

    companion object {
        const val LARGE_FONT_LAYOUT_THRESHOLD = 1.15f
    }
}

data class BatteryHudMetric(
    val percent: Int,
    val fraction: Float,
    val valueText: String,
    val label: String = "BATT",
    val isCharging: Boolean = false,
    val isLow: Boolean = false,
    /** Live battery current, for example `-510 mA` while draining or `+2,450 mA` while charging. */
    val current: BatteryCurrentReading = CockpitWidgetModel.unknownCurrent(),
    /** Live battery charge counter in mAh, converted from `BATTERY_PROPERTY_CHARGE_COUNTER` (uAh). */
    val charge: BatteryChargeReading = CockpitWidgetModel.unknownCharge(),
    /** Battery temperature in tenths of a degree Celsius (from `BatteryManager.EXTRA_TEMPERATURE`). */
    val temperatureTenthsC: Int? = null,
    /** Amber alerts latched by the reader; null means judge the figures above by enter values only. */
    val alerts: BatteryAlerts? = null,
)

data class RamHudMetric(
    val freeGb: Double,
    val usedGb: Double = 0.0,
    val totalGb: Double = 0.0,
    val fraction: Float,
    val valueText: String,
    val label: String = "RAM",
    val usedPercentText: String = "--%",
    val freeText: String = "-- free",
    /** `ActivityManager.MemoryInfo.lowMemory` at the time of the reading. */
    val lowMemory: Boolean = false,
    /** RAM alert latched by the reader; null means judge [usedPercentText] by the enter value only. */
    val alert: Boolean? = null,
)

/**
 * Explicit widget broadcast actions and unique per-button `PendingIntent` request codes so Android
 * never collapses clicks across interactive buttons or drops rapid taps (Torch, Drop, Island,
 * App Dock pager `<` / `>`, and pinned app shortcuts).
 */
object CockpitWidgetActions {
    const val ACTION_OPEN_CLOCK = "com.drivelift.app.cockpit.widget.OPEN_CLOCK"
    const val ACTION_OPEN_ALARM = "com.drivelift.app.cockpit.widget.OPEN_ALARM"
    const val ACTION_OPEN_DRIVELIFT = "com.drivelift.app.cockpit.widget.OPEN_DRIVELIFT"
    const val ACTION_TOGGLE_DROP = "com.drivelift.app.cockpit.widget.TOGGLE_DROP"
    const val ACTION_TOGGLE_TORCH = "com.drivelift.app.cockpit.widget.TOGGLE_TORCH"
    const val ACTION_TOGGLE_ISLAND = "com.drivelift.app.cockpit.widget.TOGGLE_ISLAND"
    const val ACTION_PINNED_PREV = "com.drivelift.app.cockpit.widget.PINNED_PREV"
    const val ACTION_PINNED_NEXT = "com.drivelift.app.cockpit.widget.PINNED_NEXT"
    const val ACTION_LAUNCH_APP = "com.drivelift.app.cockpit.widget.LAUNCH_APP"
    const val ACTION_REFRESH_TELEMETRY = "com.drivelift.app.cockpit.widget.REFRESH_TELEMETRY"
    const val ACTION_MEDIA_PREVIOUS = "com.drivelift.app.cockpit.widget.MEDIA_PREVIOUS"
    const val ACTION_MEDIA_PLAY_PAUSE = "com.drivelift.app.cockpit.widget.MEDIA_PLAY_PAUSE"
    const val ACTION_MEDIA_NEXT = "com.drivelift.app.cockpit.widget.MEDIA_NEXT"

    /** Every DriveLift widget button action; only [CockpitWidgetActionReceiver] handles these. */
    val BUTTON_ACTIONS: Set<String> = setOf(
        ACTION_OPEN_CLOCK,
        ACTION_OPEN_ALARM,
        ACTION_OPEN_DRIVELIFT,
        ACTION_TOGGLE_DROP,
        ACTION_TOGGLE_TORCH,
        ACTION_TOGGLE_ISLAND,
        ACTION_PINNED_PREV,
        ACTION_PINNED_NEXT,
        ACTION_LAUNCH_APP,
        ACTION_REFRESH_TELEMETRY,
        ACTION_MEDIA_PREVIOUS,
        ACTION_MEDIA_PLAY_PAUSE,
        ACTION_MEDIA_NEXT,
    )

    fun isButtonAction(action: String?): Boolean = action != null && action in BUTTON_ACTIONS

    const val EXTRA_APP_WIDGET_ID = "cockpit_app_widget_id"
    const val EXTRA_PACKAGE_NAME = "cockpit_pinned_package"

    const val SLOT_CLOCK = 1
    const val SLOT_ALARM = 2
    const val SLOT_STATUS = 3
    const val SLOT_DROP = 4
    const val SLOT_TORCH = 5
    const val SLOT_ISLAND = 6
    const val SLOT_PAGER_PREV = 7
    const val SLOT_PAGER_NEXT = 8
    const val SLOT_DOCK_EMPTY = 9
    const val SLOT_PINNED_APP_BASE = 10
    const val SLOT_GAUGES_REFRESH = 14
    const val SLOT_MEDIA_PREVIOUS = 15
    const val SLOT_MEDIA_PLAY_PAUSE = 16
    const val SLOT_MEDIA_NEXT = 17

    private const val REQUEST_CODE_STRIDE = 32

    /** Deterministic, strictly unique request code for every `(appWidgetId, buttonSlot)` pair. */
    fun requestCodeFor(appWidgetId: Int, slot: Int): Int =
        (appWidgetId.coerceAtLeast(0) * REQUEST_CODE_STRIDE) + slot

    fun createBroadcastPendingIntent(
        context: Context,
        appWidgetId: Int,
        slot: Int,
        action: String,
        packageName: String? = null,
    ): PendingIntent {
        val intent = Intent(context, CockpitWidgetActionReceiver::class.java).apply {
            this.action = action
            setPackage(context.packageName)
            data = Uri.parse("drivelift://cockpit-widget/$appWidgetId/$slot")
            putExtra(EXTRA_APP_WIDGET_ID, appWidgetId)
            if (packageName != null) {
                putExtra(EXTRA_PACKAGE_NAME, packageName)
            }
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(appWidgetId, slot),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

/**
 * 60-second cache for today's mobile data total so 1-2 s network widget partial patches do not
 * repeatedly query `NetworkStatsManager.querySummaryForDevice` in `system_server`.
 * Invalidated on screen-on and refreshed on full widget rebuilds or after [ttlMs].
 */
internal class TodayMobileDataCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val elapsedClock: () -> Long = SystemClock::elapsedRealtime,
    private val reader: (Context) -> String = { ctx ->
        CockpitQuickControlsController.readTodayMobileDataLabel(ctx)
    },
) {
    private val lock = Any()
    private var cachedLabel: String? = null
    private var lastReadElapsedMs: Long = Long.MIN_VALUE

    fun get(context: Context, forceRefresh: Boolean = false): String = synchronized(lock) {
        val now = elapsedClock()
        val fresh = !forceRefresh &&
            cachedLabel != null &&
            lastReadElapsedMs != Long.MIN_VALUE &&
            (now - lastReadElapsedMs) in 0L until ttlMs
        if (fresh) {
            return cachedLabel!!
        }
        val value = reader(context)
        cachedLabel = value
        lastReadElapsedMs = now
        value
    }

    fun invalidate() = synchronized(lock) {
        cachedLabel = null
        lastReadElapsedMs = Long.MIN_VALUE
    }

    companion object {
        const val DEFAULT_TTL_MS = 60_000L
    }
}

/**
 * Home Screen Cyber-Glass Bento HUD Master Widget builder & state synchronizer.
 *
 * Uses direct `RemoteViews` + `AppWidgetManager.updateAppWidget()` with unique `PendingIntent`
 * request codes per interactive button so rapid taps (such as multi-tap Torch and App Dock `<`/`>`
 * paging) never stall in a background worker, and decouples frequent telemetry refreshes onto
 * lightweight `AppWidgetManager.partiallyUpdateAppWidget()` calls so telemetry ticks never wipe
 * out or drop interactive click events.
 */
class CockpitGlanceWidget {

    companion object {
        private const val WIDGET_PREFS = "cockpit_widget_state"
        private const val KEY_PINNED_PAGE_PREFIX = "pinned_page_"
        private const val KEY_DROP_LIVE_OVERRIDE = "drop_live_override"

        internal const val COMPACT_MIN_WIDTH_DP = 180f
        internal const val COMPACT_MIN_HEIGHT_DP = 110f
        internal const val NORMAL_MIN_HEIGHT_DP = 200f
        internal const val TALL_MIN_HEIGHT_DP = 280f
        internal const val EXPANDED_MIN_WIDTH_DP = 336f
        internal const val EXPANDED_MIN_HEIGHT_DP = 368f

        /** Maps launcher widget bounds in dp to its responsive [WidgetSizeVariant]. */
        fun selectWidgetSizeVariant(widthDp: Float, heightDp: Float): WidgetSizeVariant = when {
            heightDp < NORMAL_MIN_HEIGHT_DP -> WidgetSizeVariant.COMPACT
            heightDp < TALL_MIN_HEIGHT_DP -> WidgetSizeVariant.NORMAL
            widthDp >= EXPANDED_MIN_WIDTH_DP && heightDp >= EXPANDED_MIN_HEIGHT_DP -> WidgetSizeVariant.EXPANDED
            else -> WidgetSizeVariant.TALL
        }

        /** Formats live network connection + throughput for the widget network chip, hiding idle text. */
        fun formatWidgetNetworkSpeed(
            snapshot: IdleNetworkSnapshot,
            wifiSsid: String? = null,
            compact: Boolean = false,
        ): String {
            if (snapshot.kind == IdleNetworkKind.OFFLINE) return "Offline"
            val baseLabel = if (snapshot.kind == IdleNetworkKind.WIFI && !wifiSsid.isNullOrBlank()) {
                wifiSsid
            } else {
                snapshot.label
            }
            if (!snapshot.hasActiveTraffic) return baseLabel
            if (compact) {
                return if (snapshot.downloadBytesPerSec >= snapshot.uploadBytesPerSec && snapshot.hasDownloadTraffic) {
                    "$baseLabel \u2193 ${snapshot.downloadRateText}"
                } else {
                    "$baseLabel \u2191 ${snapshot.uploadRateText}"
                }
            }
            return buildString {
                append(baseLabel)
                if (snapshot.hasDownloadTraffic) {
                    append(" \u2193 ")
                    append(snapshot.downloadRateText)
                }
                if (snapshot.hasUploadTraffic) {
                    append(" \u2191 ")
                    append(snapshot.uploadRateText)
                }
            }
        }

        /**
         * Resolves launchable pinned apps for the widget dock, falling back to up to 4 resolved
         * launchable apps on the device. Returns an empty list when no launchable apps resolve so
         * the dock shows a labeled setup action instead of dead shortcuts.
         */
        fun resolveDockApps(context: Context): List<PinnedAppInfo> {
            val cockpit = Graph.get(context).cockpit
            val repo = cockpit.pinnedAppsRepo
            val pinned = repo.resolvePinnedApps(cockpit.prefsRepo.state.value.pinnedPackages)
                .filter { repo.isLaunchable(it.packageName) }
            if (pinned.isNotEmpty()) return pinned

            val launchable = repo.listLaunchableApps(excludeSelf = true)
                .filter { repo.isLaunchable(it.packageName) }
            if (launchable.isEmpty()) return emptyList()

            val byPkg = launchable.associateBy { it.packageName }
            val preferred = DEFAULT_DOCK_PACKAGES.mapNotNull { byPkg[it] }
            val combined = (preferred + launchable).distinctBy { it.packageName }
            return combined.take(CockpitWidgetModel.PINNED_PER_PAGE)
        }

        private val DEFAULT_DOCK_PACKAGES = listOf(
            "com.google.android.dialer",
            "com.google.android.apps.messaging",
            "com.android.chrome",
            "com.google.android.apps.maps",
            "com.google.android.GoogleCamera",
            "com.google.android.deskclock",
            "com.google.android.apps.photos",
            "com.android.settings",
        )

        /** Data-usage labels are hidden on the widget network chip per HUD spec. */
        fun shouldShowTodayData(todayDataLabel: String?): Boolean {
            return false
        }

        private val ALL_VARIANTS = WidgetSizeVariant.entries.toSet()

        /** Draws only [variants], and Android picks the one that fits; before Android 12 there is one size. */
        internal fun forSizes(variants: Set<WidgetSizeVariant>, draw: (WidgetSizeVariant) -> RemoteViews): RemoteViews =
            if (Build.VERSION.SDK_INT >= 31) {
                RemoteViews(variants.associate { sizeOf(it) to draw(it) })
            } else {
                draw(WidgetSizeVariant.NORMAL)
            }

        /** The size from which Android picks [variant]'s layout. */
        @androidx.annotation.RequiresApi(31)
        private fun sizeOf(variant: WidgetSizeVariant): SizeF = when (variant) {
            WidgetSizeVariant.COMPACT -> SizeF(COMPACT_MIN_WIDTH_DP, COMPACT_MIN_HEIGHT_DP)
            WidgetSizeVariant.NORMAL -> SizeF(COMPACT_MIN_WIDTH_DP, NORMAL_MIN_HEIGHT_DP)
            WidgetSizeVariant.TALL -> SizeF(COMPACT_MIN_WIDTH_DP, TALL_MIN_HEIGHT_DP)
            WidgetSizeVariant.EXPANDED -> SizeF(EXPANDED_MIN_WIDTH_DP, EXPANDED_MIN_HEIGHT_DP)
        }

        /**
         * The layouts Android can pick for a widget that its launcher shows at [sizesDp] (portrait and
         * landscape). Drawing the others heats the phone for nothing. A size may be off by
         * [SIZE_MARGIN_DP], since a launcher reports its cells and Android measures the view, and a widget
         * smaller than every layout gets the smallest one. With no size known, all of them.
         */
        internal fun variantsShownAt(sizesDp: List<Pair<Float, Float>>): Set<WidgetSizeVariant> {
            if (sizesDp.isEmpty()) return ALL_VARIANTS
            val near = floatArrayOf(-SIZE_MARGIN_DP, SIZE_MARGIN_DP)
            return buildSet {
                for ((width, height) in sizesDp) {
                    for (w in near) for (h in near) add(selectWidgetSizeVariant(width + w, height + h))
                    if (width - SIZE_MARGIN_DP < COMPACT_MIN_WIDTH_DP || height - SIZE_MARGIN_DP < COMPACT_MIN_HEIGHT_DP) {
                        add(WidgetSizeVariant.COMPACT)
                    }
                }
            }
        }

        private const val SIZE_MARGIN_DP = 24f

        private val APP_CONTAINER_IDS = intArrayOf(
            R.id.cockpit_widget_app_0,
            R.id.cockpit_widget_app_1,
            R.id.cockpit_widget_app_2,
            R.id.cockpit_widget_app_3,
        )
        private val APP_ICON_IDS = intArrayOf(
            R.id.cockpit_widget_app_icon_0,
            R.id.cockpit_widget_app_icon_1,
            R.id.cockpit_widget_app_icon_2,
            R.id.cockpit_widget_app_icon_3,
        )
        private val APP_LABEL_IDS = intArrayOf(
            R.id.cockpit_widget_app_label_0,
            R.id.cockpit_widget_app_label_1,
            R.id.cockpit_widget_app_label_2,
            R.id.cockpit_widget_app_label_3,
        )
        private val PAGER_DOT_IDS = intArrayOf(
            R.id.cockpit_widget_dot_0,
            R.id.cockpit_widget_dot_1,
            R.id.cockpit_widget_dot_2,
            R.id.cockpit_widget_dot_3,
        )

        private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        private val batteryCurrentAverager = BatteryCurrentRollingAverage(
            windowSize = CockpitWidgetModel.CURRENT_AVERAGE_WINDOW,
        )
        private val todayMobileDataCache = TodayMobileDataCache()
        private val alertLatch = CockpitAlertLatch()

        internal fun resetBatteryCurrentAveragerForTest() {
            batteryCurrentAverager.reset()
            alertLatch.reset()
        }

        internal fun invalidateTodayMobileDataCache() {
            todayMobileDataCache.invalidate()
        }

        internal fun readCachedTodayMobileDataLabel(
            context: Context,
            forceRefresh: Boolean = false,
        ): String = todayMobileDataCache.get(context, forceRefresh = forceRefresh)

        fun readSavedPage(context: Context, appWidgetId: Int): Int {
            val prefs = context.applicationContext.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            return prefs.getInt("$KEY_PINNED_PAGE_PREFIX$appWidgetId", 0)
        }

        fun savePage(context: Context, appWidgetId: Int, page: Int) {
            val prefs = context.applicationContext.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            prefs.edit().putInt("$KEY_PINNED_PAGE_PREFIX$appWidgetId", page).commit()
        }

        fun clearWidgetState(context: Context, appWidgetId: Int) {
            val prefs = context.applicationContext.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
            prefs.edit().remove("$KEY_PINNED_PAGE_PREFIX$appWidgetId").apply()
        }

        /**
         * Immediately updates all bound widgets with a full RemoteViews pass (used when user taps
         * Drop, Torch, Island, Alarm changes, or pinned apps change). Never throws so BroadcastReceiver
         * and UI click handlers stay safe.
         */
        fun updateAllWidgets(context: Context) {
            runCatching { updateAllWidgetsOrThrow(context) }
        }

        /**
         * Immediately updates all bound widgets with a full RemoteViews pass, propagating any
         * `AppWidgetManager` IPC failure so callers (such as [CockpitTelemetryMonitor]) do not
         * advance their delivered baseline when an update fails.
         */
        fun updateAllWidgetsOrThrow(
            context: Context,
            snapshot: TelemetryHudSnapshot? = null,
            network: IdleNetworkSnapshot? = null,
            wifiSsid: String? = null,
        ) {
            val appContext = context.applicationContext ?: context
            val manager = AppWidgetManager.getInstance(appContext) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(appContext, CockpitGlanceWidgetReceiver::class.java))
            if (ids.isEmpty()) return
            for (id in ids) {
                val views = buildFullRemoteViews(
                    context = appContext,
                    appWidgetId = id,
                    snapshotOverride = snapshot,
                    networkOverride = network,
                    wifiSsidOverride = wifiSsid,
                )
                manager.updateAppWidget(id, views)
            }
        }

        /** Immediately updates a single bound widget via `AppWidgetManager.updateAppWidget()`. */
        fun updateWidget(
            context: Context,
            appWidgetId: Int,
            overridePageIndex: Int? = null,
            manager: AppWidgetManager? = null,
        ) {
            val appContext = context.applicationContext ?: context
            val appWidgetManager = manager ?: runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull()
                ?: return
            val views = buildFullRemoteViews(
                context = appContext,
                appWidgetId = appWidgetId,
                overridePageIndex = overridePageIndex,
            )
            runCatching { appWidgetManager.updateAppWidget(appWidgetId, views) }
        }

        fun hasBoundWidgets(context: Context): Boolean {
            val appContext = context.applicationContext ?: context
            val manager = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return false
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(appContext, CockpitGlanceWidgetReceiver::class.java))
            }.getOrDefault(IntArray(0))
            return ids.isNotEmpty()
        }

        /**
         * Decoupled lightweight telemetry refresh: patches ONLY the Battery ring, live mA/mAh
         * readouts, and RAM ring + used/free readouts via `partiallyUpdateAppWidget()`.
         * Interactive `PendingIntent`s on Drop, Torch, Island, Pager `<`/`>`, and Pinned Apps are
         * untouched, so frequent telemetry updates never freeze or drop taps.
         */
        suspend fun pushTelemetryUpdate(context: Context) {
            val appContext = context.applicationContext ?: context
            if (!hasBoundWidgets(appContext)) return
            val snapshot = TelemetryHudSnapshot(
                battery = readBatteryMetric(appContext),
                ram = readRamMetric(appContext),
                isLoadingInitial = false,
                signal = CockpitSignalReader.read(appContext),
                alarmCountdownText = NextAlarmFormatter.readFromSystem(appContext)
                    .takeIf { it.hasAlarm }
                    ?.countdownText,
            )
            val network = runCatching { Graph.get(appContext).cockpit.telemetryMonitor.network.value }.getOrNull()
            pushTelemetryUpdate(
                context = appContext,
                snapshot = snapshot,
                batteryCurrentOnly = false,
                network = network,
                wifiSsid = readCurrentWifiSsid(appContext),
            )
        }

        private fun readCurrentWifiSsid(context: Context): String? = runCatching {
            Graph.get(context).cockpit.quickControlsController.state.value.wifi.ssid.takeIf { it.isNotBlank() }
        }.getOrNull()

        /**
         * Pushes an already-sampled [TelemetryHudSnapshot] without re-sampling the rolling current
         * averager. Any update requiring gauge bitmap redraws (`includeBatteryGauge || includeRamGauge`)
         * is routed through a full `updateAppWidget()` call via [updateAllWidgetsOrThrow] so
         * `system_server` replaces prior gauge bitmaps cleanly under Android 17 `RemoteViews` limits.
         * `partiallyUpdateAppWidget()` is reserved strictly for text/label-only updates (`networkOnly`,
         * `batteryCurrentOnly`, or unchanged-gauge telemetry updates).
         */
        suspend fun pushTelemetryUpdate(
            context: Context,
            snapshot: TelemetryHudSnapshot,
            batteryCurrentOnly: Boolean = false,
            network: IdleNetworkSnapshot? = null,
            networkOnly: Boolean = false,
            wifiSsid: String? = null,
            includeBatteryGauge: Boolean = true,
            includeRamGauge: Boolean = true,
            applyAlarmUpdate: Boolean = false,
            partialUpdater: ((AppWidgetManager, IntArray, RemoteViews) -> Unit)? = null,
            fullUpdater: ((Context, TelemetryHudSnapshot?, IdleNetworkSnapshot?, String?) -> Unit)? = null,
        ) {
            val appContext = context.applicationContext ?: context
            if (networkOnly && network == null) return
            val manager = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(appContext, CockpitGlanceWidgetReceiver::class.java))
            }.getOrDefault(IntArray(0))
            if (ids.isEmpty()) return

            val resolvedSsid = wifiSsid ?: readCurrentWifiSsid(appContext)

            if (!batteryCurrentOnly && !networkOnly && (includeBatteryGauge || includeRamGauge)) {
                val customFull = fullUpdater
                if (customFull != null) {
                    customFull(appContext, snapshot, network, resolvedSsid)
                } else {
                    updateAllWidgetsOrThrow(
                        context = appContext,
                        snapshot = snapshot,
                        network = network,
                        wifiSsid = resolvedSsid,
                    )
                }
                return
            }

            fun partialFor(variants: Set<WidgetSizeVariant>) = when {
                networkOnly && network != null -> buildNetworkPartialRemoteViews(
                    context = appContext,
                    network = network,
                    wifiSsid = resolvedSsid,
                    variants = variants,
                )
                batteryCurrentOnly -> buildBatteryCurrentPartialRemoteViews(
                    context = appContext,
                    battery = snapshot.battery,
                    network = network,
                    wifiSsid = resolvedSsid,
                    variants = variants,
                )
                else -> buildTelemetryPartialRemoteViews(
                    context = appContext,
                    battery = snapshot.battery,
                    ram = snapshot.ram,
                    network = network,
                    wifiSsid = resolvedSsid,
                    includeBatteryGauge = false,
                    includeRamGauge = false,
                    signal = snapshot.signal,
                    alarmCountdownText = snapshot.alarmCountdownText,
                    alarmFormattedTime = snapshot.alarmFormattedTime,
                    applyAlarmUpdate = applyAlarmUpdate,
                    variants = variants,
                )
            }
            val partialDispatch = runCatching {
                // The same layouts as the last full update of that widget, so Android patches the one in sight.
                for ((variants, shown) in ids.groupBy { variantsShownAt(reportedSizesDp(appContext, it)) }) {
                    val partial = partialFor(variants)
                    val customPartial = partialUpdater
                    if (customPartial != null) {
                        customPartial(manager, shown.toIntArray(), partial)
                    } else {
                        manager.partiallyUpdateAppWidget(shown.toIntArray(), partial)
                    }
                }
            }
            if (partialDispatch.isFailure) {
                val customFull = fullUpdater
                if (customFull != null) {
                    customFull(appContext, snapshot, network, resolvedSsid)
                } else {
                    updateAllWidgetsOrThrow(
                        context = appContext,
                        snapshot = snapshot,
                        network = network,
                        wifiSsid = resolvedSsid,
                    )
                }
            }
        }

        /** Pushes a real-time refresh to all bound Cockpit widgets. */
        suspend fun pushRealtimeWidgetUpdate(context: Context) {
            pushTelemetryUpdate(context)
        }

        /**
         * Records the live Drop state and redraws every bound widget at once, so the Drop tile
         * flips to Stop and the status pill to DROP LIVE (and back) the moment the server changes
         * state. Never throws and never blocks the caller.
         */
        fun syncDropState(context: Context, running: Boolean) {
            val appContext = context.applicationContext ?: context
            syncScope.launch {
                runCatching {
                    appContext.getSharedPreferences(WIDGET_PREFS, Context.MODE_PRIVATE)
                        .edit()
                        .putBoolean(KEY_DROP_LIVE_OVERRIDE, running)
                        .apply()
                    updateAllWidgets(appContext)
                }
            }
        }

        suspend fun registerGeneratedPreviewsIfSupported(context: Context) {
            if (Build.VERSION.SDK_INT >= 35) {
                runCatching {
                    val appContext = context.applicationContext ?: context
                    val manager = AppWidgetManager.getInstance(appContext)
                    val previewViews = buildPreviewRemoteViews(appContext)
                    manager.setWidgetPreview(
                        ComponentName(appContext, CockpitGlanceWidgetReceiver::class.java),
                        AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
                        previewViews,
                    )
                }
            }
        }

        fun buildFullRemoteViews(
            context: Context,
            appWidgetId: Int,
            overridePageIndex: Int? = null,
            snapshotOverride: TelemetryHudSnapshot? = null,
            networkOverride: IdleNetworkSnapshot? = null,
            wifiSsidOverride: String? = null,
        ): RemoteViews {
            // One halo bitmap per app and size across the sizes, so the responsive update
            // carries each shared bitmap once and stays inside the update size budget.
            val haloMemo = HashMap<String, Bitmap>()
            val extras by lazy { readWidgetExtras(context, appWidgetId) }
            fun render(variant: WidgetSizeVariant) = buildFullRemoteViewsForVariant(
                context = context,
                appWidgetId = appWidgetId,
                variant = variant,
                overridePageIndex = overridePageIndex,
                snapshotOverride = snapshotOverride,
                networkOverride = networkOverride,
                wifiSsidOverride = wifiSsidOverride,
                haloMemo = haloMemo,
                extras = if (variant.hasExtraRows) extras.forVariant(variant) else null,
            )

            return forSizes(variantsShownAt(reportedSizesDp(context, appWidgetId)), ::render)
        }

        internal fun buildFullRemoteViewsForVariant(
            context: Context,
            appWidgetId: Int,
            variant: WidgetSizeVariant,
            overridePageIndex: Int? = null,
            snapshotOverride: TelemetryHudSnapshot? = null,
            networkOverride: IdleNetworkSnapshot? = null,
            wifiSsidOverride: String? = null,
            haloMemo: MutableMap<String, Bitmap>? = null,
            extras: WidgetExtrasData? = if (variant.hasExtraRows) readWidgetExtras(context, appWidgetId).forVariant(variant) else null,
        ): RemoteViews {
            val graph = Graph.get(context)
            val cockpit = graph.cockpit
            val islandEnabled = cockpit.prefsRepo.isMasterEnabledMirrored()
            val telemetry = cockpit.telemetryAdapter.summary.value
            val alarm = NextAlarmFormatter.readFromSystem(context)
            val torchState = cockpit.torchController.state.value
            val torchOn = torchState.isOn && torchState.available
            val torchAvailable = torchState.available

            val dropSnapshot = graph.desktopDrop.controller.snapshot.value
            val dropLive = dropSnapshot.status == ServerStatus.RUNNING || dropSnapshot.status == ServerStatus.STARTING
            val dropAvailable = isDropToggleAvailable(
                context = context,
                telemetry = telemetry.copy(isDesktopDropRunning = dropLive),
                mode = dropSnapshot.mode,
            )
            val dropLiveAddress = dropSnapshot.bindIp?.takeIf { dropLive }
            val battery = snapshotOverride?.battery ?: readBatteryMetric(context)
            val ram = snapshotOverride?.ram ?: readRamMetric(context)
            val network = networkOverride ?: cockpit.telemetryMonitor.network.value
            val wifiSsid = wifiSsidOverride ?: readCurrentWifiSsid(context)
            val todayDataLabel = readCachedTodayMobileDataLabel(
                context,
                forceRefresh = snapshotOverride == null,
            )
            val signal = snapshotOverride?.signal ?: CockpitSignalReader.read(context)

            val allPinned = resolveDockApps(context)
            val pageCount = CockpitWidgetModel.pageCount(allPinned.size)
            val rawPage = overridePageIndex ?: readSavedPage(context, appWidgetId)
            val pinnedPage = CockpitWidgetModel.wrapPage(rawPage, pageCount)
            val pinnedApps = CockpitWidgetModel.pageSlice(allPinned, pinnedPage)

            return renderMasterRemoteViews(
                context = context,
                appWidgetId = appWidgetId,
                alarm = alarm,
                dropLive = dropLive,
                dropAvailable = dropAvailable,
                dropLiveAddress = dropLiveAddress,
                torchOn = torchOn,
                torchAvailable = torchAvailable,
                islandOn = islandEnabled,
                battery = battery,
                ram = ram,
                pinnedApps = pinnedApps,
                pinnedPageIndex = pinnedPage,
                pinnedPageCount = pageCount,
                attachPendingIntents = true,
                variant = variant,
                networkSpeedLabel = formatWidgetNetworkSpeed(
                    snapshot = network,
                    wifiSsid = wifiSsid,
                    compact = variant == WidgetSizeVariant.COMPACT,
                ),
                todayDataLabel = todayDataLabel,
                signal = signal,
                haloMemo = haloMemo,
                network = network,
                extras = extras,
            )
        }

        fun buildPreviewRemoteViews(context: Context): RemoteViews =
            forSizes(ALL_VARIANTS) { buildPreviewRemoteViewsForVariant(context, it) }

        internal fun buildPreviewRemoteViewsForVariant(
            context: Context,
            variant: WidgetSizeVariant,
            signal: WidgetSignalState = CockpitSignalModel.previewSignal,
            fontScale: Float = context.resources.configuration.fontScale,
            /** The preview alarm is 6 h 40 min after this. Tests pin it so the alarm label does not depend on the hour the test runs. */
            nowMs: Long = System.currentTimeMillis(),
            /** Height the extra rows are fitted to; null uses the smallest height of [variant]. */
            previewHeightDp: Float? = null,
            /** Width the live speed is fitted to; null uses the smallest width of [variant]. */
            previewWidthDp: Float? = null,
        ): RemoteViews {
            val previewAlarm = NextAlarmFormatter.formatNextAlarm(
                triggerAtMillis = nowMs + 24_045_000L,
                nowMillis = nowMs,
                elapsedRealtimeMillis = SystemClock.elapsedRealtime(),
                is24Hour = false,
            )
            val previewBattery = BatteryHudMetric(
                percent = 84,
                fraction = 0.84f,
                valueText = "84%",
                label = "CHRG",
                isCharging = true,
                isLow = false,
                current = CockpitWidgetModel.formatBatteryCurrent(microAmps = 2_450_000L, isCharging = true),
                charge = CockpitWidgetModel.formatBatteryCharge(microAmpHours = 4_210_000L),
            )
            val previewRam = CockpitHudBitmapRenderer.formatRamHudMetric(
                availBytes = (1.8 * 1024 * 1024 * 1024).toLong(),
                totalBytes = (12.0 * 1024 * 1024 * 1024).toLong(),
            )
            val previewPinnedAll = listOf(
                PinnedAppInfo("com.google.android.apps.maps", "Maps"),
                PinnedAppInfo("com.whatsapp", "WhatsApp"),
                PinnedAppInfo("com.android.chrome", "Chrome"),
                PinnedAppInfo("com.google.android.deskclock", "Clock"),
                PinnedAppInfo("com.google.android.apps.photos", "Photos"),
            )
            val previewNet = IdleNetworkSnapshot(
                kind = IdleNetworkKind.WIFI,
                label = "Wi-Fi",
                uploadBytesPerSec = 12_000L,
                downloadBytesPerSec = 1_400_000L,
            )
            return renderMasterRemoteViews(
                context = context,
                appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID,
                alarm = previewAlarm,
                dropLive = true,
                dropAvailable = true,
                torchOn = false,
                torchAvailable = true,
                islandOn = true,
                battery = previewBattery,
                ram = previewRam,
                pinnedApps = CockpitWidgetModel.pageSlice(previewPinnedAll, 0),
                pinnedPageIndex = 0,
                pinnedPageCount = CockpitWidgetModel.pageCount(previewPinnedAll.size),
                attachPendingIntents = false,
                variant = variant,
                networkSpeedLabel = formatWidgetNetworkSpeed(
                    snapshot = previewNet,
                    compact = variant == WidgetSizeVariant.COMPACT,
                ),
                todayDataLabel = "Today 420 MB",
                signal = signal,
                fontScale = fontScale,
                network = previewNet,
                extras = if (variant.hasExtraRows) previewExtras(
                    nowMs = nowMs,
                    heightDp = previewHeightDp ?: variant.previewHeightDp(),
                    widthDp = previewWidthDp ?: variant.previewWidthDp(),
                ) else null,
            )
        }

        fun buildTelemetryPartialRemoteViews(
            context: Context,
            battery: BatteryHudMetric,
            ram: RamHudMetric,
            network: IdleNetworkSnapshot? = null,
            todayDataLabel: String? = null,
            wifiSsid: String? = null,
            includeBatteryGauge: Boolean = true,
            includeRamGauge: Boolean = true,
            signal: WidgetSignalState? = null,
            alarmCountdownText: String? = null,
            alarmFormattedTime: String? = null,
            applyAlarmUpdate: Boolean = false,
            variants: Set<WidgetSizeVariant> = ALL_VARIANTS,
        ): RemoteViews {
            val prayer by lazy { readPrayerLine(context, System.currentTimeMillis()) }
            fun partialFor(variant: WidgetSizeVariant): RemoteViews =
                buildTelemetryPartialRemoteViewsForVariant(
                    context = context,
                    variant = variant,
                    battery = battery,
                    ram = ram,
                    network = network,
                    todayDataLabel = todayDataLabel,
                    wifiSsid = wifiSsid,
                    includeBatteryGauge = includeBatteryGauge,
                    includeRamGauge = includeRamGauge,
                    signal = signal,
                    alarmCountdownText = alarmCountdownText,
                    alarmFormattedTime = alarmFormattedTime,
                    applyAlarmUpdate = applyAlarmUpdate,
                    prayer = if (variant.hasExtraRows) prayer else null,
                )
            return forSizes(variants, ::partialFor)
        }

        internal fun buildTelemetryPartialRemoteViewsForVariant(
            context: Context,
            variant: WidgetSizeVariant,
            battery: BatteryHudMetric,
            ram: RamHudMetric,
            network: IdleNetworkSnapshot? = null,
            todayDataLabel: String? = null,
            wifiSsid: String? = null,
            includeBatteryGauge: Boolean = true,
            includeRamGauge: Boolean = true,
            signal: WidgetSignalState? = null,
            alarmCountdownText: String? = null,
            alarmFormattedTime: String? = null,
            applyAlarmUpdate: Boolean = false,
            /** Next prayer for the tall sizes, so its countdown keeps moving between full updates. */
            prayer: CockpitWidgetExtras.PrayerLine? = null,
        ): RemoteViews {
            val density = context.resources.displayMetrics.density.coerceIn(2f, 3f)
            val resolvedToday = if (network != null) {
                todayDataLabel ?: readCachedTodayMobileDataLabel(context)
            } else {
                todayDataLabel
            }
            val resolvedSsid = wifiSsid ?: readCurrentWifiSsid(context)
            val resolvedSignal = signal ?: CockpitSignalReader.read(context)
            val fontScale = context.resources.configuration.fontScale
            val views = RemoteViews(context.packageName, variant.resolveLayoutResId(fontScale))
            applyTelemetryToRemoteViews(
                views = views,
                context = context,
                battery = battery,
                ram = ram,
                density = density,
                variant = variant,
                includeBatteryGauge = includeBatteryGauge,
                includeRamGauge = includeRamGauge,
                fontScale = fontScale,
            )
            applySignalToRemoteViews(views, context, resolvedSignal, variant, fontScale)
            applyTallNetworkRowToRemoteViews(views, network, resolvedToday, variant, resolvedSsid)
            if (prayer != null && variant.hasExtraRows) applyPrayerTextToRemoteViews(views, prayer)
            if (applyAlarmUpdate || alarmCountdownText != null || alarmFormattedTime != null) {
                val compactAlarmCopy = variant == WidgetSizeVariant.COMPACT ||
                    (fontScale >= 1.3f && variant != WidgetSizeVariant.EXPANDED)
                val hasAlarm = alarmCountdownText != null || alarmFormattedTime != null
                if (hasAlarm) {
                    if (alarmFormattedTime != null) {
                        val alarmLabel = if (compactAlarmCopy) alarmFormattedTime else "Alarm $alarmFormattedTime"
                        views.setTextViewText(R.id.cockpit_alarm_time_text, alarmLabel)
                    }
                    if (alarmCountdownText != null && variant.showExtendedTelemetry) {
                        views.setViewVisibility(R.id.cockpit_alarm_chronometer, View.GONE)
                        views.setViewVisibility(R.id.cockpit_alarm_static_countdown, View.VISIBLE)
                        views.setTextViewText(R.id.cockpit_alarm_static_countdown, alarmCountdownText)
                    }
                } else {
                    val noAlarmLabel = if (compactAlarmCopy) "No alarm" else "No alarm set"
                    views.setTextViewText(R.id.cockpit_alarm_time_text, noAlarmLabel)
                    views.setViewVisibility(R.id.cockpit_alarm_chronometer, View.GONE)
                    views.setViewVisibility(R.id.cockpit_alarm_static_countdown, View.GONE)
                }
            }
            return views
        }

        /**
         * Ultra-lightweight partial RemoteViews patching only the live mA current and mAh charge
         * TextViews (and the Tall widget network row when provided), skipping arc gauge bitmap
         * rendering on 2-second battery-current-only ticks.
         */
        fun buildBatteryCurrentPartialRemoteViews(
            context: Context,
            battery: BatteryHudMetric,
            network: IdleNetworkSnapshot? = null,
            todayDataLabel: String? = null,
            wifiSsid: String? = null,
            variants: Set<WidgetSizeVariant> = ALL_VARIANTS,
        ): RemoteViews {
            fun partialFor(variant: WidgetSizeVariant): RemoteViews =
                buildBatteryCurrentPartialRemoteViewsForVariant(
                    context = context,
                    variant = variant,
                    battery = battery,
                    network = network,
                    todayDataLabel = todayDataLabel,
                    wifiSsid = wifiSsid,
                )
            return forSizes(variants, ::partialFor)
        }

        internal fun buildBatteryCurrentPartialRemoteViewsForVariant(
            context: Context,
            variant: WidgetSizeVariant,
            battery: BatteryHudMetric,
            network: IdleNetworkSnapshot? = null,
            todayDataLabel: String? = null,
            wifiSsid: String? = null,
        ): RemoteViews {
            val resolvedToday = if (network != null) {
                todayDataLabel ?: readCachedTodayMobileDataLabel(context)
            } else {
                todayDataLabel
            }
            val resolvedSsid = wifiSsid ?: readCurrentWifiSsid(context)
            val fontScale = context.resources.configuration.fontScale
            val views = RemoteViews(context.packageName, variant.resolveLayoutResId(fontScale))
            applyBatteryCurrentToRemoteViews(views, context, battery, variant, fontScale)
            applyTallNetworkRowToRemoteViews(views, network, resolvedToday, variant, resolvedSsid)
            return views
        }

        /**
         * Lightweight partial RemoteViews patching ONLY the Tall widget's live network speed and
         * today's mobile data TextViews, performing zero ops on Compact/Normal sizes and zero
         * bitmap redraws.
         */
        fun buildNetworkPartialRemoteViews(
            context: Context,
            network: IdleNetworkSnapshot,
            todayDataLabel: String = readCachedTodayMobileDataLabel(context),
            wifiSsid: String? = null,
            variants: Set<WidgetSizeVariant> = ALL_VARIANTS,
        ): RemoteViews {
            val resolvedSsid = wifiSsid ?: readCurrentWifiSsid(context)
            val fontScale = context.resources.configuration.fontScale
            fun partialFor(variant: WidgetSizeVariant): RemoteViews {
                val views = RemoteViews(context.packageName, variant.resolveLayoutResId(fontScale))
                applyTallNetworkRowToRemoteViews(views, network, todayDataLabel, variant, resolvedSsid)
                return views
            }
            return forSizes(variants, ::partialFor)
        }

        internal fun buildTallNetworkPartialRemoteViewsForTest(
            context: Context,
            network: IdleNetworkSnapshot,
            todayDataLabel: String = readCachedTodayMobileDataLabel(context),
        ): RemoteViews {
            val fontScale = context.resources.configuration.fontScale
            val views = RemoteViews(context.packageName, WidgetSizeVariant.TALL.resolveLayoutResId(fontScale))
            applyTallNetworkRowToRemoteViews(views, network, todayDataLabel, WidgetSizeVariant.TALL)
            return views
        }

        private fun applyTallNetworkRowToRemoteViews(
            views: RemoteViews,
            network: IdleNetworkSnapshot?,
            todayDataLabel: String?,
            variant: WidgetSizeVariant,
            wifiSsid: String? = null,
        ) {
            applySignalSpeedToRemoteViews(views, network, variant, show = null)
            if (!variant.showTallNetworkRow) return
            if (network != null) {
                views.setTextViewText(
                    R.id.cockpit_widget_net_speed,
                    formatWidgetNetworkSpeed(
                        snapshot = network,
                        wifiSsid = wifiSsid,
                        compact = variant == WidgetSizeVariant.COMPACT,
                    ),
                )
            }
            views.setViewVisibility(R.id.cockpit_widget_today_data, View.GONE)
        }

        /**
         * Signal dual chip: mobile bars and Wi-Fi arcs coloured by quality with the battery ring's
         * palette (good emerald, fair amber, weak rose; muted when there is no reading). Larger
         * sizes add the network type and dBm. A half that cannot be read is hidden; with neither,
         * the whole chip is hidden.
         */
        internal fun applySignalToRemoteViews(
            views: RemoteViews,
            context: Context,
            signal: WidgetSignalState?,
            variant: WidgetSizeVariant,
            fontScale: Float = context.resources.configuration.fontScale,
        ) {
            if (signal == null || !CockpitSignalModel.chipShown(variant, fontScale)) {
                views.setViewVisibility(R.id.cockpit_widget_signal_chip, View.GONE)
                return
            }
            val showMobile = CockpitSignalModel.showMobile(signal.mobile)
            val showWifi = CockpitSignalModel.showWifi(signal.wifi)
            views.setViewVisibility(
                R.id.cockpit_widget_signal_chip,
                if (showMobile || showWifi) View.VISIBLE else View.GONE,
            )
            val textVisibility = if (CockpitSignalModel.numbersShown(variant, fontScale)) View.VISIBLE else View.GONE

            views.setViewVisibility(R.id.cockpit_widget_signal_mobile_group, if (showMobile) View.VISIBLE else View.GONE)
            if (showMobile) {
                val color = signalQualityColor(context, CockpitSignalModel.mobileQuality(signal.mobile))
                views.setInt(R.id.cockpit_widget_signal_mobile_icon, "setImageLevel", CockpitSignalModel.mobileBars(signal.mobile))
                views.setInt(R.id.cockpit_widget_signal_mobile_icon, "setColorFilter", color)
                views.setTextViewText(R.id.cockpit_widget_signal_mobile_text, CockpitSignalModel.mobileText(signal.mobile))
                views.setViewVisibility(R.id.cockpit_widget_signal_mobile_text, textVisibility)
                views.setContentDescription(
                    R.id.cockpit_widget_signal_mobile_group,
                    CockpitSignalModel.mobileDescription(signal.mobile),
                )
            }

            views.setViewVisibility(R.id.cockpit_widget_signal_wifi_group, if (showWifi) View.VISIBLE else View.GONE)
            if (showWifi) {
                val color = signalQualityColor(context, CockpitSignalModel.wifiQuality(signal.wifi))
                views.setInt(R.id.cockpit_widget_signal_wifi_icon, "setImageLevel", CockpitSignalModel.wifiArcs(signal.wifi))
                views.setInt(R.id.cockpit_widget_signal_wifi_icon, "setColorFilter", color)
                views.setTextViewText(R.id.cockpit_widget_signal_wifi_text, CockpitSignalModel.wifiText(signal.wifi))
                views.setViewVisibility(R.id.cockpit_widget_signal_wifi_text, textVisibility)
                views.setContentDescription(
                    R.id.cockpit_widget_signal_wifi_group,
                    CockpitSignalModel.wifiDescription(signal.wifi),
                )
            }
        }

        internal fun signalQualityColor(context: Context, quality: SignalQuality): Int = when (quality) {
            SignalQuality.GOOD -> GlassPalette.HudEmerald.toArgb()
            SignalQuality.FAIR -> GlassPalette.HudAmber.toArgb()
            SignalQuality.WEAK -> GlassPalette.HudSignalWeak.toArgb()
            SignalQuality.NONE -> ContextCompat.getColor(context, R.color.cockpit_on_surface_variant)
        }

        private fun applyBatteryCurrentToRemoteViews(
            views: RemoteViews,
            context: Context,
            battery: BatteryHudMetric,
            variant: WidgetSizeVariant = WidgetSizeVariant.NORMAL,
            fontScale: Float = context.resources.configuration.fontScale,
        ) {
            views.setTextViewText(R.id.cockpit_widget_battery_current, battery.current.text)
            val batteryBand = CockpitHudBitmapRenderer.batteryThresholdBand(
                percent = battery.percent,
                isCharging = battery.isCharging,
                currentMilliAmps = battery.current.milliAmps,
                temperatureTenthsC = battery.temperatureTenthsC,
                alerts = battery.alerts,
            )
            val currentColor = if (
                battery.current.tone == BatteryCurrentTone.UNKNOWN &&
                batteryBand == GaugeThresholdBand.HEALTHY
            ) {
                ContextCompat.getColor(context, R.color.cockpit_on_surface_variant)
            } else {
                CockpitHudBitmapRenderer.batteryArcColor(
                    percent = battery.percent,
                    isCharging = battery.isCharging,
                    currentMilliAmps = battery.current.milliAmps,
                    temperatureTenthsC = battery.temperatureTenthsC,
                    alerts = battery.alerts,
                ).toArgb()
            }
            views.setTextColor(R.id.cockpit_widget_battery_current, currentColor)
            views.setContentDescription(R.id.cockpit_widget_battery_current, "Battery current ${battery.current.text}")

            if (variant.showsSecondaryTelemetry(fontScale)) {
                val secondaryCaption = CockpitWidgetModel.formatBatterySecondaryCaption(
                    charge = battery.charge,
                    temperatureTenthsC = battery.temperatureTenthsC,
                )
                val isThermalWarn = (
                    battery.alerts ?: CockpitHudBitmapRenderer.batteryAlerts(
                        percent = battery.percent,
                        isCharging = battery.isCharging,
                        currentMilliAmps = battery.current.milliAmps,
                        temperatureTenthsC = battery.temperatureTenthsC,
                    )
                    ).hot
                val secondaryColor = if (isThermalWarn) {
                    GlassPalette.HudAmber.toArgb()
                } else {
                    ContextCompat.getColor(context, R.color.cockpit_on_surface_variant)
                }
                views.setViewVisibility(R.id.cockpit_widget_battery_charge, View.VISIBLE)
                views.setTextViewText(R.id.cockpit_widget_battery_charge, secondaryCaption)
                views.setTextColor(R.id.cockpit_widget_battery_charge, secondaryColor)
                views.setContentDescription(
                    R.id.cockpit_widget_battery_charge,
                    "Battery details $secondaryCaption",
                )
            } else {
                views.setViewVisibility(R.id.cockpit_widget_battery_charge, View.GONE)
            }
        }

        private fun applyTelemetryToRemoteViews(
            views: RemoteViews,
            context: Context,
            battery: BatteryHudMetric,
            ram: RamHudMetric,
            density: Float,
            variant: WidgetSizeVariant = WidgetSizeVariant.NORMAL,
            includeBatteryGauge: Boolean = true,
            includeRamGauge: Boolean = true,
            fontScale: Float = context.resources.configuration.fontScale,
        ) {
            val bitmapDensity = density.coerceIn(1.5f, 2f)
            val useLargeTextTelemetry = fontScale >= WidgetSizeVariant.LARGE_FONT_LAYOUT_THRESHOLD
            val gaugePx = (variant.resolveGaugeSizeDp(fontScale) * bitmapDensity).toInt()
            val batteryBand = CockpitHudBitmapRenderer.batteryThresholdBand(
                percent = battery.percent,
                isCharging = battery.isCharging,
                currentMilliAmps = battery.current.milliAmps,
                temperatureTenthsC = battery.temperatureTenthsC,
                alerts = battery.alerts,
            )
            val batteryAccent = CockpitHudBitmapRenderer.batteryArcColor(
                percent = battery.percent,
                isCharging = battery.isCharging,
                currentMilliAmps = battery.current.milliAmps,
                temperatureTenthsC = battery.temperatureTenthsC,
                alerts = battery.alerts,
            )
            if (includeBatteryGauge) {
                val batteryBmp = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
                    sizePx = gaugePx,
                    fraction = battery.fraction,
                    valueText = battery.valueText,
                    subLabel = battery.label,
                    accentColor = batteryAccent,
                    density = bitmapDensity,
                    isCharging = battery.isCharging,
                    thresholdBand = batteryBand,
                    showCenterText = !useLargeTextTelemetry,
                )
                views.setImageViewBitmap(R.id.cockpit_widget_battery_gauge, batteryBmp)
            }
            views.setContentDescription(R.id.cockpit_widget_battery_gauge, "Battery ${battery.valueText}")
            applyBatteryCurrentToRemoteViews(views, context, battery, variant, fontScale)

            val ramBand = CockpitHudBitmapRenderer.ramThresholdBand(ram)
            val ramAccent = CockpitHudBitmapRenderer.bandColor(ramBand)
            if (includeRamGauge) {
                val ramBmp = CockpitHudBitmapRenderer.renderArcGaugeBitmap(
                    sizePx = gaugePx,
                    fraction = ram.fraction,
                    valueText = ram.usedPercentText,
                    subLabel = ram.label,
                    accentColor = ramAccent,
                    density = bitmapDensity,
                    thresholdBand = ramBand,
                    showCenterText = !useLargeTextTelemetry,
                )
                views.setImageViewBitmap(R.id.cockpit_widget_ram_gauge, ramBmp)
            }
            if (useLargeTextTelemetry) {
                val surfaceColor = ContextCompat.getColor(context, R.color.cockpit_on_surface)
                val batteryPctLabel = if (variant == WidgetSizeVariant.COMPACT) {
                    battery.valueText
                } else {
                    "${battery.valueText} ${battery.label}"
                }
                // Figures stay neutral; the arc carries the alert colour.
                val batteryPctColor = surfaceColor
                views.setTextViewText(R.id.cockpit_widget_battery_percent_text, batteryPctLabel)
                views.setTextColor(R.id.cockpit_widget_battery_percent_text, batteryPctColor)

                val ramPctLabel = if (variant == WidgetSizeVariant.COMPACT) {
                    ram.usedPercentText
                } else {
                    "${ram.usedPercentText} ${ram.label}"
                }
                val ramPctColor = surfaceColor
                views.setTextViewText(R.id.cockpit_widget_ram_percent_text, ramPctLabel)
                views.setTextColor(R.id.cockpit_widget_ram_percent_text, ramPctColor)
            }
            views.setContentDescription(R.id.cockpit_widget_ram_gauge, "RAM ${ram.valueText}")
            views.setTextViewText(R.id.cockpit_widget_ram_used, ram.valueText)
            // The RAM figure stays neutral; only the arc turns amber on an alert.
            views.setTextColor(
                R.id.cockpit_widget_ram_used,
                ContextCompat.getColor(context, R.color.cockpit_on_surface),
            )
            if (variant.showsSecondaryTelemetry(fontScale)) {
                views.setViewVisibility(R.id.cockpit_widget_ram_free, View.VISIBLE)
                views.setTextViewText(R.id.cockpit_widget_ram_free, ram.freeText)
            } else {
                views.setViewVisibility(R.id.cockpit_widget_ram_free, View.GONE)
            }
        }

        /** The preview is fitted to the smallest height of its size, so it never clips the dock. */
        private fun WidgetSizeVariant.previewHeightDp(): Float = when (this) {
            WidgetSizeVariant.EXPANDED -> EXPANDED_MIN_HEIGHT_DP
            else -> TALL_MIN_HEIGHT_DP
        }

        private fun WidgetSizeVariant.previewWidthDp(): Float = when (this) {
            WidgetSizeVariant.EXPANDED -> EXPANDED_MIN_WIDTH_DP
            else -> PREVIEW_TALL_WIDTH_DP
        }

        /** A 4x4 widget on a typical phone. */
        private const val PREVIEW_TALL_WIDTH_DP = 276f

        /** Sample extra rows for the widget picker preview and the screenshot tests. */
        internal fun previewExtras(nowMs: Long, heightDp: Float? = null, widthDp: Float? = null): WidgetExtrasData {
            val hour = 60L * 60_000L
            fun at(hoursAgo: Long, percent: Int, charging: Boolean) =
                LevelSample(timeMs = nowMs - hoursAgo * hour, percent = percent, charging = charging, screenOn = !charging)
            return WidgetExtrasData(
                prayer = CockpitWidgetExtras.PrayerLine(
                    title = "Asr 4:10 PM",
                    countdown = "in 42 min",
                    later = "Maghrib 5:46 \u00b7 Isha 7:08",
                    spoken = "Next prayer Asr 4:10 PM, in 42 min",
                ),
                batteryTrend = "Full in 35 min",
                batteryLevels = listOf(
                    at(24, 58, false),
                    at(19, 31, false),
                    at(18, 31, true),
                    at(16, 100, false),
                    at(9, 88, false),
                    at(4, 72, false),
                    at(0, 64, false),
                ),
                nowMs = nowMs,
                media = CockpitWidgetExtras.WidgetMedia(title = "Surah Ar-Rahman", subtitle = "Mishary Alafasy", playing = true),
                heightDp = heightDp,
                widthDp = widthDp,
            )
        }

        /** What the tall sizes' extra rows show; read once for each full update. */
        internal data class WidgetExtrasData(
            val prayer: CockpitWidgetExtras.PrayerLine?,
            val batteryTrend: String,
            val batteryLevels: List<LevelSample>,
            val nowMs: Long,
            val media: CockpitWidgetExtras.WidgetMedia?,
            /** The widget's height on the home screen, so rows that would not fit stay hidden. */
            val heightDp: Float?,
            /** The widget's width on the home screen, so the live speed shows only where it fits. */
            val widthDp: Float? = null,
            /**
             * Every size the launcher may show the widget at (portrait and landscape, width by
             * height). Each layout takes the smallest of the sizes that select it.
             */
            val sizesDp: List<Pair<Float, Float>> = emptyList(),
        ) {
            /**
             * The height and width for [variant]'s layout: the smallest of the sizes that select it,
             * so a rotation that keeps the same layout at a shorter height never clips its rows.
             */
            fun forVariant(variant: WidgetSizeVariant): WidgetExtrasData {
                val matching = sizesDp.filter { (w, h) -> selectWidgetSizeVariant(w, h) == variant }
                if (matching.isEmpty()) return this
                return copy(heightDp = matching.minOf { it.second }, widthDp = matching.minOf { it.first })
            }
        }

        internal fun readWidgetExtras(
            context: Context,
            appWidgetId: Int,
            nowMs: Long = System.currentTimeMillis(),
        ): WidgetExtrasData {
            val history = runCatching { Graph.get(context).cockpit.batteryHistory.state.value }.getOrNull()
            val trend = runCatching {
                CockpitWidgetExtras.batteryTrendText(history, BatteryDetailsReader.read(context), nowMs)
            }.getOrDefault(CockpitWidgetExtras.TREND_UNKNOWN)
            // In portrait the widget is its minimum width by its maximum height.
            val options = widgetOptions(context, appWidgetId)
            val heightDp = options.dp(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            val widthDp = options.dp(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            return WidgetExtrasData(
                prayer = readPrayerLine(context, nowMs),
                batteryTrend = trend,
                batteryLevels = history?.levels.orEmpty(),
                nowMs = nowMs,
                media = CockpitWidgetExtras.readMedia(context).also(CockpitWidgetExtras.mediaRow::draws),
                heightDp = heightDp,
                widthDp = widthDp,
                sizesDp = reportedSizesDp(options),
            )
        }

        private fun widgetOptions(context: Context, appWidgetId: Int): android.os.Bundle? =
            runCatching { AppWidgetManager.getInstance(context)?.getAppWidgetOptions(appWidgetId) }.getOrNull()

        private fun android.os.Bundle?.dp(key: String): Float? = this?.getInt(key)?.takeIf { it > 0 }?.toFloat()

        private fun reportedSizesDp(context: Context, appWidgetId: Int) = reportedSizesDp(widgetOptions(context, appWidgetId))

        /** Every size the launcher says it may show the widget at. */
        private fun reportedSizesDp(options: android.os.Bundle?): List<Pair<Float, Float>> =
            widgetSizesDp(options).ifEmpty {
                // Older launchers: portrait is min width by max height, landscape max width by min height.
                fun size(width: String, height: String) = options.dp(width)?.let { w -> options.dp(height)?.let { h -> w to h } }
                listOfNotNull(
                    size(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT),
                    size(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT),
                )
            }

        private fun widgetSizesDp(options: android.os.Bundle?): List<Pair<Float, Float>> {
            if (options == null || Build.VERSION.SDK_INT < 31) return emptyList()
            val sizes = runCatching {
                @Suppress("DEPRECATION")
                options.getParcelableArrayList<SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES)
            }.getOrNull().orEmpty()
            return sizes.filter { it.width > 0f && it.height > 0f }.map { it.width to it.height }
        }

        private fun readPrayerLine(context: Context, nowMs: Long): CockpitWidgetExtras.PrayerLine? = runCatching {
            val zone = ZoneId.systemDefault()
            val (lat, lon) = CockpitWidgetExtras.prayerPlace(context, nowMs, zone)
            CockpitWidgetExtras.prayerLine(nowMs, zone, DateFormat.is24HourFormat(context), lat, lon)
        }.getOrNull()

        private fun applyPrayerTextToRemoteViews(views: RemoteViews, prayer: CockpitWidgetExtras.PrayerLine) {
            views.setTextViewText(R.id.cockpit_widget_prayer_title, "${prayer.title} \u00b7 ${prayer.countdown}")
            views.setTextViewText(R.id.cockpit_widget_prayer_later, prayer.later)
            views.setContentDescription(R.id.cockpit_widget_prayer_card, prayer.spoken)
        }

        /**
         * The tall sizes' extra rows (owner request, 18 December 2026): next prayer and the
         * battery's last 24 hours side by side, and media controls when something is playing.
         * A row that would not fit the widget's height stays hidden and its gap stays spacing.
         */
        private fun applyExtraRowsToRemoteViews(
            views: RemoteViews,
            context: Context,
            appWidgetId: Int,
            variant: WidgetSizeVariant,
            fontScale: Float,
            extras: WidgetExtrasData?,
            density: Float,
            haloMemo: MutableMap<String, Bitmap>?,
            attachPendingIntents: Boolean,
        ) {
            if (!variant.hasExtraRows) return
            val (infoFits, mediaFits) = variant.extraRowsFit(extras?.heightDp, fontScale)
            val showInfo = infoFits && extras != null
            views.setViewVisibility(R.id.cockpit_widget_info_row, if (showInfo) View.VISIBLE else View.GONE)
            if (showInfo && extras != null) {
                val prayer = extras.prayer
                views.setViewVisibility(R.id.cockpit_widget_prayer_card, if (prayer != null) View.VISIBLE else View.GONE)
                if (prayer != null) applyPrayerTextToRemoteViews(views, prayer)

                views.setTextViewText(R.id.cockpit_widget_battery_trend_text, extras.batteryTrend)
                views.setContentDescription(
                    R.id.cockpit_widget_battery_trend_card,
                    "Battery over the last 24 hours. ${extras.batteryTrend}",
                )
                val bitmapDensity = density.coerceIn(1.5f, MAX_WIDGET_BITMAP_DENSITY)
                val sparkW = (CockpitWidgetExtras.SPARK_WIDTH_DP * bitmapDensity).toInt()
                val sparkH = (CockpitWidgetExtras.SPARK_HEIGHT_DP * bitmapDensity).toInt()
                val renderSpark = {
                    CockpitWidgetExtras.renderLevelSparkline(
                        levels = extras.batteryLevels,
                        nowMs = extras.nowMs,
                        widthPx = sparkW,
                        heightPx = sparkH,
                        strokePx = CockpitWidgetExtras.SPARK_STROKE_DP * bitmapDensity,
                        color = GlassPalette.HudElectricCyan.toArgb(),
                    )
                }
                val sparkKey = "battery-spark@$sparkW"
                val spark = if (haloMemo != null) {
                    haloMemo[sparkKey] ?: renderSpark()?.also { haloMemo[sparkKey] = it }
                } else {
                    renderSpark()
                }
                if (spark != null) {
                    views.setImageViewBitmap(R.id.cockpit_widget_battery_spark, spark)
                    views.setViewVisibility(R.id.cockpit_widget_battery_spark, View.VISIBLE)
                } else {
                    views.setViewVisibility(R.id.cockpit_widget_battery_spark, View.GONE)
                }
            }

            val media = extras?.media
            val showMedia = mediaFits && media != null
            views.setViewVisibility(R.id.cockpit_widget_media_row, if (showMedia) View.VISIBLE else View.GONE)
            if (showMedia && media != null) {
                views.setTextViewText(R.id.cockpit_widget_media_title, CockpitWidgetExtras.mediaLine(media))
                views.setImageViewResource(
                    R.id.cockpit_widget_media_play,
                    if (media.playing) R.drawable.ic_cockpit_media_pause else R.drawable.ic_cockpit_media_play,
                )
                views.setContentDescription(R.id.cockpit_widget_media_play, if (media.playing) "Pause" else "Play")
                if (attachPendingIntents) {
                    listOf(
                        Triple(R.id.cockpit_widget_media_previous, CockpitWidgetActions.SLOT_MEDIA_PREVIOUS, CockpitWidgetActions.ACTION_MEDIA_PREVIOUS),
                        Triple(R.id.cockpit_widget_media_play, CockpitWidgetActions.SLOT_MEDIA_PLAY_PAUSE, CockpitWidgetActions.ACTION_MEDIA_PLAY_PAUSE),
                        Triple(R.id.cockpit_widget_media_next, CockpitWidgetActions.SLOT_MEDIA_NEXT, CockpitWidgetActions.ACTION_MEDIA_NEXT),
                    ).forEach { (viewId, slot, action) ->
                        views.setOnClickPendingIntent(
                            viewId,
                            CockpitWidgetActions.createBroadcastPendingIntent(
                                context = context,
                                appWidgetId = appWidgetId,
                                slot = slot,
                                action = action,
                            ),
                        )
                    }
                }
            }
        }

        /**
         * Narrowest widget, in dp, with room for the live speed beside the dBm reading; narrower
         * ones would cut it short. The tall size stacks the two networks, the expanded size puts
         * them side by side and so needs more width.
         */
        internal fun signalSpeedMinWidthDp(variant: WidgetSizeVariant): Float =
            if (variant == WidgetSizeVariant.EXPANDED) 380f else 320f

        /**
         * Whether the live speed shows in the signal chip: tall sizes at normal text size (larger
         * text puts the two networks side by side, with no room left); null width means the
         * launcher has not said.
         */
        internal fun signalSpeedShown(variant: WidgetSizeVariant, fontScale: Float, widthDp: Float?): Boolean =
            variant.hasExtraRows &&
                fontScale < WidgetSizeVariant.LARGE_FONT_LAYOUT_THRESHOLD &&
                CockpitSignalModel.numbersShown(variant, fontScale) &&
                (widthDp == null || widthDp >= signalSpeedMinWidthDp(variant))

        /**
         * Live download and upload speed on the line of the network in use (Wi-Fi or mobile), on
         * the tall sizes. A full update passes [show] to set whether the speed appears at all;
         * partial updates pass null and change only the text, which is empty offline.
         */
        private fun applySignalSpeedToRemoteViews(
            views: RemoteViews,
            network: IdleNetworkSnapshot?,
            variant: WidgetSizeVariant,
            show: Boolean?,
        ) {
            if (!variant.hasExtraRows) return
            if (show != null) {
                val visibility = if (show) View.VISIBLE else View.GONE
                views.setViewVisibility(R.id.cockpit_widget_signal_mobile_speed, visibility)
                views.setViewVisibility(R.id.cockpit_widget_signal_wifi_speed, visibility)
            }
            if (network == null && show == null) return
            val line = network?.let { CockpitWidgetExtras.speedLine(it) }.orEmpty()
            val onWifi = network?.kind == IdleNetworkKind.WIFI
            views.setTextViewText(R.id.cockpit_widget_signal_wifi_speed, if (onWifi) line else "")
            views.setTextViewText(R.id.cockpit_widget_signal_mobile_speed, if (onWifi) "" else line)
            val spoken = network?.let { CockpitWidgetExtras.speedDescription(it) }
            views.setContentDescription(R.id.cockpit_widget_signal_wifi_speed, if (onWifi) spoken else null)
            views.setContentDescription(R.id.cockpit_widget_signal_mobile_speed, if (onWifi) null else spoken)
        }

        private fun renderMasterRemoteViews(
            context: Context,
            appWidgetId: Int,
            alarm: NextAlarmUiModel,
            dropLive: Boolean,
            dropAvailable: Boolean,
            dropLiveAddress: String? = null,
            torchOn: Boolean,
            torchAvailable: Boolean,
            islandOn: Boolean,
            battery: BatteryHudMetric,
            ram: RamHudMetric,
            pinnedApps: List<PinnedAppInfo>,
            pinnedPageIndex: Int,
            pinnedPageCount: Int,
            attachPendingIntents: Boolean,
            variant: WidgetSizeVariant = WidgetSizeVariant.NORMAL,
            networkSpeedLabel: String = "Wi-Fi",
            todayDataLabel: String = "",
            signal: WidgetSignalState? = null,
            fontScale: Float = context.resources.configuration.fontScale,
            haloMemo: MutableMap<String, Bitmap>? = null,
            network: IdleNetworkSnapshot? = null,
            extras: WidgetExtrasData? = null,
        ): RemoteViews {
            val views = RemoteViews(context.packageName, variant.resolveLayoutResId(fontScale))
            applySignalToRemoteViews(views, context, signal, variant, fontScale)
            applySignalSpeedToRemoteViews(
                views = views,
                network = network,
                variant = variant,
                show = signalSpeedShown(variant, fontScale, extras?.widthDp),
            )
            val density = context.resources.displayMetrics.density.coerceIn(2f, 3f)
            val iconBitmapDensity = density.coerceIn(1.5f, 2f)

            views.setImageViewResource(R.id.cockpit_widget_shell_bg, R.drawable.cockpit_widget_card_bg)

            // Alarm pill (Row 2, or compact chip in Row 1 for 4x2)
            val compactAlarmCopy = variant == WidgetSizeVariant.COMPACT ||
                (fontScale >= 1.3f && variant != WidgetSizeVariant.EXPANDED)
            val alarmLabel = when {
                !alarm.hasAlarm && compactAlarmCopy -> "No alarm"
                !alarm.hasAlarm -> "No alarm set"
                compactAlarmCopy -> alarm.formattedTime
                else -> "Alarm ${alarm.formattedTime}"
            }
            views.setTextViewText(R.id.cockpit_alarm_time_text, alarmLabel)
            // Keep Chronometer GONE so Android never performs 1 Hz IPC ticks; render static minute-granularity countdown.
            views.setViewVisibility(R.id.cockpit_alarm_chronometer, View.GONE)
            if (variant.showExtendedTelemetry && alarm.hasAlarm) {
                views.setViewVisibility(R.id.cockpit_alarm_static_countdown, View.VISIBLE)
                views.setTextViewText(R.id.cockpit_alarm_static_countdown, alarm.countdownText)
            } else {
                views.setViewVisibility(R.id.cockpit_alarm_static_countdown, View.GONE)
            }

            // Status pill aligned on the clock row
            val statusPill = CockpitWidgetModel.statusPill(dropLive = dropLive, torchOn = torchOn)
            val (statusBg, statusColor) = when (statusPill.tone) {
                WidgetStatusTone.READY -> R.drawable.cockpit_widget_status_ready_bg to GlassPalette.SuccessGreen.toArgb()
                WidgetStatusTone.DROP_LIVE -> R.drawable.cockpit_widget_status_live_bg to GlassPalette.PrimaryCyan.toArgb()
                WidgetStatusTone.TORCH_ON -> R.drawable.cockpit_widget_status_torch_bg to GlassPalette.SecondaryViolet.toArgb()
            }
            views.setInt(R.id.cockpit_widget_status_pill, "setBackgroundResource", statusBg)
            views.setInt(R.id.cockpit_widget_status_dot, "setColorFilter", statusColor)
            views.setTextViewText(R.id.cockpit_widget_status_text, statusPill.text)
            views.setTextColor(R.id.cockpit_widget_status_text, statusColor)

            // Dual telemetry gauges + readouts (Zone 2)
            applyTelemetryToRemoteViews(views, context, battery, ram, density, variant, fontScale = fontScale)

            // Row 2 network chip: Wi-Fi SSID or 5G + live speeds; mobile-data usage label hidden
            if (variant.showTallNetworkRow) {
                views.setTextViewText(R.id.cockpit_widget_net_speed, networkSpeedLabel)
                views.setViewVisibility(R.id.cockpit_widget_today_data, View.GONE)
            }

            applyExtraRowsToRemoteViews(
                views = views,
                context = context,
                appWidgetId = appWidgetId,
                variant = variant,
                fontScale = fontScale,
                extras = extras,
                density = density,
                haloMemo = haloMemo,
                attachPendingIntents = attachPendingIntents,
            )

            // Sculptural control deck (Zone 3) using lightweight XML drawables so Binder stays small
            val primaryColor = ContextCompat.getColor(context, R.color.cockpit_on_surface)
            val disabledColor = ContextCompat.getColor(context, R.color.cockpit_on_surface_variant)

            val dropTile = CockpitWidgetModel.dropTile(
                dropLive = dropLive,
                available = dropAvailable,
                liveAddress = dropLiveAddress,
                compact = variant == WidgetSizeVariant.COMPACT ||
                    (fontScale >= 1.3f && variant != WidgetSizeVariant.EXPANDED),
            )
            val dropFg = when {
                !dropTile.enabled -> disabledColor
                dropTile.active -> GlassPalette.DestructiveRed.toArgb()
                else -> primaryColor
            }
            views.setImageViewResource(
                R.id.cockpit_widget_drop_bg,
                if (dropTile.active) {
                    R.drawable.cockpit_widget_pill_active_coral_bg
                } else {
                    R.drawable.cockpit_widget_pill_inactive_bg
                },
            )
            views.setImageViewResource(
                R.id.cockpit_widget_drop_icon,
                if (dropLive) R.drawable.ic_cockpit_stop else R.drawable.ic_cockpit_devices,
            )
            views.setInt(R.id.cockpit_widget_drop_icon, "setColorFilter", dropFg)
            views.setTextViewText(R.id.cockpit_widget_drop_label, dropTile.label)
            views.setTextColor(R.id.cockpit_widget_drop_label, dropFg)
            views.setContentDescription(
                R.id.cockpit_widget_btn_drop,
                when {
                    dropLive && !dropLiveAddress.isNullOrBlank() -> "Stop Desktop Drop on $dropLiveAddress"
                    dropLive -> "Stop Desktop Drop"
                    !dropAvailable -> "Desktop Drop offline, tap for status"
                    else -> "Start Desktop Drop"
                },
            )

            val torchFg = when {
                !torchAvailable -> disabledColor
                torchOn -> GlassPalette.PrimaryCyan.toArgb()
                else -> primaryColor
            }
            val torchLabel = when {
                !torchAvailable -> "Cam Busy"
                torchOn -> "Torch On"
                else -> "Torch"
            }
            views.setImageViewResource(
                R.id.cockpit_widget_torch_bg,
                if (torchOn && torchAvailable) {
                    R.drawable.cockpit_widget_pill_active_cyan_bg
                } else {
                    R.drawable.cockpit_widget_pill_inactive_bg
                },
            )
            views.setImageViewResource(
                R.id.cockpit_widget_torch_icon,
                if (torchOn) R.drawable.ic_cockpit_torch_on else R.drawable.ic_cockpit_torch_off,
            )
            views.setInt(R.id.cockpit_widget_torch_icon, "setColorFilter", torchFg)
            views.setTextViewText(R.id.cockpit_widget_torch_label, torchLabel)
            views.setTextColor(R.id.cockpit_widget_torch_label, torchFg)

            val islandFg = if (islandOn) GlassPalette.SecondaryViolet.toArgb() else primaryColor
            views.setImageViewResource(
                R.id.cockpit_widget_island_bg,
                if (islandOn) {
                    R.drawable.cockpit_widget_pill_active_violet_bg
                } else {
                    R.drawable.cockpit_widget_pill_inactive_bg
                },
            )
            views.setInt(R.id.cockpit_widget_island_icon, "setColorFilter", islandFg)
            views.setTextViewText(R.id.cockpit_widget_island_label, if (islandOn) "Island On" else "Island")
            views.setTextColor(R.id.cockpit_widget_island_label, islandFg)

            // Recessed App Dock (Zone 4)
            views.setViewVisibility(R.id.cockpit_widget_dock_container, View.VISIBLE)
            views.setImageViewResource(R.id.cockpit_widget_dock_bg, R.drawable.cockpit_widget_well_bg)
            if (pinnedApps.isEmpty()) {
                views.setViewVisibility(R.id.cockpit_widget_dock_apps_group, View.GONE)
                views.setViewVisibility(R.id.cockpit_widget_dock_empty_action, View.VISIBLE)
                views.setTextViewText(R.id.cockpit_widget_dock_empty_action, "Pin apps in Cockpit Hub")
                if (attachPendingIntents) {
                    views.setOnClickPendingIntent(
                        R.id.cockpit_widget_dock_empty_action,
                        CockpitWidgetActions.createBroadcastPendingIntent(
                            context = context,
                            appWidgetId = appWidgetId,
                            slot = CockpitWidgetActions.SLOT_DOCK_EMPTY,
                            action = CockpitWidgetActions.ACTION_OPEN_DRIVELIFT,
                        ),
                    )
                }
            } else {
                views.setViewVisibility(R.id.cockpit_widget_dock_apps_group, View.VISIBLE)
                views.setViewVisibility(R.id.cockpit_widget_dock_empty_action, View.GONE)

                val paged = pinnedPageCount > 1
                views.setViewVisibility(R.id.cockpit_widget_btn_prev, if (paged) View.VISIBLE else View.GONE)
                views.setViewVisibility(R.id.cockpit_widget_btn_next, if (paged) View.VISIBLE else View.GONE)
                views.setViewVisibility(
                    R.id.cockpit_widget_pager_dots_row,
                    if (paged && variant.showAppLabels) View.VISIBLE else View.GONE,
                )

                if (paged && variant.showAppLabels) {
                    val activeDotColor = GlassPalette.PrimaryCyan.toArgb()
                    for (dotIdx in PAGER_DOT_IDS.indices) {
                        if (dotIdx < pinnedPageCount) {
                            views.setViewVisibility(PAGER_DOT_IDS[dotIdx], View.VISIBLE)
                            views.setInt(
                                PAGER_DOT_IDS[dotIdx],
                                "setColorFilter",
                                if (dotIdx == pinnedPageIndex) activeDotColor else disabledColor,
                            )
                        } else {
                            views.setViewVisibility(PAGER_DOT_IDS[dotIdx], View.GONE)
                        }
                    }
                }

                val haloPx = (variant.dockHaloDp * iconBitmapDensity).toInt()
                for (slotIndex in APP_CONTAINER_IDS.indices) {
                    val app = pinnedApps.getOrNull(slotIndex)
                    if (app == null) {
                        views.setViewVisibility(APP_CONTAINER_IDS[slotIndex], View.GONE)
                    } else {
                        views.setViewVisibility(APP_CONTAINER_IDS[slotIndex], View.VISIBLE)
                        val renderHalo = {
                            CockpitHudBitmapRenderer.renderAppHaloBitmap(
                                sizePx = haloPx,
                                appIcon = app.iconBitmap,
                                accentColor = GlassPalette.HudElectricCyan,
                                density = iconBitmapDensity,
                                fallbackLabel = app.label,
                            )
                        }
                        val haloBmp = haloMemo?.getOrPut("${app.packageName}@$haloPx") { renderHalo() }
                            ?: renderHalo()
                        views.setImageViewBitmap(APP_ICON_IDS[slotIndex], haloBmp)
                        views.setTextViewText(APP_LABEL_IDS[slotIndex], app.label)
                        views.setViewVisibility(
                            APP_LABEL_IDS[slotIndex],
                            if (variant.showAppLabels) View.VISIBLE else View.GONE,
                        )
                        views.setContentDescription(APP_CONTAINER_IDS[slotIndex], "Open ${app.label}")
                        if (attachPendingIntents) {
                            views.setOnClickPendingIntent(
                                APP_CONTAINER_IDS[slotIndex],
                                CockpitWidgetActions.createBroadcastPendingIntent(
                                    context = context,
                                    appWidgetId = appWidgetId,
                                    slot = CockpitWidgetActions.SLOT_PINNED_APP_BASE + slotIndex,
                                    action = CockpitWidgetActions.ACTION_LAUNCH_APP,
                                    packageName = app.packageName,
                                ),
                            )
                        }
                    }
                }
            }

            if (attachPendingIntents) {
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_clock_container,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_CLOCK,
                        action = CockpitWidgetActions.ACTION_OPEN_CLOCK,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_alarm_container,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_ALARM,
                        action = CockpitWidgetActions.ACTION_OPEN_ALARM,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_status_pill,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_STATUS,
                        action = CockpitWidgetActions.ACTION_OPEN_DRIVELIFT,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_btn_drop,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_DROP,
                        action = CockpitWidgetActions.ACTION_TOGGLE_DROP,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_btn_torch,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_TORCH,
                        action = CockpitWidgetActions.ACTION_TOGGLE_TORCH,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_btn_island,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_ISLAND,
                        action = CockpitWidgetActions.ACTION_TOGGLE_ISLAND,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_btn_prev,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_PAGER_PREV,
                        action = CockpitWidgetActions.ACTION_PINNED_PREV,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_btn_next,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_PAGER_NEXT,
                        action = CockpitWidgetActions.ACTION_PINNED_NEXT,
                    ),
                )
                views.setOnClickPendingIntent(
                    R.id.cockpit_widget_telemetry_gauges,
                    CockpitWidgetActions.createBroadcastPendingIntent(
                        context = context,
                        appWidgetId = appWidgetId,
                        slot = CockpitWidgetActions.SLOT_GAUGES_REFRESH,
                        action = CockpitWidgetActions.ACTION_REFRESH_TELEMETRY,
                    ),
                )
            }

            return views
        }

        fun readBatteryMetric(
            context: Context,
            batteryIntent: Intent? = null,
            lastKnownCharging: Boolean? = null,
        ): BatteryHudMetric {
            val batteryManager = runCatching {
                context.getSystemService(BatteryManager::class.java)
            }.getOrNull()

            val resolvedIntent = batteryIntent ?: runCatching {
                ContextCompat.registerReceiver(
                    context.applicationContext,
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
            }.getOrNull()

            val rawPct = runCatching {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            }.getOrDefault(-1)
            val pct = if (rawPct in 0..100) {
                rawPct
            } else {
                val level = resolvedIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = resolvedIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                if (level >= 0 && scale > 0) ((level * 100f) / scale).toInt().coerceIn(0, 100) else -1
            }

            val explicitCharging = CockpitTelemetryMonitor.extractBatteryChargingFromIntent(resolvedIntent)
            val bmCharging = runCatching {
                batteryManager?.isCharging == true
            }.getOrDefault(false)
            val isCharging = when {
                explicitCharging != null -> explicitCharging
                bmCharging -> true
                lastKnownCharging != null -> lastKnownCharging
                else -> false
            }
            val rawTempTenths = resolvedIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
                ?: Int.MIN_VALUE
            val temperatureTenthsC = rawTempTenths.takeIf {
                it in CockpitWidgetModel.MIN_VALID_TEMP_TENTHS_C..CockpitWidgetModel.MAX_VALID_TEMP_TENTHS_C
            }

            val currentNowMicroAmps = runCatching {
                batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
                    ?: Long.MIN_VALUE
            }.getOrDefault(Long.MIN_VALUE)
            val currentAvgMicroAmps = runCatching {
                batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
                    ?: Long.MIN_VALUE
            }.getOrDefault(Long.MIN_VALUE)
            val current = batteryCurrentAverager.record(
                currentNowMicroAmps = currentNowMicroAmps,
                currentAverageMicroAmps = currentAvgMicroAmps,
                isCharging = isCharging,
                nowElapsedMs = SystemClock.elapsedRealtime(),
            )

            val chargeCounterMicroAmpHours = runCatching {
                val intProp = batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                    ?: Int.MIN_VALUE
                if (intProp != Int.MIN_VALUE && intProp > 0) {
                    intProp.toLong()
                } else {
                    batteryManager?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
                        ?: Long.MIN_VALUE
                }
            }.getOrDefault(Long.MIN_VALUE)
            val charge = CockpitWidgetModel.formatBatteryCharge(chargeCounterMicroAmpHours)

            return if (pct in 0..100) {
                val alerts = alertLatch.battery(
                    percent = pct,
                    isCharging = isCharging,
                    currentMilliAmps = current.milliAmps,
                    temperatureTenthsC = temperatureTenthsC,
                )
                BatteryHudMetric(
                    percent = pct,
                    fraction = (pct / 100f).coerceIn(0.02f, 1f),
                    valueText = "$pct%",
                    label = CockpitHudBitmapRenderer.batterySubLabel(pct, isCharging, temperatureTenthsC, alerts),
                    isCharging = isCharging,
                    isLow = alerts.low,
                    current = current,
                    charge = charge,
                    temperatureTenthsC = temperatureTenthsC,
                    alerts = alerts,
                )
            } else {
                BatteryHudMetric(
                    percent = 0,
                    fraction = 0f,
                    valueText = "--%",
                    label = if (isCharging) "CHRG" else "BATT",
                    isCharging = isCharging,
                    isLow = false,
                    current = current,
                    charge = charge,
                    temperatureTenthsC = temperatureTenthsC,
                )
            }
        }

        fun readRamMetric(context: Context): RamHudMetric = runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val info = ActivityManager.MemoryInfo()
            if (am != null) {
                am.getMemoryInfo(info)
            }
            val metric = CockpitHudBitmapRenderer.formatRamHudMetric(info.availMem, info.totalMem)
            if (info.totalMem <= 0L) {
                metric
            } else {
                val used = CockpitHudBitmapRenderer.ramUsedPercent(metric)
                metric.copy(lowMemory = info.lowMemory, alert = alertLatch.ram(used, info.lowMemory))
            }
        }.getOrDefault(RamHudMetric(freeGb = 0.0, usedGb = 0.0, totalGb = 0.0, fraction = 0f, valueText = "--"))

        fun isDropToggleAvailable(
            context: Context,
            telemetry: DriveLiftTelemetrySummary,
            mode: ConnectivityMode,
        ): Boolean {
            if (telemetry.isDesktopDropRunning) return true
            if (mode == ConnectivityMode.DIRECT_HOTSPOT) return true
            return runCatching {
                val cm = context.getSystemService(ConnectivityManager::class.java)
                val active = cm?.activeNetwork
                val caps = active?.let { cm.getNetworkCapabilities(it) }
                caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
            }.getOrDefault(true)
        }

        fun launchGoogleClockAlarms(context: Context) {
            val googleClockShow = Intent(AlarmClock.ACTION_SHOW_ALARMS)
                .setPackage("com.google.android.deskclock")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val genericShow = Intent(AlarmClock.ACTION_SHOW_ALARMS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val googleClockLaunch = context.packageManager
                .getLaunchIntentForPackage("com.google.android.deskclock")
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val fallbackSet = Intent(AlarmClock.ACTION_SET_ALARM)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

            if (runCatching { context.startActivity(googleClockShow); true }.getOrDefault(false)) return
            if (googleClockLaunch != null && runCatching { context.startActivity(googleClockLaunch); true }.getOrDefault(false)) return
            if (runCatching { context.startActivity(genericShow); true }.getOrDefault(false)) return
            val showIntent = runCatching {
                context.getSystemService(AlarmManager::class.java)?.nextAlarmClock?.showIntent
            }.getOrNull()
            if (showIntent != null && runCatching { showIntent.send(); true }.getOrDefault(false)) return
            runCatching { context.startActivity(fallbackSet) }
        }

        /** Largest bitmap density the widget renders gauges and app halos at. */
        internal const val MAX_WIDGET_BITMAP_DENSITY = 2f

        /**
         * Upper bound, in bytes, of the bitmap memory one full responsive update can carry: both
         * gauges for every size at the largest density (each capped by the renderer), plus one
         * halo per dock slot for each distinct halo size (halos are shared across sizes), plus the
         * tall sizes' battery sparkline.
         * Android rejects an update whose bitmaps exceed its limit, so this must stay within
         * [Tokens.Cockpit.WIDGET_UPDATE_MAX_BYTES].
         */
        internal fun worstCaseUpdateBitmapBytes(): Long {
            fun square(px: Int): Long = px.toLong() * px * 4
            // Gauges with the same size and reading are the same cached bitmap, carried once.
            val gaugeSizes = WidgetSizeVariant.values()
                .map { variant ->
                    val dp = maxOf(variant.gaugeSizeDp, variant.largeFontGaugeSizeDp)
                    (dp * MAX_WIDGET_BITMAP_DENSITY).toInt().coerceIn(48, CockpitHudBitmapRenderer.MAX_GAUGE_SIZE_PX)
                }
                .distinct()
            val gauges = gaugeSizes.sumOf { 2 * square(it) }
            val haloSizes = WidgetSizeVariant.values()
                .map { (it.dockHaloDp * MAX_WIDGET_BITMAP_DENSITY).toInt().coerceAtLeast(32) }
                .distinct()
            val halos = haloSizes.sumOf { APP_CONTAINER_IDS.size * square(it) }
            // One battery sparkline, shared by the tall sizes.
            val spark = (CockpitWidgetExtras.SPARK_WIDTH_DP * MAX_WIDGET_BITMAP_DENSITY).toLong() *
                (CockpitWidgetExtras.SPARK_HEIGHT_DP * MAX_WIDGET_BITMAP_DENSITY).toLong() * 4
            return gauges + halos + spark
        }

        fun showBriefWidgetToast(context: Context, message: String) {
            Handler(Looper.getMainLooper()).post {
                runCatching {
                    Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
                }
            }
        }

        fun readFreeStorageLabel(): String = runCatching {
            val stat = StatFs(Environment.getDataDirectory().path)
            val gb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
            "%.0f GB free".format(gb)
        }.getOrDefault("Storage --")

        fun readBatteryLabel(context: Context): String {
            val m = readBatteryMetric(context)
            return if (m.valueText == "--%") "Batt --" else "${m.valueText} batt"
        }
    }
}
