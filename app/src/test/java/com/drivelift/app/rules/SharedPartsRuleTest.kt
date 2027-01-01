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

    @Test
    fun webViewsAreBuiltOnlyInTheSharedSignInAndPageReaderFiles() {
        assertEquals(
            "Build sign-in web views only through SignInWebView / SignInPlainActivity; off-screen readers live in IgPageReader / FbPageReader",
            setOf(
                "com/drivelift/app/feature/savelink/SocialSignIn.kt",
                "com/drivelift/app/feature/savelink/SignInPlainActivity.kt",
                "com/drivelift/app/feature/savelink/IgPageReader.kt",
                "com/drivelift/app/feature/savelink/FbPageReader.kt",
            ),
            filesUsing(Regex("""\bWebView\s*\(""")),
        )
    }

    @Test
    fun onlyTheSharedMoveSheetExists() {
        val legacyFiles = listOf(
            File(root, "com/drivelift/app/ui/DestinationSheet.kt"),
            File(root, "com/drivelift/app/ui/PhoneFolderSheet.kt"),
        )
        assertEquals(
            "Old move sheets must stay deleted; use ui/MoveDestinationSheet.kt (UnifiedMoveSheet)",
            emptyList<String>(),
            legacyFiles.filter { it.exists() }.map { it.name },
        )
        assertEquals(
            "Nothing in app/src/main may reference deleted move sheets",
            emptySet<String>(),
            filesUsing(Regex("""\b(DestinationSheet|PhoneFolderSheet)\b""")),
        )
        assertEquals(
            "Use UnifiedMoveSheet / MoveDestinationSheet in ui/MoveDestinationSheet.kt instead of adding another move sheet or dialog",
            setOf("com/drivelift/app/ui/MoveDestinationSheet.kt"),
            filesUsing(Regex("""\bfun\s+\w*(Move|Destination|Folder)\w*(Sheet|Dialog|Menu)\s*\(""")),
        )
    }

    @Test
    fun onlyLightFillDrawsDeterminateProgress() {
        assertEquals(
            "Old progress parts must stay deleted; use LightFillCard, LightFillBar, or LightFillIslandStrip",
            emptySet<String>(),
            filesUsing(
                Regex(
                    """\b(DotArcGauge|SegmentedGlowBar|DashboardRingGauge|DashboardHorizontalPillBar|DashboardSegmentedArc|ChargingLiquid|ChargingLiquidCard|RingSegment|ArcSegment|DownloadProgressRing|islandProgressRing)\b""",
                ),
            ),
        )
        assertEquals(
            "Use LightFillCard or LightFillBar for determinate progress instead of raw Material progress indicators",
            emptySet<String>(),
            filesUsing(Regex("""\b(LinearProgressIndicator|CircularProgressIndicator)\s*\([^)]*progress\s*=""")),
        )
    }

    /** Drops // and block comments, so a note that names a call is not taken for the call. */
    private fun String.withoutComments(): String =
        replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), "")
            .lines().joinToString("\n") { line -> line.substringBefore("//").takeIf { !line.trimStart().startsWith("*") } ?: "" }
}
