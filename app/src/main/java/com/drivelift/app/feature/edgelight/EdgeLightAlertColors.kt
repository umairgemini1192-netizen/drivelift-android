package com.drivelift.app.feature.edgelight

import androidx.compose.ui.graphics.Color
import com.drivelift.app.ui.GlassPalette

/** Named palette choices available for per-person Edge Light colors (no raw hex outside Theme.kt). */
enum class EdgeLightColorChoice(val label: String, val color: Color) {
    CYAN("Cyan", GlassPalette.PrimaryCyan),
    GREEN("Green", GlassPalette.EdgeWhatsAppGreen),
    BLUE("Blue", GlassPalette.EdgeMessagesBlue),
    VIOLET("Violet", GlassPalette.SecondaryViolet),
    ROSE("Rose", GlassPalette.EdgeInstagramRose),
    CORAL("Coral", GlassPalette.EdgeCoral),
    AMBER("Amber", GlassPalette.HudAmber),
    RED("Red", GlassPalette.DestructiveRed),
    GOLD("Gold", GlassPalette.EdgeGold),
    MINT("Mint", GlassPalette.EdgeMint),
    INDIGO("Indigo", GlassPalette.EdgeDiscordIndigo),
}

/** Sending app color for message sweeps, mapped strictly to named tokens in `ui/Theme.kt`. */
fun appColorForPackage(packageName: String): Color = when (packageName) {
    "com.whatsapp", "com.whatsapp.w4b" -> GlassPalette.EdgeWhatsAppGreen
    "com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging" ->
        GlassPalette.EdgeMessagesBlue
    "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram" ->
        GlassPalette.EdgeTelegramCyan
    "org.thoughtcrime.securesms" -> GlassPalette.EdgeSignalBlue
    "com.instagram.android" -> GlassPalette.EdgeInstagramRose
    "com.facebook.orca", "com.facebook.mlite" -> GlassPalette.EdgeMessagesBlue
    "com.discord" -> GlassPalette.EdgeDiscordIndigo
    "com.Slack" -> GlassPalette.EdgeSlackPlum
    "com.google.android.gm" -> GlassPalette.EdgeGmailRed
    "com.microsoft.teams" -> GlassPalette.EdgeDiscordIndigo
    else -> GlassPalette.PrimaryCyan
}

/**
 * Resolves alert color for a caller or message sender. A trimmed, case-insensitive match in
 * [personColors] takes priority over the app's color (or [fallbackColor] for calls).
 */
fun resolveMessageColor(
    packageName: String,
    senderName: String?,
    personColors: Map<String, EdgeLightColorChoice>,
    fallbackColor: Color = appColorForPackage(packageName),
): Color {
    val clean = senderName?.trim().orEmpty()
    if (clean.isNotEmpty()) {
        val custom = personColors.entries.firstOrNull { (k, _) ->
            k.trim().equals(clean, ignoreCase = true)
        }?.value
        if (custom != null) return custom.color
    }
    return fallbackColor
}
