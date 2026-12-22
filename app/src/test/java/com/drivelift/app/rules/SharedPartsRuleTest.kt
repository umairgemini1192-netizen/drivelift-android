package com.drivelift.app.rules

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Owner rule (20 December 2026): every feature uses the app's shared parts. A second media player
 * or a second Drive uploader fails here. Extend the shared part instead of adding a file below;
 * the table of shared parts is in AGENTS.md.
 */
class SharedPartsRuleTest {
    private val root = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private val sources: Map<String, String> by lazy {
        root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .associate { it.relativeTo(root).invariantSeparatorsPath to it.readText() }
    }

    private fun filesUsing(pattern: Regex): Set<String> =
        sources.filter { (_, text) -> pattern.containsMatchIn(text.withoutComments()) }.keys

    @Test
    fun theSourcesAreFound() {
        assertTrue("no Kotlin sources under $root", sources.size > 50)
    }

    @Test
    fun mediaIsPlayedOnlyByTheSharedPlayers() {
        assertEquals(
            "Play video with VideoPlayer (ui/DriveVideo.kt) and audio with AudioPlayerView (ui/SharedAudioPlayer.kt)",
            setOf(
                "com/drivelift/app/ui/DriveVideo.kt",
                "com/drivelift/app/ui/SharedAudioPlayer.kt",
            ),
            filesUsing(Regex("""ExoPlayer\.Builder\s*\(""")),
        )
        assertEquals(
            "No other player kinds: use the shared players",
            emptySet<String>(),
            filesUsing(Regex("""\bMediaPlayer\s*\(|\bVideoView\b|\bPlayerView\b""")),
        )
    }

    @Test
    fun driveUploadsGoOnlyThroughTheTransfersQueue() {
        assertEquals(
            "Upload to Drive through the Transfers queue (TransferRepository.enqueue or enqueueRows, then TransferWorker)",
            setOf("com/drivelift/app/transfer/TransferWorker.kt"),
            filesUsing(Regex("""\.(startUpload|uploadFrom|uploadStream)\s*\(""")),
        )
    }

    @Test
    fun onlyTheSharedViewersDrawPdfPages() {
        assertEquals(
            "Show PDFs with PdfDocumentView (ui/InAppFileViewer.kt); text reading for search is not a viewer",
            setOf(
                "com/drivelift/app/ui/InAppFileViewer.kt",
                "com/drivelift/app/feature/intelligence/ocr/DocumentExtraction.kt",
            ),
            filesUsing(Regex("""\bPdfRenderer\s*\(""")),
        )
    }

    /** Drops // and block comments, so a note that names a call is not taken for the call. */
    private fun String.withoutComments(): String =
        replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().joinToString("\n") { line -> line.substringBefore("//").takeIf { !line.trimStart().startsWith("*") } ?: "" }
}
