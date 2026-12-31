package com.drivelift.app.feature.sidepanel

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import org.json.JSONArray
import org.json.JSONObject

/** One item in the side panel grid. Folders are wired in PR B; schema lives here so data survives upgrades. */
sealed interface SidePanelEntry {
    data class App(val packageName: String) : SidePanelEntry
    data class Folder(
        val id: String,
        val name: String,
        val packages: List<String>,
    ) : SidePanelEntry
}

/**
 * Local-only store for the side panel's apps, folders, and order.
 * Separate from PinnedAppsRepository because PinnedAppsRepository holds only a flat list.
 */
class SidePanelStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val isSeeded: Boolean
        get() = synchronized(storeLock) { prefs.getBoolean(KEY_SEEDED, false) }

    fun entries(): List<SidePanelEntry> = synchronized(storeLock) {
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return@synchronized emptyList()
        decodeEntries(raw)
    }

    fun setEntries(entries: List<SidePanelEntry>) = synchronized(storeLock) {
        writeEntriesLocked(entries)
    }

    private fun readEntriesLocked(): List<SidePanelEntry> {
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        return decodeEntries(raw)
    }

    private fun writeEntriesLocked(entries: List<SidePanelEntry>) {
        prefs.edit()
            .putString(KEY_ENTRIES, encodeEntries(entries))
            .putBoolean(KEY_SEEDED, true)
            .commit()
    }

    /** Flat list of every package currently placed directly on the panel or inside a folder. */
    fun appPackages(): List<String> = synchronized(storeLock) {
        readEntriesLocked().flatMap { entry ->
            when (entry) {
                is SidePanelEntry.App -> listOf(entry.packageName)
                is SidePanelEntry.Folder -> entry.packages
            }
        }
    }

    /** Adds [packageName] to the root grid if not already present anywhere on the panel. */
    fun addApp(packageName: String) = synchronized(storeLock) {
        if (packageName.isBlank()) return@synchronized
        val current = readEntriesLocked()
        val exists = current.any {
            when (it) {
                is SidePanelEntry.App -> it.packageName == packageName
                is SidePanelEntry.Folder -> packageName in it.packages
            }
        }
        if (exists) return@synchronized
        writeEntriesLocked(current + SidePanelEntry.App(packageName))
    }

    /** Removes [packageName] from the root grid or any folder containing it. */
    fun removeApp(packageName: String) = synchronized(storeLock) {
        val updated = readEntriesLocked().mapNotNull { entry ->
            when (entry) {
                is SidePanelEntry.App -> entry.takeUnless { it.packageName == packageName }
                is SidePanelEntry.Folder -> {
                    val left = entry.packages.filterNot { it == packageName }
                    when {
                        left.isEmpty() -> null
                        left.size == 1 -> SidePanelEntry.App(left.first())
                        else -> entry.copy(packages = left)
                    }
                }
            }
        }
        writeEntriesLocked(updated)
    }

    /**
     * Removes stored packages only when [isInstalled] returns false (never because an app is
     * temporarily absent from the launcher list while updating or disabled).
     */
    fun pruneUninstalled(isInstalled: (String) -> Boolean) {
        val snapshot = synchronized(storeLock) {
            readEntriesLocked().flatMap {
                when (it) {
                    is SidePanelEntry.App -> listOf(it.packageName)
                    is SidePanelEntry.Folder -> it.packages
                }
            }.toSet()
        }
        if (snapshot.isEmpty()) return
        val missing = snapshot.filterNot(isInstalled).toSet()
        if (missing.isEmpty()) return
        synchronized(storeLock) {
            val current = readEntriesLocked()
            val pruned = current.mapNotNull { entry ->
                when (entry) {
                    is SidePanelEntry.App -> entry.takeUnless { it.packageName in missing }
                    is SidePanelEntry.Folder -> {
                        val left = entry.packages.filterNot { it in missing }
                        when {
                            left.isEmpty() -> null
                            left.size == 1 -> SidePanelEntry.App(left.first())
                            else -> entry.copy(packages = left)
                        }
                    }
                }
            }
            if (pruned != current) writeEntriesLocked(pruned)
        }
    }

    /**
     * Deletes an entry only when [PackageManager] reports [PackageManager.NameNotFoundException]
     * (including disabled components). Must be called off the main thread.
     */
    fun pruneUninstalled(packageManager: PackageManager) {
        pruneUninstalled { pkg ->
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    packageManager.getPackageInfo(
                        pkg,
                        PackageManager.PackageInfoFlags.of(PackageManager.MATCH_DISABLED_COMPONENTS.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
                }
                true
            } catch (_: PackageManager.NameNotFoundException) {
                false
            } catch (_: Throwable) {
                true
            }
        }
    }

    /** Seeds up to [limit] launchable installed apps on first run only. */
    fun seedIfFirstRun(installed: List<PinnedAppInfo>, limit: Int = DEFAULT_SEED_COUNT) = synchronized(storeLock) {
        if (prefs.getBoolean(KEY_SEEDED, false)) return@synchronized
        val initial = installed.take(limit).map { SidePanelEntry.App(it.packageName) }
        writeEntriesLocked(initial)
    }

    companion object {
        private val storeLock = Any()
        const val PREFS = "drivelift-side-panel"
        const val KEY_ENTRIES = "entries_json"
        const val KEY_SEEDED = "seeded"
        const val DEFAULT_SEED_COUNT = 8

        internal fun encodeEntries(entries: List<SidePanelEntry>): String {
            val arr = JSONArray()
            for (entry in entries) {
                val obj = JSONObject()
                when (entry) {
                    is SidePanelEntry.App -> {
                        obj.put("type", "app")
                        obj.put("pkg", entry.packageName)
                    }
                    is SidePanelEntry.Folder -> {
                        obj.put("type", "folder")
                        obj.put("id", entry.id)
                        obj.put("name", entry.name)
                        val pkgs = JSONArray()
                        for (p in entry.packages) pkgs.put(p)
                        obj.put("pkgs", pkgs)
                    }
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        internal fun decodeEntries(raw: String): List<SidePanelEntry> = runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    when (obj.optString("type")) {
                        "app" -> {
                            val pkg = obj.optString("pkg")
                            if (pkg.isNotBlank()) add(SidePanelEntry.App(pkg))
                        }
                        "folder" -> {
                            val id = obj.optString("id")
                            val name = obj.optString("name")
                            val pkgsJson = obj.optJSONArray("pkgs") ?: JSONArray()
                            val pkgs = buildList {
                                for (j in 0 until pkgsJson.length()) {
                                    val p = pkgsJson.optString(j)
                                    if (p.isNotBlank()) add(p)
                                }
                            }
                            if (id.isNotBlank() && pkgs.isNotEmpty()) {
                                add(SidePanelEntry.Folder(id, name.ifBlank { "Folder" }, pkgs))
                            }
                        }
                    }
                }
            }
        }.getOrDefault(emptyList())

        /**
         * Ranks installed apps matching [query], best match first:
         * exact label -> prefix -> word-start match -> substring -> alphabetical.
         */
        fun searchApps(query: String, apps: List<PinnedAppInfo>): List<PinnedAppInfo> {
            val q = query.trim().lowercase()
            if (q.isEmpty()) return apps.sortedBy { it.label.lowercase() }
            return apps.mapNotNull { app ->
                val label = app.label.lowercase()
                val score = when {
                    label == q -> 0
                    label.startsWith(q) -> 1
                    label.split(' ', '-', '_').any { it.startsWith(q) } -> 2
                    label.contains(q) -> 3
                    app.packageName.lowercase().contains(q) -> 4
                    else -> return@mapNotNull null
                }
                score to app
            }.sortedWith(compareBy({ it.first }, { it.second.label.lowercase() })).map { it.second }
        }
    }
}
