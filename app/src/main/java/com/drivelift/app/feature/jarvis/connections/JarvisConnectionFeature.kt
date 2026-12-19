package com.drivelift.app.feature.jarvis.connections

/**
 * Network-capable JARVIS features governed by the shared Connections screen.
 *
 * Every feature defaults to off until the user explicitly turns it on in Connections,
 * and every feature is blocked whenever Privacy mode is active.
 */
enum class JarvisConnectionFeature(
    val id: String,
    val title: String,
    val description: String,
) {
    CLOUD_AI(
        id = "cloud_ai",
        title = "Cloud AI",
        description = "Allow cloud AI requests when on-device AI is not used.",
    ),
    NETWORK_SPEECH(
        id = "network_speech",
        title = "Network speech",
        description = "Allow network speech recognition and voice synthesis.",
    ),
    DRIVE(
        id = "drive",
        title = "Google Drive",
        description = "Allow JARVIS to read or upload Drive files.",
    ),
    HOME(
        id = "home",
        title = "Google Home",
        description = "Allow JARVIS to read or control smart home devices.",
    ),
    WEATHER(
        id = "weather",
        title = "Weather",
        description = "Allow JARVIS to fetch current weather conditions.",
    ),
    CALENDAR_SYNC(
        id = "calendar_sync",
        title = "Calendar sync",
        description = "Allow JARVIS to sync calendar events over the network.",
    ),
    ;

    companion object {
        fun fromId(id: String): JarvisConnectionFeature? =
            entries.firstOrNull { it.id == id }
    }
}

/**
 * Immutable snapshot of the shared Connections screen settings.
 *
 * All network features default to off ([enabledFeatures] is empty) and [privacyMode]
 * defaults to false.
 */
data class JarvisConnectionsState(
    val privacyMode: Boolean = false,
    val enabledFeatures: Set<JarvisConnectionFeature> = emptySet(),
) {
    fun isFeatureSwitchOn(feature: JarvisConnectionFeature): Boolean =
        feature in enabledFeatures

    fun isNetworkAllowed(feature: JarvisConnectionFeature): Boolean =
        !privacyMode && (feature in enabledFeatures)

    fun isAnyNetworkAllowed(): Boolean =
        !privacyMode && enabledFeatures.isNotEmpty()
}
