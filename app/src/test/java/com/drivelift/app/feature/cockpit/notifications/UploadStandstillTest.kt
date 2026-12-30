package com.drivelift.app.feature.cockpit.notifications

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.Graph
import com.drivelift.app.data.AppDatabase
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.feature.cockpit.activities.CockpitStateCoordinator
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract
import com.drivelift.app.feature.savelink.SaveProgress
import com.drivelift.app.transfer.LiveProgress
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the launcher's ball is told of an upload that stands still. The island shows nothing of it, as before. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UploadStandstillTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val told = CopyOnWriteArrayList<TransferSignal>()
    private val paused = MutableStateFlow(false)
    private val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java).allowMainThreadQueries().build()
    private val dao = db.transfers()

    @Before
    fun listen() {
        LiveProgress.state.value = LiveProgress.State()
        SaveProgress.state.value = SaveProgress.State()
        DriveLiftTelemetryAdapter(
            desktopDropController = Graph.get(ApplicationProvider.getApplicationContext()).desktopDrop.controller,
            transferDao = dao,
            coordinator = CockpitStateCoordinator(scope = scope),
            scope = scope,
            onTransferProgress = { told += it },
            paused = paused,
            isWifiOnly = { true },
        )
    }

    @After
    fun stop() {
        scope.cancel()
        LiveProgress.state.value = LiveProgress.State()
        db.close()
    }

    private fun waitFor(what: String, isIt: (TransferSignal) -> Boolean): TransferSignal {
        val until = System.currentTimeMillis() + 20_000L
        while (told.lastOrNull()?.let(isIt) != true) {
            assertTrue("$what, but the last word was ${told.lastOrNull()}", System.currentTimeMillis() < until)
            Thread.sleep(10L)
        }
        return told.last()
    }

    /** A file of 1,000 bytes on its way, 620 of them sent. */
    private fun upload(): Long = runBlocking {
        val id = dao.insertAll(listOf(TransferEntity(mediaUri = "content://1", name = "clip.mp4", mime = "video/mp4", size = 1_000L, dateModifiedMs = 0L, dateTakenMs = 0L, bucketName = "", destFolderId = null, destLabel = ""))).single()
        dao.markUploading(id)
        LiveProgress.state.value = LiveProgress.State(LiveProgress.Phase.UPLOADING, id, "clip.mp4", sent = 620L, total = 1_000L, bytesPerSec = 100L)
        val running = waitFor("it runs") { it.percent == 62 }
        assertEquals(380L, running.bytesLeft)
        assertEquals(null, running.stop)
        id
    }

    @Test
    fun aPauseOfTheOwnerAndAWaitForWifiAreToldApart() {
        upload()
        paused.value = true
        LiveProgress.state.value = LiveProgress.State()
        val stands = waitFor("it is paused") { it.stop == CockpitLauncherContract.STOP_PAUSED }
        assertEquals("it stays where it was", 62, stands.percent)
        assertEquals(380L, stands.bytesLeft)
        paused.value = false
        assertTrue(waitFor("it waits") { it.stop == CockpitLauncherContract.STOP_WAITING }.isForWifi)
    }

    @Test
    fun aBatchThatFailedSaysHowManyFiles() {
        val id = upload()
        runBlocking { dao.setStatus(id, TransferStatus.FAILED.name, "refused") }
        LiveProgress.state.value = LiveProgress.State()
        val stopped = waitFor("it is over") { it.stop == CockpitLauncherContract.STOP_FAILED }
        assertEquals(1, stopped.filesFailed)
        assertEquals(62, stopped.percent)
    }

    @Test
    fun aFrozenConnectionReadsAsWaitingUntilTheNextByte() {
        upload()
        val seen = LiveProgress.state.value
        LiveProgress.tellStill(seen)
        val stands = waitFor("it stands still") { it.stop == CockpitLauncherContract.STOP_WAITING }
        assertEquals(0L, stands.bytesPerSecond)
        assertEquals("nobody knows that Wi-Fi would help", false, stands.isForWifi)
        LiveProgress.state.value = seen.copy(sent = 640L)
        assertEquals(100L, waitFor("it goes on") { it.stop == null && it.percent == 64 }.bytesPerSecond)
    }
}
