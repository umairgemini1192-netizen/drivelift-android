package com.drivelift.app.data

import android.content.Context
import com.drivelift.app.drive.AccountPinStore
import com.drivelift.app.ui.DEFAULT_SKIP_SECONDS
import com.drivelift.app.ui.GridDensity
import com.drivelift.app.ui.clampSkipSeconds
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class Prefs(context: Context) : AccountPinStore {
    private val sp = context.getSharedPreferences("drivelift", Context.MODE_PRIVATE)

    private val _wifiOnly = MutableStateFlow(sp.getBoolean(KEY_WIFI, false))
    val wifiOnly: StateFlow<Boolean> = _wifiOnly

    private val _autoRemove = MutableStateFlow(sp.getBoolean(KEY_AUTO_REMOVE, true))
    val autoRemove: StateFlow<Boolean> = _autoRemove

    /**
     * Owner decision, 12 December 2026: remove verified files without a DriveLift confirmation.
     * Off by default. Only files whose Drive copy matched in size and checksum are ever removed.
     */
    private val _autoRemoveVerified = MutableStateFlow(sp.getBoolean(KEY_AUTO_REMOVE_VERIFIED, false))
    val autoRemoveVerified: StateFlow<Boolean> = _autoRemoveVerified

    private val _paused = MutableStateFlow(sp.getBoolean(KEY_PAUSED, false))
    val paused: StateFlow<Boolean> = _paused

    private val _heatHold = MutableStateFlow(sp.getBoolean(KEY_HEAT_HOLD, false))
    val heatHold: StateFlow<Boolean> = _heatHold

    private val _mobileOnce = MutableStateFlow(sp.getBoolean(KEY_MOBILE_ONCE, false))
    val mobileOnce: StateFlow<Boolean> = _mobileOnce

    /** Whether uploads may use Wi-Fi only right now. "Use mobile data for this upload" lifts that until the queue is done. */
    val isWifiNeeded: Boolean get() = wifiOnly.value && !mobileOnce.value

    private val _coolingDimmed = MutableStateFlow(sp.getBoolean(KEY_COOLING_DIMMED, false))
    val coolingDimmed: StateFlow<Boolean> = _coolingDimmed

    val coolingDimmedSetting: Int get() = sp.getInt(KEY_COOLING_DIMMED_SETTING, -1)
    val coolingOldSetting: Int get() = sp.getInt(KEY_COOLING_OLD_SETTING, -1)
    val coolingOldAuto: Boolean get() = sp.getBoolean(KEY_COOLING_OLD_AUTO, false)

    private val _gridDensity = MutableStateFlow(GridDensity.fromStored(sp.getString(KEY_GRID_DENSITY, null)))
    val gridDensity: StateFlow<GridDensity> = _gridDensity

    private val _accountEmailFlow = MutableStateFlow(sp.getString(KEY_ACCOUNT, null))

    /** [accountEmail] as it changes, so favorites follow the saved pin (issue #42). */
    val accountEmailFlow: StateFlow<String?> = _accountEmailFlow

    // Sort choice of Phone folders and of Drive folders, each kept across restarts (issue #36).
    private val _phoneSort = MutableStateFlow(FileSort.fromStored(sp.getString(KEY_PHONE_SORT, null), FileSort.PHONE_DEFAULT))
    val phoneSort: StateFlow<FileSort> = _phoneSort
    private val _driveSort = MutableStateFlow(FileSort.fromStored(sp.getString(KEY_DRIVE_SORT, null), FileSort.DRIVE_DEFAULT))
    val driveSort: StateFlow<FileSort> = _driveSort

    // Fit or Fill for the video player, kept across videos and restarts. A fresh install opens
    // videos in Fill (the picture fills the screen); More > Fit / Fill changes it for every video.
    private val _videoFill = MutableStateFlow(sp.getBoolean(KEY_VIDEO_FILL, DEFAULT_VIDEO_FILL))
    val videoFill: StateFlow<Boolean> = _videoFill

    fun setVideoFill(value: Boolean) {
        sp.edit().putBoolean(KEY_VIDEO_FILL, value).apply()
        _videoFill.value = value
    }

    // What a sideways swipe on a video does: seek (true, the owner's gesture table, 20 December
    // 2026) or turn to the next or previous file in the viewer (false).
    private val _videoSwipeSeek = MutableStateFlow(sp.getBoolean(KEY_VIDEO_SWIPE_SEEK, true))
    val videoSwipeSeek: StateFlow<Boolean> = _videoSwipeSeek

    fun setVideoSwipeSeek(value: Boolean) {
        sp.edit().putBoolean(KEY_VIDEO_SWIPE_SEEK, value).apply()
        _videoSwipeSeek.value = value
    }

    // The video player's Quick shortcuts and floating strip (player brief stage 5); see
    // ui/VideoPins.kt. The strip's place is kept apart for portrait and landscape.
    private val _videoPins = MutableStateFlow(com.drivelift.app.ui.decodePins(sp.getString(KEY_VIDEO_PINS, null)))
    val videoPins: StateFlow<List<String>> = _videoPins

    fun setVideoPins(value: List<String>) {
        sp.edit().putString(KEY_VIDEO_PINS, com.drivelift.app.ui.encodePins(value)).apply()
        _videoPins.value = value
    }

    // A video's sound keeps playing after leaving DriveLift (player brief stage 6). Off by default:
    // leaving pauses, as it always has.
    private val _videoBackgroundAudio = MutableStateFlow(sp.getBoolean(KEY_VIDEO_BACKGROUND_AUDIO, false))
    val videoBackgroundAudio: StateFlow<Boolean> = _videoBackgroundAudio

    fun setVideoBackgroundAudio(value: Boolean) {
        sp.edit().putBoolean(KEY_VIDEO_BACKGROUND_AUDIO, value).apply()
        _videoBackgroundAudio.value = value
    }

    private val _videoFloating = MutableStateFlow(sp.getBoolean(KEY_VIDEO_FLOATING, false))
    val videoFloating: StateFlow<Boolean> = _videoFloating

    fun setVideoFloating(value: Boolean) {
        sp.edit().putBoolean(KEY_VIDEO_FLOATING, value).apply()
        _videoFloating.value = value
    }

    internal fun videoFloatSpot(landscape: Boolean): com.drivelift.app.ui.FloatSpot =
        com.drivelift.app.ui.decodeFloat(sp.getString(if (landscape) KEY_VIDEO_FLOAT_LAND else KEY_VIDEO_FLOAT_PORT, null))

    internal fun setVideoFloatSpot(landscape: Boolean, spot: com.drivelift.app.ui.FloatSpot) {
        sp.edit().putString(if (landscape) KEY_VIDEO_FLOAT_LAND else KEY_VIDEO_FLOAT_PORT, com.drivelift.app.ui.encodeFloat(spot)).apply()
    }

    // How many seconds the video player's skip back and forward buttons jump (1 to 60).
    private val _skipSeconds = MutableStateFlow(clampSkipSeconds(sp.getInt(KEY_SKIP_SECONDS, DEFAULT_SKIP_SECONDS)))
    val skipSeconds: StateFlow<Int> = _skipSeconds

    fun setSkipSeconds(value: Int) {
        val clamped = clampSkipSeconds(value)
        sp.edit().putInt(KEY_SKIP_SECONDS, clamped).apply()
        _skipSeconds.value = clamped
    }

    fun setPhoneSort(value: FileSort) {
        sp.edit().putString(KEY_PHONE_SORT, value.name).apply()
        _phoneSort.value = value
    }

    fun setDriveSort(value: FileSort) {
        sp.edit().putString(KEY_DRIVE_SORT, value.name).apply()
        _driveSort.value = value
    }

    /** Email of the connected Drive account. Only used to pin Drive token requests. */
    override var accountEmail: String?
        get() = sp.getString(KEY_ACCOUNT, null)
        set(value) {
            sp.edit().putString(KEY_ACCOUNT, value).apply()
            _accountEmailFlow.value = value
        }

    fun setWifiOnly(value: Boolean) {
        sp.edit()
            .putBoolean(KEY_WIFI, value)
            .putBoolean(KEY_MOBILE_ONCE, false)
            .apply()
        _wifiOnly.value = value
        _mobileOnce.value = false
    }

    fun setAutoRemove(value: Boolean) {
        sp.edit().putBoolean(KEY_AUTO_REMOVE, value).apply()
        _autoRemove.value = value
    }

    fun setAutoRemoveVerified(value: Boolean) {
        sp.edit().putBoolean(KEY_AUTO_REMOVE_VERIFIED, value).apply()
        _autoRemoveVerified.value = value
    }

    fun setPaused(value: Boolean) {
        sp.edit().putBoolean(KEY_PAUSED, value).apply()
        _paused.value = value
    }

    fun setHeatHold(value: Boolean) {
        sp.edit().putBoolean(KEY_HEAT_HOLD, value).apply()
        _heatHold.value = value
    }

    fun setMobileOnce(value: Boolean) {
        sp.edit().putBoolean(KEY_MOBILE_ONCE, value).apply()
        _mobileOnce.value = value
    }

    fun saveCoolingDim(dimmedSetting: Int, oldSetting: Int, oldAuto: Boolean) {
        sp.edit()
            .putBoolean(KEY_COOLING_DIMMED, true)
            .putInt(KEY_COOLING_DIMMED_SETTING, dimmedSetting)
            .putInt(KEY_COOLING_OLD_SETTING, oldSetting)
            .putBoolean(KEY_COOLING_OLD_AUTO, oldAuto)
            .apply()
        _coolingDimmed.value = true
    }

    fun clearCoolingDim() {
        sp.edit()
            .putBoolean(KEY_COOLING_DIMMED, false)
            .remove(KEY_COOLING_DIMMED_SETTING)
            .remove(KEY_COOLING_OLD_SETTING)
            .remove(KEY_COOLING_OLD_AUTO)
            .apply()
        _coolingDimmed.value = false
    }

    fun setGridDensity(value: GridDensity) {
        sp.edit().putString(KEY_GRID_DENSITY, value.name).apply()
        _gridDensity.value = value
    }

    companion object {
        /** Fill is the owner's default (preview.56): the video fills the screen. */
        const val DEFAULT_VIDEO_FILL = true
        private const val KEY_VIDEO_SWIPE_SEEK = "video_swipe_seek"
        private const val KEY_VIDEO_PINS = "video_pins"
        private const val KEY_VIDEO_FLOATING = "video_floating"
        private const val KEY_VIDEO_BACKGROUND_AUDIO = "video_background_audio"
        private const val KEY_VIDEO_FLOAT_PORT = "video_float_portrait"
        private const val KEY_VIDEO_FLOAT_LAND = "video_float_landscape"
        private const val KEY_VIDEO_FILL = "video_fill"
        private const val KEY_WIFI = "wifi_only"
        private const val KEY_AUTO_REMOVE = "auto_remove"
        private const val KEY_AUTO_REMOVE_VERIFIED = "auto_remove_verified"
        private const val KEY_PAUSED = "paused"
        private const val KEY_HEAT_HOLD = "heat_hold"
        private const val KEY_MOBILE_ONCE = "mobile_once"
        private const val KEY_COOLING_DIMMED = "cooling_dimmed"
        private const val KEY_COOLING_DIMMED_SETTING = "cooling_dimmed_setting"
        private const val KEY_COOLING_OLD_SETTING = "cooling_old_setting"
        private const val KEY_COOLING_OLD_AUTO = "cooling_old_auto"
        private const val KEY_ACCOUNT = "account_email"
        private const val KEY_GRID_DENSITY = "grid_density"
        private const val KEY_PHONE_SORT = "phone_sort"
        private const val KEY_DRIVE_SORT = "drive_sort"
        private const val KEY_SKIP_SECONDS = "skip_seconds"
    }
}
