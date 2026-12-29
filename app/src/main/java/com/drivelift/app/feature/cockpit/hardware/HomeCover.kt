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
     * Whether Home is covered after the window [className] of [packageName] came up. Only an app's own screen
     * ([isScreen]) covers Home, DriveLift's included. A floating bubble or panel of any app, the keyboard, the
     * notification shade and a question from Android leave it as it was [before].
     */
    fun after(
        before: Boolean,
        packageName: String?,
        className: String?,
        keyboardPackage: String?,
        isLauncher: (String) -> Boolean,
        isScreen: (String, String) -> Boolean,
    ): Boolean = when {
        packageName.isNullOrBlank() || packageName in OVERLAYS || packageName == keyboardPackage -> before
        isLauncher(packageName) -> false
        before || className.isNullOrBlank() -> before
        else -> isScreen(packageName, className)
    }

    /** The package out of Android's `default_input_method` setting, for example `com.example/.Keyboard`. */
    fun keyboardPackage(setting: String?): String? = setting?.substringBefore('/')?.takeIf { it.isNotBlank() }
}
