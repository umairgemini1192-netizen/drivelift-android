package com.drivelift.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** In-app viewers (owner request, 10 December 2026): which files open where, and the readers. */
class InAppFilesTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun documentsTextAudioAndZipsHaveAViewer() {
        assertEquals(InAppViewerKind.PDF, inAppViewerKind("Packing list.pdf", "application/pdf"))
        assertEquals(InAppViewerKind.PDF, inAppViewerKind("scan.PDF", ""))
        assertEquals(InAppViewerKind.ZIP, inAppViewerKind("Backup.zip", "application/zip"))
        assertEquals(InAppViewerKind.ZIP, inAppViewerKind("Backup.zip", "application/octet-stream"))
        assertEquals(InAppViewerKind.AUDIO, inAppViewerKind("Voice note.m4a", "audio/mp4"))
        assertEquals(InAppViewerKind.AUDIO, inAppViewerKind("song.flac", ""))
        assertEquals(InAppViewerKind.TEXT, inAppViewerKind("notes.txt", "text/plain"))
        assertEquals(InAppViewerKind.TEXT, inAppViewerKind("config.json", "application/json"))
        assertEquals(InAppViewerKind.TEXT, inAppViewerKind("data.csv", "text/csv; charset=utf-8"))
        assertEquals(InAppViewerKind.TEXT, inAppViewerKind("app.log", ""))
        assertEquals(InAppViewerKind.TEXT, inAppViewerKind("Main.kt", "application/octet-stream"))
    }

    @Test
    fun photosVideosOfficeFilesAndOtherArchivesHaveNone() {
        assertNull(inAppViewerKind("Scan_0042.jpg", "image/jpeg"))
        assertNull(inAppViewerKind("Trip.mp4", "video/mp4"))
        // A .ts file is a video stream more often than TypeScript, so it is never read as text.
        assertNull(inAppViewerKind("clip.ts", "video/mp2t"))
        assertNull(inAppViewerKind("clip.ts", ""))
        assertNull(inAppViewerKind("Budget.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        assertNull(inAppViewerKind("Contract.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"))
        assertNull(inAppViewerKind("Backup.7z", "application/x-7z-compressed"))
        assertNull(inAppViewerKind("app.apk", "application/vnd.android.package-archive"))
        assertNull(inAppViewerKind("noextension", ""))
    }

    @Test
    fun textIsDecodedAsUtf8WithBomAndWindowsLineEndingsDropped() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "first\r\nsecond café\r\n\r\nlast\r\n".toByteArray(Charsets.UTF_8)
        val preview = textPreviewOf(bytes, bytes.size.toLong())
        assertFalse(preview.binary)
        assertFalse(preview.truncated)
        assertEquals(listOf("first", "second café", "", "last"), preview.lines)
    }

    @Test
    fun invalidUtf8ShowsAReplacementInsteadOfFailing() {
        val bytes = "ok ".toByteArray() + byteArrayOf(0xC3.toByte()) + " end".toByteArray()
        val preview = textPreviewOf(bytes, bytes.size.toLong())
        assertFalse(preview.binary)
        assertEquals(1, preview.lines.size)
        assertTrue(preview.lines[0].startsWith("ok "))
        assertTrue(preview.lines[0].endsWith(" end"))
    }

    @Test
    fun aZeroByteNearTheStartMarksTheFileAsNotText() {
        val bytes = "PK".toByteArray() + ByteArray(20)
        val preview = textPreviewOf(bytes, bytes.size.toLong())
        assertTrue(preview.binary)
        assertTrue(preview.lines.isEmpty())
    }

    @Test
    fun anEmptyFileHasNoLines() {
        val preview = textPreviewOf(ByteArray(0), 0L)
        assertFalse(preview.binary)
        assertTrue(preview.lines.isEmpty())
        assertFalse(preview.truncated)
    }

    @Test
    fun longLinesAreSplitAndAFinalLineBreakAddsNoEmptyLine() {
        assertEquals(listOf("abcd", "efgh", "ij", "k"), textViewerLines("abcdefghij\nk\n", maxLineChars = 4))
        assertEquals(listOf("a", ""), textViewerLines("a\n\n"))
        assertTrue(textViewerLines("").isEmpty())
    }

    @Test
    fun aLargeFileIsReadOnlyUpToTheLimitAndSaysSo() {
        val file = temp.newFile("big.log")
        file.writeText((1..400).joinToString("\n") { "line $it" })
        val preview = readTextPreview(file, maxBytes = 64)
        assertTrue(preview.truncated)
        assertEquals(file.length(), preview.totalBytes)
        assertEquals("line 1", preview.lines.first())
        assertTrue(preview.lines.joinToString("\n").length <= 64)

        val whole = readTextPreview(file)
        assertFalse(whole.truncated)
        assertEquals(400, whole.lines.size)
        assertEquals("line 400", whole.lines.last())
    }

    @Test
    fun aZipOnThePhoneIsListedFromTheFileWithFoldersFirst() {
        val file = File(temp.root, "photos.zip")
        ZipOutputStream(file.outputStream()).use { zos ->
            zos.putNextEntry(ZipEntry("b.txt")); zos.write("hello".toByteArray()); zos.closeEntry()
            zos.putNextEntry(ZipEntry("Album/")); zos.closeEntry()
            zos.putNextEntry(ZipEntry("Album/a.jpg")); zos.write(ByteArray(300)); zos.closeEntry()
            zos.putNextEntry(ZipEntry("A.txt")); zos.write("x".toByteArray()); zos.closeEntry()
        }
        val result = ZipBrowse.list(fileZipSource(file))
        assertTrue("Expected a listing, got $result", result is ZipListResult.Listed)
        val rows = zipViewerRows((result as ZipListResult.Listed).entries)
        assertEquals(listOf("Album", "A.txt", "Album/a.jpg", "b.txt"), rows.map { it.path })
        assertTrue(rows[0].isDirectory)
        assertEquals(300L, rows.first { it.path == "Album/a.jpg" }.size)
        assertEquals(5L, rows.first { it.path == "b.txt" }.size)
    }

    @Test
    fun aFileThatIsNotAZipIsRefusedNotCrashed() {
        val file = temp.newFile("fake.zip")
        file.writeBytes(ByteArray(512) { it.toByte() })
        assertTrue(ZipBrowse.list(fileZipSource(file)) is ZipListResult.Refused)
    }

    @Test
    fun pdfPagesAreDrawnSharperThanTheScreenButCapped() {
        assertEquals(1_080, pdfRenderWidthPx(720))
        assertEquals(1_800, pdfRenderWidthPx(1_440))
        assertEquals(1, pdfRenderWidthPx(0))
        // A4 portrait (595 x 842 pt) drawn 1000 px wide.
        assertEquals(1_415, pdfPageHeightPx(1_000, 595, 842))
        // Landscape and broken sizes.
        assertEquals(500, pdfPageHeightPx(1_000, 842, 421))
        assertEquals(1_000, pdfPageHeightPx(1_000, 0, 842))
    }
}
