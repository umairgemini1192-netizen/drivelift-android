package com.drivelift.app.feature.cockpit.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

enum class CockpitActivityCategory {
    TRANSFERS_AND_DROP,
    TIMERS_AND_RECORDING,
    MAPS_NAVIGATION,
    WHATSAPP_ALERTS,
}

data class CockpitPrefsState(
    val masterEnabled: Boolean = false,
    val transfersEnabled: Boolean = true,
    val timersEnabled: Boolean = true,
    val mapsEnabled: Boolean = true,
    val whatsappEnabled: Boolean = true,
    val cutoutOffsetX: Int = 0,
    val cutoutOffsetY: Int = 0,
    val cutoutWidthDelta: Int = 0,
    val pinnedPackages: List<String> = emptyList(),
    /** Transient Dynamic Island pills for battery, earbuds, ringer, airplane, biometric and DriveLift events. */
    val systemAlertsEnabled: Boolean = true,
    /** Rear LED flash for a ringing call, an urgent alert and a finished transfer. Opt-in, default off. */
    val ledFlashEnabled: Boolean = false,
    /** When true the LED flash stays dark while the screen is on. */
    val ledFlashSuppressWhenScreenOn: Boolean = true,
) {
    fun isCategoryEnabled(category: CockpitActivityCategory): Boolean = when (category) {
        CockpitActivityCategory.TRANSFERS_AND_DROP -> transfersEnabled
        CockpitActivityCategory.TIMERS_AND_RECORDING -> timersEnabled
        CockpitActivityCategory.MAPS_NAVIGATION -> mapsEnabled
        CockpitActivityCategory.WHATSAPP_ALERTS -> whatsappEnabled
    }
}

/**
 * Isolated Preferences DataStore (`cockpit_prefs`) for all Cockpit settings, activity toggles,
 * punch-hole cutout calibration offsets, and ordered pinned launcher package names.
 * Uses an app-private synchronous mirror only for `master_enabled` so cold-started services and
 * widget callbacks never observe a stale default before DataStore finishes loading on IO.
 * Never touches Room `AppDatabase`.
 */
