package com.drivelift.app.feature.jarvis.records

import com.drivelift.app.feature.jarvis.harness.FakeJarvisClock
import com.drivelift.app.feature.jarvis.harness.NetworkCallTripwireRule
import com.drivelift.app.feature.savelink.SecretBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class ActionRecordStoreTest {

    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    private lateinit var dir: File
    private lateinit var box: MemoryAesGcmBox
    private lateinit var clock: FakeJarvisClock

    @Before
    fun setUp() {
        dir = temp.newFolder("jarvis")
        box = MemoryAesGcmBox()
        clock = FakeJarvisClock()
    }

    private fun newStore(
        storeBox: SecretBox = box,
        storeClock: FakeJarvisClock = clock,
    ): ActionRecordStore = ActionRecordStore(dir = dir, box = storeBox, clock = storeClock)

    @Test
    fun everyValidStateChangeSucceedsAndRecordsTimestamps() {
        val store = newStore()

        // proposed -> waiting -> done -> undone
        val r1 = store.propose(
            actionId = "act-1",
            actionTypeId = "cache.clear_temp",
            summary = "Clear temporary preview cache",
            undoable = true,
            undoDetails = "Cache will repopulate on next preview.",
        )
        assertTrue(r1 is ActionRecordResult.Success)
        assertEquals(ActionRecordState.PROPOSED, (r1 as ActionRecordResult.Success).record.state)
        assertEquals("proposed", r1.record.state.wireValue)

        clock.advanceBySeconds(5)
        val r1Waiting = store.transition("act-1", ActionRecordState.WAITING)
        assertTrue(r1Waiting is ActionRecordResult.Success)
        assertEquals(ActionRecordState.WAITING, (r1Waiting as ActionRecordResult.Success).record.state)
        assertEquals("waiting", r1Waiting.record.state.wireValue)

        clock.advanceBySeconds(10)
        val r1Done = store.transition("act-1", ActionRecordState.DONE)
        assertTrue(r1Done is ActionRecordResult.Success)
        assertEquals(ActionRecordState.DONE, (r1Done as ActionRecordResult.Success).record.state)
        assertEquals("done", r1Done.record.state.wireValue)

        clock.advanceBySeconds(15)
        val r1Undone = store.transition("act-1", ActionRecordState.UNDONE)
        assertTrue(r1Undone is ActionRecordResult.Success)
        assertEquals(ActionRecordState.UNDONE, (r1Undone as ActionRecordResult.Success).record.state)
        assertEquals("undone", r1Undone.record.state.wireValue)
        assertEquals(r1.record.createdAtMillis, r1Undone.record.createdAtMillis)
        assertEquals(clock.nowMillis(), r1Undone.record.updatedAtMillis)

        // proposed -> done (automatic path)
        val r2 = store.propose(
            actionId = "act-2",
            actionTypeId = "cache.clear_temp",
            summary = "Clear thumbnail cache",
            undoable = false,
        )
        assertTrue(r2 is ActionRecordResult.Success)
        val r2Done = store.transition("act-2", ActionRecordState.DONE)
        assertTrue(r2Done is ActionRecordResult.Success)
        assertEquals(ActionRecordState.DONE, (r2Done as ActionRecordResult.Success).record.state)

        // proposed -> failed
        val r3 = store.propose(
            actionId = "act-3",
            actionTypeId = "phone.move_media",
            summary = "Move photo to Travel",
            undoable = true,
        )
        assertTrue(r3 is ActionRecordResult.Success)
        val r3Failed = store.transition("act-3", ActionRecordState.FAILED, failureReason = "Destination name collision")
        assertTrue(r3Failed is ActionRecordResult.Success)
        assertEquals(ActionRecordState.FAILED, (r3Failed as ActionRecordResult.Success).record.state)
        assertEquals("failed", r3Failed.record.state.wireValue)
        assertEquals("Destination name collision", r3Failed.record.failureReason)

        // waiting -> failed
        val r4 = store.propose(
            actionId = "act-4",
            actionTypeId = "phone.move_media",
            summary = "Move video to Clips",
            undoable = true,
        )
        assertTrue(r4 is ActionRecordResult.Success)
        assertTrue(store.transition("act-4", ActionRecordState.WAITING) is ActionRecordResult.Success)
        val r4Failed = store.transition("act-4", ActionRecordState.FAILED, failureReason = "User declined consent")
        assertTrue(r4Failed is ActionRecordResult.Success)
        assertEquals(ActionRecordState.FAILED, (r4Failed as ActionRecordResult.Success).record.state)
        assertEquals("User declined consent", r4Failed.record.failureReason)
    }

    @Test
    fun invalidTransitionsAndNonUndoableUndoAreRefused() {
        val store = newStore()

        store.propose(
            actionId = "non-undoable",
            actionTypeId = "transfer.remove_verified_originals",
            summary = "Remove verified phone original",
            undoable = false,
            undoDetails = "",
        )
        val stored = store.get("non-undoable")
        assertNotNull(stored)
        assertFalse(stored!!.undoable)
        assertEquals(ActionRecordStore.DEFAULT_NOT_UNDOABLE_DETAILS, stored.undoDetails)

        assertTrue(store.transition("non-undoable", ActionRecordState.DONE) is ActionRecordResult.Success)

        // Cannot undo a non-undoable record.
        val undoRefused = store.transition("non-undoable", ActionRecordState.UNDONE)
        assertTrue(undoRefused is ActionRecordResult.NotUndoable)
        assertEquals(ActionRecordState.DONE, store.get("non-undoable")?.state)

        // Terminal states cannot transition further, and backwards transitions are refused.
        val backwards = store.transition("non-undoable", ActionRecordState.PROPOSED)
        assertTrue(backwards is ActionRecordResult.InvalidTransition)

        store.propose(
            actionId = "failed-act",
            actionTypeId = "phone.move_media",
            summary = "Move file",
            undoable = true,
        )
        store.transition("failed-act", ActionRecordState.FAILED, failureReason = "Disk full")
        assertTrue(store.transition("failed-act", ActionRecordState.DONE) is ActionRecordResult.InvalidTransition)
        assertTrue(store.transition("failed-act", ActionRecordState.UNDONE) is ActionRecordResult.InvalidTransition)
        assertTrue(store.transition("missing-id", ActionRecordState.DONE) is ActionRecordResult.NotFound)
    }

    @Test
    fun duplicateAndReplayedActionIdIsRefused() {
        val store = newStore()

        val first = store.propose(
            actionId = "unique-100",
            actionTypeId = "cache.clear_temp",
            summary = "Clear temp",
            undoable = false,
        )
        assertTrue(first is ActionRecordResult.Success)

        // Duplicate while PROPOSED.
        val dupProposed = store.propose(
            actionId = "unique-100",
            actionTypeId = "cache.clear_temp",
            summary = "Clear temp again",
            undoable = false,
        )
        assertEquals(ActionRecordResult.DuplicateActionId("unique-100"), dupProposed)

        // Transition to DONE, then replay DONE transition and replay propose.
        assertTrue(store.transition("unique-100", ActionRecordState.DONE) is ActionRecordResult.Success)
        val replayedTransition = store.transition("unique-100", ActionRecordState.DONE)
        assertTrue(replayedTransition is ActionRecordResult.InvalidTransition)

        val dupAfterDone = store.propose(
            actionId = "unique-100",
            actionTypeId = "cache.clear_temp",
            summary = "Replayed action",
            undoable = false,
        )
        assertEquals(ActionRecordResult.DuplicateActionId("unique-100"), dupAfterDone)

        assertEquals(1, store.list().size)
    }

    @Test
    fun recordsSurviveAppRestartAndDuplicateIdRemainsRefused() {
        val writer = newStore()
        writer.propose("id-proposed", "cache.clear_temp", "Proposed item", undoable = true)

        writer.propose("id-waiting", "phone.move_media", "Waiting item", undoable = true)
        writer.transition("id-waiting", ActionRecordState.WAITING)

        writer.propose("id-done", "cache.clear_temp", "Done item", undoable = true)
        writer.transition("id-done", ActionRecordState.DONE)

        writer.propose("id-failed", "phone.rename_media", "Failed item", undoable = true)
        writer.transition("id-failed", ActionRecordState.FAILED, failureReason = "Name already exists")

        writer.propose("id-undone", "phone.move_media", "Undone item", undoable = true)
        writer.transition("id-undone", ActionRecordState.DONE)
        writer.transition("id-undone", ActionRecordState.UNDONE)

        // Simulate app restart with a brand new ActionRecordStore instance on the same directory and key.
        val restarted = newStore()
        val all = restarted.list()
        assertEquals(5, all.size)
        assertEquals(ActionRecordState.PROPOSED, restarted.get("id-proposed")?.state)
        assertEquals(ActionRecordState.WAITING, restarted.get("id-waiting")?.state)
        assertEquals(ActionRecordState.DONE, restarted.get("id-done")?.state)
        assertEquals(ActionRecordState.FAILED, restarted.get("id-failed")?.state)
        assertEquals("Name already exists", restarted.get("id-failed")?.failureReason)
        assertEquals(ActionRecordState.UNDONE, restarted.get("id-undone")?.state)

        // Duplicate actionId from before restart is still refused.
        val dupAfterRestart = restarted.propose(
            actionId = "id-done",
            actionTypeId = "cache.clear_temp",
            summary = "Replay after restart",
            undoable = true,
        )
        assertEquals(ActionRecordResult.DuplicateActionId("id-done"), dupAfterRestart)
    }

    @Test
    fun recordsOlderThan30DaysAreCleanedUp() {
        val store = newStore()
        store.propose("old-record", "cache.clear_temp", "Old cache cleanup", undoable = false)
        store.transition("old-record", ActionRecordState.DONE)

        // Advance 20 days and create a newer record.
        clock.advanceByDays(20)
        store.propose("recent-record", "phone.move_media", "Recent move", undoable = true)
        store.transition("recent-record", ActionRecordState.DONE)

        // Advance to exactly 30 days from old-record (still <= 30 days: kept).
        clock.advanceByDays(10)
        assertEquals(0, store.pruneExpired())
        assertNotNull(store.get("old-record"))
        assertNotNull(store.get("recent-record"))

        // Advance 1 ms past 30 days from old-record: old-record is cleaned up, recent-record stays.
        clock.advanceBy(1)
        assertEquals(1, store.pruneExpired())
        assertNull(store.get("old-record"))
        assertNotNull(store.get("recent-record"))

        // Verify cleanup persisted across restart.
        val restarted = newStore()
        assertEquals(1, restarted.list().size)
        assertEquals("recent-record", restarted.list().single().actionId)

        val recentUpdatedAt = restarted.get("recent-record")!!.updatedAtMillis

        // Advance past 30 days from recent-record and restart: automatic cleanup on load removes it.
        clock.advanceByDays(21)
        assertTrue(clock.nowMillis() - recentUpdatedAt > TimeUnit.DAYS.toMillis(30))
        val afterAllExpired = newStore()
        assertTrue(afterAllExpired.list().isEmpty())
    }

    @Test
    fun storageIsEncryptedOnDiskAndWrongKeyDoesNotOverwriteFile() {
        val store = newStore()
        val secretSummary = "Sensitive action summary for Vault"
        val secretReason = "Secret failure detail"
        store.propose("enc-1", "vault.import", secretSummary, undoable = false)
        store.transition("enc-1", ActionRecordState.FAILED, failureReason = secretReason)

        val file = File(dir, ActionRecordStore.RECORDS_FILE)
        assertTrue("Encrypted store file should exist", file.exists())
        val rawText = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse("Plaintext actionId must not appear on disk", rawText.contains("enc-1"))
        assertFalse("Plaintext summary must not appear on disk", rawText.contains(secretSummary))
        assertFalse("Plaintext failureReason must not appear on disk", rawText.contains(secretReason))

        // Opening with a different key must fail loudly and leave the encrypted file intact.
        val wrongBox = MemoryAesGcmBox()
        val wrongStore = newStore(storeBox = wrongBox)
        try {
            wrongStore.list()
            fail("Expected ActionRecordStorageException when opening with wrong key")
        } catch (_: ActionRecordStorageException) {
            // Expected.
        }

        // Original key still opens the untouched file.
        val recovered = newStore(storeBox = box).get("enc-1")
        assertNotNull(recovered)
        assertEquals(secretSummary, recovered!!.summary)
        assertEquals(secretReason, recovered.failureReason)
    }

    private class MemoryAesGcmBox : SecretBox {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray? = runCatching {
            if (sealed.size <= 12) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
            cipher.doFinal(sealed.copyOfRange(12, sealed.size))
        }.getOrNull()
    }
}
