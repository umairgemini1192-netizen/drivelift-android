import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipFile
import org.gradle.api.GradleException

val megaToolkitPropsFile = rootProject.file("gradle/mega-toolkit.properties")
val megaToolkitProps = Properties().apply {
    if (megaToolkitPropsFile.isFile) {
        megaToolkitPropsFile.inputStream().use { load(it) }
    }
}

fun computeSha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(8192)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun verifyFileSha256(file: File, expectedHex: String) {
    val normalizedExpected = expectedHex.trim().lowercase()
    if (!normalizedExpected.matches(Regex("^[0-9a-f]{64}$"))) {
        throw GradleException("MEGA toolkit assetSha256 is invalid: '$expectedHex'")
    }
    val actual = computeSha256Hex(file)
    if (actual != normalizedExpected) {
        file.delete()
        throw GradleException(
            "MEGA toolkit SHA-256 mismatch for ${file.name}. Expected $normalizedExpected, got $actual. Refusing unverified asset."
        )
    }
}

val megaToolkitOutputDir = layout.buildDirectory.dir("mega-toolkit")

val verifyMegaToolkit = tasks.register("verifyMegaToolkit") {
    group = "mega"
    description = "Downloads (when pinned) and strictly verifies the prebuilt MEGA SDK toolkit SHA-256."
    if (megaToolkitPropsFile.isFile) {
        inputs.file(megaToolkitPropsFile).withPropertyName("megaToolkitPropsFile")
    }
    inputs.property("assetUrl", megaToolkitProps.getProperty("assetUrl", "").trim())
    inputs.property("assetName", megaToolkitProps.getProperty("assetName", "mega-toolkit.zip").trim())
    inputs.property("assetSha256", megaToolkitProps.getProperty("assetSha256", "").trim())
    outputs.dir(megaToolkitOutputDir)

    doLast {
        val assetUrl = megaToolkitProps.getProperty("assetUrl", "").trim()
        val assetName = megaToolkitProps.getProperty("assetName", "mega-toolkit.zip").trim()
        val expectedSha256 = megaToolkitProps.getProperty("assetSha256", "").trim()

        val outDir = megaToolkitOutputDir.get().asFile
        outDir.mkdirs()

        if (expectedSha256.isEmpty()) {
            logger.lifecycle("MEGA toolkit assetSha256 is empty; skipping download until the pre-release is published and pinned.")
            return@doLast
        }

        val archiveFile = File(outDir, assetName)
        if (archiveFile.isFile) {
            val existing = computeSha256Hex(archiveFile)
            if (existing != expectedSha256.lowercase()) {
                archiveFile.delete()
            }
        }

        if (!archiveFile.isFile) {
            val tempFile = File(outDir, "$assetName.part")
            tempFile.delete()
            logger.lifecycle("Downloading MEGA toolkit from $assetUrl")
            URI.create(assetUrl).toURL().openStream().use { input ->
                tempFile.outputStream().use { output -> input.copyTo(output) }
            }
            verifyFileSha256(tempFile, expectedSha256)
            if (!tempFile.renameTo(archiveFile)) {
                tempFile.delete()
                throw GradleException("Could not move verified MEGA toolkit archive into place: ${archiveFile.absolutePath}")
            }
        } else {
            verifyFileSha256(archiveFile, expectedSha256)
        }

        val unpackedDir = File(outDir, "unpacked")
        unpackedDir.deleteRecursively()
        unpackedDir.mkdirs()
        ZipFile(archiveFile).use { zip ->
            val rootCanonical = unpackedDir.canonicalFile.toPath()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val target = File(unpackedDir, entry.name)
                if (!target.canonicalFile.toPath().startsWith(rootCanonical)) {
                    throw GradleException("Refusing unsafe zip entry in MEGA toolkit: ${entry.name}")
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }
        }
        logger.lifecycle("Verified MEGA toolkit archive ($assetName) SHA-256=$expectedSha256")
    }
}
