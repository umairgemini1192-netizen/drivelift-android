package com.drivelift.app.feature.cleaner.engine

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DriveLiftCacheCleanupExecutorTest {
    private lateinit var tempRoot: File
    private lateinit var cacheRoot: File
    private lateinit var userDir: File

    @Before
    fun setUp() {
        tempRoot = Files.createTempDirectory("drivelift-cache-exec-test").toFile()
        cacheRoot = File(tempRoot, "drivelift_cache").apply { mkdirs() }
        userDir = File(tempRoot, "user_photos").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        tempRoot.deleteRecursively()
    }

    @Test
    fun deletesFilesInsideAllowedCacheRootAndRejectsOutsidePaths() {
        val cacheFile = File(cacheRoot, "thumb.tmp").apply { writeBytes(ByteArray(320)) }
        val userFile = File(userDir, "family.jpg").apply { writeBytes(ByteArray(512)) }
        val siblingCacheDir = File(tempRoot, "drivelift_cache_other").apply { mkdirs() }
        val siblingFile = File(siblingCacheDir, "other.tmp").apply { writeBytes(ByteArray(128)) }

        val cacheNorm = cacheFile.toPath().toAbsolutePath().normalize().toString()
        val userNorm = userFile.toPath().toAbsolutePath().normalize().toString()
        val siblingNorm = siblingFile.toPath().toAbsolutePath().normalize().toString()

        val executor = DriveLiftCacheCleanupExecutor(
            allowedCacheRoots = setOf(cacheRoot.absolutePath),
        )

        val result = executor.execute(
            targetPaths = listOf(cacheFile.absolutePath, userFile.absolutePath, siblingFile.absolutePath),
            dryRun = false,
        )

        assertFalse(result.dryRun)
        assertFalse("In-boundary cache file must be deleted", cacheFile.exists())
        assertTrue("Out-of-boundary user file must be preserved", userFile.exists())
        assertTrue("Sibling-prefix file outside root must be preserved", siblingFile.exists())
        assertEquals(listOf(cacheNorm), result.deletedPaths)
        assertEquals(320L, result.reclaimedBytes)
        assertEquals(DriveLiftCacheCleanupExecutor.REJECTION_REASON, result.failedPaths[userNorm])
        assertEquals(DriveLiftCacheCleanupExecutor.REJECTION_REASON, result.failedPaths[siblingNorm])
    }

    @Test
    fun rejectsTraversalAndCacheRootItselfEvenWhenDryRunIsFalse() {
        val userFile = File(userDir, "secret.txt").apply { writeBytes(ByteArray(64)) }
        val traversalPath = File(cacheRoot, "../user_photos/secret.txt").path
        val traversalNorm = File(traversalPath).toPath().toAbsolutePath().normalize().toString()
        val cacheRootNorm = cacheRoot.toPath().toAbsolutePath().normalize().toString()

        val executor = DriveLiftCacheCleanupExecutor(
            allowedCacheRoots = setOf(cacheRoot.absolutePath),
        )

        assertFalse(executor.isWithinCacheBoundary(traversalPath))
        assertFalse(executor.isWithinCacheBoundary(cacheRoot.absolutePath))

        val result = executor.execute(
            targetPaths = listOf(traversalPath, cacheRoot.absolutePath),
            dryRun = false,
        )

        assertTrue(userFile.exists())
        assertTrue(cacheRoot.exists())
        assertTrue(result.deletedPaths.isEmpty())
        assertEquals(0L, result.reclaimedBytes)
        assertEquals(DriveLiftCacheCleanupExecutor.REJECTION_REASON, result.failedPaths[traversalNorm])
        assertEquals(DriveLiftCacheCleanupExecutor.REJECTION_REASON, result.failedPaths[cacheRootNorm])
    }

    @Test
    fun rejectsAllTargetsWhenAllowedCacheRootsIsEmptyOrBlank() {
        val cacheFile = File(cacheRoot, "orphan.tmp").apply { writeBytes(ByteArray(128)) }
        val cacheNorm = cacheFile.toPath().toAbsolutePath().normalize().toString()

        val executor = DriveLiftCacheCleanupExecutor(allowedCacheRoots = setOf("", "   "))
        val result = executor.execute(targetPaths = listOf(cacheFile.absolutePath), dryRun = false)

        assertTrue(cacheFile.exists())
        assertTrue(result.deletedPaths.isEmpty())
        assertEquals(0L, result.reclaimedBytes)
        assertEquals(DriveLiftCacheCleanupExecutor.REJECTION_REASON, result.failedPaths[cacheNorm])
    }

    @Test
    fun dryRunDoesNotDeleteInBoundaryFilesAndStillRejectsOutsidePaths() {
        val cacheFile = File(cacheRoot, "preview.bin").apply { writeBytes(ByteArray(256)) }
        val userFile = File(userDir, "doc.pdf").apply { writeBytes(ByteArray(1024)) }
        val cacheNorm = cacheFile.toPath().toAbsolutePath().normalize().toString()
        val userNorm = userFile.toPath().toAbsolutePath().normalize().toString()

        val executor = DriveLiftCacheCleanupExecutor(
            allowedCacheRoots = setOf(cacheRoot.absolutePath),
        )
        val result = executor.execute(
            targetPaths = listOf(cacheFile.absolutePath, userFile.absolutePath),
            dryRun = true,
        )

        assertTrue(result.dryRun)
        assertTrue(cacheFile.exists())
        assertTrue(userFile.exists())
        assertEquals(listOf(cacheNorm), result.deletedPaths)
        assertEquals(256L, result.reclaimedBytes)
        assertEquals(DriveLiftCacheCleanupExecutor.REJECTION_REASON, result.failedPaths[userNorm])
    }
}
