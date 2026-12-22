package com.drivelift.app.feature.vault

import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Move to a phone folder from the vault (owner request, 21 December 2026). */
class VaultPhoneMovesTest {

    private fun entry(id: String, name: String, mime: String) = VaultEntry(
        id = id, name = name, mime = mime, size = 1_000L, sha256 = "0".repeat(64), addedAtMs = 1L, hasThumbnail = false,
    )

    @Test
    fun onlyPhotosAndVideosCanGoToAPhoneFolder() {
        val plan = VaultPhoneMoves.plan(
            listOf(
                entry("a", "beach.jpg", "image/jpeg"),
                entry("b", "clip.mp4", "video/mp4"),
                entry("c", "notes.txt", "text/plain"),
                entry("d", "song.mp3", "audio/mpeg"),
            ),
        )
        assertEquals(listOf("a", "b"), plan.movable.map { it.id })
        assertEquals(listOf("c", "d"), plan.other.map { it.id })
    }

    @Test
    fun theFolderPathEndsWithOneSlash() {
        assertEquals("Pictures/Holiday/", VaultPhoneMoves.relativePathFor("Pictures/Holiday"))
        assertEquals("DCIM/Camera/", VaultPhoneMoves.relativePathFor("/DCIM/Camera//"))
    }

    @Test
    fun androidFolderRulesForPhotosAndVideos() {
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.IMAGE, "DCIM/Camera/"))
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.IMAGE, "Pictures/Screenshots/"))
        assertFalse(VaultPhoneMoves.folderTakes(VaultKind.IMAGE, "Movies/DriveLift/"))
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.VIDEO, "Movies/DriveLift/"))
        assertTrue(VaultPhoneMoves.folderTakes(VaultKind.VIDEO, "DCIM/Camera/"))
        assertFalse(VaultPhoneMoves.folderTakes(VaultKind.VIDEO, "Download/"))
        assertFalse(VaultPhoneMoves.folderTakes(VaultKind.TEXT, "Pictures/"))
    }

    @Test
    fun theMessageSaysWhatMovedAndWhatStayed() {
        val folder = VaultPhoneMoves.Folder("Camera", "DCIM/Camera/")
        val failed = listOf(entry("x", "big.mp4", "video/mp4") to "the copy did not match the vault file")
        val text = VaultPhoneMoves.message(folder, moved = 2, kept = 0, failed = failed, other = 1)
        assertTrue(text.startsWith("2 files moved to Camera."))
        assertTrue(text.contains("not encrypted"))
        assertTrue(text.contains("big.mp4 stayed in the vault: the copy did not match the vault file."))
        assertTrue(text.contains("1 file is not a photo or video, so it stayed."))
        assertEquals("Nothing was moved.", VaultPhoneMoves.message(folder, 0, 0, emptyList(), 0))
    }
}
