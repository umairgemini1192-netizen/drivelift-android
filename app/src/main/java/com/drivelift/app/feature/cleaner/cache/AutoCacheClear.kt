package com.drivelift.app.feature.cleaner.cache

import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.StorageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Process
import android.os.storage.StorageManager
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One-tap cache clearing (owner, 20 December 2026: "Its not automated, for each app I've to tap a
 * thing disaster").
 *
 * Android gives an ordinary app no way to clear another app's cache. Two ways remain, and DriveLift
 * uses whichever the phone has, without a second service:
 * - Built-in Auto Mode (Wireless debugging) trims every cache in one command (unchanged).
 * - Otherwise DriveLift's own accessibility service (the island's, "DriveLift Cockpit Cutout
 *   Overlay") opens each selected app's App info, taps Storage & cache, then Clear cache, and moves
 *   on: exactly the taps the guided steps asked of the owner, done for him. It reads the screen only
 *   while a clean runs, only in Android Settings, and taps nothing but those two entries.
 *
 * What it freed is measured, not assumed: each app's cache is read from Android before and after
 * ([CacheMeter]), so the total shown at the end is what actually went.
 */
internal object CacheClearLabels {
    /** The App info entry that opens the storage page, in the words Android's English Settings use. */
    val STORAGE = listOf("Storage & cache", "Storage and cache", "Storage")

    /** The button on that page. */
    val CLEAR = listOf("Clear cache")

    const val SETTINGS_PACKAGE = "com.android.settings"
}

/** What DriveLift read from the screen in front while clearing one app's cache. */
internal data class SettingsScreenRead(
    /** Android Settings is the window in front. */
    val inSettings: Boolean,
    /** The Clear cache button is on screen: true when it can be tapped, false when greyed out. */
    val clearCacheEnabled: Boolean?,
    /** The Storage & cache entry is on screen. */
    val storageEntry: Boolean,
)

internal enum class ClearStep { WAIT, TAP_STORAGE, TAP_CLEAR, ALREADY_EMPTY }

/**
 * The next tap for one app. First the App info page must show (Storage & cache and no Clear cache
 * button, which only the storage page has), so the storage page of the app before, still on screen
 * for a moment, is never taken for this one. After Storage is tapped: Clear cache is tapped, a
 * greyed-out Clear cache means the cache is already empty, and anything else waits.
 */
internal fun decideClearStep(read: SettingsScreenRead, tappedStorage: Boolean): ClearStep = when {
    !read.inSettings -> ClearStep.WAIT
    !tappedStorage -> if (read.storageEntry && read.clearCacheEnabled == null) ClearStep.TAP_STORAGE else ClearStep.WAIT
    read.clearCacheEnabled == true -> ClearStep.TAP_CLEAR
    read.clearCacheEnabled == false -> ClearStep.ALREADY_EMPTY
    else -> ClearStep.WAIT
}

/** How one app ended. */
internal enum class ClearOutcome { CLEARED, ALREADY_EMPTY, SKIPPED }

/** Progress of a running clean, for the Cleaner screen and the notification. */
data class AutoClearProgress(
    val done: Int,
    val total: Int,
    val currentAppLabel: String,
    val cleared: Int,
    val skipped: Int,
    val freedBytes: Long,
) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/** The end of a clean: what went, measured, and which apps could not be done. */
data class AutoClearResult(
    val cleared: Int,
    val alreadyEmpty: Int,
    val skipped: List<GuidedCleanTarget>,
    val freedBytes: Long,
    val stopped: Boolean,
    val clearedPackages: Set<String> = emptySet(),
)

/**
 * The line the Cleaner shows when a one-tap clean ends. The size is what Android reports gone,
 * measured before and after; when Android would not say, the line says so rather than guess.
 */
fun autoClearSummary(result: AutoClearResult, formatBytes: (Long) -> String = ::plainBytes): String = buildString {
    append(if (result.stopped) "Stopped. " else "")
    append("Cleared ${result.cleared} app ${if (result.cleared == 1) "cache" else "caches"} by itself")
    append(if (result.freedBytes > 0L) ", ${formatBytes(result.freedBytes)} freed." else ".")
    if (result.alreadyEmpty > 0) append(" ${result.alreadyEmpty} already empty.")
    if (result.skipped.isNotEmpty()) append(" ${result.skipped.size} left for you to tap.")
}

/** 1.2 GB, 340 MB, 12 KB: one decimal below 10 of a unit. */
internal fun plainBytes(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.coerceAtLeast(0L).toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0 || value >= 10.0) "${Math.round(value)} ${units[unit]}" else String.format(java.util.Locale.US, "%.1f %s", value, units[unit])
}

