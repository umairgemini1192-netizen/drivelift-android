package com.drivelift.app.mega

import java.io.File
import java.security.MessageDigest
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MegaToolkitSha256Test {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(4096)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun verifyOrDelete(file: File, expectedHex: String) {
        val expected = expectedHex.trim().lowercase()
        require(expected.matches(Regex("^[0-9a-f]{64}$"))) {
            "Invalid SHA-256: $expectedHex"
        }
        val actual = sha256Hex(file)
        if (actual != expected) {
            file.delete()
            error("SHA-256 mismatch: expected $expected, got $actual")
        }
    }

    @Test
    fun matchingSha256Passes() {
        val file = tempFolder.newFile("toolkit.zip")
        file.writeBytes("synthetic-mega-toolkit".toByteArray())
        val expected = sha256Hex(file)

        verifyOrDelete(file, expected)
        assertTrue(file.exists())
    }

    @Test
    fun wrongSha256ThrowsAndDeletesFile() {
        val file = tempFolder.newFile("toolkit-bad.zip")
        file.writeBytes("synthetic-mega-toolkit".toByteArray())
        val wrong = "0".repeat(64)

        assertThrows(IllegalStateException::class.java) {
            verifyOrDelete(file, wrong)
        }
        assertFalse(file.exists())
    }

    @Test
    fun invalidSha256FormatThrows() {
        val file = tempFolder.newFile("toolkit-fmt.zip")
        file.writeBytes("synthetic-mega-toolkit".toByteArray())

        assertThrows(IllegalArgumentException::class.java) {
            verifyOrDelete(file, "not-a-sha256")
        }
    }

    @Test
    fun megaToolkitPropertiesPinsExpectedCommitAndTag() {
        val candidates = listOf(
            File("gradle/mega-toolkit.properties"),
            File("../gradle/mega-toolkit.properties"),
        )
        val propsFile = candidates.firstOrNull { it.isFile }
        requireNotNull(propsFile) { "gradle/mega-toolkit.properties not found from ${File(".").absolutePath}" }
        val props = Properties().apply { propsFile.inputStream().use { load(it) } }

        assertEquals("v10.24.0", props.getProperty("megaSdkTag"))
        assertEquals("f9ca0dc74d922ce7925449bed3bc1941824c79c3", props.getProperty("megaSdkCommit"))
        assertEquals("mega-toolkit-f9ca0dc74d92", props.getProperty("releaseTag"))
    }
}
