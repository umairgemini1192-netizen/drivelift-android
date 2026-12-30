package com.drivelift.app.feature.cockpit.widget

/**
 * Shared contract between DriveLift's Cockpit widget/telemetry and the companion DriveLift Launcher.
 * No permissions, no filenames, and no personal data cross this boundary.
 */
object CockpitLauncherContract {
    const val LAUNCHER_PACKAGE = "com.drivelift.launcher"

    const val ACTION_TRANSFER_PROGRESS = "com.drivelift.app.action.TRANSFER_PROGRESS"
    const val EXTRA_STATE = "state"
    const val EXTRA_PERCENT = "percent"
    /** A Long, and only there while the speed is known. */
    const val EXTRA_BYTES_PER_SECOND = "bytes_per_second"
    /** Goes with [EXTRA_BYTES_PER_SECOND]: true for an upload, false for a download. */
    const val EXTRA_IS_UPLOAD = "is_upload"

    const val STATE_ACTIVE = "active"
    const val STATE_DONE = "done"
    const val STATE_IDLE = "idle"

    const val TAG_CLOCK = "dl_cockpit_clock"
    const val TAG_BATTERY = "dl_cockpit_battery"
    const val TAG_RAM = "dl_cockpit_ram"
    const val TAG_CONTROLS = "dl_cockpit_controls"
    const val TAG_DOCK = "dl_cockpit_dock"

    val ALL_TAGS = listOf(TAG_CLOCK, TAG_BATTERY, TAG_RAM, TAG_CONTROLS, TAG_DOCK)
}