/** Reads one app's cache size from Android. Null when Android does not say. */
internal fun interface CacheMeter {
    fun cacheBytes(packageName: String): Long?
}

internal class AndroidCacheMeter(private val context: Context) : CacheMeter {
    override fun cacheBytes(packageName: String): Long? = runCatching {
        val stats = context.getSystemService(StorageStatsManager::class.java) ?: return null
        stats.queryStatsForPackage(StorageManager.UUID_DEFAULT, packageName, Process.myUserHandle()).cacheBytes
    }.getOrNull()
}

/** The screen access the runner needs, so the step logic is testable without a phone. */
internal interface SettingsScreen {
    /** Opens [packageName]'s App info page in Android Settings. */
    fun openAppInfo(packageName: String): Boolean
    fun read(): SettingsScreenRead
    /** Taps the first visible entry with one of [labels]; false when none could be tapped. */
    fun tap(labels: List<String>): Boolean
    /** Brings DriveLift back in front when the clean ends. */
    fun returnToDriveLift()
}

/** Result of checking `pm trim-caches` against before/after `cacheBytes` readings per app. */
internal data class TrimCacheEvaluation(
    val clearedPackages: Set<String>,
    val freedBytes: Long,
    val totalBeforeBytes: Long,
    val remainingTargets: List<GuidedCleanTarget>,
    val needsAccessibilityFallback: Boolean,
) {
    val clearedCount: Int get() = clearedPackages.size
}

/**
 * Counts only apps whose `cacheBytes` actually dropped after `pm trim-caches`, logs before and
 * after sizes for phone diagnostics, and requests [AutoCacheClearRunner] fallback when the trim
 * freed strictly less than 10% of the cache bytes measured beforehand.
 */
internal fun evaluateTrimResult(
    targets: List<GuidedCleanTarget>,
    before: Map<String, Long?>,
    after: Map<String, Long?>,
    log: (String) -> Unit = {},
): TrimCacheEvaluation {
    val distinct = targets.distinctBy { it.packageName }
    val clearedPackages = linkedSetOf<String>()
    var freedBytes = 0L
    var totalBeforeBytes = 0L
    var totalAfterBytes = 0L
    val remaining = mutableListOf<GuidedCleanTarget>()
    for (target in distinct) {
        val b = before[target.packageName]
        val a = after[target.packageName]
        val drop = if (b != null && a != null) (b - a).coerceAtLeast(0L) else 0L
        if (b != null) totalBeforeBytes += b.coerceAtLeast(0L)
        if (a != null) totalAfterBytes += a.coerceAtLeast(0L)
        if (b != null && a != null && a < b) {
            clearedPackages += target.packageName
            freedBytes += drop
        }
        val stillHasCache = when {
            a != null -> a > 0L
            b != null -> b > 0L
            else -> target.cacheBytes > 0L
        }
        if (stillHasCache) remaining += target
        log("trim ${target.packageName}: before=${b ?: "unknown"} after=${a ?: "unknown"} freed=$drop")
    }
    val pct = if (totalBeforeBytes > 0L) (freedBytes * 100L) / totalBeforeBytes else 0L
    val fallback = totalBeforeBytes > 0L && freedBytes * 10L < totalBeforeBytes
    log(
        "trim summary: apps=${distinct.size} cleared=${clearedPackages.size} before=$totalBeforeBytes " +
            "after=$totalAfterBytes freed=$freedBytes ($pct%) fallback=$fallback remaining=${remaining.size}",
    )
    return TrimCacheEvaluation(
        clearedPackages = clearedPackages,
        freedBytes = freedBytes,
        totalBeforeBytes = totalBeforeBytes,
        remainingTargets = if (fallback) remaining else emptyList(),
        needsAccessibilityFallback = fallback,
    )
}

