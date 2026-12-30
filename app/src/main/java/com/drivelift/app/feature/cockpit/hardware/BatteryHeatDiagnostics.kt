package com.drivelift.app.feature.cockpit.hardware

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Whether a heat report came from live Wireless debugging sensors or from app estimates. */
enum class HeatSourceKind { MEASURED, ESTIMATE }

/** Rough weight of one estimated heat contributor. */
enum class HeatFactorSeverity { HIGH, MEDIUM, LOW }

/** One live CPU user parsed from `top` or `dumpsys cpuinfo`. */
data class MeasuredCpuUser(
    val processName: String,
    val label: String,
    val cpuPercent: Float,
    val uid: String? = null,
)

/** One phone temperature sensor parsed from `dumpsys thermalservice`. */
data class MeasuredThermalSensor(
    val name: String,
    val type: String,
    val celsius: Float,
    val status: String? = null,
)

/** What a [HeatFactor] is about. The [word] is what the launcher is told. */
enum class HeatCauseKind(val word: String) {
    APP("app"),
    CHARGING("charging"),
    BRIGHTNESS("brightness"),
    SIGNAL("signal"),
    JOBS("jobs"),
}

/** One factor shown in the clearly labelled estimate view when Wireless debugging is not linked. */
data class HeatFactor(
    val title: String,
    val detail: String,
    val severity: HeatFactorSeverity,
    /** Null for the line that says nothing was found. */
    val kind: HeatCauseKind? = null,
    /** The app's package, or the brightness in percent. */
    val with: String = "",
)

/** Current device and DriveLift signals used to estimate heat causes and log >40 C rises. */
data class HeatEstimateInputs(
    val battery: BatteryDetails,
    val openAppPackage: String?,
    val openAppLabel: String?,
    val brightnessPercent: Int?,
    val weakSignalDetail: String?,
    val activeDriveLiftJobs: List<String>,
)

/** Output shown in the "Why is it hot?" sheet. Never mixes estimate and measured labels. */
data class HeatDiagnosis(
    val source: HeatSourceKind,
    val badgeLabel: String,
    val summary: String,
    val measuredCpuUsers: List<MeasuredCpuUser> = emptyList(),
    val thermalSensors: List<MeasuredThermalSensor> = emptyList(),
    val estimateFactors: List<HeatFactor> = emptyList(),
    val fallbackNote: String? = null,
    val capturedAtMs: Long = 0L,
)

/** One recorded rise above 40.0 C, reusing the island's existing battery readings. */
data class HeatRiseEpisode(
    val startedAtMs: Long,
    val endedAtMs: Long?,
    val peakTenthsC: Int,
    val openAppLabel: String?,
    val openAppPackage: String?,
    val charging: Boolean,
    val highBrightness: Boolean,
    val weakSignal: Boolean,
    val driveLiftJobs: List<String>,
    val culprits: List<String>,
)

/** Aggregated repeat offender across logged >40.0 C rises. */
data class RepeatHeatOffender(
    val name: String,
    val count: Int,
    val maxPeakTenthsC: Int,
    val lastSeenAtMs: Long,
)

/** Persisted state for >40.0 C temperature rise logging. */
data class HeatRiseLogState(
    val active: HeatRiseEpisode? = null,
    val episodes: List<HeatRiseEpisode> = emptyList(),
)

/**
 * Pure parsers, honest estimate rules, >40.0 C rise logging with hysteresis, and JSON storage
 * for "Why is it hot?". Nothing here touches Android frameworks.
 */
object BatteryHeatModel {
    const val RISE_ON_TENTHS_C = 400
    const val RISE_OFF_TENTHS_C = 390
    const val HIGH_BRIGHTNESS_PERCENT = 75
    const val MEDIUM_BRIGHTNESS_PERCENT = 55
    const val MAX_EPISODES = 40

