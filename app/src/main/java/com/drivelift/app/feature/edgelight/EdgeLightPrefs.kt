package com.drivelift.app.feature.edgelight

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persisted switches for Edge Light. Every switch defaults to OFF. */
data class EdgeLightSettings(
    val masterEnabled: Boolean = false,
    val forUploads: Boolean = false,
    val forDownloads: Boolean = false,
    val forExports: Boolean = false,
    val forHeat: Boolean = false,
)

/**
 * SharedPreferences store for Edge Light settings. Updates [state] immediately on every write so
 * running overlay hosts react without polling.
 */
class EdgeLightPrefs(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(read())
    val state: StateFlow<EdgeLightSettings> = _state.asStateFlow()

    private fun read(): EdgeLightSettings = EdgeLightSettings(
        masterEnabled = prefs.getBoolean(KEY_MASTER, false),
        forUploads = prefs.getBoolean(KEY_UPLOADS, false),
        forDownloads = prefs.getBoolean(KEY_DOWNLOADS, false),
        forExports = prefs.getBoolean(KEY_EXPORTS, false),
        forHeat = prefs.getBoolean(KEY_HEAT, false),
    )

    fun setMasterEnabled(enabled: Boolean) = update(KEY_MASTER, enabled)
    fun setForUploads(enabled: Boolean) = update(KEY_UPLOADS, enabled)
    fun setForDownloads(enabled: Boolean) = update(KEY_DOWNLOADS, enabled)
    fun setForExports(enabled: Boolean) = update(KEY_EXPORTS, enabled)
    fun setForHeat(enabled: Boolean) = update(KEY_HEAT, enabled)

    private fun update(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        _state.value = read()
    }

    companion object {
        const val PREFS_NAME = "edge_light_prefs"
        const val KEY_MASTER = "master_enabled"
        const val KEY_UPLOADS = "for_uploads"
        const val KEY_DOWNLOADS = "for_downloads"
        const val KEY_EXPORTS = "for_exports"
        const val KEY_HEAT = "for_heat"
    }
}
