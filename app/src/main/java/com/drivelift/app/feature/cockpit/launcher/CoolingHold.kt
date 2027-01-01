package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.drivelift.app.Graph
import com.drivelift.app.data.Prefs
import com.drivelift.app.feature.cockpit.hardware.BatteryDetailsReader
import com.drivelift.app.feature.volumebubble.BrightnessCurve
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Snapshot of the Shelf's cooling press state, sent to the launcher over [LauncherBallContract.MSG_FIGURES].
 */
data class CoolingState(
    val cooling: Boolean,
    val dimmed: Boolean,
    val paused: Boolean,
)

/** Abstraction for reading and writing system brightness, so cooling rules are unit-testable. */
interface CoolingBrightnessPort {
    fun canWrite(): Boolean
    fun isAuto(): Boolean
    fun rawSetting(): Int?
    fun writeSetting(setting: Int, auto: Boolean): Boolean
}

/** Real Android system brightness port using [Settings.System]. */
class AndroidCoolingBrightnessPort(private val context: Context) : CoolingBrightnessPort {
    private val resolver get() = context.contentResolver

    override fun canWrite(): Boolean = Settings.System.canWrite(context)

    override fun isAuto(): Boolean = runCatching {
        Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE) ==
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }.getOrDefault(false)

    override fun rawSetting(): Int? = runCatching {
        Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
    }.getOrNull()

    override fun writeSetting(setting: Int, auto: Boolean): Boolean = canWrite() && runCatching {
        val mode = if (auto) {
            Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
        } else {
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
        }
        fun writeMode() = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, mode)
        fun writeValue() = Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, setting.coerceIn(1, 255))
        when {
            auto && setting < 0 -> writeMode()
            auto -> writeValue() && writeMode()
            // As the Volume panel does it: a value that comes while the brightness is still automatic is taken as a wish
            // for the automatic one, and Android may write another number back.
            else -> writeMode() && writeValue()
        }
    }.getOrDefault(false)
}

/** Abstraction for scheduling the 15-minute cooling temperature check. */
interface CoolingScheduler {
    fun scheduleCheck()
    fun cancelCheck()
}

