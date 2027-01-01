package com.drivelift.app.mega

import java.io.File
import java.util.Properties
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Checks that gradle/mega-toolkit.properties pins the expected official MEGA SDK tag and commit.
 * The real verifyMegaToolkit Gradle task is tested via .github/gate/verify_mega_toolkit_task.py
 * rather than duplicating its SHA-256 logic here.
 */
class MegaToolkitSha256Test {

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
