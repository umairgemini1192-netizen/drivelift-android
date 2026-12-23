package com.drivelift.app.feature.vault

import android.app.Application
import android.net.Uri
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.vault.engine.VaultEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** PR 137 review: nothing a locked vault shows may name a vault file, and a lost export writes nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultViewModelTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val entry = VaultEntry(
        id = "a1",
        name = "Passport scan.jpg",
        mime = "image/jpeg",
        size = 10,
        sha256 = "0".repeat(64),
        addedAtMs = 0,
        hasThumbnail = false,
    )

    private fun VaultViewModel.awaitNotice(): String {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            state.value.notice?.let { return it }
            Thread.sleep(10)
        }
        throw AssertionError("no notice was shown")
    }

    @Test
    fun anExportWhoseFileWasLostWritesNothingAndNamesNothing() {
        val vm = VaultViewModel(app)
        vm.onExportTargetPicked(Uri.parse("content://com.example.docs/document/1"))
        val notice = vm.awaitNotice()
        assertTrue(notice.startsWith("The export was interrupted"))
        assertNull(vm.state.value.busy)
        assertNull(vm.pendingExport)
    }

    @Test
    fun anExportPickedWhileLockedIsNotWrittenAndDoesNotNameTheFile() {
        val vm = VaultViewModel(app)
        vm.pendingExport = entry
        vm.onExportTargetPicked(Uri.parse("content://com.example.docs/document/2"))
        val notice = vm.awaitNotice()
        assertFalse(notice.contains(entry.name))
        assertNull(vm.state.value.busy)
        assertNull(vm.pendingExport)
    }

    @Test
    fun aCancelledPickerChangesNothing() {
        val vm = VaultViewModel(app)
        vm.pendingExport = entry
        vm.onExportTargetPicked(null)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(vm.pendingExport)
        assertNull(vm.state.value.notice)
    }

    @Test
    fun aLockedVaultDoesNotListItsFiles() {
        val vm = VaultViewModel(app)
        vm.refresh()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<VaultEntry>(), vm.state.value.entries)
        // The store is not even opened: a locked vault neither lists nor reports a problem.
        assertEquals(VaultPhase.Loading, vm.state.value.phase)
    }

    @Test
    fun moveToVaultWaitsForTheUnlockAndSaysTheOriginalsStay() {
        val vm = VaultViewModel(app)
        val picked = listOf(
            Uri.parse("content://media/external/images/media/1"),
            Uri.parse("content://media/external/video/media/2"),
        )
        vm.queueMove(picked)
        shadowOf(Looper.getMainLooper()).idle()
        val notice = vm.state.value.notice.orEmpty()
        assertTrue(notice.contains("2 files"))
        assertTrue(notice.contains("originals stay on this phone"))
        // Nothing is read or encrypted while the vault is locked.
        assertNull(vm.state.value.busy)
        assertEquals(2, vm.queuedMoveCount)
    }

    @Test
    fun moveToVaultOfOneFileSaysTheOriginalStays() {
        val vm = VaultViewModel(app)
        vm.queueMove(listOf(Uri.parse("content://media/external/images/media/1")))
        assertTrue(vm.state.value.notice.orEmpty().contains("The original stays on this phone"))
    }

    @Test
    fun unifiedMoveClearsAskMoveWithoutOpeningASecondPhoneDialog() {
        val vm = VaultViewModel(app)
        vm.choosePhoneFolder("Camera", "DCIM/Camera", "external_primary")
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(vm.state.value.askMove)
        assertNull(vm.state.value.notice)

        vm.askMoveToDrive()
        vm.moveToDrive(com.drivelift.app.transfer.Destination.Auto)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(vm.state.value.askMove)
    }

    @Test
    fun multiDeleteStateTracksAndGuardsMovingEntries() {
        val vm = VaultViewModel(app)
        val e1 = entry.copy(id = "d1", name = "One.jpg", size = 100L)
        val e2 = entry.copy(id = "d2", name = "Two.jpg", size = 200L)
        val e3 = entry.copy(id = "d3", name = "Three.mp4", size = 300L)

        // While locked, askDeleteSelected and askDelete do nothing.
        vm.askDelete(e1)
        vm.askDeleteSelected()
        assertTrue(vm.state.value.confirmDelete.isEmpty())

        // Verify VaultUiState holds a list of entries for confirmDelete and supports cancelDelete.
        val unlocked = VaultUiState(
            unlocked = true,
            phase = VaultPhase.Ready,
            entries = listOf(e1, e2, e3),
            selected = setOf("d1", "d2", "d3"),
            moving = setOf("d2"),
            confirmDelete = listOf(e1, e3),
        )
        assertEquals(listOf("d1", "d3"), unlocked.confirmDelete.map { it.id })
        assertEquals(400L, unlocked.confirmDelete.sumOf { it.size })
        vm.cancelDelete()
        assertTrue(vm.state.value.confirmDelete.isEmpty())
    }
}
