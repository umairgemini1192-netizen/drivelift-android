package com.drivelift.app.feature.automode

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Abstraction over Android system settings, Wi-Fi state, and permission checks required by
 * Built-in Auto Mode so all orchestration logic stays unit-testable on the JVM.
 */
interface AutoModeSystemGateway {
    fun isDeveloperOptionsEnabled(): Boolean

    /**
     * Every signal Android gives about Developer options, so step 1 can explain what it sees and
     * pass when any of them says the switch is on.
     */
    fun developerOptionsReport(): DeveloperOptionsReport =
        DeveloperOptionsReport(globalSetting = if (isDeveloperOptionsEnabled()) 1 else 0)
    fun isOnWifi(): Boolean
    fun hasWriteSecureSettings(): Boolean
    fun isAdbWifiEnabled(): Boolean
    fun setAdbWifiEnabled(enabled: Boolean): Boolean
    fun getAdbAllowedConnectionTime(): Long?
    fun setAdbAllowedConnectionTime(value: Long): Boolean
    fun applicationId(): String
    fun notificationAccessState(): NotificationAccessState = NotificationAccessState.ALLOWED
}

/**
 * What Android reports about Developer options. A null value means Android did not answer for
 * that key. USB or Wireless debugging can only be on while Developer options is on, so either
 * of them being on also counts.
 */
data class DeveloperOptionsReport(
    val globalSetting: Int? = null,
    val legacySecureSetting: Int? = null,
    val usbDebugging: Int? = null,
    val wirelessDebugging: Int? = null,
) {
    val isOn: Boolean
        get() = globalSetting == 1 || legacySecureSetting == 1 || usbDebugging == 1 || wirelessDebugging == 1

    /** Plain line for the setup screen, so the owner can see exactly what Android says. */
    val diagnosticsLine: String
        get() = "Android reports: Developer options ${word(globalSetting)}, " +
            "USB debugging ${word(usbDebugging)}, Wireless debugging ${word(wirelessDebugging)}"

    private fun word(value: Int?): String = when (value) {
        null -> "not reported"
        1 -> "on"
        else -> "off"
    }
}

/**
 * Production Android gateway reading/writing Settings.Global and ConnectivityManager safely.
 */
class AndroidAutoModeSystemGateway(
    private val context: Context,
) : AutoModeSystemGateway {

    override fun isDeveloperOptionsEnabled(): Boolean = developerOptionsReport().isOn

    override fun developerOptionsReport(): DeveloperOptionsReport {
        val resolver = context.contentResolver
        fun global(key: String): Int? = runCatching { Settings.Global.getInt(resolver, key) }.getOrNull()

        @Suppress("DEPRECATION")
        fun secure(key: String): Int? = runCatching { Settings.Secure.getInt(resolver, key) }.getOrNull()
        return DeveloperOptionsReport(
            globalSetting = global(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
            legacySecureSetting = secure(Settings.Global.DEVELOPMENT_SETTINGS_ENABLED),
            usbDebugging = global(Settings.Global.ADB_ENABLED),
            wirelessDebugging = global(SETTING_ADB_WIFI_ENABLED),
        )
    }

    override fun isOnWifi(): Boolean = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        val activeNetwork = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(activeNetwork) ?: return false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    override fun hasWriteSecureSettings(): Boolean = runCatching {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_SECURE_SETTINGS,
        ) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    override fun isAdbWifiEnabled(): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, SETTING_ADB_WIFI_ENABLED, 0) == 1
    }.getOrDefault(false)

    override fun setAdbWifiEnabled(enabled: Boolean): Boolean = runCatching {
        if (!hasWriteSecureSettings()) return false
        Settings.Global.putInt(
            context.contentResolver,
            SETTING_ADB_WIFI_ENABLED,
            if (enabled) 1 else 0,
        )
    }.getOrDefault(false)

    override fun getAdbAllowedConnectionTime(): Long? = runCatching {
        Settings.Global.getLong(context.contentResolver, SETTING_ADB_ALLOWED_CONNECTION_TIME)
    }.getOrNull()

    override fun setAdbAllowedConnectionTime(value: Long): Boolean = runCatching {
        if (!hasWriteSecureSettings()) return false
        Settings.Global.putLong(
            context.contentResolver,
            SETTING_ADB_ALLOWED_CONNECTION_TIME,
            value,
        )
    }.getOrDefault(false)

    override fun applicationId(): String = context.packageName

    override fun notificationAccessState(): NotificationAccessState =
        AdbPairingNotifier.checkNotificationAccess(context)

    companion object {
        const val SETTING_ADB_WIFI_ENABLED = "adb_wifi_enabled"
        const val SETTING_ADB_ALLOWED_CONNECTION_TIME = "adb_allowed_connection_time"

        fun createAboutPhoneIntent(): Intent =
            Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        /** Developer options, scrolled to the Wireless debugging row where Settings supports it. */
        fun createDeveloperOptionsIntent(): Intent =
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(EXTRA_SETTINGS_HIGHLIGHT_KEY, WIRELESS_DEBUGGING_PREFERENCE_KEY)
            }

        /** Settings extra that scrolls to and highlights one row; ignored where unsupported. */
        const val EXTRA_SETTINGS_HIGHLIGHT_KEY = ":settings:fragment_args_key"
        const val WIRELESS_DEBUGGING_PREFERENCE_KEY = "toggle_adb_wireless"

        fun createWifiSettingsIntent(): Intent =
            Intent(Settings.ACTION_WIFI_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
    }
}

/**
 * Observes `Settings.Global.DEVELOPMENT_SETTINGS_ENABLED` while the Auto Mode setup wizard is
 * visible so Step 1 advances automatically the moment the "Use developer options" master switch
 * is turned on.
 */
class DeveloperOptionsObserver(
    private val context: Context,
    private val onChanged: () -> Unit,
    handler: Handler = Handler(Looper.getMainLooper()),
) {
    private var registered = false

    internal val contentObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            onChanged()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            onChanged()
        }
    }

    fun register() {
        if (registered) return
        val keys = listOf(
            Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,
            Settings.Global.ADB_ENABLED,
            AndroidAutoModeSystemGateway.SETTING_ADB_WIFI_ENABLED,
        )
        runCatching {
            keys.forEach { key ->
                context.contentResolver.registerContentObserver(
                    Settings.Global.getUriFor(key),
                    false,
                    contentObserver,
                )
            }
            registered = true
        }
    }

    fun unregister() {
        if (!registered) return
        registered = false
        runCatching {
            context.contentResolver.unregisterContentObserver(contentObserver)
        }
    }
}
