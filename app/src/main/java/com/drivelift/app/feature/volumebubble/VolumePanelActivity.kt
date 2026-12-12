package com.drivelift.app.feature.volumebubble

import android.media.AudioManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import kotlin.math.roundToInt

/**
 * The volume panel the floating bubble opens with one tap. A glass sheet with a slider for each
 * Android volume, plus quick switches for media mute and vibrate. Tapping outside closes it.
 */
class VolumePanelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val audio = getSystemService(AudioManager::class.java)
        setContent {
            DriveLiftTheme {
                VolumePanel(
                    reader = remember { AudioVolumes(audio) },
                    onClose = { finish() },
                    onNotice = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() },
                )
            }
        }
    }
}

/** What the panel reads and changes; a small seam so the panel can be drawn in tests without audio. */
interface VolumeReader {
    fun level(stream: PanelStream): Int
    fun max(stream: PanelStream): Int
    fun min(stream: PanelStream): Int
    fun set(stream: PanelStream, value: Int): Boolean
    fun mediaMuted(): Boolean
    fun toggleMediaMute()
    fun ringerMode(): Int
    fun setRingerMode(mode: Int): Boolean
}

class AudioVolumes(private val audio: AudioManager?) : VolumeReader {
    override fun level(stream: PanelStream) = audio?.getStreamVolume(stream.stream) ?: 0
    override fun max(stream: PanelStream) = audio?.getStreamMaxVolume(stream.stream) ?: 1
    override fun min(stream: PanelStream) = audio?.getStreamMinVolume(stream.stream) ?: 0
    override fun set(stream: PanelStream, value: Int) =
        runCatching { audio?.setStreamVolume(stream.stream, value, 0) }.isSuccess
    override fun mediaMuted() = audio?.isStreamMute(AudioManager.STREAM_MUSIC) ?: false
    override fun toggleMediaMute() {
        audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
    }
    override fun ringerMode() = audio?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL
    override fun setRingerMode(mode: Int) = runCatching { audio?.ringerMode = mode }.isSuccess
}

@Composable
fun VolumePanel(reader: VolumeReader, onClose: () -> Unit, onNotice: (String) -> Unit = {}) {
    val outside = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.32f))
            .clickable(interactionSource = outside, indication = null, onClick = onClose)
            .testTag("volume-panel-scrim"),
        contentAlignment = Alignment.BottomCenter,
    ) {
        GlassPanel(
            Modifier
                .navigationBarsPadding()
                .padding(Tokens.Gutter)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                // Swallow taps on the sheet itself so they do not close the panel.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .testTag("volume-panel"),
        ) {
            Column(
                Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text("Volume", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                var muted by remember { mutableStateOf(reader.mediaMuted()) }
                var ringer by remember { mutableIntStateOf(reader.ringerMode()) }
                Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Small)) {
                    FilterChip(
                        selected = muted,
                        onClick = {
                            reader.toggleMediaMute()
                            muted = reader.mediaMuted()
                            onNotice(if (muted) "Media muted" else "Media unmuted")
                        },
                        label = { Text(if (muted) "Media muted" else "Mute media") },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-panel-mute"),
                    )
                    FilterChip(
                        selected = ringer == AudioManager.RINGER_MODE_VIBRATE,
                        onClick = {
                            val next = nextRingerMode(ringer)
                            if (reader.setRingerMode(next)) {
                                ringer = reader.ringerMode()
                                onNotice(if (ringer == AudioManager.RINGER_MODE_VIBRATE) "Vibrate on" else "Ringer on")
                            } else {
                                onNotice("Android did not let DriveLift change the ringer while Do Not Disturb is on.")
                            }
                        },
                        label = { Text("Vibrate") },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-panel-vibrate"),
                    )
                }
                PanelStream.entries.forEach { stream ->
                    StreamSlider(stream, reader, muted = stream == PanelStream.MEDIA && muted)
                }
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.End).heightIn(min = Tokens.TouchTarget).testTag("volume-panel-close"),
                ) { Text("Done") }
            }
        }
    }
}

@Composable
private fun StreamSlider(stream: PanelStream, reader: VolumeReader, muted: Boolean) {
    val min = reader.min(stream)
    val max = reader.max(stream).coerceAtLeast(min + 1)
    var value by remember(stream) { mutableIntStateOf(reader.level(stream)) }
    Column(Modifier.fillMaxWidth().testTag("volume-row-${stream.name.lowercase()}")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stream.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                if (muted) "Muted" else "${value - min} of ${max - min}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { v ->
                val next = v.roundToInt().coerceIn(min, max)
                if (next != value && reader.set(stream, next)) value = reader.level(stream)
            },
            valueRange = min.toFloat()..max.toFloat(),
            steps = (max - min - 1).coerceAtLeast(0),
            modifier = Modifier.semantics { contentDescription = "${stream.label} volume" },
        )
    }
}
