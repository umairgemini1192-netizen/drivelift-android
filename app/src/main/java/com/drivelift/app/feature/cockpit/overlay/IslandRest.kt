package com.drivelift.app.feature.cockpit.overlay

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry

/**
 * The life of the island's window, which stops while the screen is off (owner report, 29 December
 * 2026: DriveLift was the top battery user with the screen on for 24 minutes of 109).
 *
 * The services that host the island are "resumed" for as long as they run, so Compose went on giving
 * frames to every loop in the hidden island, and followed every new figure. With this owner Compose
 * itself does what it does for an app that left the screen: it holds back the frames that animations
 * wait for, and the island stops listening to its figures. What it shows is kept, and it follows them
 * again from the moment the screen is on. Alerts are not decided here, so none of them waits for it.
 */
internal class IslandRest : LifecycleOwner {
    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry

    /** Call on the main thread, before the window is shown and after it is hidden. */
    fun follow(screenOn: Boolean) {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = if (screenOn) Lifecycle.State.RESUMED else Lifecycle.State.CREATED
    }

    /** The window is gone for good; the next one gets a new [IslandRest]. */
    fun end() {
        if (registry.currentState.isAtLeast(Lifecycle.State.CREATED)) registry.currentState = Lifecycle.State.DESTROYED
    }
}
