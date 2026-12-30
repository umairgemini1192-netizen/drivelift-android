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
    /** Goes with any of the figures: true for an upload, false for a download. */
    const val EXTRA_IS_UPLOAD = "is_upload"

    /** Why an active transfer stands still. Not there while it runs. */
    const val EXTRA_STOP = "stop"
    const val STOP_PAUSED = "paused"
    const val STOP_FAILED = "failed"
    /** Longs, and each only there while it is known. */
    const val EXTRA_SECONDS_LEFT = "seconds_left"
    const val EXTRA_BYTES_LEFT = "bytes_left"
    const val EXTRA_BYTES_TOTAL = "bytes_total"
    /** Only with [STATE_DONE]. */
    const val EXTRA_SECONDS_TAKEN = "seconds_taken"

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