class WorkManagerCoolingScheduler(private val context: Context) : CoolingScheduler {
    override fun scheduleCheck() {
        val request = OneTimeWorkRequestBuilder<CoolingCheckWorker>()
            .setInitialDelay(CoolingHoldController.CHECK_INTERVAL_MINUTES, TimeUnit.MINUTES)
            .build()
        // APPEND_OR_REPLACE queues the next check after a running worker finishes so it never cancels itself.
        WorkManager.getInstance(context)
            .enqueueUniqueWork(CoolingHoldController.WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    override fun cancelCheck() {
        WorkManager.getInstance(context).cancelUniqueWork(CoolingHoldController.WORK_NAME)
    }
}

/**
 * Rule of 38 degrees for the Shelf's `cool_down` press:
 * - `cool_down` sets the heat hold if an upload runs or waits, and dims to 50% only if the slider
 *   stands above 50% and Modify system settings is granted. Pressing twice changes nothing more.
 * - Below 38.0 C (< 380 tenths), both the heat hold and the dimming end, and brightness is
 *   restored only if it still stands at the value `cool_down` wrote.
 * - A one-off 15-minute WorkManager check runs only while cooling is in force so it cannot hang
 *   if Android stops the app process.
 */
class CoolingHoldController(
    private val prefs: Prefs,
    private val brightness: CoolingBrightnessPort,
    private val scheduler: CoolingScheduler,
    private val setHeatHold: (Boolean) -> Unit,
    private val hasUploadRunningOrWaiting: () -> Boolean,
) {
    fun isCooling(): Boolean = prefs.heatHold.value || prefs.coolingDimmed.value

    fun currentState(): CoolingState = CoolingState(
        cooling = isCooling(),
        dimmed = prefs.coolingDimmed.value,
        paused = prefs.heatHold.value,
    )

    fun observeState(): Flow<CoolingState> =
        combine(prefs.heatHold, prefs.coolingDimmed) { paused, dimmed ->
            CoolingState(cooling = paused || dimmed, dimmed = dimmed, paused = paused)
        }.distinctUntilChanged()

    /**
     * Handles the launcher's `cool_down` press.
     * - If neither hold nor dimming is in force: sets hold if upload runs/waits, dims to 50% if above 50% and permitted.
     * - If ONLY dimming is in force and an upload has started since: sets hold without touching brightness again.
     * - Otherwise changes nothing more.
     */
    @Synchronized
    fun pressCoolDown(): Boolean {
        val alreadyPaused = prefs.heatHold.value
        val alreadyDimmed = prefs.coolingDimmed.value
        if (alreadyPaused && alreadyDimmed) return false
        var changed = false
        if (!alreadyPaused && hasUploadRunningOrWaiting()) {
            setHeatHold(true)
            changed = true
        }
        if (!alreadyDimmed && brightness.canWrite()) {
            val currentRaw = brightness.rawSetting()
            if (currentRaw != null && BrightnessCurve.percentFor(currentRaw) > DIM_PERCENT) {
                val targetRaw = BrightnessCurve.settingFor(DIM_PERCENT)
                val oldAuto = brightness.isAuto()
                if (brightness.writeSetting(targetRaw, auto = false)) {
                    prefs.saveCoolingDim(
                        dimmedSetting = targetRaw,
                        oldSetting = currentRaw,
                        oldAuto = oldAuto,
                    )
                    changed = true
                }
            }
        }
        if (changed) scheduler.scheduleCheck()
        return changed
    }

    /**
     * Checks a battery temperature reading in tenths of a degree C.
     * Releases cooling only when strictly below 38.0 C (380 tenths).
     */
    @Synchronized
    fun onTemperature(tempTenthsC: Int?) {
        if (!isCooling()) return
        if (tempTenthsC != null && tempTenthsC < RELEASE_TENTHS_C) {
            release()
        }
    }

    /** Restores brightness if BOTH value AND mode match what `cool_down` left, then clears dim state. */
    @Synchronized
    fun restoreBrightnessIfUntouched() {
        if (!prefs.coolingDimmed.value) return
        val expected = prefs.coolingDimmedSetting
        val oldSetting = prefs.coolingOldSetting
        val oldAuto = prefs.coolingOldAuto
        val current = brightness.rawSetting()
        val modeStillManual = !brightness.isAuto()
        if (brightness.canWrite() && modeStillManual && current != null && abs(current - expected) <= ROUNDING && oldSetting >= 0) {
            brightness.writeSetting(oldSetting, auto = oldAuto)
        }
        prefs.clearCoolingDim()
        if (!prefs.heatHold.value) scheduler.cancelCheck()
    }

    @Synchronized
    private fun release() {
        val wasDimmed = prefs.coolingDimmed.value
        if (prefs.heatHold.value) {
            setHeatHold(false)
        }
        restoreBrightnessIfUntouched()
        if (!wasDimmed) scheduler.cancelCheck()
    }

    companion object {
        const val RELEASE_TENTHS_C = 380
        const val DIM_PERCENT = 50
        const val CHECK_INTERVAL_MINUTES = 15L

        /** Android keeps the brightness as a fraction and can give a number back that is off by this much. */
        const val ROUNDING = 2
        const val WORK_NAME = "drivelift-cooling-check"
    }
}

/** One-shot 15-minute check that runs only while cooling is in force. */
class CoolingCheckWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val controller = Graph.get(applicationContext).cockpit.coolingHold
        if (!controller.isCooling()) return Result.success()
        val tempTenths = runCatching { BatteryDetailsReader.read(applicationContext).temperatureTenthsC }.getOrNull()
        controller.onTemperature(tempTenths)
        if (controller.isCooling()) {
            WorkManagerCoolingScheduler(applicationContext).scheduleCheck()
        }
        return Result.success()
    }
}
