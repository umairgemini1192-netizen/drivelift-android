package com.drivelift.app.feature.cockpit.notifications

import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract
import com.drivelift.app.feature.savelink.SaveProgress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the launcher is told when a file has been saved. The island takes a download off the moment it ends. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SavedFileSignalTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val told = CopyOnWriteArrayList<TransferSignal>()

    @Volatile
    private var now = 1_800_000_000_000L

    @Before
    fun listen() {
        SaveProgress.state.value = SaveProgress.State()
        SaveProgress.lastSaved = null
        val graph = Graph.get(ApplicationProvider.getApplicationContext())
        DriveLiftTelemetryAdapter(
            desktopDropController = graph.desktopDrop.controller,
            transferDao = graph.db.transfers(),
            coordinator = CockpitStateCoordinator(scope = scope),
            clock = { now },
            scope = scope,
            onTransferProgress = { told += it },
        )
    }

    @After
    fun stop() {
        scope.cancel()
        SaveProgress.state.value = SaveProgress.State()
        SaveProgress.lastSaved = null
    }

    private fun waitFor(what: String, state: String) {
        val until = System.currentTimeMillis() + 20_000L
        while (told.lastOrNull()?.state != state) {
            assertTrue("$what, but the last word was ${told.lastOrNull()}", System.currentTimeMillis() < until)
            Thread.sleep(10L)
        }
    }

    private fun saving(id: Long) = SaveProgress.State(id, "clip.mp4", 20_000_000L, 48_000_000L, 2_000_000L, 14L, "Movies/DriveLift")

    @Test
    fun aSavedFileIsShownAsDoneForAMomentWithItsSizeAndTime() {
        SaveProgress.state.value = saving(7L)
        waitFor("it runs", CockpitLauncherContract.STATE_ACTIVE)
        assertEquals(28_000_000L, told.last().bytesLeft)
        assertEquals(14L, told.last().secondsLeft)
        now += 24_000L
        SaveProgress.lastSaved = SaveProgress.Saved(7L, 48_000_000L)
        SaveProgress.state.value = SaveProgress.State()
        waitFor("it is saved", CockpitLauncherContract.STATE_DONE)
        assertEquals(48_000_000L, told.last().bytesTotal)
        assertEquals(24L, told.last().secondsTaken)
        waitFor("and leaves", CockpitLauncherContract.STATE_IDLE)
    }

    @Test
    fun aCancelledFileIsNeverCalledDone() {
        SaveProgress.lastSaved = SaveProgress.Saved(6L, 1L)
        SaveProgress.state.value = saving(7L)
        waitFor("it runs", CockpitLauncherContract.STATE_ACTIVE)
        SaveProgress.state.value = SaveProgress.State()
        waitFor("it is gone", CockpitLauncherContract.STATE_IDLE)
        assertTrue(told.none { it.state == CockpitLauncherContract.STATE_DONE })
    }
}
