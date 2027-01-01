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
    /** Optional phase extra: [PHASE_CHECKING] while Drive confirms the last files. */
    const val EXTRA_PHASE = "phase"
    const val PHASE_CHECKING = "checking"
    /** Optional hold extra with [STOP_PAUSED]: [HOLD_HEAT] when heat hold is the only pause reason. */
    const val EXTRA_HOLD = "hold"
    const val HOLD_HEAT = "heat"
    /** The owner paused it, and it goes on when the owner says so. */
    const val STOP_PAUSED = "paused"
    /** It waits for a network or for its next try, and goes on by itself. */
    const val STOP_WAITING = "waiting"
    /** It is over, and [EXTRA_FILES_FAILED] files did not make it. */
    const val STOP_FAILED = "failed"
    const val EXTRA_FILES_FAILED = "files_failed"
    /** With [STOP_WAITING]: true when only Wi-Fi will do. */
    const val EXTRA_FOR_WIFI = "for_wifi"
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
