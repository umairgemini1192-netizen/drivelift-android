package com.drivelift.app.feature.cleaner

import com.drivelift.app.feature.cleaner.cache.AutoCacheClearRunner
import com.drivelift.app.feature.cleaner.cache.AutoClearResult
import com.drivelift.app.feature.cleaner.cache.CacheClearLabels
import com.drivelift.app.feature.cleaner.cache.CacheMeter
import com.drivelift.app.feature.cleaner.cache.ClearStep
import com.drivelift.app.feature.cleaner.cache.GuidedCleanTarget
import com.drivelift.app.feature.cleaner.cache.SettingsScreen
import com.drivelift.app.feature.cleaner.cache.SettingsScreenRead
import com.drivelift.app.feature.cleaner.cache.autoClearSummary
import com.drivelift.app.feature.cleaner.cache.decideClearStep
import com.drivelift.app.feature.cleaner.cache.evaluateTrimResult
import com.drivelift.app.feature.cleaner.cache.trimSummaryText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Owner, 20 December 2026: "Its not automated, for each app I've to tap a thing disaster". One tap
 * on Clean clears every selected app's cache by itself, measures what went, and can be stopped.
 */
class AutoCacheClearTest {

    /** A pretend Settings app: App info, then the storage page, per package. */
    private class FakeSettings(
        /** Packages whose screens never appear (the runner must give up on them). */
        val unreachable: Set<String> = emptySet(),
        /** Packages whose Clear cache is greyed out. */
        val empty: Set<String> = emptySet(),
        val cache: MutableMap<String, Long> = mutableMapOf(),
    ) : SettingsScreen, CacheMeter {
        var current: String? = null
        var onStorage = false
        val taps = mutableListOf<String>()
        var returned = 0

        override fun openAppInfo(packageName: String): Boolean {
            current = packageName
            onStorage = false
            return true
        }

        override fun read(): SettingsScreenRead {
            val pkg = current ?: return SettingsScreenRead(false, null, false)
            if (pkg in unreachable) return SettingsScreenRead(false, null, false)
            return if (onStorage) SettingsScreenRead(true, pkg !in empty, storageEntry = false)
            else SettingsScreenRead(true, null, storageEntry = true)
        }

        override fun tap(labels: List<String>): Boolean {
            val pkg = current ?: return false
            taps += "$pkg:${labels.first()}"
            when (labels) {
                CacheClearLabels.STORAGE -> onStorage = true
                CacheClearLabels.CLEAR -> cache[pkg] = 0L
            }
            return true
        }

        override fun returnToDriveLift() {
            returned++
        }

        override fun cacheBytes(packageName: String): Long? = cache[packageName]
    }

    private fun target(pkg: String) = GuidedCleanTarget(pkg, pkg.substringAfterLast('.'), 0L)

    private fun runner(fake: FakeSettings) =
        AutoCacheClearRunner(fake, fake, stepTimeoutMs = 300L, pollMs = 1L, settleMs = 1L)

    @Test
    fun oneTapClearsEveryAppByItselfAndMeasuresWhatWent() = runBlocking {
        val fake = FakeSettings(cache = mutableMapOf("a.chrome" to 300L, "b.maps" to 200L))
        val progress = mutableListOf<Int>()
        val result = runner(fake).run(listOf(target("a.chrome"), target("b.maps")), { false }) { progress += it.done }

        assertEquals(
            listOf("a.chrome:Storage & cache", "a.chrome:Clear cache", "b.maps:Storage & cache", "b.maps:Clear cache"),
            fake.taps,
        )
        assertEquals(2, result.cleared)
        assertEquals(500L, result.freedBytes)
        assertTrue(result.skipped.isEmpty())
        assertEquals(listOf(0, 1, 2), progress)
        assertEquals(1, fake.returned)
    }

    @Test
    fun aGreyedOutClearCacheMeansAlreadyEmptyAndIsNotTapped() = runBlocking {
        val fake = FakeSettings(empty = setOf("a.chrome"), cache = mutableMapOf("a.chrome" to 0L))
        val result = runner(fake).run(listOf(target("a.chrome")), { false }) {}
        assertEquals(1, result.alreadyEmpty)
        assertEquals(0, result.cleared)
        assertEquals(listOf("a.chrome:Storage & cache"), fake.taps)
    }

    @Test
    fun anAppWhoseScreenNeverShowsIsSkippedAndLeftForTheGuidedSteps() = runBlocking {
        val fake = FakeSettings(unreachable = setOf("a.chrome"), cache = mutableMapOf("b.maps" to 50L))
        val result = runner(fake).run(listOf(target("a.chrome"), target("b.maps")), { false }) {}
        assertEquals(listOf("a.chrome"), result.skipped.map { it.packageName })
        assertEquals(1, result.cleared)
        assertEquals(50L, result.freedBytes)
    }

