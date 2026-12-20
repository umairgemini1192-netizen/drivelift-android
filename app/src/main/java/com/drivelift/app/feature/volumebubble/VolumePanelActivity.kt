package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import kotlin.math.roundToInt

/**
 * The volume panel the floating bubble opens with one tap. A glass sheet with a slider for each
 * Android volume, quick switches for media mute and vibrate, and screen brightness with Auto, 50%,
 * 80% and 90% (owner request, 14 December 2026). Tapping outside closes it.
 */
class VolumePanelActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val autoClose = Runnable { finish() }

    /** Bumped on every volume, mute or ringer change, so the sliders follow the volume keys. */
    private val changes = mutableIntStateOf(0)
    private var closesByItself = false
    private var soundReceiver: BroadcastReceiver? = null

    override fun onResume() {
        super.onResume()
        isOpen = true
        shown = this
    }

    override fun onPause() {
        isOpen = false
        if (shown === this) shown = null
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_FROM_KEYS, false)) {
            closesByItself = true
            keepOpenAWhile()
        }
    }

    /** Once touched, the panel stays until it is closed, as when the bubble opens it. */
    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (closesByItself) {
            closesByItself = false
            handler.removeCallbacks(autoClose)
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun keepOpenAWhile() {
        handler.removeCallbacks(autoClose)
        if (closesByItself) handler.postDelayed(autoClose, VolumeKeyRules.PANEL_CLOSE_AFTER_MS)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_CLOSES_BY_ITSELF, closesByItself)
    }

    override fun onDestroy() {
        handler.removeCallbacks(autoClose)
        soundReceiver?.let { runCatching { unregisterReceiver(it) } }
        soundReceiver = null
        super.onDestroy()
    }

    companion object {
        /** Set when the volume keys opened the panel: it then closes by itself unless touched. */
        const val EXTRA_FROM_KEYS = "com.drivelift.app.volumepanel.FROM_KEYS"

        private const val STATE_CLOSES_BY_ITSELF = "closes_by_itself"
        private const val STREAM_MUTE_CHANGED_ACTION = "android.media.STREAM_MUTE_CHANGED_ACTION"

        /** True while the panel is in front, so its own sliders never reopen it. */
        @Volatile
        var isOpen: Boolean = false
            private set

        @Volatile
        private var shown: VolumePanelActivity? = null

        /**
         * A volume key was pressed while the panel shows. At the top or bottom of the range the
         * volume does not change, so no broadcast comes; the press still keeps a panel the keys
         * opened on screen (Codex review). A touched panel stays open regardless.
         */
        fun onVolumeKeyPressed() {
            val panel = shown ?: return
            panel.runOnUiThread { panel.keepOpenAWhile() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val audio = getSystemService(AudioManager::class.java)
        // A fresh launch by the keys closes by itself; after a rotation the panel keeps the state
        // it had, so a panel the owner touched stays open (Codex review).
        closesByItself = savedInstanceState?.getBoolean(STATE_CLOSES_BY_ITSELF)
            ?: (intent?.getBooleanExtra(EXTRA_FROM_KEYS, false) == true)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                changes.intValue++
                keepOpenAWhile()
            }
        }
        val filter = IntentFilter().apply {
            addAction(VolumeKeyRules.VOLUME_CHANGED_ACTION)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(STREAM_MUTE_CHANGED_ACTION)
        }
        if (runCatching { ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_EXPORTED) }.isSuccess) {
            soundReceiver = receiver
        }
        keepOpenAWhile()
        setContent {
            DriveLiftTheme {
                VolumePanel(
                    reader = remember { AudioVolumes(audio, getSystemService(android.app.NotificationManager::class.java)) },
                    brightness = remember { SystemBrightness(applicationContext) },
                    onAllowBrightness = {
                        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                        runCatching { startActivity(intent) }
                            .onFailure { Toast.makeText(this, "Android has no screen to allow this here.", Toast.LENGTH_SHORT).show() }
                    },
                    onClose = { finish() },
                    onNotice = { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() },
                    changes = changes.intValue,
                    onAllowSilent = {
                        runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                            .onFailure { Toast.makeText(this, "Android has no screen to allow this here.", Toast.LENGTH_SHORT).show() }
                    },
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

    /** True when Android lets DriveLift turn on silent mode (Do Not Disturb access is allowed). */
    fun canSilence(): Boolean = true
}

/**
 * Screen brightness, read and set through Android's system settings. Setting it needs the
 * Modify system settings permission, which the owner allows once on Android's own screen.
 */
interface BrightnessControl {
    fun canWrite(): Boolean
    fun isAuto(): Boolean

    /** The level as the percentage Android's own brightness slider shows. */
    fun percent(): Int
    fun setAuto(): Boolean
    fun setPercent(percent: Int): Boolean
}

class SystemBrightness(private val context: Context) : BrightnessControl {
    private val resolver get() = context.contentResolver
    override fun canWrite() = Settings.System.canWrite(context)
    override fun isAuto() = runCatching {
        Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE) == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC
    }.getOrDefault(false)
    override fun percent() = runCatching {
        BrightnessCurve.percentFor(Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS))
    }.getOrDefault(50)
    override fun setAuto() = canWrite() && runCatching {
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC)
    }.getOrDefault(false)
    override fun setPercent(percent: Int) = canWrite() && runCatching {
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL) &&
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, BrightnessCurve.settingFor(percent))
    }.getOrDefault(false)
}

