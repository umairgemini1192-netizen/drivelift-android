package com.drivelift.app.feature.cleaner.engine

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * Cache-scoped storage cleanup executor that enforces a strict DriveLift cache-root boundary.
 *
 * Only paths strictly inside [allowedCacheRoots] are eligible for dry-run calculation or deletion.
 * Any path equal to, outside, or escaping [allowedCacheRoots] (including via `..` traversal or
 * symlinks) is rejected in [CleanupExecutionResult.failedPaths] and never passed to
 * [SafeStorageCleanupExecutor].
 */
class DriveLiftCacheCleanupExecutor(
    allowedCacheRoots: Set<String>,
    private val delegate: SafeStorageCleanupExecutor = SafeStorageCleanupExecutor(),
) {
    private val normalizedCacheRoots: List<Path> = allowedCacheRoots
        .asSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .map { File(it).toPath().toAbsolutePath().normalize() }
        .distinct()
        .toList()

    /**
     * Returns `true` only if [rawPath] is non-blank and resolves strictly inside one of
     * [allowedCacheRoots] (never equal to a root itself, and never escaping via `..` or symlinks).
     */
    fun isWithinCacheBoundary(rawPath: String): Boolean {
        if (rawPath.isBlank() || normalizedCacheRoots.isEmpty()) return false
        val candidate = File(rawPath).toPath().toAbsolutePath().normalize()
        return normalizedCacheRoots.any { root -> isStrictlyInsideRoot(candidate, root) }
    }

    /**
     * Executes or dry-runs cache cleanup for [targetPaths], rejecting any path outside
     * [allowedCacheRoots].
     */
    fun execute(
        targetPaths: List<String>,
        dryRun: Boolean = true,
    ): CleanupExecutionResult {
        val eligiblePaths = mutableListOf<String>()
        val rejectedPaths = linkedMapOf<String, String>()

        for (rawPath in targetPaths) {
            if (rawPath.isBlank()) {
                rejectedPaths[rawPath] = REJECTION_REASON
                continue
            }
            val normalized = File(rawPath).toPath().toAbsolutePath().normalize()
            if (isWithinCacheBoundary(rawPath)) {
                eligiblePaths.add(normalized.toString())
            } else {
                rejectedPaths[normalized.toString()] = REJECTION_REASON
            }
        }

        if (eligiblePaths.isEmpty()) {
            return CleanupExecutionResult(
                dryRun = dryRun,
                deletedPaths = emptyList(),
                skippedPaths = emptyList(),
                failedPaths = rejectedPaths,
                reclaimedBytes = 0L,
            )
        }

        val delegateResult = delegate.execute(
            targetPaths = eligiblePaths,
            duplicateGroups = emptyList(),
            protectedRoots = emptySet(),
            dryRun = dryRun,
        )

        val mergedFailed = linkedMapOf<String, String>()
        mergedFailed.putAll(delegateResult.failedPaths)
        mergedFailed.putAll(rejectedPaths)

        return delegateResult.copy(failedPaths = mergedFailed)
    }

    private fun isStrictlyInsideRoot(candidate: Path, root: Path): Boolean {
        if (candidate == root || !candidate.startsWith(root)) {
            return false
        }
        if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
            val realRoot = try {
                root.toRealPath()
            } catch (_: Exception) {
                return false
            }
            val parent = candidate.parent ?: return false
            if (Files.exists(parent, LinkOption.NOFOLLOW_LINKS)) {
                val realParent = try {
                    parent.toRealPath()
                } catch (_: Exception) {
                    return false
                }
                if (realParent != realRoot && !realParent.startsWith(realRoot)) {
                    return false
                }
            }
            if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                val realCandidate = try {
                    candidate.toRealPath()
                } catch (_: Exception) {
                    return false
                }
                if (realCandidate == realRoot || !realCandidate.startsWith(realRoot)) {
                    return false
                }
            }
        }
        return true
    }

    companion object {
        const val REJECTION_REASON = "Rejected: path is outside DriveLift cache boundary"
    }
}
