package com.drivelift.app.data

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * The kinds of file DriveLift opens in its own document viewer (owner request, 10 December 2026:
 * "every type of file or media should open in the app"). Photos and videos have their own viewers
 * and are not listed here. Anything else (Office files, APKs, other archives) keeps its details
 * card and opens in another app on request.
 */
enum class InAppViewerKind { PDF, TEXT, AUDIO, ZIP }

private val TEXT_EXTENSIONS = setOf(
    "txt", "text", "md", "markdown", "log", "json", "xml", "csv", "tsv", "yaml", "yml", "ini", "cfg",
    "conf", "properties", "toml", "kt", "kts", "java", "py", "js", "jsx", "tsx", "html", "htm", "css",
    "scss", "sh", "bat", "ps1", "sql", "gradle", "c", "h", "cpp", "hpp", "cs", "go", "rs", "swift",
    "rb", "php", "srt", "vtt", "env", "nfo",
)

private val AUDIO_EXTENSIONS = setOf(
    "mp3", "m4a", "aac", "wav", "ogg", "oga", "opus", "flac", "amr", "3ga", "mid", "midi",
)

private val TEXT_MIME_TYPES = setOf(
    "application/json",
    "application/xml",
    "application/javascript",
    "application/x-javascript",
    "application/x-sh",
    "application/sql",
    "application/x-yaml",
    "application/yaml",
    "application/toml",
    "application/x-subrip",
)

private val ZIP_MIME_TYPES = setOf("application/zip", "application/x-zip-compressed")

/**
 * Which in-app viewer opens a file named [name] with type [mimeType], or null when DriveLift has
 * no viewer of its own for it. A photo or video type is always null here, so a `.ts` video or an
 * `.mp4` is never read as text. The type wins over the name; the name decides only when the type
 * is blank or generic.
 */
fun inAppViewerKind(name: String, mimeType: String): InAppViewerKind? {
    val mime = mimeType.lowercase().substringBefore(';').trim()
    if (mime.startsWith("image/") || mime.startsWith("video/")) return null
    val ext = fileExtensionLower(name)
    return when {
        mime == "application/pdf" || ext == "pdf" -> InAppViewerKind.PDF
        mime in ZIP_MIME_TYPES || ext == "zip" -> InAppViewerKind.ZIP
        mime.startsWith("audio/") || ext in AUDIO_EXTENSIONS -> InAppViewerKind.AUDIO
        mime.startsWith("text/") || mime in TEXT_MIME_TYPES || ext in TEXT_EXTENSIONS -> InAppViewerKind.TEXT
        else -> null
    }
}

/** The text viewer reads at most this much of a file, so a huge log cannot exhaust memory. */
const val TEXT_VIEWER_MAX_BYTES = 1024 * 1024

/** A line longer than this is shown in pieces, so one minified line cannot stall the list. */
const val TEXT_VIEWER_MAX_LINE_CHARS = 2_000

/** What the text viewer shows: the lines read, and whether the file had more than was read. */
data class TextPreview(
    val lines: List<String>,
    val truncated: Boolean,
    val totalBytes: Long,
    /** True when the bytes are not text (a zero byte near the start), so nothing is shown. */
    val binary: Boolean,
)

/** Reads the start of [file] for the text viewer. See [textPreviewOf]. */
fun readTextPreview(file: File, maxBytes: Int = TEXT_VIEWER_MAX_BYTES): TextPreview =
    readTextPreview(FileInputStream(file), file.length().coerceAtLeast(0L), maxBytes)

/** Reads the start of [input] (closed here), a file of [totalBytes], for the text viewer. */
fun readTextPreview(input: InputStream, totalBytes: Long, maxBytes: Int = TEXT_VIEWER_MAX_BYTES): TextPreview {
    val bytes = input.use { readUpTo(it, maxBytes) }
    return textPreviewOf(bytes, totalBytes)
}