internal fun trimSummaryText(eval: TrimCacheEvaluation, formatBytes: (Long) -> String = ::plainBytes): String =
    if (eval.needsAccessibilityFallback) {
        "Auto Mode freed ${formatBytes(eval.freedBytes)} of ${formatBytes(eval.totalBeforeBytes)} (${eval.clearedCount} cleared)."
    } else {
        buildString {
            append("Auto Mode cleared ${eval.clearedCount} app ${if (eval.clearedCount == 1) "cache" else "caches"}")
            if (eval.freedBytes > 0L) append(", ${formatBytes(eval.freedBytes)} freed.") else append(".")
        }
    }

/**
 * Clears the cache of each target in turn. Stops between apps when [stopRequested] turns true, and
 * gives up on one app after [stepTimeoutMs] without the screen it needs (that app is skipped and
 * left to the guided steps). Counts only apps whose `cacheBytes` actually dropped.
 */
internal class AutoCacheClearRunner(
    private val screen: SettingsScreen,
    private val meter: CacheMeter,
    private val stepTimeoutMs: Long = STEP_TIMEOUT_MS,
    private val pollMs: Long = POLL_MS,
    private val settleMs: Long = SETTLE_MS,
    private val now: () -> Long = System::currentTimeMillis,
    private val log: (String) -> Unit = {},
) {
    suspend fun run(
        targets: List<GuidedCleanTarget>,
        stopRequested: () -> Boolean,
        onProgress: (AutoClearProgress) -> Unit,
    ): AutoClearResult {
        var cleared = 0
        val clearedPackages = linkedSetOf<String>()
        var empty = 0
        var freed = 0L
        val skipped = mutableListOf<GuidedCleanTarget>()
        var stopped = false
        try {
            for ((index, target) in targets.withIndex()) {
                onProgress(AutoClearProgress(index, targets.size, target.appLabel, cleared, skipped.size, freed))
                if (stopRequested()) {
                    stopped = true
                    break
                }
                val before = meter.cacheBytes(target.packageName)
                val outcome = clearOne(target.packageName, stopRequested)
                // A stop pressed while this app was open counts as a stop, also on the last app, so
                // the app it cut short is not handed to the guided steps as if it had failed.
                val stopNow = stopRequested()
                val after = meter.cacheBytes(target.packageName)
                val dropped = if (before != null && after != null) (before - after).coerceAtLeast(0L) else 0L
                val cacheDropped = before != null && after != null && after < before
                if (cacheDropped) freed += dropped
                log(
                    "auto-clear ${target.packageName}: outcome=$outcome before=${before ?: "unknown"} " +
                        "after=${after ?: "unknown"} freed=$dropped",
                )
                when (outcome) {
                    ClearOutcome.CLEARED -> when {
                        cacheDropped -> {
                            cleared++
                            clearedPackages += target.packageName
                        }
                        before == 0L && (after == null || after == 0L) -> empty++
                        else -> if (!stopNow) skipped += target
                    }
                    ClearOutcome.ALREADY_EMPTY -> if (cacheDropped) {
                        cleared++
                        clearedPackages += target.packageName
                    } else empty++
                    ClearOutcome.SKIPPED -> if (!stopNow) skipped += target
                }
                if (stopNow) {
                    stopped = true
                    break
                }
            }
            onProgress(AutoClearProgress(targets.size, targets.size, "", cleared, skipped.size, freed))
        } finally {
            screen.returnToDriveLift()
        }
        return AutoClearResult(cleared, empty, skipped, freed, stopped, clearedPackages)
    }

    private suspend fun clearOne(packageName: String, stopRequested: () -> Boolean): ClearOutcome {
        if (!screen.openAppInfo(packageName)) return ClearOutcome.SKIPPED
        var tappedStorage = false
        val deadline = now() + stepTimeoutMs
        while (now() < deadline && !stopRequested()) {
            delay(pollMs)
            when (decideClearStep(screen.read(), tappedStorage)) {
                ClearStep.TAP_CLEAR -> if (screen.tap(CacheClearLabels.CLEAR)) {
                    delay(settleMs)
                    return ClearOutcome.CLEARED
                }
                ClearStep.ALREADY_EMPTY -> return ClearOutcome.ALREADY_EMPTY
                ClearStep.TAP_STORAGE -> tappedStorage = screen.tap(CacheClearLabels.STORAGE)
                ClearStep.WAIT -> Unit
            }
        }
        return ClearOutcome.SKIPPED
    }

    companion object {
        const val STEP_TIMEOUT_MS = 6_000L
        const val POLL_MS = 250L
        const val SETTLE_MS = 700L
    }
}

