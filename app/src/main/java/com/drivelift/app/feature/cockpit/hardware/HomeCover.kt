package com.drivelift.app.feature.cockpit.hardware

/** Tells from Android's window events whether another app is in front of the Home screen and its widgets. */
internal object HomeCover {
    /** Windows that lie over Home or over an app and say nothing about which of the two is in front. */
    private val OVERLAYS = setOf(
        "android",
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller",
    )

    /**
     * Whether Home is covered after a window of [packageName] came up. The keyboard, the notification shade,
     * a question from Android and DriveLift's own panels ([ownPackage]) leave it as it was [before].
     */
    fun after(
        before: Boolean,
        packageName: String?,
        ownPackage: String,
        keyboardPackage: String?,
        isLauncher: (String) -> Boolean,
    ): Boolean = when {
        packageName.isNullOrBlank() || packageName in OVERLAYS -> before
        packageName == ownPackage || packageName == keyboardPackage -> before
        else -> !isLauncher(packageName)
    }

    /** The package out of Android's `default_input_method` setting, for example `com.example/.Keyboard`. */
    fun keyboardPackage(setting: String?): String? = setting?.substringBefore('/')?.takeIf { it.isNotBlank() }
}