    private val THERMAL_TUPLE = Regex(
        """Temperature\{([^}]+)\}""",
    )
    private val FIELD_VALUE = Regex("""mValue=([-+]?\d+(?:\.\d+)?)""")
    private val FIELD_TYPE = Regex("""mType=(\d+)""")
    private val FIELD_NAME = Regex("""mName=([^,\s}]+)""")
    private val FIELD_STATUS = Regex("""mStatus=(\d+)""")
    private val CPUINFO_LINE = Regex("""^\s*(\d+(?:\.\d+)?)%\s+\d+/([^:\s]+):""")
    private val TOP_LINE = Regex("""^\s*\d+\s+(\S+)\s+\S+\s+\S+\s+\S+\s+\S+\s+\S+\s+\S+\s+(\d+(?:\.\d+)?)\s+\d+(?:\.\d+)?\s+\S+\s+(.+?)\s*$""")

    fun parseTopCpuUsers(
        output: String,
        labelFor: (String) -> String = { it },
    ): List<MeasuredCpuUser> {
        val totals = LinkedHashMap<String, Pair<Float, String?>>()
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val cpuInfoMatch = CPUINFO_LINE.find(line)
            if (cpuInfoMatch != null) {
                val pct = cpuInfoMatch.groupValues[1].toFloatOrNull() ?: continue
                val proc = cleanProcessName(cpuInfoMatch.groupValues[2])
                if (pct > 0f && !isIgnoredProcess(proc)) {
                    val prev = totals[proc]
                    totals[proc] = (prev?.first ?: 0f) + pct to prev?.second
                }
                continue
            }
            val topMatch = TOP_LINE.find(line) ?: continue
            val uid = topMatch.groupValues[1]
            val pct = topMatch.groupValues[2].toFloatOrNull() ?: continue
            val proc = cleanProcessName(topMatch.groupValues[3])
            if (pct > 0f && !isIgnoredProcess(proc)) {
                val prev = totals[proc]
                totals[proc] = (prev?.first ?: 0f) + pct to (prev?.second ?: uid)
            }
        }
        return totals.entries
            .map { (proc, data) ->
                MeasuredCpuUser(
                    processName = proc,
                    label = labelFor(proc),
                    cpuPercent = data.first,
                    uid = data.second,
                )
            }
            .sortedWith(compareByDescending<MeasuredCpuUser> { it.cpuPercent }.thenBy { it.label.lowercase(Locale.US) })
            .take(8)
    }

    fun parseThermalSensors(output: String): List<MeasuredThermalSensor> {
        val byKey = LinkedHashMap<Pair<String, String>, MeasuredThermalSensor>()
        for (match in THERMAL_TUPLE.findAll(output)) {
            val body = match.groupValues[1]
            val value = FIELD_VALUE.find(body)?.groupValues?.get(1)?.toFloatOrNull() ?: continue
            if (value !in -20f..125f) continue
            val typeCode = FIELD_TYPE.find(body)?.groupValues?.get(1)?.toIntOrNull()
            val name = FIELD_NAME.find(body)?.groupValues?.get(1)?.trim().orEmpty()
            if (name.isEmpty()) continue
            val statusCode = FIELD_STATUS.find(body)?.groupValues?.get(1)?.toIntOrNull()
            val typeLabel = thermalTypeLabel(typeCode)
            val sensor = MeasuredThermalSensor(
                name = name,
                type = typeLabel,
                celsius = value,
                status = statusCode?.let(::thermalStatusLabel),
            )
            val key = typeLabel to name
            val existing = byKey[key]
            if (existing == null || sensor.celsius > existing.celsius) {
                byKey[key] = sensor
            }
        }
        return byKey.values
            .sortedWith(compareByDescending<MeasuredThermalSensor> { it.celsius }.thenBy { it.type }.thenBy { it.name })
            .take(10)
    }

    fun buildMeasuredDiagnosis(
        cpuOutput: String,
        thermalOutput: String,
        nowMs: Long,
        labelFor: (String) -> String = { it },
    ): HeatDiagnosis {
        val cpuUsers = parseTopCpuUsers(cpuOutput, labelFor)
        val sensors = parseThermalSensors(thermalOutput)
        val topCpu = cpuUsers.firstOrNull()
        val hottest = sensors.firstOrNull()
        val summary = buildString {
            if (topCpu != null) {
                append(String.format(Locale.US, "Top CPU: %s (%.1f%%).", topCpu.label, topCpu.cpuPercent))
            } else {
                append("No heavy processor user was reported right now.")
            }
            if (hottest != null) {
                append(String.format(Locale.US, " Hottest sensor: %s %.1f °C.", hottest.type, hottest.celsius))
            }
        }
        return HeatDiagnosis(
            source = HeatSourceKind.MEASURED,
            badgeLabel = "Measured via Wireless debugging",
            summary = summary,
            measuredCpuUsers = cpuUsers,
            thermalSensors = sensors,
            capturedAtMs = nowMs,
        )
    }

    fun buildEstimateDiagnosis(
        inputs: HeatEstimateInputs,
        nowMs: Long,
        fallbackNote: String? = null,
    ): HeatDiagnosis {
        val factors = mutableListOf<HeatFactor>()
        val openLabel = inputs.openAppLabel?.takeIf { it.isNotBlank() }
        if (openLabel != null) {
            factors += HeatFactor(
                title = "Open app: $openLabel",
                detail = "Recent foreground app (screen and processor use may add heat).",
                severity = HeatFactorSeverity.MEDIUM,
                kind = HeatCauseKind.APP,
                with = inputs.openAppPackage.orEmpty(),
            )
        }
        val watts = BatteryDetailsModel.powerWatts(inputs.battery)
        if (inputs.battery.isCharging || inputs.battery.isPluggedIn) {
            val plugName = BatteryDetailsModel.plugLabel(inputs.battery.plug)
            val severity = when {
                inputs.battery.plug == BatteryPlug.WIRELESS -> HeatFactorSeverity.HIGH
                watts != null && watts >= 12.0 -> HeatFactorSeverity.HIGH
                else -> HeatFactorSeverity.MEDIUM
            }
            val wattDetail = watts?.let { String.format(Locale.US, " at %.1f W", it) }.orEmpty()
            factors += HeatFactor(
                title = "Charging ($plugName)",
                detail = "Battery is plugged in$wattDetail, which warms the phone.",
                severity = severity,
                kind = HeatCauseKind.CHARGING,
            )
        }
        val brightness = inputs.brightnessPercent
        if (brightness != null && brightness >= MEDIUM_BRIGHTNESS_PERCENT) {
            factors += HeatFactor(
                title = "Screen brightness: $brightness%",
                detail = if (brightness >= HIGH_BRIGHTNESS_PERCENT) {
                    "High brightness heats the display and battery."
                } else {
                    "Moderately bright screen adds steady heat."
                },
                severity = if (brightness >= HIGH_BRIGHTNESS_PERCENT) HeatFactorSeverity.HIGH else HeatFactorSeverity.MEDIUM,
                kind = HeatCauseKind.BRIGHTNESS,
                with = brightness.toString(),
            )
        }
        val weakSignal = inputs.weakSignalDetail?.takeIf { it.isNotBlank() }
        if (weakSignal != null) {
            factors += HeatFactor(
                title = weakSignal,
                detail = "A weak signal makes the radio boost power, which warms the phone.",
                severity = HeatFactorSeverity.MEDIUM,
                kind = HeatCauseKind.SIGNAL,
            )
        }
        if (inputs.activeDriveLiftJobs.isNotEmpty()) {
            factors += HeatFactor(
                title = "DriveLift jobs: ${inputs.activeDriveLiftJobs.joinToString(", ")}",
                detail = "DriveLift is actively working right now.",
                severity = HeatFactorSeverity.MEDIUM,
                kind = HeatCauseKind.JOBS,
            )
        }
        if (factors.isEmpty()) {
            factors += HeatFactor(
                title = "No obvious load spotted",
                detail = "Wireless debugging is not linked, so DriveLift cannot inspect other apps' CPU usage.",
                severity = HeatFactorSeverity.LOW,
            )
        }
        val summary = if (factors.any { it.severity != HeatFactorSeverity.LOW }) {
            "Estimate from phone signals and DriveLift jobs only. Link Wireless debugging for measured CPU and sensors."
        } else {
            "Estimate only: no heavy charging, brightness, signal, or DriveLift load is active right now."
        }
        return HeatDiagnosis(
            source = HeatSourceKind.ESTIMATE,
            badgeLabel = "Estimate (Wireless debugging not linked)",
            summary = summary,
            estimateFactors = factors,
            fallbackNote = fallbackNote,
            capturedAtMs = nowMs,
        )
    }

    /**
     * The factors of the estimate that something was measured for, without its words. An app is not a cause only because
     * it is open: it counts while the phone on battery draws clearly more than a lit screen needs, and by how much.
     */
    fun causes(inputs: HeatEstimateInputs): List<HeatFactor> {
        val draws = BatteryDetailsModel.powerWatts(inputs.battery)?.takeIf { !inputs.battery.isPluggedIn && !inputs.battery.isCharging }
        return buildEstimateDiagnosis(inputs, nowMs = 0L).estimateFactors.mapNotNull { factor ->
            when {
                factor.kind == null -> null
                factor.kind != HeatCauseKind.APP -> factor
                draws == null || draws < APP_COUNTS_WATTS -> null
                else -> factor.copy(severity = if (draws >= APP_HEATS_WATTS) HeatFactorSeverity.HIGH else HeatFactorSeverity.MEDIUM)
            }
        }
    }

    /** A Pixel with its screen on and little to do draws 1 to 2 watts. */
    const val APP_COUNTS_WATTS = 3.0
    const val APP_HEATS_WATTS = 5.0

    fun deriveCulprits(inputs: HeatEstimateInputs): List<String> = buildList {
        val openLabel = inputs.openAppLabel?.takeIf { it.isNotBlank() }
        if (openLabel != null) add(openLabel)
        val watts = BatteryDetailsModel.powerWatts(inputs.battery)
        if (inputs.battery.isCharging || inputs.battery.isPluggedIn) {
            when {
                inputs.battery.plug == BatteryPlug.WIRELESS -> add("Wireless charging")
                watts != null && watts >= 12.0 -> add("Fast charging")
                else -> add("Charging")
            }
        }
        if ((inputs.brightnessPercent ?: 0) >= HIGH_BRIGHTNESS_PERCENT) {
            add("High brightness")
        }
        if (!inputs.weakSignalDetail.isNullOrBlank()) {
            add("Weak signal")
        }
        inputs.activeDriveLiftJobs.forEach { job ->
            if (job.isNotBlank()) add("DriveLift: $job")
        }
    }.distinct()

    fun onBatteryReading(
        state: HeatRiseLogState,
        nowMs: Long,
        tempTenthsC: Int?,
        inputs: HeatEstimateInputs,
    ): HeatRiseLogState {
        if (tempTenthsC == null) return state
        val active = state.active
        val culpritsNow = deriveCulprits(inputs)
        return when {
            active == null && tempTenthsC >= RISE_ON_TENTHS_C -> {
                HeatRiseLogState(
                    active = HeatRiseEpisode(
                        startedAtMs = nowMs,
                        endedAtMs = null,
                        peakTenthsC = tempTenthsC,
                        openAppLabel = inputs.openAppLabel,
                        openAppPackage = inputs.openAppPackage,
                        charging = inputs.battery.isCharging || inputs.battery.isPluggedIn,
                        highBrightness = (inputs.brightnessPercent ?: 0) >= HIGH_BRIGHTNESS_PERCENT,
                        weakSignal = !inputs.weakSignalDetail.isNullOrBlank(),
                        driveLiftJobs = inputs.activeDriveLiftJobs.distinct(),
                        culprits = culpritsNow,
                    ),
                    episodes = state.episodes,
                )
            }
            active != null && tempTenthsC >= RISE_OFF_TENTHS_C -> {
                val mergedJobs = (active.driveLiftJobs + inputs.activeDriveLiftJobs).distinct()
                val mergedCulprits = (active.culprits + culpritsNow).distinct()
                val updated = active.copy(
                    peakTenthsC = maxOf(active.peakTenthsC, tempTenthsC),
                    openAppLabel = active.openAppLabel ?: inputs.openAppLabel,
                    openAppPackage = active.openAppPackage ?: inputs.openAppPackage,
                    charging = active.charging || inputs.battery.isCharging || inputs.battery.isPluggedIn,
                    highBrightness = active.highBrightness || (inputs.brightnessPercent ?: 0) >= HIGH_BRIGHTNESS_PERCENT,
                    weakSignal = active.weakSignal || !inputs.weakSignalDetail.isNullOrBlank(),
                    driveLiftJobs = mergedJobs,
                    culprits = mergedCulprits,
                )
                if (updated == active) state else state.copy(active = updated)
            }
            active != null -> {
                val closed = active.copy(endedAtMs = nowMs)
                val nextEpisodes = (state.episodes + closed).takeLast(MAX_EPISODES)
                HeatRiseLogState(active = null, episodes = nextEpisodes)
            }
            else -> state
        }
    }

    fun repeatOffenders(state: HeatRiseLogState): List<RepeatHeatOffender> {
        val all = state.episodes + listOfNotNull(state.active)
        if (all.isEmpty()) return emptyList()
        val counts = LinkedHashMap<String, Triple<Int, Int, Long>>()
        for (episode in all) {
            val whenMs = episode.endedAtMs ?: episode.startedAtMs
            val names = if (episode.culprits.isNotEmpty()) episode.culprits else listOf("Unknown cause")
            for (name in names) {
                val prev = counts[name]
                if (prev == null) {
                    counts[name] = Triple(1, episode.peakTenthsC, whenMs)
                } else {
                    counts[name] = Triple(
                        prev.first + 1,
                        maxOf(prev.second, episode.peakTenthsC),
                        maxOf(prev.third, whenMs),
                    )
                }
            }
        }
        return counts.entries
            .map { (name, agg) ->
                RepeatHeatOffender(
                    name = name,
                    count = agg.first,
                    maxPeakTenthsC = agg.second,
                    lastSeenAtMs = agg.third,
                )
            }
            .sortedWith(
                compareByDescending<RepeatHeatOffender> { it.count }
                    .thenByDescending { it.maxPeakTenthsC }
                    .thenBy { it.name.lowercase(Locale.US) },
            )
    }

    fun toJson(state: HeatRiseLogState): String {
        val root = JSONObject()
        state.active?.let { root.put("active", episodeToJson(it)) }
        val arr = JSONArray()
        state.episodes.takeLast(MAX_EPISODES).forEach { arr.put(episodeToJson(it)) }
        root.put("episodes", arr)
        return root.toString()
    }

    fun fromJson(raw: String?): HeatRiseLogState {
        if (raw.isNullOrBlank()) return HeatRiseLogState()
        return runCatching {
            val root = JSONObject(raw)
            val active = root.optJSONObject("active")?.let(::episodeFromJson)
            val episodesJson = root.optJSONArray("episodes") ?: JSONArray()
            val episodes = buildList {
                for (i in 0 until episodesJson.length()) {
                    episodesJson.optJSONObject(i)?.let { add(episodeFromJson(it)) }
                }
            }.takeLast(MAX_EPISODES)
            HeatRiseLogState(active = active, episodes = episodes)
        }.getOrDefault(HeatRiseLogState())
    }

    private fun episodeToJson(ep: HeatRiseEpisode): JSONObject = JSONObject().apply {
        put("start", ep.startedAtMs)
        if (ep.endedAtMs != null) put("end", ep.endedAtMs)
        put("peak", ep.peakTenthsC)
        if (ep.openAppLabel != null) put("appLabel", ep.openAppLabel)
        if (ep.openAppPackage != null) put("appPkg", ep.openAppPackage)
        put("charging", ep.charging)
        put("highBright", ep.highBrightness)
        put("weakSignal", ep.weakSignal)
        put("jobs", JSONArray(ep.driveLiftJobs))
        put("culprits", JSONArray(ep.culprits))
    }

    private fun episodeFromJson(obj: JSONObject): HeatRiseEpisode {
        val jobsArr = obj.optJSONArray("jobs") ?: JSONArray()
        val jobs = (0 until jobsArr.length()).mapNotNull { jobsArr.optString(it).takeIf(String::isNotBlank) }
        val culpritsArr = obj.optJSONArray("culprits") ?: JSONArray()
        val culprits = (0 until culpritsArr.length()).mapNotNull { culpritsArr.optString(it).takeIf(String::isNotBlank) }
        return HeatRiseEpisode(
            startedAtMs = obj.optLong("start"),
            endedAtMs = if (obj.has("end")) obj.optLong("end") else null,
            peakTenthsC = obj.optInt("peak"),
            openAppLabel = obj.optString("appLabel").takeIf { it.isNotBlank() },
            openAppPackage = obj.optString("appPkg").takeIf { it.isNotBlank() },
            charging = obj.optBoolean("charging"),
            highBrightness = obj.optBoolean("highBright"),
            weakSignal = obj.optBoolean("weakSignal"),
            driveLiftJobs = jobs,
            culprits = culprits,
        )
    }

    private fun cleanProcessName(raw: String): String =
        raw.trim().substringBefore(' ').substringBefore(':').trim()

    private fun isIgnoredProcess(proc: String): Boolean =
        proc.isEmpty() || proc == "top" || proc == "sh" || proc == "dumpsys" || proc == "grep" || proc == "head"

    private fun thermalTypeLabel(typeCode: Int?): String = when (typeCode) {
        0 -> "CPU"
        1 -> "GPU"
        2 -> "Battery"
        3 -> "Skin"
        4 -> "USB port"
        5 -> "Power amp"
        6 -> "BCL"
        7 -> "NPU"
        8 -> "TPU"
        9 -> "Display"
        10 -> "Modem"
        else -> "Sensor"
    }

    private fun thermalStatusLabel(statusCode: Int): String = when (statusCode) {
        0 -> "Normal"
        1 -> "Light"
        2 -> "Moderate"
        3 -> "Severe"
        4 -> "Critical"
        5 -> "Emergency"
        6 -> "Shutdown"
        else -> "Unknown"
    }
}

/** App-private store persisting logged rises above 40.0 C, fed by existing island battery readings. */
class BatteryHeatLogStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()

    private val _state = MutableStateFlow(BatteryHeatModel.fromJson(prefs.getString(KEY_HEAT_LOG, null)))
    val state: StateFlow<HeatRiseLogState> = _state.asStateFlow()

    fun record(nowMs: Long, tempTenthsC: Int?, inputsProvider: () -> HeatEstimateInputs) {
        val current = _state.value
        if (current.active == null && (tempTenthsC == null || tempTenthsC < BatteryHeatModel.RISE_ON_TENTHS_C)) {
            return
        }
        val inputs = inputsProvider()
        synchronized(lock) {
            val before = _state.value
            val after = BatteryHeatModel.onBatteryReading(before, nowMs, tempTenthsC, inputs)
            if (after == before) return
            _state.value = after
            prefs.edit().putString(KEY_HEAT_LOG, BatteryHeatModel.toJson(after)).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "cockpit_heat_log"
        private const val KEY_HEAT_LOG = "heat_log_v1"
    }
}