    @Test
    fun stopEndsAfterTheCurrentAppAndStillReturnsToDriveLift() = runBlocking {
        var stop = false
        val second = FakeSettings(cache = mutableMapOf("a.chrome" to 10L, "b.maps" to 20L))
        val stopped = runner(second).run(listOf(target("a.chrome"), target("b.maps")), { stop }) { p -> if (p.done == 1) stop = true }
        assertTrue(stopped.stopped)
        assertEquals(1, stopped.cleared)
        assertFalse(second.taps.any { it.startsWith("b.maps") })
        assertEquals(1, second.returned)
    }

    // Codex on PR #211: a stop pressed while the last (or only) app is open is a stop, and that app
    // is not handed to the guided steps.
    @Test
    fun aStopDuringTheLastAppIsAStopAndLeavesNothingForTheGuidedSteps() = runBlocking {
        var stop = false
        val fake = object : SettingsScreen, CacheMeter {
            override fun openAppInfo(packageName: String): Boolean {
                stop = true
                return true
            }
            override fun read(): SettingsScreenRead = SettingsScreenRead(false, null, false)
            override fun tap(labels: List<String>): Boolean = false
            override fun returnToDriveLift() = Unit
            override fun cacheBytes(packageName: String): Long? = null
        }
        val result = AutoCacheClearRunner(fake, fake, stepTimeoutMs = 300L, pollMs = 1L, settleMs = 1L)
            .run(listOf(target("a.chrome")), { stop }) {}
        assertTrue(result.stopped)
        assertTrue(result.skipped.isEmpty())
    }

    @Test
    fun theNextTapFollowsWhatIsOnScreen() {
        assertEquals(ClearStep.WAIT, decideClearStep(SettingsScreenRead(false, true, true), false))
        // The app before's storage page, still showing: never acted on for this app.
        assertEquals(ClearStep.WAIT, decideClearStep(SettingsScreenRead(true, true, true), false))
        assertEquals(ClearStep.WAIT, decideClearStep(SettingsScreenRead(true, false, false), false))
        assertEquals(ClearStep.TAP_STORAGE, decideClearStep(SettingsScreenRead(true, null, true), false))
        assertEquals(ClearStep.TAP_CLEAR, decideClearStep(SettingsScreenRead(true, true, true), true))
        assertEquals(ClearStep.ALREADY_EMPTY, decideClearStep(SettingsScreenRead(true, false, false), true))
        assertEquals(ClearStep.WAIT, decideClearStep(SettingsScreenRead(true, null, true), true))
    }

    @Test
    fun theStoragePageOfTheAppBeforeIsNotTakenForTheNextApp() = runBlocking {
        // b.maps's App info is slow to appear: the first reads still show a.chrome's storage page.
        val fake = object : SettingsScreen, CacheMeter {
            var current = ""
            var stale = 0
            var onStorage = false
            val cache = mutableMapOf("a.chrome" to 10L, "b.maps" to 20L)
            val taps = mutableListOf<String>()
            override fun openAppInfo(packageName: String): Boolean {
                if (current.isNotEmpty()) stale = 5
                current = packageName
                onStorage = false
                return true
            }
            override fun read(): SettingsScreenRead = when {
                stale > 0 -> { stale--; SettingsScreenRead(true, false, false) }
                onStorage -> SettingsScreenRead(true, true, false)
                else -> SettingsScreenRead(true, null, true)
            }
            override fun tap(labels: List<String>): Boolean {
                taps += "$current:${labels.first()}"
                if (labels == CacheClearLabels.STORAGE) onStorage = true else cache[current] = 0L
                return true
            }
            override fun returnToDriveLift() = Unit
            override fun cacheBytes(packageName: String): Long? = cache[packageName]
        }
        val result = AutoCacheClearRunner(fake, fake, stepTimeoutMs = 500L, pollMs = 1L, settleMs = 1L)
            .run(listOf(target("a.chrome"), target("b.maps")), { false }) {}
        assertEquals(2, result.cleared)
        assertEquals(0, result.alreadyEmpty)
        assertEquals(30L, result.freedBytes)
        assertTrue(fake.taps.contains("b.maps:Clear cache"))
    }

    @Test
    fun theEndLineGivesTheMeasuredSizeAndWhatIsLeft() {
        val done = AutoClearResult(cleared = 47, alreadyEmpty = 2, skipped = listOf(target("x.y")), freedBytes = 1_288_490_189L, stopped = false)
        assertEquals("Cleared 47 app caches by itself, 1.2 GB freed. 2 already empty. 1 left for you to tap.", autoClearSummary(done))
        val stopped = AutoClearResult(cleared = 1, alreadyEmpty = 0, skipped = emptyList(), freedBytes = 0L, stopped = true)
        assertEquals("Stopped. Cleared 1 app cache by itself.", autoClearSummary(stopped))
    }

