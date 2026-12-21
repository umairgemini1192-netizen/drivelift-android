package com.drivelift.app.feature.vault

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import com.drivelift.app.feature.editor.EditorMedia
import com.drivelift.app.feature.editor.EditorProject
import com.drivelift.app.feature.editor.EditorSession
import com.drivelift.app.feature.editor.EditorTime
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.ui.ClipRange
import com.drivelift.app.ui.ClipResult
import com.drivelift.app.ui.ClipTempStore
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.EditorExportDialog
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.VideoEditorWorkspace
import com.drivelift.app.ui.clipFits
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class VaultVideoEditTest {
    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val compose = createEmptyComposeRule()

    private lateinit var vaultRoot: File
    private lateinit var tempRoot: File
    private var nextId = 0

    @Before
    fun setUp() {
        vaultRoot = temp.newFolder("vault")
        tempRoot = temp.newFolder("vault-edit-temp")
        nextId = 0
    }

    private fun newStore(): VaultStore = VaultStore(
        root = vaultRoot,
        keys = SealedKeysetVaultKeys(vaultRoot, MemorySecretBox()),
        clock = { 10_000L + nextId },
        newId = { "edit%08d".format(++nextId) },
    )

    private fun randomBytes(size: Int, seed: Long = 42): ByteArray =
        ByteArray(size).also { Random(seed).nextBytes(it) }

    private fun pump() = repeat(6) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
    }

    @Test
    fun vaultMediaDataSourceDecryptsRandomAccessAndClosesCleanly() {
        val store = newStore()
        val payload = randomBytes(2 * 1024 * 1024 + 513)
        val imported = store.import(ByteArrayInputStream(payload), "secret.mp4", "video/mp4", payload.size.toLong())
        assertTrue(imported is VaultImportResult.Verified)
        val entry = (imported as VaultImportResult.Verified).entry

        val ds = VaultMediaDataSource({ store.openSeekable(entry) }, entry.size)
        assertEquals(payload.size.toLong(), ds.size)

        // Read across Tink streaming chunk boundary.
        val midPos = 1024 * 1024 - 128L
        val midBuf = ByteArray(1024)
        val midRead = ds.readAt(midPos, midBuf, 0, midBuf.size)
        assertEquals(midBuf.size, midRead)
        assertArrayEquals(payload.copyOfRange(midPos.toInt(), midPos.toInt() + midBuf.size), midBuf)

        // Partial tail read at EOF.
        val tailPos = payload.size.toLong() - 100L
        val tailBuf = ByteArray(512)
        val tailRead = ds.readAt(tailPos, tailBuf, 0, tailBuf.size)
        assertEquals(100, tailRead)
        assertArrayEquals(payload.copyOfRange(tailPos.toInt(), payload.size), tailBuf.copyOfRange(0, 100))

        // Boundary conditions.
        assertEquals(0, ds.readAt(0L, ByteArray(16), 0, 0))
        assertEquals(-1, ds.readAt(-1L, ByteArray(16), 0, 16))
        assertEquals(-1, ds.readAt(payload.size.toLong(), ByteArray(16), 0, 16))

        // Closing ends further reads.
        ds.close()
        ds.close()
        assertEquals(-1, ds.readAt(0L, ByteArray(16), 0, 16))
    }

    @Test
    fun clipTempStoreCleansUpOnSuccessFailureExceptionAndCancel() {
        val store = newStore()
        val tempStore = ClipTempStore(tempRoot)

        // 1. Success: file is written under tempRoot, encrypted into the vault, then deleted.
        val (dirOk, outOk) = tempStore.beginJob()
        assertEquals(tempRoot.canonicalPath, dirOk.parentFile?.canonicalPath)
        val rendered = randomBytes(64 * 1024, seed = 9)
        outOk.writeBytes(rendered)
        val okResult = tempStore.publishAndCleanup(dirOk, outOk, AtomicBoolean(false)) { file ->
            val res = file.inputStream().use { store.import(it, "edit.mp4", "video/mp4", file.length()) }
            assertTrue(res is VaultImportResult.Verified)
            ClipResult.Saved("edit.mp4", null)
        }
        assertTrue(okResult is ClipResult.Saved)
        assertFalse(outOk.exists())
        assertFalse(dirOk.exists())
        assertEquals(1, store.list().size)
        assertArrayEquals(rendered, store.openStream(store.list().single()).use { it.readBytes() })

        // 2. Failure return: unencrypted temp file and directory are still removed.
        val (dirFail, outFail) = tempStore.beginJob()
        outFail.writeBytes(rendered)
        val failResult = tempStore.publishAndCleanup(dirFail, outFail, AtomicBoolean(false)) {
            ClipResult.Failed("disk error")
        }
        assertTrue(failResult is ClipResult.Failed)
        assertFalse(outFail.exists())
        assertFalse(dirFail.exists())
        assertEquals(1, store.list().size)

        // 3. Thrown exception: unencrypted temp file and directory are still removed.
        val (dirThrow, outThrow) = tempStore.beginJob()
        outThrow.writeBytes(rendered)
        val threw = runCatching {
            tempStore.publishAndCleanup(dirThrow, outThrow, AtomicBoolean(false)) {
                throw IllegalStateException("boom")
            }
        }
        assertTrue(threw.isFailure)
        assertFalse(outThrow.exists())
        assertFalse(dirThrow.exists())

        // 4. Cancel: publish is skipped, nothing added to vault, temp file and directory removed.
        val (dirCancel, outCancel) = tempStore.beginJob()
        outCancel.writeBytes(rendered)
        var published = false
        val cancelResult = tempStore.publishAndCleanup(dirCancel, outCancel, AtomicBoolean(true)) {
            published = true
            ClipResult.Saved("should_not_exist.mp4", null)
        }
        assertEquals(ClipResult.Cancelled, cancelResult)
        assertFalse(published)
        assertFalse(outCancel.exists())
        assertFalse(dirCancel.exists())
        assertEquals(1, store.list().size)
    }

    @Test
    fun sweepStaleRemovesOrphanedTempFilesWhileKeepingActiveJob() {
        val tempStore = ClipTempStore(tempRoot)
        val staleFile = File(tempRoot, "orphan.mp4").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val staleDir = File(tempRoot, "job-stale").apply {
            mkdirs()
            File(this, "clip.mp4").writeBytes(byteArrayOf(4, 5, 6))
        }
        val (activeDir, activeOut) = tempStore.beginJob()
        activeOut.writeBytes(byteArrayOf(7, 8, 9))

        assertFalse(staleFile.exists())
        assertFalse(staleDir.exists())
        assertTrue(activeDir.exists())
        assertTrue(activeOut.exists())

        tempStore.cleanupJob(activeDir)
        assertFalse(activeDir.exists())
    }

    @Test
    fun vaultModeWorkspaceAndExportDialogHideDraftsAndMovies() {
        val s = EditorTime.SECOND_US
        val media = EditorMedia("m1", "vault://item/edit00000001", "vault.mp4", 20 * s, 2_000L, 0L)
        val session = EditorSession.open(EditorProject.startingWith("vault-session", "vault.mp4", media))
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        VideoEditorWorkspace(
                            session = session,
                            title = "vault.mp4",
                            saved = true,
                            playing = false,
                            landscape = false,
                            thumbs = emptyMap(),
                            monitor = { m -> Box(m.background(GlassPalette.OledBlack)) },
                            onAction = {},
                            vaultMode = true,
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithText("Vault mode, drafts not saved").assertExists()
            compose.onNodeWithText("Draft saved").assertDoesNotExist()
        }

        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    DriveLiftTheme {
                        EditorExportDialog(
                            wholeUs = 20 * s,
                            selectionUs = null,
                            exporting = false,
                            progress = null,
                            onExport = {},
                            onCancel = {},
                            vaultMode = true,
                        )
                    }
                }
            }
            pump()
            compose.onNodeWithTag("video-editor-export-note").assertExists()
            compose.onNodeWithText("Saved encrypted in the vault. The original video stays as it is.").assertExists()
        }
    }

    @Test
    fun spaceCheckProtectsVaultExport() {
        val range = ClipRange(0L, 30_000L)
        assertTrue(clipFits(freeBytes = 500L * 1024 * 1024, sourceBytes = 100L * 1024 * 1024, sourceDurationMs = 30_000L, clip = range))
        assertFalse(clipFits(freeBytes = 60L * 1024 * 1024, sourceBytes = 100L * 1024 * 1024, sourceDurationMs = 30_000L, clip = range))
    }

    @Test
    fun vaultStoreImportHonorsCancellationBeforeCommit() {
        val store = newStore()
        val payload = randomBytes(128 * 1024, seed = 13)
        // Cancelled before commit: nothing is indexed and no ciphertext/part files remain.
        val aborted = store.import(
            source = ByteArrayInputStream(payload),
            name = "cancelled.mp4",
            mime = "video/mp4",
            expectedSize = payload.size.toLong(),
            isCancelled = { false },
            beforeCommit = { false },
        )
        assertTrue(aborted is VaultImportResult.Failed)
        assertTrue(store.list().isEmpty())
        assertTrue(vaultRoot.walkTopDown().none { it.name.endsWith(".data") || it.name.endsWith(".part") })
    }

    private class MemorySecretBox : SecretBox {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray? = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
            cipher.doFinal(sealed.copyOfRange(12, sealed.size))
        }.getOrNull()
    }
}
