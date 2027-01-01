package com.drivelift.app.feature.sidepanel

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import org.json.JSONArray
import org.json.JSONObject
import java.util.WeakHashMap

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
        readEntriesLocked()
    }

    fun setEntries(entries: List<SidePanelEntry>) = synchronized(storeLock) {
        writeEntriesLocked(entries)
    }

    private fun readEntriesLocked(): List<SidePanelEntry> {
        cachedEntriesByPrefs[prefs]?.let { return it }
        val raw = prefs.getString(KEY_ENTRIES, null) ?: return emptyList()
        val decoded = decodeEntries(raw)
        cachedEntriesByPrefs[prefs] = decoded
        return decoded
    }

    private fun writeEntriesLocked(entries: List<SidePanelEntry>) {
        cachedEntriesByPrefs[prefs] = entries
        prefs.edit()
            .putString(KEY_ENTRIES, encodeEntries(entries))
            .putBoolean(KEY_SEEDED, true)
            .apply()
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

    /** Inserts [packageName] into the root grid at [index] if not already present anywhere on the panel. */
    fun insertAppAt(packageName: String, index: Int) = synchronized(storeLock) {
        if (packageName.isBlank()) return@synchronized
        val current = readEntriesLocked()
        val exists = current.any {
            when (it) {
                is SidePanelEntry.App -> it.packageName == packageName
                is SidePanelEntry.Folder -> packageName in it.packages
            }
        }
        if (exists) return@synchronized
        val mutable = current.toMutableList()
        mutable.add(index.coerceIn(0, mutable.size), SidePanelEntry.App(packageName))
        writeEntriesLocked(mutable)
    }

    /**
     * Drops an app from the tray directly onto root entry [targetIndex], forming a new folder
     * (App + App) or appending to an existing folder. Returns the folder id if changed.
     */
    fun createOrAddFolderWithPackage(
        packageName: String,
        targetIndex: Int,
        defaultName: String = "Folder",
    ): String? = synchronized(storeLock) {
        if (packageName.isBlank()) return@synchronized null
        val list = readEntriesLocked().toMutableList()
        if (targetIndex !in list.indices) return@synchronized null
        val exists = list.any {
            when (it) {
                is SidePanelEntry.App -> it.packageName == packageName
                is SidePanelEntry.Folder -> packageName in it.packages
            }
        }
        if (exists) return@synchronized null
        val newTarget = when (val target = list[targetIndex]) {
            is SidePanelEntry.App -> SidePanelEntry.Folder(
                id = "f_${System.nanoTime()}",
                name = defaultName,
                packages = listOf(target.packageName, packageName),
            )
            is SidePanelEntry.Folder -> target.copy(packages = target.packages + packageName)
        }
        list[targetIndex] = newTarget
        writeEntriesLocked(list)
        newTarget.id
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

    /** Total number of apps across root and inside every folder. */
    fun appCount(): Int = synchronized(storeLock) {
        readEntriesLocked().sumOf { entry ->
            when (entry) {
                is SidePanelEntry.App -> 1
                is SidePanelEntry.Folder -> entry.packages.size
            }
        }
    }

    /** Total number of folders on the panel. */
    fun folderCount(): Int = synchronized(storeLock) {
        readEntriesLocked().count { it is SidePanelEntry.Folder }
    }

    /** Reorders root entries from [fromIndex] to [toIndex] atomically. */
    fun reorder(fromIndex: Int, toIndex: Int) = synchronized(storeLock) {
        val list = readEntriesLocked().toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@synchronized
        val item = list.removeAt(fromIndex)
        list.add(toIndex, item)
        writeEntriesLocked(list)
    }

    /** Shifts the root entry at [index] by [delta] (-1 left, +1 right). */
    fun moveEntryBy(index: Int, delta: Int) = synchronized(storeLock) {
        val list = readEntriesLocked()
        val target = (index + delta).coerceIn(0, list.lastIndex.coerceAtLeast(0))
        if (index !in list.indices || target == index) return@synchronized
        val mutable = list.toMutableList()
        val item = mutable.removeAt(index)
        mutable.add(target, item)
        writeEntriesLocked(mutable)
    }

    /**
     * Pairs root entry at [sourceIndex] onto [targetIndex] to form a folder (App onto App) or
     * append to an existing folder (App onto Folder). Returns the folder id if changed.
     */
    fun createFolderOrAdd(
        sourceIndex: Int,
        targetIndex: Int,
        defaultName: String = "Folder",
    ): String? = synchronized(storeLock) {
        val list = readEntriesLocked().toMutableList()
        if (sourceIndex !in list.indices || targetIndex !in list.indices || sourceIndex == targetIndex) return@synchronized null
        val source = list[sourceIndex] as? SidePanelEntry.App ?: return@synchronized null
        val target = list[targetIndex]
        val newTarget = when (target) {
            is SidePanelEntry.App -> {
                val id = "f_${System.nanoTime()}"
                SidePanelEntry.Folder(id, defaultName, listOf(target.packageName, source.packageName))
            }
            is SidePanelEntry.Folder -> {
                if (source.packageName in target.packages) return@synchronized target.id
                target.copy(packages = target.packages + source.packageName)
            }
        }
        list[targetIndex] = newTarget
        list.removeAt(sourceIndex)
        writeEntriesLocked(list)
        (newTarget as SidePanelEntry.Folder).id
    }

    /** Adds [packageName] into [folderId], removing it from any prior root/folder location first. */
    fun addAppToFolder(folderId: String, packageName: String) = synchronized(storeLock) {
        if (packageName.isBlank()) return@synchronized
        val without = readEntriesLocked().mapNotNull { entry ->
            when (entry) {
                is SidePanelEntry.App -> entry.takeUnless { it.packageName == packageName }
                is SidePanelEntry.Folder -> {
                    if (entry.id == folderId) entry
                    else {
                        val left = entry.packages.filterNot { it == packageName }
                        when {
                            left.isEmpty() -> null
                            left.size == 1 -> SidePanelEntry.App(left.first())
                            else -> entry.copy(packages = left)
                        }
                    }
                }
            }
        }
        val updated = without.map { entry ->
            if (entry is SidePanelEntry.Folder && entry.id == folderId && packageName !in entry.packages) {
                entry.copy(packages = entry.packages + packageName)
            } else {
                entry
            }
        }
        writeEntriesLocked(updated)
    }

    /**
     * Takes [packageName] out of [folderId] and places it right after the folder.
     * When only one app remains in the folder, the folder disappears and that app stays in its place.
     */
    fun takeOutOfFolder(folderId: String, packageName: String) = synchronized(storeLock) {
        val list = readEntriesLocked().toMutableList()
        val idx = list.indexOfFirst { it is SidePanelEntry.Folder && it.id == folderId }
        if (idx < 0) return@synchronized
        val folder = list[idx] as SidePanelEntry.Folder
        if (packageName !in folder.packages) return@synchronized
        val left = folder.packages.filterNot { it == packageName }
        when {
            left.isEmpty() -> {
                list[idx] = SidePanelEntry.App(packageName)
            }
            left.size == 1 -> {
                list[idx] = SidePanelEntry.App(left.first())
                list.add(idx + 1, SidePanelEntry.App(packageName))
            }
            else -> {
                list[idx] = folder.copy(packages = left)
                list.add(idx + 1, SidePanelEntry.App(packageName))
            }
        }
        writeEntriesLocked(list)
    }

    /** Moves [packageName] inside [folderId] by [delta] (-1 left, +1 right). */
    fun moveAppInFolderBy(folderId: String, packageName: String, delta: Int) = synchronized(storeLock) {
        val updated = readEntriesLocked().map { entry ->
            if (entry is SidePanelEntry.Folder && entry.id == folderId) {
                val pkgs = entry.packages.toMutableList()
                val idx = pkgs.indexOf(packageName)
                val target = (idx + delta).coerceIn(0, pkgs.lastIndex.coerceAtLeast(0))
                if (idx >= 0 && target != idx) {
                    pkgs.removeAt(idx)
                    pkgs.add(target, packageName)
                }
                entry.copy(packages = pkgs)
            } else {
                entry
            }
        }
        writeEntriesLocked(updated)
    }

    /** Renames [folderId] to [newName] (trimmed, ignored if blank). */
    fun renameFolder(folderId: String, newName: String) = synchronized(storeLock) {
        val clean = newName.trim()
        if (clean.isEmpty()) return@synchronized
        val updated = readEntriesLocked().map { entry ->
            if (entry is SidePanelEntry.Folder && entry.id == folderId) entry.copy(name = clean) else entry
        }
        writeEntriesLocked(updated)
    }

    /** Removes [folderId] and all apps inside it from the panel. */
    fun removeFolder(folderId: String) = synchronized(storeLock) {
        val updated = readEntriesLocked().filterNot { it is SidePanelEntry.Folder && it.id == folderId }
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
        private val cachedEntriesByPrefs = WeakHashMap<SharedPreferences, List<SidePanelEntry>>()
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

        private val IGNORED_PACKAGE_PREFIXES = setOf("com", "org", "net", "android")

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
                    q.length >= 3 && app.packageName
                        .lowercase()
                        .split('.')
                        .filterNot { it in IGNORED_PACKAGE_PREFIXES }
                        .any { it.contains(q) } -> 4
                    else -> return@mapNotNull null
                }
                score to app
            }.sortedWith(compareBy({ it.first }, { it.second.label.lowercase() })).map { it.second }
        }
    }
}