class CockpitPreferencesRepository(
    context: Context,
    produceFile: () -> File = { context.applicationContext.preferencesDataStoreFile(STORE_NAME) },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val mirrorPrefs = context.applicationContext.getSharedPreferences(
        SYNC_MIRROR_PREFS,
        Context.MODE_PRIVATE,
    )

    private val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
        produceFile = produceFile,
        scope = scope,
    )

    @Volatile
    private var explicitMasterWrite: Boolean? = null

    private val _state = MutableStateFlow(
        CockpitPrefsState(
            masterEnabled = mirrorPrefs.getBoolean(KEY_MIRROR_MASTER_ENABLED, false),
        ),
    )
    val state: StateFlow<CockpitPrefsState> = _state.asStateFlow()

    // Guards explicitMasterWrite and the published master flag together (see the loader below).
    private val masterLock = Any()

    init {
        scope.launch {
            dataStore.data
                .catch { error ->
                    if (error is IOException) emit(androidx.datastore.preferences.core.emptyPreferences())
                    else throw error
                }
                .map(::fromPreferences)
                .collect { loaded ->
                    // Read the explicit write and publish in one step, so a store read that began
                    // before a newer setMasterEnabled never puts the older value back.
                    synchronized(masterLock) {
                        val resolvedMaster = explicitMasterWrite ?: loaded.masterEnabled
                        mirrorPrefs.edit().putBoolean(KEY_MIRROR_MASTER_ENABLED, resolvedMaster).apply()
                        _state.value = loaded.copy(masterEnabled = resolvedMaster)
                    }
                }
        }
    }

    /**
     * Reads the persisted `masterEnabled` flag synchronously or from DataStore so widget actions
     * on cold start always toggle against the true stored state.
     */
    suspend fun readCurrentMasterEnabled(): Boolean {
        explicitMasterWrite?.let { return it }
        if (mirrorPrefs.contains(KEY_MIRROR_MASTER_ENABLED)) {
            return mirrorPrefs.getBoolean(KEY_MIRROR_MASTER_ENABLED, false)
        }
        val persisted = runCatching {
            dataStore.data.first()[KEY_MASTER_ENABLED] ?: false
        }.getOrDefault(false)
        mirrorPrefs.edit().putBoolean(KEY_MIRROR_MASTER_ENABLED, persisted).apply()
        return persisted
    }

    fun isMasterEnabledMirrored(): Boolean =
        explicitMasterWrite ?: mirrorPrefs.getBoolean(KEY_MIRROR_MASTER_ENABLED, _state.value.masterEnabled)

    suspend fun setMasterEnabled(enabled: Boolean) {
        synchronized(masterLock) {
            explicitMasterWrite = enabled
            _state.value = _state.value.copy(masterEnabled = enabled)
        }
        mirrorPrefs.edit().putBoolean(KEY_MIRROR_MASTER_ENABLED, enabled).commit()
        dataStore.edit { prefs -> prefs[KEY_MASTER_ENABLED] = enabled }
    }

    fun setMasterEnabledAsync(enabled: Boolean) {
        synchronized(masterLock) {
            explicitMasterWrite = enabled
            _state.value = _state.value.copy(masterEnabled = enabled)
        }
        mirrorPrefs.edit().putBoolean(KEY_MIRROR_MASTER_ENABLED, enabled).apply()
        scope.launch {
            dataStore.edit { prefs -> prefs[KEY_MASTER_ENABLED] = enabled }
        }
    }

    suspend fun setActivityEnabled(category: CockpitActivityCategory, enabled: Boolean) {
        val updated = when (category) {
            CockpitActivityCategory.TRANSFERS_AND_DROP -> _state.value.copy(transfersEnabled = enabled)
            CockpitActivityCategory.TIMERS_AND_RECORDING -> _state.value.copy(timersEnabled = enabled)
            CockpitActivityCategory.MAPS_NAVIGATION -> _state.value.copy(mapsEnabled = enabled)
            CockpitActivityCategory.WHATSAPP_ALERTS -> _state.value.copy(whatsappEnabled = enabled)
        }
        _state.value = updated
        dataStore.edit { prefs ->
            when (category) {
                CockpitActivityCategory.TRANSFERS_AND_DROP -> prefs[KEY_TRANSFERS_ENABLED] = enabled
                CockpitActivityCategory.TIMERS_AND_RECORDING -> prefs[KEY_TIMERS_ENABLED] = enabled
                CockpitActivityCategory.MAPS_NAVIGATION -> prefs[KEY_MAPS_ENABLED] = enabled
                CockpitActivityCategory.WHATSAPP_ALERTS -> prefs[KEY_WHATSAPP_ENABLED] = enabled
            }
        }
    }

    fun setActivityEnabledAsync(category: CockpitActivityCategory, enabled: Boolean) {
        scope.launch { setActivityEnabled(category, enabled) }
    }

    suspend fun setCutoutCalibration(offsetX: Int, offsetY: Int, widthDelta: Int) {
        val clampedX = offsetX.coerceIn(MIN_OFFSET_X, MAX_OFFSET_X)
        val clampedY = offsetY.coerceIn(MIN_OFFSET_Y, MAX_OFFSET_Y)
        val clampedWidth = widthDelta.coerceIn(MIN_WIDTH_DELTA, MAX_WIDTH_DELTA)
        _state.value = _state.value.copy(
            cutoutOffsetX = clampedX,
            cutoutOffsetY = clampedY,
            cutoutWidthDelta = clampedWidth,
        )
        dataStore.edit { prefs ->
            prefs[KEY_CUTOUT_OFFSET_X] = clampedX
            prefs[KEY_CUTOUT_OFFSET_Y] = clampedY
            prefs[KEY_CUTOUT_WIDTH_DELTA] = clampedWidth
        }
    }

    fun setCutoutCalibrationAsync(offsetX: Int, offsetY: Int, widthDelta: Int) {
        scope.launch { setCutoutCalibration(offsetX, offsetY, widthDelta) }
    }

    suspend fun togglePinnedPackage(packageName: String) {
        val clean = packageName.trim()
        if (clean.isEmpty()) return
        val current = _state.value.pinnedPackages
        val next = if (clean in current) current.filterNot { it == clean }
        else (current + clean).take(MAX_PINNED_APPS)
        setPinnedPackages(next)
    }

    fun togglePinnedPackageAsync(packageName: String) {
        scope.launch { togglePinnedPackage(packageName) }
    }

    suspend fun setPinnedPackages(packages: List<String>) {
        val normalized = packages.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_PINNED_APPS)
        _state.value = _state.value.copy(pinnedPackages = normalized)
        dataStore.edit { prefs ->
            prefs[KEY_PINNED_PACKAGES] = normalized.joinToString(PINNED_DELIMITER)
        }
    }

    suspend fun setSystemAlertsEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(systemAlertsEnabled = enabled)
        dataStore.edit { prefs -> prefs[KEY_SYSTEM_ALERTS_ENABLED] = enabled }
    }

    fun setSystemAlertsEnabledAsync(enabled: Boolean) {
        scope.launch { setSystemAlertsEnabled(enabled) }
    }

    suspend fun setLedFlashEnabled(enabled: Boolean) {
        _state.value = _state.value.copy(ledFlashEnabled = enabled)
        dataStore.edit { prefs -> prefs[KEY_LED_FLASH_ENABLED] = enabled }
    }

    fun setLedFlashEnabledAsync(enabled: Boolean) {
        scope.launch { setLedFlashEnabled(enabled) }
    }

    suspend fun setLedFlashSuppressWhenScreenOn(suppress: Boolean) {
        _state.value = _state.value.copy(ledFlashSuppressWhenScreenOn = suppress)
        dataStore.edit { prefs -> prefs[KEY_LED_SUPPRESS_SCREEN_ON] = suppress }
    }

    fun setLedFlashSuppressWhenScreenOnAsync(suppress: Boolean) {
        scope.launch { setLedFlashSuppressWhenScreenOn(suppress) }
    }

    fun seedForTest(state: CockpitPrefsState) {
        explicitMasterWrite = state.masterEnabled
        mirrorPrefs.edit().putBoolean(KEY_MIRROR_MASTER_ENABLED, state.masterEnabled).commit()
        _state.value = state
    }

    private fun fromPreferences(prefs: Preferences): CockpitPrefsState {
        val rawPinned = prefs[KEY_PINNED_PACKAGES].orEmpty()
        val pinned = rawPinned
            .split(PINNED_DELIMITER)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(MAX_PINNED_APPS)
        val storedMaster = if (prefs.contains(KEY_MASTER_ENABLED)) {
            prefs[KEY_MASTER_ENABLED] ?: false
        } else {
            mirrorPrefs.getBoolean(KEY_MIRROR_MASTER_ENABLED, false)
        }
        return CockpitPrefsState(
            masterEnabled = storedMaster,
            transfersEnabled = prefs[KEY_TRANSFERS_ENABLED] ?: true,
            timersEnabled = prefs[KEY_TIMERS_ENABLED] ?: true,
            mapsEnabled = prefs[KEY_MAPS_ENABLED] ?: true,
            whatsappEnabled = prefs[KEY_WHATSAPP_ENABLED] ?: true,
            cutoutOffsetX = (prefs[KEY_CUTOUT_OFFSET_X] ?: 0).coerceIn(MIN_OFFSET_X, MAX_OFFSET_X),
            cutoutOffsetY = (prefs[KEY_CUTOUT_OFFSET_Y] ?: 0).coerceIn(MIN_OFFSET_Y, MAX_OFFSET_Y),
            cutoutWidthDelta = (prefs[KEY_CUTOUT_WIDTH_DELTA] ?: 0).coerceIn(MIN_WIDTH_DELTA, MAX_WIDTH_DELTA),
            pinnedPackages = pinned,
            systemAlertsEnabled = prefs[KEY_SYSTEM_ALERTS_ENABLED] ?: true,
            ledFlashEnabled = prefs[KEY_LED_FLASH_ENABLED] ?: false,
            ledFlashSuppressWhenScreenOn = prefs[KEY_LED_SUPPRESS_SCREEN_ON] ?: true,
        )
    }

    companion object {
        const val STORE_NAME = "cockpit_prefs"
        private const val SYNC_MIRROR_PREFS = "cockpit_prefs_sync"
        private const val KEY_MIRROR_MASTER_ENABLED = "master_enabled"
        const val MIN_OFFSET_X = -40
        const val MAX_OFFSET_X = 40
        const val MIN_OFFSET_Y = -24
        const val MAX_OFFSET_Y = 40
        const val MIN_WIDTH_DELTA = -32
        const val MAX_WIDTH_DELTA = 64
        const val MAX_PINNED_APPS = 8

        private const val PINNED_DELIMITER = "\n"

        private val KEY_MASTER_ENABLED = booleanPreferencesKey("master_enabled")
        private val KEY_TRANSFERS_ENABLED = booleanPreferencesKey("transfers_enabled")
        private val KEY_TIMERS_ENABLED = booleanPreferencesKey("timers_enabled")
        private val KEY_MAPS_ENABLED = booleanPreferencesKey("maps_enabled")
        private val KEY_WHATSAPP_ENABLED = booleanPreferencesKey("whatsapp_enabled")
        private val KEY_CUTOUT_OFFSET_X = intPreferencesKey("cutout_offset_x")
        private val KEY_CUTOUT_OFFSET_Y = intPreferencesKey("cutout_offset_y")
        private val KEY_CUTOUT_WIDTH_DELTA = intPreferencesKey("cutout_width_delta")
        private val KEY_PINNED_PACKAGES = stringPreferencesKey("pinned_packages_ordered")
        private val KEY_SYSTEM_ALERTS_ENABLED = booleanPreferencesKey("system_alerts_enabled")
        private val KEY_LED_FLASH_ENABLED = booleanPreferencesKey("led_flash_enabled")
        private val KEY_LED_SUPPRESS_SCREEN_ON = booleanPreferencesKey("led_flash_suppress_screen_on")
    }
}