/** Nodes with one of [labels] as their whole text, in screen order. */
internal fun AccessibilityNodeInfo.nodesLabelled(labels: List<String>): List<AccessibilityNodeInfo> =
    labels.flatMap { label ->
        runCatching { findAccessibilityNodeInfosByText(label) }.getOrNull().orEmpty().filter { node ->
            val text = (node.text ?: node.contentDescription)?.toString()?.trim()
            text.equals(label, ignoreCase = true)
        }
    }

/** The node itself when it takes a tap, else the nearest parent that does. */
internal fun AccessibilityNodeInfo.clickTarget(): AccessibilityNodeInfo? {
    var node: AccessibilityNodeInfo? = this
    var hops = 0
    while (node != null && hops < 6) {
        if (node.isClickable) return node
        node = node.parent
        hops++
    }
    return null
}

/** [SettingsScreen] on the phone, through DriveLift's accessibility service. */
internal class AccessibilitySettingsScreen(
    private val context: Context,
    private val root: () -> AccessibilityNodeInfo?,
    private val startActivity: (Intent) -> Unit,
) : SettingsScreen {
    override fun openAppInfo(packageName: String): Boolean = runCatching {
        startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
        )
    }.isSuccess

    override fun read(): SettingsScreenRead {
        val node = runCatching { root() }.getOrNull()
            ?: return SettingsScreenRead(inSettings = false, clearCacheEnabled = null, storageEntry = false)
        val inSettings = node.packageName?.toString() == CacheClearLabels.SETTINGS_PACKAGE
        if (!inSettings) return SettingsScreenRead(false, null, false)
        val clear = node.nodesLabelled(CacheClearLabels.CLEAR).firstOrNull()
        val clearEnabled = clear?.let { (it.clickTarget() ?: it).isEnabled }
        val storage = node.nodesLabelled(CacheClearLabels.STORAGE).isNotEmpty()
        return SettingsScreenRead(inSettings = true, clearCacheEnabled = clearEnabled, storageEntry = storage)
    }

    override fun tap(labels: List<String>): Boolean {
        val node = runCatching { root() }.getOrNull() ?: return false
        if (node.packageName?.toString() != CacheClearLabels.SETTINGS_PACKAGE) return false
        val target = node.nodesLabelled(labels).firstNotNullOfOrNull { it.clickTarget() } ?: return false
        return target.isEnabled && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    override fun returnToDriveLift() {
        runCatching {
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { intent ->
                startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))
            }
        }
    }
}

/** The notification shown while a clean runs over Android Settings, with its Stop button. */
internal object AutoCacheClearNotice {
    private const val CHANNEL = "progress"
    private const val ID = 7307
    const val ACTION_STOP = "com.drivelift.app.action.STOP_CACHE_CLEAN"

    /** Set by the Stop button; read by the running clean between apps. */
    val stop = AtomicBoolean(false)

    fun show(context: Context, progress: AutoClearProgress) {
        val stopIntent = PendingIntent.getBroadcast(
            context,
            ID,
            Intent(ACTION_STOP).setPackage(context.packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = if (progress.currentAppLabel.isBlank()) "Finishing" else "Now: ${progress.currentAppLabel}"
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Clearing caches, ${progress.done} of ${progress.total}")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(progress.total.coerceAtLeast(1), progress.done, false)
            .addAction(0, "Stop", stopIntent)
            .build()
        runCatching { context.getSystemService(NotificationManager::class.java)?.notify(ID, n) }
    }

    fun clear(context: Context) {
        runCatching { context.getSystemService(NotificationManager::class.java)?.cancel(ID) }
    }
}

/** The notification's Stop button. */
class AutoCacheClearStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == AutoCacheClearNotice.ACTION_STOP) AutoCacheClearNotice.stop.set(true)
    }
}
