package com.drivelift.app.feature.sidepanel

import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.data.PinnedAppInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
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
    fun pruneMissingDropsUninstalledAndUnwrapsSingleAppFolder() {
        val store = SidePanelStore(ApplicationProvider.getApplicationContext())
        store.setEntries(
            listOf(
                SidePanelEntry.App("com.alpha"),
                SidePanelEntry.App("com.gone"),
                SidePanelEntry.Folder("f1", "Media", listOf("com.cam", "com.deleted")),
            ),
        )
        store.pruneMissing(setOf("com.alpha", "com.cam"))
        assertEquals(
            listOf(SidePanelEntry.App("com.alpha"), SidePanelEntry.App("com.cam")),
            store.entries(),
        )
    }
}
