package com.drivelift.app.feature.jarvis.records

import android.content.Context
import com.drivelift.app.feature.jarvis.harness.JarvisClock
import com.drivelift.app.feature.jarvis.harness.SystemJarvisClock
import com.drivelift.app.feature.savelink.SecretBox
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Encrypted, backup-excluded persistent store for JARVIS [ActionRecord] entries.
 *
 * Security and reliability invariants:
 * - Stored in [Context.getNoBackupFilesDir] (`jarvis/action_records.enc`) and excluded in Android
 *   backup rules XML so records never leave the phone via cloud backup.
 * - Sealed at rest with [SecretBox] (Android Keystore AES-256-GCM in production).
 * - Duplicate or replayed `actionId`s are refused.
 * - Records whose [ActionRecord.updatedAtMillis] is older than 30 days are cleaned up.
 * - Writes are atomic (`.part` + `fd.sync()` + rename); unreadable encrypted files are never
 *   silently overwritten.
 */
class ActionRecordStore(
    private val dir: File,
    private val box: SecretBox,
    private val clock: JarvisClock = SystemJarvisClock,
) {
    private val storeFile = File(dir, RECORDS_FILE)
    private val lock = Any()

    /**
     * Proposes a new action record in [ActionRecordState.PROPOSED].
     * Refuses blank inputs and any duplicate/replayed [actionId].
     */
    fun propose(
        actionId: String,
        actionTypeId: String,
        summary: String,
        undoable: Boolean,
        undoDetails: String = if (undoable) DEFAULT_UNDOABLE_DETAILS else DEFAULT_NOT_UNDOABLE_DETAILS,
    ): ActionRecordResult {
        if (actionId.isBlank()) {
            return ActionRecordResult.InvalidInput("actionId must not be blank.")
        }
        if (actionTypeId.isBlank()) {
            return ActionRecordResult.InvalidInput("actionTypeId must not be blank.")
        }
        if (summary.isBlank()) {
            return ActionRecordResult.InvalidInput("summary must not be blank.")
        }
        val normalizedUndoDetails = undoDetails.trim().ifEmpty {
            if (undoable) DEFAULT_UNDOABLE_DETAILS else DEFAULT_NOT_UNDOABLE_DETAILS
        }

        return synchronized(lock) {
            val now = clock.nowMillis()
            val records = loadAndPruneLocked(now).records
            if (records.any { it.actionId == actionId }) {
                return@synchronized ActionRecordResult.DuplicateActionId(actionId)
            }
            val created = ActionRecord(
                actionId = actionId,
                actionTypeId = actionTypeId,
                state = ActionRecordState.PROPOSED,
                summary = summary,
                undoable = undoable,
                undoDetails = normalizedUndoDetails,
                failureReason = null,
                createdAtMillis = now,
                updatedAtMillis = now,
            )
            persistLocked(records + created)
            ActionRecordResult.Success(created)
        }
    }

    /**
     * Transitions an existing record to [toState].
     * Refuses invalid transitions, replayed transitions, and undoing non-undoable records.
     */
    fun transition(
        actionId: String,
        toState: ActionRecordState,
        failureReason: String? = null,
    ): ActionRecordResult {
        if (actionId.isBlank()) {
            return ActionRecordResult.InvalidInput("actionId must not be blank.")
        }

        return synchronized(lock) {
            val now = clock.nowMillis()
            val loaded = loadAndPruneLocked(now)
            val records = loaded.records.toMutableList()
            val index = records.indexOfFirst { it.actionId == actionId }
            if (index < 0) {
                if (loaded.prunedAny) persistLocked(records)
                return@synchronized ActionRecordResult.NotFound(actionId)
            }

            val current = records[index]
            if (!current.state.canTransitionTo(toState)) {
                if (loaded.prunedAny) persistLocked(records)
                return@synchronized ActionRecordResult.InvalidTransition(
                    actionId = actionId,
                    from = current.state,
                    to = toState,
                )
            }

            if (toState == ActionRecordState.UNDONE && !current.undoable) {
                if (loaded.prunedAny) persistLocked(records)
                return@synchronized ActionRecordResult.NotUndoable(
                    actionId = actionId,
                    undoDetails = current.undoDetails,
                )
            }

            val resolvedFailure = when (toState) {
                ActionRecordState.FAILED -> failureReason?.trim()?.ifEmpty { null } ?: DEFAULT_FAILURE_REASON
                else -> current.failureReason
            }
            val updated = current.copy(
                state = toState,
                failureReason = resolvedFailure,
                updatedAtMillis = now,
            )
            records[index] = updated
            persistLocked(records)
            ActionRecordResult.Success(updated)
        }
    }

    /** Returns the active (non-expired) record for [actionId], or null if absent. */
    fun get(actionId: String): ActionRecord? = synchronized(lock) {
        val now = clock.nowMillis()
        val loaded = loadAndPruneLocked(now)
        if (loaded.prunedAny) {
            persistLocked(loaded.records)
        }
        loaded.records.firstOrNull { it.actionId == actionId }
    }

    /** Returns all active (non-expired) records, newest first. */
    fun list(): List<ActionRecord> = synchronized(lock) {
        val now = clock.nowMillis()
        val loaded = loadAndPruneLocked(now)
        if (loaded.prunedAny) {
            persistLocked(loaded.records)
        }
        loaded.records.sortedWith(
            compareByDescending<ActionRecord> { it.updatedAtMillis }
                .thenByDescending { it.createdAtMillis },
        )
    }

    /**
     * Removes all records older than [RETENTION_DAYS] days and persists if any were removed.
     * Returns the number of removed records.
     */
    fun pruneExpired(): Int = synchronized(lock) {
        val now = clock.nowMillis()
        val loaded = loadAndPruneLocked(now)
        if (loaded.prunedAny) {
            persistLocked(loaded.records)
        }
        loaded.prunedCount
    }

    private data class LoadedState(
        val records: List<ActionRecord>,
        val prunedCount: Int,
    ) {
        val prunedAny: Boolean get() = prunedCount > 0
    }

    private fun loadAndPruneLocked(nowMillis: Long): LoadedState {
        val all = readAllLocked()
        val kept = ArrayList<ActionRecord>(all.size)
        var pruned = 0
        for (record in all) {
            if (isExpired(record, nowMillis)) {
                pruned++
            } else {
                kept.add(record)
            }
        }
        return LoadedState(records = kept, prunedCount = pruned)
    }

    private fun isExpired(record: ActionRecord, nowMillis: Long): Boolean {
        val ageMillis = nowMillis - record.updatedAtMillis
        return ageMillis > RETENTION_MILLIS
    }

    private fun readAllLocked(): List<ActionRecord> {
        if (!storeFile.exists()) return emptyList()
        val sealed = try {
            storeFile.readBytes()
        } catch (e: Exception) {
            throw ActionRecordStorageException("Failed to read encrypted action records.", e)
        }
        val plain = box.open(sealed)
            ?: throw ActionRecordStorageException("Failed to decrypt action records with Keystore key.")
        return try {
            decodeRecords(plain)
        } catch (e: Exception) {
            throw ActionRecordStorageException("Encrypted action records payload is corrupted.", e)
        } finally {
            plain.fill(0)
        }
    }

    private fun persistLocked(records: List<ActionRecord>) {
        dir.mkdirs()
        val plain = encodeRecords(records)
        val sealed = try {
            box.seal(plain)
        } finally {
            plain.fill(0)
        }
        val part = File(dir, "$RECORDS_FILE.part")
        try {
            FileOutputStream(part).use { out ->
                out.write(sealed)
                out.fd.sync()
            }
            if (!part.renameTo(storeFile)) {
                // On Windows renameTo fails if destination exists; delete and retry only after failed atomic rename.
                if (!storeFile.exists() || !storeFile.delete() || !part.renameTo(storeFile)) {
                    throw ActionRecordStorageException("Could not replace action records file.")
                }
            }
        } catch (e: ActionRecordStorageException) {
            part.delete()
            throw e
        } catch (e: Exception) {
            part.delete()
            throw ActionRecordStorageException("Failed to write encrypted action records.", e)
        }
    }

    private fun encodeRecords(records: List<ActionRecord>): ByteArray {
        val baos = ByteArrayOutputStream()
        DataOutputStream(baos).use { out ->
            out.writeInt(FORMAT_MAGIC)
            out.writeInt(FORMAT_VERSION)
            out.writeInt(records.size)
            for (record in records) {
                out.writeUTF(record.actionId)
                out.writeUTF(record.actionTypeId)
                out.writeUTF(record.state.wireValue)
                out.writeUTF(record.summary)
                out.writeBoolean(record.undoable)
                out.writeUTF(record.undoDetails)
                out.writeBoolean(record.failureReason != null)
                if (record.failureReason != null) {
                    out.writeUTF(record.failureReason)
                }
                out.writeLong(record.createdAtMillis)
                out.writeLong(record.updatedAtMillis)
            }
        }
        return baos.toByteArray()
    }

    private fun decodeRecords(bytes: ByteArray): List<ActionRecord> {
        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            val magic = input.readInt()
            require(magic == FORMAT_MAGIC) { "Unexpected magic: $magic" }
            val version = input.readInt()
            require(version == FORMAT_VERSION) { "Unsupported version: $version" }
            val count = input.readInt()
            require(count >= 0) { "Negative record count: $count" }
            val result = ArrayList<ActionRecord>(count)
            repeat(count) {
                val actionId = input.readUTF()
                val actionTypeId = input.readUTF()
                val stateWire = input.readUTF()
                val state = ActionRecordState.fromWireValue(stateWire)
                    ?: error("Unknown action state: $stateWire")
                val summary = input.readUTF()
                val undoable = input.readBoolean()
                val undoDetails = input.readUTF()
                val hasFailureReason = input.readBoolean()
                val failureReason = if (hasFailureReason) input.readUTF() else null
                val createdAtMillis = input.readLong()
                val updatedAtMillis = input.readLong()
                result.add(
                    ActionRecord(
                        actionId = actionId,
                        actionTypeId = actionTypeId,
                        state = state,
                        summary = summary,
                        undoable = undoable,
                        undoDetails = undoDetails,
                        failureReason = failureReason,
                        createdAtMillis = createdAtMillis,
                        updatedAtMillis = updatedAtMillis,
                    ),
                )
            }
            return result
        }
    }

    companion object {
        const val DIR_NAME = "jarvis"
        const val RECORDS_FILE = "action_records.enc"
        const val KEYSTORE_ALIAS = "drivelift-jarvis-actions"
        const val RETENTION_DAYS = 30L
        val RETENTION_MILLIS: Long = TimeUnit.DAYS.toMillis(RETENTION_DAYS)

        const val DEFAULT_UNDOABLE_DETAILS = "This action can be undone."
        const val DEFAULT_NOT_UNDOABLE_DETAILS = "This action cannot be undone."
        const val DEFAULT_FAILURE_REASON = "Action failed."

        private const val FORMAT_MAGIC = 0x4A525631 // "JRV1"
        private const val FORMAT_VERSION = 1

        fun defaultDir(context: Context): File = File(context.noBackupFilesDir, DIR_NAME)
    }
}
