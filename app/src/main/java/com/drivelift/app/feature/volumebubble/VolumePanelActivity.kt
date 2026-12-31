package com.drivelift.app.feature.volumebubble

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.MotionKit
import com.drivelift.app.ui.Tokens
import com.drivelift.app.ui.rememberCrossWindowBlur
import kotlin.math.roundToInt

/**
 * The volume panel the floating bubble opens with one tap: a level for each Android volume, quick
 * switches for media mute, vibrate and silent, and screen brightness with Auto, 50%, 80% and 90%
 * (owner request, 14 December 2026). [VolumePanel] draws it. It grows out of the shape its intent
 * carries ([PanelStart]) and flows back into it; tapping outside closes it.
 */
class VolumePanelActivity : ComponentActivity() {
    private val handler = Handler(Looper.getMainLooper())
    private val autoClose = Runnable { if (MotionKit.playEntrances) leave.value = true else finish() }

    /** Set while the panel flows back into the shape it came from; it finishes when it is there. */
    private val leave = mutableStateOf(false)
    private val start = mutableStateOf<PanelStart?>(null)
    private var glassStep = -1

    /** Bumped on every volume, mute or ringer change, so the sliders follow the volume keys. */
    private val changes = mutableIntStateOf(0)
    private var closesByItself = false
    private var soundReceiver: BroadcastReceiver? = null

    override fun onResume() {
        super.onResume()
        isOpen = true
        shown = this
        VolumeBubbleWindow.notifyPanelChanged()
    }

    override fun onPause() {
        isOpen = false
        if (shown === this) shown = null
        VolumeBubbleWindow.notifyPanelChanged()
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Asked for again while it was leaving: it comes back, from where it is asked for now.
        PanelStart.from(intent)?.let { start.value = it }
        leave.value = false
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

    override fun finish() {
        // The panel has already flowed away; Android's own page slide would play over nothing.
        val newer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        if (newer) overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        super.finish()
        @Suppress("DEPRECATION")
        if (!newer) overridePendingTransition(0, 0)
    }

    /** The bubble's place when nothing says where the panel was opened from. */
    private fun edgeStart(): PanelStart {
        val prefs = VolumeBubblePrefs(this)
        val metrics = resources.displayMetrics
        return PanelStart.pillAtEdge(
            prefs = prefs,
            density = metrics.density,
            screenWidth = metrics.widthPixels.toFloat(),
            screenHeight = metrics.heightPixels.toFloat(),
        )
    }

    /** The screen behind goes soft with the panel, in a few steps and not on every frame. */
    private fun blurBehind(shown: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val step = (shown * Tokens.Living.BLUR_STEPS).roundToInt()
        if (step == glassStep) return
        glassStep = step
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = Tokens.Cockpit.OVERLAY_BLUR_RADIUS_PX * step / Tokens.Living.BLUR_STEPS }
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

        internal fun setOpenForTest(open: Boolean) {
            isOpen = open
        }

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
        WindowCompat.setDecorFitsSystemWindows(window, false)
        start.value = PanelStart.from(intent) ?: edgeStart()
        onBackPressedDispatcher.addCallback(this) { leave.value = true }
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
                val blurs by rememberCrossWindowBlur()
                VolumePanel(
                    reader = remember { AudioVolumes(audio, getSystemService(android.app.NotificationManager::class.java)) },
                    brightness = remember { SystemBrightness(applicationContext) },
                    onAllowBrightness = {
                        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))
                        runCatching { startActivity(intent) }
                            .onFailure { Toast.makeText(this, "Android has no screen to allow this here.", Toast.LENGTH_SHORT).show() }
                    },
                    onClose = { finish() },
                    // The short ones roll in under the panel's title.
                    onNotice = { if (it.length > SHORT_NOTICE) Toast.makeText(this, it, Toast.LENGTH_LONG).show() },
                    start = start.value,
                    leave = leave.value,
                    blursBehind = blurs,
                    onMorph = ::blurBehind,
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
