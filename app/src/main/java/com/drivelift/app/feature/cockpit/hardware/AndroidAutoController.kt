package com.drivelift.app.feature.cockpit.hardware

import android.content.Context
import android.content.pm.PackageManager

/** What the island's Android Auto tile shows; [enabled] is always read from the phone, never assumed. */
data class AndroidAutoTileState(
    val installed: Boolean = false,
    val enabled: Boolean = false,
    val busy: Boolean = false,
) {
    val label: String get() = when {
        busy -> "Switching"
        enabled -> "On"
        else -> "Off"
    }
}

/**
 * Pure rules for the island's Android Auto switch (owner request, 23 December 2026 PKT): the one
 * fixed package, the two fixed commands, and how the package's state reads. No Android calls here.
 */
object AndroidAutoModel {
    const val PACKAGE = "com.google.android.projection.gearhead"
    const val CMD_DISABLE = "pm disable-user --user 0 $PACKAGE"
    const val CMD_ENABLE = "pm enable --user 0 $PACKAGE"

    fun commandFor(turnOn: Boolean): String = if (turnOn) CMD_ENABLE else CMD_DISABLE

    /** On unless Android reports the package disabled, by the user or otherwise. */
    fun isEnabled(enabledSetting: Int, appInfoEnabled: Boolean): Boolean = when (enabledSetting) {
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED,
        -> false
        PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
        else -> appInfoEnabled
    }

    fun confirmation(state: AndroidAutoTileState): String =
        if (state.enabled) "Android Auto is on" else "Android Auto is off"
}

/** Reads Android Auto's state from the phone's package manager. */
class AndroidAutoController(context: Context) {
    private val pm = context.applicationContext.packageManager

    fun read(): AndroidAutoTileState {
        val info = runCatching {
            pm.getApplicationInfo(AndroidAutoModel.PACKAGE, PackageManager.MATCH_DISABLED_COMPONENTS)
        }.getOrNull() ?: return AndroidAutoTileState(installed = false)
        val setting = runCatching { pm.getApplicationEnabledSetting(AndroidAutoModel.PACKAGE) }
            .getOrDefault(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
        return AndroidAutoTileState(installed = true, enabled = AndroidAutoModel.isEnabled(setting, info.enabled))
    }
}