    // Codex on PR #211: skipping the last guided app still shows what was already freed.
    @Test
    fun skippingTheLastGuidedAppStillShowsWhatWasFreed() {
        val last = com.drivelift.app.feature.cleaner.cache.GuidedPillState(
            mode = com.drivelift.app.feature.cleaner.cache.GuidedPillMode.GUIDED_CLEAN,
            isActive = true,
            currentIndex = 2,
            totalCount = 3,
            currentAppLabel = "Maps",
            currentPackageName = "com.google.android.apps.maps",
            instruction = "Tap Clear cache",
            completedCount = 1,
            skippedCount = 1,
            reclaimedBytes = 4_000L,
        )
        assertEquals(GuidedCleanEnd(54_000L, 6), guidedCleanEnd(last, confirmedLast = false, carriedReclaimed = 50_000L, carriedCount = 5))
        assertEquals(GuidedCleanEnd(54_000L, 7), guidedCleanEnd(last, confirmedLast = true, carriedReclaimed = 50_000L, carriedCount = 5))
        assertEquals(GuidedCleanEnd(50_000L, 5), guidedCleanEnd(null, confirmedLast = false, carriedReclaimed = 50_000L, carriedCount = 5))
        assertEquals(null, guidedCleanEnd(last.copy(completedCount = 0, reclaimedBytes = 0L), confirmedLast = false, carriedReclaimed = 0L, carriedCount = 0))
    }

    @Test
    fun autoCacheClearCountsOnlyAppsWhoseCacheBytesDroppedAndLogsBeforeAfter() = runBlocking {
        val logs = mutableListOf<String>()
        val fake = object : SettingsScreen, CacheMeter {
            var current = ""
            var onStorage = false
            val cache = mutableMapOf<String, Long?>(
                "a.dropped" to 300L,
                "b.unchanged" to 200L,
                "c.empty" to 0L,
                "d.unknown" to 100L,
            )
            override fun openAppInfo(packageName: String): Boolean {
                current = packageName
                onStorage = false
                return true
            }
            override fun read(): SettingsScreenRead =
                if (onStorage) SettingsScreenRead(true, true, storageEntry = false)
                else SettingsScreenRead(true, null, storageEntry = true)
            override fun tap(labels: List<String>): Boolean {
                if (labels == CacheClearLabels.STORAGE) {
                    onStorage = true
                } else {
                    when (current) {
                        "a.dropped" -> cache[current] = 0L
                        "d.unknown" -> cache[current] = null
                    }
                }
                return true
            }
            override fun returnToDriveLift() = Unit
            override fun cacheBytes(packageName: String): Long? = cache[packageName]
        }
        val targets = listOf(target("a.dropped"), target("b.unchanged"), target("c.empty"), target("d.unknown"))
        val result = AutoCacheClearRunner(fake, fake, stepTimeoutMs = 300L, pollMs = 1L, settleMs = 1L, log = { logs += it })
            .run(targets, { false }) {}
        assertEquals(1, result.cleared)
        assertEquals(setOf("a.dropped"), result.clearedPackages)
        assertEquals(1, result.alreadyEmpty)
        assertEquals(listOf("b.unchanged", "d.unknown"), result.skipped.map { it.packageName })
        assertEquals(300L, result.freedBytes)
        assertTrue(logs.any { it.contains("a.dropped") && it.contains("before=300") && it.contains("after=0") })
        assertTrue(logs.any { it.contains("b.unchanged") && it.contains("before=200") && it.contains("after=200") })
        assertTrue(logs.any { it.contains("d.unknown") && it.contains("after=unknown") })
    }

    @Test
    fun trimEvaluationCountsRealDropsLogsSizesAndFallsBackUnderTenPercent() {
        val logs = mutableListOf<String>()
        val targets = listOf(
            GuidedCleanTarget("a.one", "One", 300L),
            GuidedCleanTarget("b.two", "Two", 200L),
        )
        val under = evaluateTrimResult(
            targets = targets,
            before = mapOf("a.one" to 300L, "b.two" to 200L),
            after = mapOf("a.one" to 280L, "b.two" to 200L),
            log = { logs += it },
        )
        assertEquals(1, under.clearedCount)
        assertEquals(setOf("a.one"), under.clearedPackages)
        assertEquals(20L, under.freedBytes)
        // A package partially trimmed and then cleared by accessibility counts once in the union.
        assertEquals(1, (under.clearedPackages + setOf("a.one")).size)
        assertEquals(500L, under.totalBeforeBytes)
        assertTrue(under.needsAccessibilityFallback)
        assertEquals(listOf("a.one", "b.two"), under.remainingTargets.map { it.packageName })
        assertEquals("Auto Mode freed 20 B of 500 B (1 cleared).", trimSummaryText(under))
        assertTrue(logs.any { it.contains("trim a.one: before=300 after=280 freed=20") })
        assertTrue(logs.any { it.contains("trim summary:") && it.contains("fallback=true") })

        val atTen = evaluateTrimResult(
            targets = targets,
            before = mapOf("a.one" to 300L, "b.two" to 200L),
            after = mapOf("a.one" to 250L, "b.two" to 200L),
        )
        assertEquals(1, atTen.clearedCount)
        assertEquals(50L, atTen.freedBytes)
        assertFalse(atTen.needsAccessibilityFallback)
        assertTrue(atTen.remainingTargets.isEmpty())
        assertEquals("Auto Mode cleared 1 app cache, 50 B freed.", trimSummaryText(atTen))
    }
}
