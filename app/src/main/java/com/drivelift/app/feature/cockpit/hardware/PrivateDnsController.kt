package com.drivelift.app.feature.cockpit.hardware

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.ContextCompat

/** The three Private DNS choices Android's own Settings offers. */
enum class PrivateDnsMode {
    OFF,
    AUTOMATIC,
    HOSTNAME,
}

/** What the island's Private DNS tile shows. */
data class PrivateDnsTileState(
    val mode: PrivateDnsMode = PrivateDnsMode.AUTOMATIC,
    val hostname: String? = null,
    val canSwitch: Boolean = false,
    val label: String = PrivateDnsModel.LABEL_AUTOMATIC,
) {
    val isOn: Boolean get() = mode != PrivateDnsMode.OFF
}

/** What a tap on the tile did. */
enum class PrivateDnsToggleResult {
    SWITCHED,
    NEEDS_SETUP,
    FAILED,
}

/**
 * Pure rules for the island's Private DNS switch (owner's request, 16 December 2026): read the two
 * system settings, choose what a tap switches to, and word the tile. No Android calls here, so it
 * is fully unit tested.
 */
object PrivateDnsModel {
    const val SETTING_MODE = "private_dns_mode"
    const val SETTING_SPECIFIER = "private_dns_specifier"
    const val MODE_OFF = "off"
    const val MODE_OPPORTUNISTIC = "opportunistic"
    const val MODE_HOSTNAME = "hostname"
    const val LABEL_OFF = "Off"
    const val LABEL_AUTOMATIC = "Automatic"

    private val HOSTNAME_PATTERN = Regex("^[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,62}[A-Za-z0-9])?)+$")

    /** Android treats an unset mode as Automatic, so does this. */
    fun parseMode(raw: String?): PrivateDnsMode = when (raw?.trim()?.lowercase()) {
        MODE_OFF -> PrivateDnsMode.OFF
        MODE_HOSTNAME -> PrivateDnsMode.HOSTNAME
        else -> PrivateDnsMode.AUTOMATIC
    }

    /** A provider hostname such as dns.example.com, or null when the text is not one. */
    fun cleanHostname(raw: String?): String? {
        val host = raw?.trim()?.trimEnd('.')?.lowercase() ?: return null
        if (host.isEmpty() || host.length > 253) return null
        return host.takeIf { HOSTNAME_PATTERN.matches(it) }
    }

    /** The mode and hostname a tap writes: on goes to off, off goes back to the last hostname. */
    data class Target(val mode: String, val hostname: String?)

    fun toggleTarget(current: PrivateDnsMode, savedHostname: String?): Target =
        if (current != PrivateDnsMode.OFF) {
            Target(MODE_OFF, null)
        } else {
            cleanHostname(savedHostname)?.let { Target(MODE_HOSTNAME, it) } ?: Target(MODE_OPPORTUNISTIC, null)
        }

    /** The hostname to remember: the one in the settings now when valid, otherwise the saved one. */
    fun hostnameToRemember(currentSpecifier: String?, saved: String?): String? =
        cleanHostname(currentSpecifier) ?: cleanHostname(saved)

    fun state(rawMode: String?, rawSpecifier: String?, savedHostname: String?, canSwitch: Boolean): PrivateDnsTileState {
        val mode = parseMode(rawMode)
        val host = hostnameToRemember(rawSpecifier, savedHostname)
        val label = when {
            mode == PrivateDnsMode.HOSTNAME -> cleanHostname(rawSpecifier) ?: LABEL_AUTOMATIC
            mode == PrivateDnsMode.AUTOMATIC -> LABEL_AUTOMATIC
            else -> LABEL_OFF
        }
        return PrivateDnsTileState(mode = mode, hostname = host, canSwitch = canSwitch, label = label)
    }

    /** The short line the island shows after a tap. */
    fun confirmation(state: PrivateDnsTileState): String = when (state.mode) {
        PrivateDnsMode.OFF -> "Private DNS off"
        PrivateDnsMode.AUTOMATIC -> "Private DNS on: Automatic"
        PrivateDnsMode.HOSTNAME -> "Private DNS on: ${state.label}"
    }

    const val SETUP_MESSAGE = "Set up Auto Mode once so DriveLift can switch Private DNS"
}

/**
 * Reads and switches Android's Private DNS. Writing the two settings needs
 * WRITE_SECURE_SETTINGS, which DriveLift's Auto Mode grants on the phone during its one-time setup
 * (AdbSilentExecutor), so nothing has to be run from a computer. Without it, a tap reports
 * [PrivateDnsToggleResult.NEEDS_SETUP] and the island sends the owner to Auto Mode.
 *
 * It reads the settings only when asked (the island refreshes when it expands), so it costs no
 * battery in the background.
 */
class PrivateDnsController(
    context: Context,
    private val readSetting: (String) -> String? = { key ->
        runCatching { Settings.Global.getString(context.applicationContext.contentResolver, key) }.getOrNull()
    },
    private val writeSetting: (String, String) -> Boolean = { key, value ->
        runCatching { Settings.Global.putString(context.applicationContext.contentResolver, key, value) }
            .getOrDefault(false)
    },
    private val hasPermission: () -> Boolean = {
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_SECURE_SETTINGS) ==
            PackageManager.PERMISSION_GRANTED
    },
    private val loadSavedHostname: () -> String? = {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_HOSTNAME, null)
    },
    private val saveHostname: (String) -> Unit = { host ->
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_HOSTNAME, host).apply()
    },
) {
    fun read(): PrivateDnsTileState {
        val saved = loadSavedHostname()
        val state = PrivateDnsModel.state(
            rawMode = readSetting(PrivateDnsModel.SETTING_MODE),
            rawSpecifier = readSetting(PrivateDnsModel.SETTING_SPECIFIER),
            savedHostname = saved,
            canSwitch = hasPermission(),
        )
        state.hostname?.takeIf { it != saved }?.let(saveHostname)
        return state
    }

    fun toggle(): PrivateDnsToggleResult {
        if (!hasPermission()) return PrivateDnsToggleResult.NEEDS_SETUP
        val current = read()
        val target = PrivateDnsModel.toggleTarget(current.mode, current.hostname)
        val hostWritten = target.hostname?.let { writeSetting(PrivateDnsModel.SETTING_SPECIFIER, it) } ?: true
        if (!hostWritten) return PrivateDnsToggleResult.FAILED
        return if (writeSetting(PrivateDnsModel.SETTING_MODE, target.mode)) {
            PrivateDnsToggleResult.SWITCHED
        } else {
            PrivateDnsToggleResult.FAILED
        }
    }

    private companion object {
        const val PREFS = "cockpit_private_dns"
        const val KEY_HOSTNAME = "last_hostname"
    }
}
