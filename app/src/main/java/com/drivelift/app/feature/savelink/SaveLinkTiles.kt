package com.drivelift.app.feature.savelink

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.drivelift.app.data.MediaItem
import com.drivelift.app.feature.cockpit.ui.DownloadIslandModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/** Pure rules for turning a pixel size into the short label shown on a video tile ("1080p"). */
object ResolutionLabel {
    /**
     * The short side in pixels followed by "p": 1920x1080 and 1080x1920 are both "1080p". Null when either side is unknown,
     * so nothing is drawn instead of a wrong label.
     */
    fun of(width: Int, height: Int): String? {
        if (width <= 0 || height <= 0) return null
        return "${minOf(width, height)}p"
    }

    /** The long form for the details card: "1920x1080 (1080p)". */
    fun detail(width: Int, height: Int): String? =
        of(width, height)?.let { "${width}x$height ($it)" }
}

/** What a tile in the Save to DriveLift grid is showing. */
enum class TileKind { SAVED, SAVING, WAITING, FAILED, CANCELLED }

/** What tapping a tile does. */
enum class TapAction { TOGGLE_SELECTION, OPEN_VIEWER, SHOW_DETAILS }

/** Everything a tile draws, worked out once from the download row so it can be tested without a screen. */
data class TileContent(
    val kind: TileKind,
    /** 0..1 while saving with a known total; null when the size is not known (or not saving). */
    val progress: Float?,
    val isVideo: Boolean,
    val durationMs: Long,
    /** "1080p" and so on, for a video whose size is known. */
    val resolution: String?,
    /** The saved picture or video frame to load; null for a placeholder. */
    val thumbnail: String?,
    /** What TalkBack reads for the tile. */
    val description: String,
    /**
     * The live speed of a saving file, for example "1.3 MB/s", the same figure the island shows;
     * null while it is not saving or the speed is not known yet (owner report, 16 December 2026).
     */
    val speedText: String? = null,
    /** A saved file kept in the encrypted vault: no picture is shown outside the vault, only a lock. */
    val inVault: Boolean = false,
)

object SaveTiles {
    private val videoNameExtensions = setOf("mp4", "mov", "webm", "m4v", "mkv", "3gp")

    fun kindOf(status: String): TileKind = when (status) {
        DownloadStatus.SAVED.name -> TileKind.SAVED
        DownloadStatus.DOWNLOADING.name -> TileKind.SAVING
        DownloadStatus.QUEUED.name -> TileKind.WAITING
        DownloadStatus.FAILED.name -> TileKind.FAILED
        else -> TileKind.CANCELLED
    }

    /** True for a video: by its type, or (before the server has answered) by its link or file name. */
    fun isVideo(item: DownloadEntity): Boolean {
        SaveLinkModel.mediaKindOf(item.mime)?.let { return it == MediaKind.VIDEO }
        if (SaveLinkModel.classify(item.source) == LinkKind.VIDEO) return true
        return item.name.substringAfterLast('.', "").lowercase(Locale.ROOT) in videoNameExtensions
    }

    /**
     * @param media the saved file's entry in the phone's media list, when it is listed (gives the duration and a picture address)
     * @param readSize a size read from the saved file for an older item that has none stored
     */
    fun content(
        item: DownloadEntity,
        progress: SaveProgress.State,
        media: MediaItem?,
        readSize: Pair<Int, Int>? = null,
    ): TileContent {
        val kind = kindOf(item.status)
        val video = media?.isVideo ?: isVideo(item)
        val speed = if (kind == TileKind.SAVING && progress.id == item.id && progress.bytesPerSecond > 0) {
            DownloadIslandModel.rateText(progress.bytesPerSecond)
        } else null
        val fraction = if (kind == TileKind.SAVING) {
            val live = progress.id == item.id
            val total = if (live && progress.total > 0) progress.total else item.total
            val bytes = if (live) progress.bytes else item.bytes
            if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else null
        } else null
        val width = if (item.width > 0 && item.height > 0) item.width else readSize?.first ?: 0
        val height = if (item.width > 0 && item.height > 0) item.height else readSize?.second ?: 0
        val resolution = if (video) ResolutionLabel.of(width, height) else null
        val inVault = kind == TileKind.SAVED && SaveVaultRule.isVaultUri(item.savedUri)
        val thumbnail = if (kind == TileKind.SAVED && !inVault) media?.uri?.toString() ?: item.savedUri else null
        val noun = if (video) "video" else "picture"
        val description = buildString {
            append(item.name).append(", ").append(noun)
            if (resolution != null) append(", ").append(resolution)
            append(
                when (kind) {
                    TileKind.SAVED -> if (inVault) ", saved in the vault" else ", saved"
                    TileKind.SAVING -> (if (fraction != null) ", saving, ${(fraction * 100).toInt()} percent" else ", saving") +
                        (speed?.let { ", at $it" } ?: "")
                    TileKind.WAITING -> ", waiting"
                    TileKind.FAILED -> ", could not be saved"
                    TileKind.CANCELLED -> ", cancelled"
                },
            )
        }
        return TileContent(
            kind = kind,
            progress = fraction,
            isVideo = video,
            durationMs = if (kind == TileKind.SAVED && video) media?.durationMs ?: 0L else 0L,
            resolution = resolution,
            thumbnail = thumbnail,
            description = description,
            speedText = speed,
            inVault = inVault,
        )
    }

    /** A finished item opens in the viewer; any other opens its details card; while selecting a tap toggles. */
    fun tapAction(item: DownloadEntity, selecting: Boolean): TapAction = when {
        selecting -> TapAction.TOGGLE_SELECTION
        item.status == DownloadStatus.SAVED.name -> TapAction.OPEN_VIEWER
        else -> TapAction.SHOW_DETAILS
    }

    /** Statuses the list can remove (the repository only deletes these). */
    val REMOVABLE = setOf(DownloadStatus.SAVED.name, DownloadStatus.FAILED.name, DownloadStatus.CANCELLED.name)

    /** The size to show in the details card. */
    fun sizeDetail(item: DownloadEntity, readSize: Pair<Int, Int>? = null): String? {
        val w = if (item.width > 0 && item.height > 0) item.width else readSize?.first ?: 0
        val h = if (item.width > 0 && item.height > 0) item.height else readSize?.second ?: 0
        return ResolutionLabel.detail(w, h)
    }

    /** Reads a saved video's pixel size from the file. Null when it cannot be read. */
    suspend fun readVideoSize(context: Context, savedUri: String): Pair<Int, Int>? = withContext(Dispatchers.IO) {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, Uri.parse(savedUri))
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val turned = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (w <= 0 || h <= 0) null else if (turned == 90 || turned == 270) h to w else w to h
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
