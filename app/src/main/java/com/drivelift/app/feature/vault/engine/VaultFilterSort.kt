package com.drivelift.app.feature.vault.engine

import java.time.Instant
import java.time.ZoneId

/** Media type quick filter in the Vault (mock 08a). */
enum class VaultMediaFilter { ALL, PHOTOS, VIDEOS }

/** Date filter dropdown in the Vault (mock 08a). */
enum class VaultDateFilter(val label: String) {
    ALL("Date"),
    TODAY("Today"),
    LAST_7_DAYS("Last 7 days"),
    LAST_30_DAYS("Last 30 days"),
}

/** Shared sort orders shown in the Vault sort control (mock 08b). */
enum class VaultSortOrder(val id: String, val label: String) {
    NEWEST("newest", "Newest"),
    OLDEST("oldest", "Oldest"),
    LARGEST("largest", "Largest"),
    NAME("name", "Name"),
}

/** Active filter and sort state for the Vault grid. */
data class VaultFilterState(
    val media: VaultMediaFilter = VaultMediaFilter.ALL,
    val sourceApp: String? = null,
    val date: VaultDateFilter = VaultDateFilter.ALL,
    val sort: VaultSortOrder = VaultSortOrder.NEWEST,
) {
    val activeFilterCount: Int
        get() = (if (media != VaultMediaFilter.ALL) 1 else 0) +
            (if (sourceApp != null) 1 else 0) +
            (if (date != VaultDateFilter.ALL) 1 else 0)

    val hasActiveFilter: Boolean
        get() = activeFilterCount > 0
}

/** Pure filter and sort logic over [VaultEntry] items (no Android UI dependencies). */
object VaultFilterModel {
    private const val DAY_MS = 24L * 60L * 60_000L

    /** Distinct source labels, alphabetical, keeping "Unknown" at the end when named sources exist. */
    fun availableSources(entries: List<VaultEntry>): List<String> {
        val sources = entries.map { it.displaySourceApp }.toSet()
        val named = sources.filter { it != VaultEntry.UNKNOWN_SOURCE }.sortedBy { it.lowercase() }
        return if (VaultEntry.UNKNOWN_SOURCE in sources) named + VaultEntry.UNKNOWN_SOURCE else named
    }

    fun apply(
        entries: List<VaultEntry>,
        filter: VaultFilterState,
        nowMs: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<VaultEntry> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val filtered = entries.filter { entry ->
            val mediaMatch = when (filter.media) {
                VaultMediaFilter.ALL -> true
                VaultMediaFilter.PHOTOS -> entry.kind == VaultKind.IMAGE
                VaultMediaFilter.VIDEOS -> entry.kind == VaultKind.VIDEO
            }
            val sourceMatch = filter.sourceApp == null || entry.displaySourceApp == filter.sourceApp
            val dateMatch = when (filter.date) {
                VaultDateFilter.ALL -> true
                VaultDateFilter.TODAY -> Instant.ofEpochMilli(entry.addedAtMs).atZone(zone).toLocalDate() == today
                VaultDateFilter.LAST_7_DAYS -> entry.addedAtMs >= nowMs - 7L * DAY_MS
                VaultDateFilter.LAST_30_DAYS -> entry.addedAtMs >= nowMs - 30L * DAY_MS
            }
            mediaMatch && sourceMatch && dateMatch
        }
        return when (filter.sort) {
            VaultSortOrder.NEWEST -> filtered.sortedWith(compareByDescending<VaultEntry> { it.addedAtMs }.thenBy { it.name.lowercase() })
            VaultSortOrder.OLDEST -> filtered.sortedWith(compareBy<VaultEntry> { it.addedAtMs }.thenBy { it.name.lowercase() })
            VaultSortOrder.LARGEST -> filtered.sortedWith(compareByDescending<VaultEntry> { it.size }.thenByDescending { it.addedAtMs })
            VaultSortOrder.NAME -> filtered.sortedWith(compareBy<VaultEntry> { it.name.lowercase() }.thenByDescending { it.addedAtMs })
        }
    }
}
