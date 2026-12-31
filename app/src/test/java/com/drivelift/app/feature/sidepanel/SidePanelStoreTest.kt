package com.drivelift.app.feature.sidepanel

import android.content.pm.PackageInfo
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SidePanelStoreTest {
    private val sample = listOf(
        PinnedAppInfo("com.alpha", "Alpha"),
        PinnedAppInfo("com.calc", "Calculator"),
        PinnedAppInfo("com.cam", "Camera"),
        PinnedAppInfo("com.chat", "Chat App"),
        PinnedAppInfo("com.music", "Music"),
        PinnedAppInfo("com.notes", "Notes"),
        PinnedAppInfo("com.scan", "Doc Camera"),
        PinnedAppInfo("com.beta", "Beta"),
        PinnedAppInfo("com.gamma", "Gamma"),
    )

    @Test
    fun seedsOnceUpToEightAndPersistsAddRemove() {
        val store = SidePanelStore(ApplicationProvider.getApplicationContext())
        assertFalse(store.isSeeded)
        store.seedIfFirstRun(sample)
        assertTrue(store.isSeeded)
        assertEquals(8, store.entries().size)

        store.addApp("com.gamma")
        assertEquals(9, store.appPackages().size)
        store.addApp("com.gamma") // duplicate ignored
        assertEquals(9, store.appPackages().size)

        store.removeApp("com.alpha")
        val reloaded = SidePanelStore(ApplicationProvider.getApplicationContext())
        assertFalse("com.alpha" in reloaded.appPackages())
        assertTrue("com.gamma" in reloaded.appPackages())
    }

    @Test
    fun folderSchemaRoundTripsAndUnwrapsLastApp() {
        val store = SidePanelStore(ApplicationProvider.getApplicationContext())
        store.setEntries(
            listOf(
                SidePanelEntry.App("com.alpha"),
                SidePanelEntry.Folder("f1", "Media", listOf("com.cam", "com.music")),
            ),
        )
        val loaded = SidePanelStore(ApplicationProvider.getApplicationContext()).entries()
        assertEquals(2, loaded.size)
        assertTrue(loaded[1] is SidePanelEntry.Folder)

        store.removeApp("com.cam")
        val after = SidePanelStore(ApplicationProvider.getApplicationContext()).entries()
        assertEquals(
            listOf(SidePanelEntry.App("com.alpha"), SidePanelEntry.App("com.music")),
            after,
        )
    }

    @Test
    fun searchRanksExactThenPrefixThenWordStartThenSubstring() {
        val apps = listOf(
            PinnedAppInfo("com.sub", "Mycamera"),
            PinnedAppInfo("com.word", "Doc Cam"),
            PinnedAppInfo("com.prefix", "Camera Pro"),
            PinnedAppInfo("com.exact", "Cam"),
        )
        assertEquals(
            listOf("Cam", "Camera Pro", "Doc Cam", "Mycamera"),
            SidePanelStore.searchApps("cam", apps).map { it.label },
        )
    }

    @Test
    fun pruneUninstalledKeepsInstalledAndDisabledAndRemovesOnlyMissing() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val shadowPm = shadowOf(context.packageManager)
        for (pkg in listOf("com.alpha", "com.cam", "com.updating")) {
            shadowPm.installPackage(PackageInfo().apply { packageName = pkg })
        }
        val store = SidePanelStore(context)
        store.setEntries(
            listOf(
                SidePanelEntry.App("com.alpha"),
                SidePanelEntry.App("com.updating"),
                SidePanelEntry.App("com.gone"),
                SidePanelEntry.Folder("f1", "Media", listOf("com.cam", "com.deleted")),
            ),
        )
        store.pruneUninstalled(context.packageManager)
        assertEquals(
            listOf(
                SidePanelEntry.App("com.alpha"),
                SidePanelEntry.App("com.updating"),
                SidePanelEntry.App("com.cam"),
            ),
            store.entries(),
        )
    }

    @Test
    fun concurrentAddsFromTwoThreadsAreAllKept() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storeA = SidePanelStore(context)
        val storeB = SidePanelStore(context)
        storeA.setEntries(emptyList())

        val latch = java.util.concurrent.CountDownLatch(1)
        val t1 = Thread {
            latch.await()
            for (i in 0 until 20) storeA.addApp("com.threadA.app$i")
        }
        val t2 = Thread {
            latch.await()
            for (i in 0 until 20) storeB.addApp("com.threadB.app$i")
        }
        t1.start()
        t2.start()
        latch.countDown()
        t1.join(5_000)
        t2.join(5_000)

        val saved = SidePanelStore(context).appPackages().toSet()
        assertEquals("Expected all 40 concurrently added apps to be kept, got ${saved.size}", 40, saved.size)
        for (i in 0 until 20) {
            assertTrue("Missing com.threadA.app$i", "com.threadA.app$i" in saved)
            assertTrue("Missing com.threadB.app$i", "com.threadB.app$i" in saved)
        }
    }
}
