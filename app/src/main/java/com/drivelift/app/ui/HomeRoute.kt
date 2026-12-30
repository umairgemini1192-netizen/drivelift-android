package com.drivelift.app.ui

import android.content.Intent

/**
 * The screens the companion Home app may open: these six and nothing else. A request shows a screen
 * and does nothing more, and like everything in DriveLift the screen waits behind [LockGate].
 *
 * Home starts [MainActivity] with [ACTION] and puts the screen's [id] in [EXTRA_SCREEN]. Any other app
 * can send the same, so approving a browser at the Desktop Drop address and managing App Lock must
 * never be added here.
 */
enum class HomeRoute(val id: String) {
    TRANSFERS("transfers"),
    STORAGE("storage"),
    DESKTOP_DROP("desktop_drop"),
    BATTERY("battery"),

    /** The Battery screen with "Why is it hot?" open. */
    HEAT("heat"),

    /** What the last storage scan found. Opening it starts no scan. */
    STORAGE_SCAN("storage_scan");

    companion object {
        const val ACTION = "com.drivelift.app.action.OPEN_SCREEN"
        const val EXTRA_SCREEN = "screen"

        /**
         * The screen [intent] asks for, or null when it is not exactly one screen of this list. An
         * unknown name, several names, a value that is no text, and anything else beside the name are
         * all refused, so nothing can be passed along with a request.
         */
        fun of(intent: Intent): HomeRoute? {
            if (intent.action != ACTION || intent.data != null || intent.clipData != null) return null
            // Extras that were damaged on purpose fail here, while they are read.
            val screen = runCatching {
                intent.extras?.let { extras -> extras.getString(EXTRA_SCREEN).takeIf { extras.keySet() == setOf(EXTRA_SCREEN) } }
            }.getOrNull()
            return entries.find { it.id == screen }
        }
    }
}
