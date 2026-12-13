package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens

/** Why DriveLift asks for "Display over other apps", shown before Android's screen opens. */
internal const val OVERLAY_EXPLANATION =
    "The volume bubble floats over other apps, so Android needs you to allow DriveLift to " +
        "\"Display over other apps\". On the next screen, find DriveLift and turn it on, then come back."

internal fun bubbleDescription(enabled: Boolean, overlayAllowed: Boolean): String = when {
    enabled && overlayAllowed ->
        "On. It rests half hidden at the screen edge. Tap it for the volume panel, double tap to mute media, triple tap for vibrate. Drag it to move. " +
            "Its ring turns red while media is muted, and half cyan, half red when the ringer is silent too."
    enabled -> "Waiting for \"Display over other apps\". Tap to allow it."
    else -> "A small speaker bubble on screen. One tap opens volume sliders, two taps mute media, three switch vibrate."
}

/** The Settings panel for the floating volume bubble. */
@Composable
fun VolumeBubbleSection() {
    val context = LocalContext.current
    val prefs = remember(context) { VolumeBubblePrefs(context) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    var overlayAllowed by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var explain by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        overlayAllowed = Settings.canDrawOverlays(context)
        enabled = prefs.enabled
        VolumeBubbleService.sync(context)
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = enabled && overlayAllowed, role = Role.Switch) { on ->
                    if (on) {
                        prefs.enabled = true
                        enabled = true
                        if (Settings.canDrawOverlays(context)) VolumeBubbleService.sync(context) else explain = true
                    } else {
                        prefs.enabled = false
                        enabled = false
                        VolumeBubbleService.sync(context)
                    }
                }
                .padding(horizontal = Tokens.Gutter, vertical = Tokens.Row)
                .testTag("settings-volume-bubble"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Tokens.Gutter)) {
                Text("Floating volume bubble", style = MaterialTheme.typography.bodyLarge)
                Text(
                    bubbleDescription(enabled, overlayAllowed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled && overlayAllowed, onCheckedChange = null)
        }
    }
    if (explain) {
        AlertDialog(
            onDismissRequest = {
                explain = false
                if (!Settings.canDrawOverlays(context)) {
                    prefs.enabled = false
                    enabled = false
                }
            },
            title = { Text("Allow the bubble over other apps") },
            text = { Text(OVERLAY_EXPLANATION, style = MaterialTheme.typography.bodyMedium) },
            confirmButton = {
                TextButton(
                    onClick = {
                        explain = false
                        openOverlaySettings(context)
                    },
                    modifier = Modifier.testTag("volume-bubble-allow"),
                ) { Text("Open Android settings") }
            },
            dismissButton = {
                TextButton(onClick = {
                    explain = false
                    prefs.enabled = false
                    enabled = false
                }) { Text("Not now") }
            },
            modifier = Modifier.testTag("volume-bubble-explain"),
        )
    }
}

private fun openOverlaySettings(context: Context) {
    val direct = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(direct) }
        .onFailure {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
}