/**
 * Turns the first bytes of a file into lines. Text is decoded as UTF-8 with any byte order mark
 * dropped; a byte that is not valid UTF-8 shows as the replacement character instead of failing.
 * Windows line endings are dropped, and a line longer than [TEXT_VIEWER_MAX_LINE_CHARS] is split.
 */
fun textPreviewOf(bytes: ByteArray, totalBytes: Long): TextPreview {
    val truncated = totalBytes > bytes.size
    val sniff = minOf(bytes.size, 8 * 1024)
    for (i in 0 until sniff) {
        if (bytes[i] == 0.toByte()) {
            return TextPreview(emptyList(), truncated, totalBytes, binary = true)
        }
    }
    val start = if (
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
    ) 3 else 0
    val decoder = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    val text = decoder.decode(ByteBuffer.wrap(bytes, start, bytes.size - start)).toString()
    return TextPreview(textViewerLines(text), truncated, totalBytes, binary = false)
}

/** Splits [text] into display lines: one per line of the file, long lines cut into pieces. */
fun textViewerLines(text: String, maxLineChars: Int = TEXT_VIEWER_MAX_LINE_CHARS): List<String> {
    if (text.isEmpty()) return emptyList()
    val out = ArrayList<String>()
    for (raw in text.split('\n')) {
        val line = raw.removeSuffix("\r")
        if (line.length <= maxLineChars) {
            out += line
        } else {
            var i = 0
            while (i < line.length) {
                out += line.substring(i, minOf(line.length, i + maxLineChars))
                i += maxLineChars
            }
        }
    }
    // A file that ends with a line break has no empty last line.
    if (text.endsWith('\n') && out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
    return out
}

private fun readUpTo(input: InputStream, maxBytes: Int): ByteArray {
    val buffer = ByteArray(maxBytes)
    var filled = 0
    while (filled < maxBytes) {
        val n = input.read(buffer, filled, maxBytes - filled)
        if (n < 0) break
        filled += n
    }
    return if (filled == maxBytes) buffer else buffer.copyOf(filled)
}

/** A [ZipSource] that reads an archive file on the phone at any offset, without loading it whole. */
fun fileZipSource(file: File): ZipSource = object : ZipSource {
    override val length: Long = file.length()

    override fun open(offset: Long): InputStream {
        val stream = FileInputStream(file)
        try {
            stream.channel.position(offset)
        } catch (e: Exception) {
            stream.close()
            throw e
        }
        return BufferedInputStream(stream, 64 * 1024)
    }
}

/** One row of the ZIP viewer: an entry's path in the archive, whether it is a folder, and its size. */
data class ZipViewerRow(val path: String, val isDirectory: Boolean, val size: Long)

/** The archive's entries for the ZIP viewer, folders first, then files, each in path order. */
fun zipViewerRows(entries: List<ZipEntryInfo>): List<ZipViewerRow> =
    entries
        .map { ZipViewerRow(it.path.trimEnd('/'), it.isDirectory, it.size) }
        .filter { it.path.isNotEmpty() }
        .sortedWith(compareBy<ZipViewerRow>({ !it.isDirectory }, { it.path.lowercase() }))

/**
 * Width in pixels a PDF page is drawn at for a viewer [viewportWidthPx] wide. Pages are drawn
 * sharper than the screen so pinch zoom stays readable, but never wider than [maxPx], which keeps
 * one page's bitmap a few megabytes.
 */
fun pdfRenderWidthPx(viewportWidthPx: Int, maxPx: Int = 1_800): Int =
    (viewportWidthPx * 3 / 2).coerceIn(1, maxPx)

/** Height in pixels of a page [pageWidthPt] by [pageHeightPt] drawn [widthPx] wide. */
fun pdfPageHeightPx(widthPx: Int, pageWidthPt: Int, pageHeightPt: Int): Int =
    if (pageWidthPt <= 0 || pageHeightPt <= 0) widthPx
    else ((widthPx.toLong() * pageHeightPt) / pageWidthPt).toInt().coerceAtLeast(1)
