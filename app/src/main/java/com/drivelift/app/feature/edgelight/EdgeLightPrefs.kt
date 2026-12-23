package com.drivelift.app.feature.edgelight

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** Persisted switches and colour choices for Edge Light. Every switch defaults to OFF. Stores zero message text. */
data class EdgeLightSettings(
    val masterEnabled: Boolean = false,
    val forUploads: Boolean = false,
    val forDownloads: Boolean = false,
    val forExports: Boolean = false,
    val forHeat: Boolean = false,
    val forCalls: Boolean = false,
    val forMessages: Boolean = false,
    /** Turns the screen on briefly for a call or message alert (owner request, 23 Dec 2026). Off by default. */
    val wakeForAlerts: Boolean = false,
    val personColors: Map<String, EdgeLightColorChoice> = emptyMap(),
    val uploadColor: EdgeLightColorChoice = EdgeLightColorChoice.CYAN,
    val downloadColor: EdgeLightColorChoice = EdgeLightColorChoice.CYAN,
    val exportColor: EdgeLightColorChoice = EdgeLightColorChoice.CYAN,
    val heatColor: EdgeLightColorChoice = EdgeLightColorChoice.RED,
    val callColor: EdgeLightColorChoice = EdgeLightColorChoice.GREEN,
    /** Null means "App colour" (sending app's colour via appColorForPackage). */
    val messageColor: EdgeLightColorChoice? = null,
)

/**
 * SharedPreferences store for Edge Light settings. Updates [state] immediately on every write so
 * running overlay hosts react without polling. [personColors] persists ONLY sender name -> color enum.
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
        forCalls = prefs.getBoolean(KEY_CALLS, false),
        forMessages = prefs.getBoolean(KEY_MESSAGES, false),
        wakeForAlerts = prefs.getBoolean(KEY_WAKE, false),
        personColors = readPersonColors(prefs.getString(KEY_PERSON_COLORS, null)),
        uploadColor = readColorChoice(KEY_COLOR_UPLOADS, EdgeLightColorChoice.CYAN),
        downloadColor = readColorChoice(KEY_COLOR_DOWNLOADS, EdgeLightColorChoice.CYAN),
        exportColor = readColorChoice(KEY_COLOR_EXPORTS, EdgeLightColorChoice.CYAN),
        heatColor = readColorChoice(KEY_COLOR_HEAT, EdgeLightColorChoice.RED),
        callColor = readColorChoice(KEY_COLOR_CALLS, EdgeLightColorChoice.GREEN),
        messageColor = readOptionalColorChoice(KEY_COLOR_MESSAGES),
    )

    fun setMasterEnabled(enabled: Boolean) = update(KEY_MASTER, enabled)
    fun setForUploads(enabled: Boolean) = update(KEY_UPLOADS, enabled)
    fun setForDownloads(enabled: Boolean) = update(KEY_DOWNLOADS, enabled)
    fun setForExports(enabled: Boolean) = update(KEY_EXPORTS, enabled)
    fun setForHeat(enabled: Boolean) = update(KEY_HEAT, enabled)
    fun setForCalls(enabled: Boolean) = update(KEY_CALLS, enabled)
    fun setForMessages(enabled: Boolean) = update(KEY_MESSAGES, enabled)
    fun setWakeForAlerts(enabled: Boolean) = update(KEY_WAKE, enabled)
    fun setUploadColor(choice: EdgeLightColorChoice) = updateColor(KEY_COLOR_UPLOADS, choice)
    fun setDownloadColor(choice: EdgeLightColorChoice) = updateColor(KEY_COLOR_DOWNLOADS, choice)
    fun setExportColor(choice: EdgeLightColorChoice) = updateColor(KEY_COLOR_EXPORTS, choice)
    fun setHeatColor(choice: EdgeLightColorChoice) = updateColor(KEY_COLOR_HEAT, choice)
    fun setCallColor(choice: EdgeLightColorChoice) = updateColor(KEY_COLOR_CALLS, choice)
    fun setMessageColor(choice: EdgeLightColorChoice?) = updateOptionalColor(KEY_COLOR_MESSAGES, choice)

    fun setPersonColor(name: String, choice: EdgeLightColorChoice) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val next = LinkedHashMap(_state.value.personColors)
        val existingKey = next.keys.firstOrNull { it.equals(clean, ignoreCase = true) }
        if (existingKey != null && existingKey != clean) next.remove(existingKey)
        next[clean] = choice
        writePersonColors(next)
    }

    fun removePersonColor(name: String) {
        val clean = name.trim()
        val next = LinkedHashMap(_state.value.personColors)
        val existingKey = next.keys.firstOrNull { it.equals(clean, ignoreCase = true) } ?: return
        next.remove(existingKey)
        writePersonColors(next)
    }

    private fun writePersonColors(map: Map<String, EdgeLightColorChoice>) {
        val json = JSONObject()
        map.forEach { (k, v) -> json.put(k, v.name) }
        prefs.edit().putString(KEY_PERSON_COLORS, json.toString()).apply()
        _state.value = read()
    }

    private fun readPersonColors(raw: String?): Map<String, EdgeLightColorChoice> {
        if (raw.isNullOrBlank()) return emptyMap()
        return runCatching {
            val json = JSONObject(raw)
            val out = LinkedHashMap<String, EdgeLightColorChoice>()
            val keys = json.keys()
            while (keys.hasNext()) {
                val name = keys.next().trim()
                val enumName = json.optString(name)
                val choice = EdgeLightColorChoice.entries.firstOrNull { it.name == enumName }
                if (name.isNotEmpty() && choice != null) {
                    out[name] = choice
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    private fun readColorChoice(key: String, default: EdgeLightColorChoice): EdgeLightColorChoice {
        val raw = prefs.getString(key, null) ?: return default
        return EdgeLightColorChoice.entries.firstOrNull { it.name == raw } ?: default
    }

    private fun readOptionalColorChoice(key: String): EdgeLightColorChoice? {
        val raw = prefs.getString(key, null)
        if (raw.isNullOrBlank()) return null
        return EdgeLightColorChoice.entries.firstOrNull { it.name == raw }
    }

    private fun updateColor(key: String, choice: EdgeLightColorChoice) {
        prefs.edit().putString(key, choice.name).apply()
        _state.value = read()
    }

    private fun updateOptionalColor(key: String, choice: EdgeLightColorChoice?) {
        val editor = prefs.edit()
        if (choice == null) editor.remove(key) else editor.putString(key, choice.name)
        editor.apply()
        _state.value = read()
    }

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
        const val KEY_CALLS = "for_calls"
        const val KEY_MESSAGES = "for_messages"
        const val KEY_WAKE = "wake_for_alerts"
        const val KEY_PERSON_COLORS = "person_colors"
        const val KEY_COLOR_UPLOADS = "color_uploads"
        const val KEY_COLOR_DOWNLOADS = "color_downloads"
        const val KEY_COLOR_EXPORTS = "color_exports"
        const val KEY_COLOR_HEAT = "color_heat"
        const val KEY_COLOR_CALLS = "color_calls"
        const val KEY_COLOR_MESSAGES = "color_messages"
    }
}