class AudioVolumes(
    private val audio: AudioManager?,
    private val notifications: android.app.NotificationManager? = null,
) : VolumeReader {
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
    override fun setRingerMode(mode: Int) = runCatching { audio?.ringerMode = mode }.isSuccess &&
        (audio == null || audio.ringerMode == mode)
    override fun canSilence() = notifications?.isNotificationPolicyAccessGranted ?: false
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun VolumePanel(
    reader: VolumeReader,
    onClose: () -> Unit,
    onNotice: (String) -> Unit = {},
    brightness: BrightnessControl? = null,
    onAllowBrightness: () -> Unit = {},
    changes: Int = 0,
    /** Opens Android's Do Not Disturb access screen, which Silent needs. */
    onAllowSilent: () -> Unit = {},
) {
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
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium),
                verticalArrangement = Arrangement.spacedBy(Tokens.Small),
            ) {
                Text("Volume", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                var muted by remember { mutableStateOf(reader.mediaMuted()) }
                var ringer by remember { mutableIntStateOf(reader.ringerMode()) }
                // The volume keys and other apps change volumes while the panel shows.
                LaunchedEffect(changes) {
                    muted = reader.mediaMuted()
                    ringer = reader.ringerMode()
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                    verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
                ) {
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
                                onNotice(ringerNotice(ringer))
                            } else {
                                onNotice("Android did not let DriveLift change the ringer while Do Not Disturb is on.")
                            }
                        },
                        label = { Text("Vibrate") },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-panel-vibrate"),
                    )
                    FilterChip(
                        selected = ringer == AudioManager.RINGER_MODE_SILENT,
                        onClick = {
                            if (!reader.canSilence()) {
                                // Android only lets an app with Do Not Disturb access turn sound and vibration off.
                                onNotice(SILENT_NEEDS_ACCESS)
                                onAllowSilent()
                            } else if (reader.setRingerMode(silentTap(ringer))) {
                                ringer = reader.ringerMode()
                                onNotice(ringerNotice(ringer))
                            } else {
                                ringer = reader.ringerMode()
                                onNotice("Android did not let DriveLift turn on silent mode.")
                            }
                        },
                        label = { Text("Silent") },
                        // The crossed bell, as on the Pixel lock screen's own silent shortcut.
                        leadingIcon = {
                            Icon(
                                androidx.compose.material.icons.Icons.Outlined.NotificationsOff,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                        modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-panel-silent"),
                    )
                }
                PanelStream.entries.forEach { stream ->
                    StreamSlider(stream, reader, muted = stream == PanelStream.MEDIA && muted, changes = changes)
                }
                if (brightness != null) BrightnessRow(brightness, onAllowBrightness, onNotice)
                TextButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.End).heightIn(min = Tokens.TouchTarget).testTag("volume-panel-close"),
                ) { Text("Done") }
            }
        }
    }
}

@Composable
private fun StreamSlider(stream: PanelStream, reader: VolumeReader, muted: Boolean, changes: Int = 0) {
    val min = reader.min(stream)
    val max = reader.max(stream).coerceAtLeast(min + 1)
    var value by remember(stream) { mutableIntStateOf(reader.level(stream)) }
    LaunchedEffect(changes) { value = reader.level(stream) }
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

/** What a tap on the brightness row does, kept apart from the screen so it can be tested plainly. */
internal object BrightnessTap {
    const val REFUSED = "Android did not let DriveLift change the brightness."

    /**
     * Without "Modify system settings" a tap only asks for it ([onAllow]) and changes nothing, and
     * returns false. Otherwise it applies [change], says so when Android refuses, and returns true.
     */
    fun run(control: BrightnessControl, onAllow: () -> Unit, onNotice: (String) -> Unit, change: () -> Boolean): Boolean {
        if (!control.canWrite()) {
            onAllow()
            return false
        }
        if (!change()) onNotice(REFUSED)
        return true
    }
}

/**
 * Brightness: the level, a slider, and Auto, 50%, 80% and 90%. Until the owner allows DriveLift
 * to change system settings, a tap on any of them opens Android's screen for that, and the row
 * says why. The row reads the setting again whenever the panel comes back to the front.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun BrightnessRow(control: BrightnessControl, onAllow: () -> Unit, onNotice: (String) -> Unit) {
    var canWrite by remember { mutableStateOf(control.canWrite()) }
    var auto by remember { mutableStateOf(control.isAuto()) }
    var percent by remember { mutableIntStateOf(control.percent()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        canWrite = control.canWrite()
        auto = control.isAuto()
        percent = control.percent()
    }
    fun setBrightness(change: () -> Boolean) {
        if (!BrightnessTap.run(control, onAllow, onNotice, change)) return
        auto = control.isAuto()
        percent = control.percent()
    }
    Column(Modifier.fillMaxWidth().testTag("volume-row-brightness"), verticalArrangement = Arrangement.spacedBy(Tokens.Tiny)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Brightness", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                BrightnessCurve.label(auto, percent),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("volume-brightness-level"),
            )
        }
        Slider(
            value = percent.toFloat(),
            onValueChange = { v ->
                val next = v.roundToInt().coerceIn(1, 100)
                if (next != percent || auto) setBrightness { control.setPercent(next) }
            },
            valueRange = 1f..100f,
            modifier = Modifier.semantics { contentDescription = "Screen brightness" }.testTag("volume-brightness-slider"),
        )
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Tiny),
        ) {
            FilterChip(
                selected = auto,
                onClick = { setBrightness { control.setAuto() } },
                label = { Text("Auto") },
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-brightness-auto"),
            )
            BrightnessCurve.PRESETS.forEach { preset ->
                FilterChip(
                    selected = !auto && percent == preset,
                    onClick = { setBrightness { control.setPercent(preset) } },
                    label = { Text("$preset%") },
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-brightness-$preset"),
                )
            }
        }
        if (!canWrite) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    "Allow DriveLift to modify system settings to change brightness.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onAllow,
                    modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("volume-brightness-allow"),
                ) { Text("Allow") }
            }
        }
    }
}
