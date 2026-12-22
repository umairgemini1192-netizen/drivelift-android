package com.drivelift.app.feature.vault

import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.engine.VaultDateFilter
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.feature.vault.engine.VaultExportResult
import com.drivelift.app.feature.vault.engine.VaultFilterModel
import com.drivelift.app.feature.vault.engine.VaultFilterState
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultMediaFilter
import com.drivelift.app.feature.vault.engine.VaultSortOrder
import com.drivelift.app.feature.vault.engine.VaultStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.ZoneOffset
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VaultFilterSortTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val dayMs = 24L * 60L * 60_000L
    private val nowMs = 1_797_508_800_000L // 17 Dec 2026 12:00 UTC

    private fun entry(
        id: String,
        name: String,
        mime: String,
        size: Long,
        addedAtMs: Long,
        sourceApp: String? = null,
    ) = VaultEntry(
        id = id,
        name = name,
        mime = mime,
        size = size,
        sha256 = "0".repeat(64),
        addedAtMs = addedAtMs,
        hasThumbnail = false,
        sourceApp = sourceApp,
    )

    private val items = listOf(
        entry("1", "zebra.jpg", "image/jpeg", 500L, nowMs - 1_000L, sourceApp = "Instagram"),
        entry("2", "alpha.mp4", "video/mp4", 9_000L, nowMs - 3 * dayMs, sourceApp = null),
        entry("3", "beta.jpg", "image/jpeg", 2_000L, nowMs - 20 * dayMs, sourceApp = "X"),
        entry("4", "gamma.mp4", "video/mp4", 4_000L, nowMs - 60 * dayMs, sourceApp = ""),
    )

    @Test
    fun filtersByMediaSourceAndDate() {
        assertEquals(listOf("1", "3"), VaultFilterModel.apply(items, VaultFilterState(media = VaultMediaFilter.PHOTOS), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("2", "4"), VaultFilterModel.apply(items, VaultFilterState(media = VaultMediaFilter.VIDEOS), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("Instagram", "X", "Unknown"), VaultFilterModel.availableSources(items))
        assertEquals(listOf("2", "4"), VaultFilterModel.apply(items, VaultFilterState(sourceApp = "Unknown"), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("1"), VaultFilterModel.apply(items, VaultFilterState(date = VaultDateFilter.TODAY), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("1", "2"), VaultFilterModel.apply(items, VaultFilterState(date = VaultDateFilter.LAST_7_DAYS), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("1", "2", "3"), VaultFilterModel.apply(items, VaultFilterState(date = VaultDateFilter.LAST_30_DAYS), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(0, VaultFilterState().activeFilterCount)
        assertEquals(1, VaultFilterState(media = VaultMediaFilter.PHOTOS).activeFilterCount)
        assertEquals(2, VaultFilterState(media = VaultMediaFilter.PHOTOS, sourceApp = "Instagram").activeFilterCount)
        assertEquals(3, VaultFilterState(media = VaultMediaFilter.VIDEOS, sourceApp = "X", date = VaultDateFilter.TODAY).activeFilterCount)
    }

    @Test
    fun sortsByNewestOldestLargestAndName() {
        assertEquals(listOf("1", "2", "3", "4"), VaultFilterModel.apply(items, VaultFilterState(sort = VaultSortOrder.NEWEST), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("4", "3", "2", "1"), VaultFilterModel.apply(items, VaultFilterState(sort = VaultSortOrder.OLDEST), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("2", "4", "3", "1"), VaultFilterModel.apply(items, VaultFilterState(sort = VaultSortOrder.LARGEST), nowMs, ZoneOffset.UTC).map { it.id })
        assertEquals(listOf("2", "3", "4", "1"), VaultFilterModel.apply(items, VaultFilterState(sort = VaultSortOrder.NAME), nowMs, ZoneOffset.UTC).map { it.id })
    }

    @Test
    fun vaultStoreRoundTripsOptionalSourceApp() {
        val dir = temp.newFolder("vault-source")
        val store = VaultStore(dir, SealedKeysetVaultKeys(dir, MemoryBox()), clock = { nowMs })
        val resWith = store.import(ByteArrayInputStream("abc".toByteArray()), "a.jpg", "image/jpeg", 3L, sourceApp = "Instagram")
        val resWithout = store.import(ByteArrayInputStream("def".toByteArray()), "b.jpg", "image/jpeg", 3L)
        assertTrue(resWith is VaultImportResult.Verified)
        assertTrue(resWithout is VaultImportResult.Verified)
        val listed = store.list()
        val withSource = listed.first { it.name == "a.jpg" }
        val withoutSource = listed.first { it.name == "b.jpg" }
        assertEquals("Instagram", withSource.sourceApp)
        assertEquals("Instagram", withSource.displaySourceApp)
        assertNull(withoutSource.sourceApp)
        assertEquals("Unknown", withoutSource.displaySourceApp)
    }

    @Test
    fun legacyIndexWithoutSourceAppOpensDecryptsAndSurvivesNewImports() {
        val dir = temp.newFolder("vault-legacy")
        val box = MemoryBox()
        val keys = SealedKeysetVaultKeys(dir, box)
        val payload = "legacy-vault-bytes".toByteArray()
        val initialStore = VaultStore(dir, keys, clock = { nowMs })
        val imported = initialStore.import(
            ByteArrayInputStream(payload),
            "old.jpg",
            "image/jpeg",
            payload.size.toLong(),
        )
        assertTrue(imported is VaultImportResult.Verified)
        val oldEntry = (imported as VaultImportResult.Verified).entry

        val legacyItem = JSONObject()
            .put("id", oldEntry.id)
            .put("name", oldEntry.name)
            .put("mime", oldEntry.mime)
            .put("size", oldEntry.size)
            .put("sha256", oldEntry.sha256)
            .put("addedAt", oldEntry.addedAtMs)
            .put("thumb", oldEntry.hasThumbnail)
        val legacyJson = JSONObject()
            .put("version", 1)
            .put("items", JSONArray().put(legacyItem))
            .toString()
        assertFalse(legacyJson.contains("sourceApp"))

        val indexFile = File(dir, VaultStore.INDEX_FILE)
        keys.streamingAead().newEncryptingStream(
            FileOutputStream(indexFile),
            "drivelift-vault/v1/index/index".toByteArray(Charsets.UTF_8),
        ).use { it.write(legacyJson.toByteArray(Charsets.UTF_8)) }

        val reopened = VaultStore(dir, SealedKeysetVaultKeys(dir, box), clock = { nowMs + 1_000L })
        val listed = reopened.list()
        assertEquals(1, listed.size)
        assertEquals(oldEntry.id, listed[0].id)
        assertNull(listed[0].sourceApp)
        assertEquals("Unknown", listed[0].displaySourceApp)
        assertArrayEquals(payload, reopened.openStream(listed[0]).use { it.readBytes() })

        val exported = ByteArrayOutputStream()
        val exportResult = reopened.export(listed[0], exported)
        assertEquals(VaultExportResult.Exported(payload.size.toLong()), exportResult)
        assertArrayEquals(payload, exported.toByteArray())

        val newPayload = "new-vault-bytes".toByteArray()
        val second = reopened.import(
            ByteArrayInputStream(newPayload),
            "new.jpg",
            "image/jpeg",
            newPayload.size.toLong(),
            sourceApp = "Instagram",
        )
        assertTrue(second is VaultImportResult.Verified)

        val afterNewImport = VaultStore(dir, SealedKeysetVaultKeys(dir, box))
        val finalItems = afterNewImport.list()
        assertEquals(2, finalItems.size)
        val oldAfter = finalItems.first { it.name == "old.jpg" }
        val newAfter = finalItems.first { it.name == "new.jpg" }
        assertNull(oldAfter.sourceApp)
        assertEquals("Unknown", oldAfter.displaySourceApp)
        assertArrayEquals(payload, afterNewImport.openStream(oldAfter).use { it.readBytes() })
        assertEquals("Instagram", newAfter.sourceApp)
        assertArrayEquals(newPayload, afterNewImport.openStream(newAfter).use { it.readBytes() })
    }

    private class MemoryBox : SecretBox {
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
