package com.drivelift.app.feature.volumebubble

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.text.format.DateFormat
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
import androidx.compose.runtime.DisposableEffect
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
import com.drivelift.app.feature.cockpit.overlay.AccessibilityHealth
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import java.util.Date

/** Why DriveLift asks for "Display over other apps", shown before Android's screen opens. */
internal const val OVERLAY_EXPLANATION =
    "The edge pill floats over other apps, so Android needs you to allow DriveLift to " +
        "\"Display over other apps\". On the next screen, find DriveLift and turn it on, then come back."

internal fun bubbleDescription(enabled: Boolean, overlayAllowed: Boolean): String = when {
    enabled && overlayAllowed ->
        "On. It rests at the screen edge. Upper half: tap for the volume panel, double tap to mute media, triple tap for vibrate. " +
            "Lower half: tap for the side panel. Drag either half to move. The rim turns red while media is muted, and cyan and red when the ringer is silent too."
    enabled -> "Waiting for \"Display over other apps\". Tap to allow it."
    else -> "A two-part edge pill. Upper half opens volume sliders, double tap mutes media, triple tap switches vibrate. Lower half opens the side panel."
}

/** The Settings panel for the floating volume bubble. */
@Composable
fun VolumeBubbleSection() {
    val context = LocalContext.current
    val prefs = remember(context) { VolumeBubblePrefs(context) }
    var enabled by remember { mutableStateOf(prefs.enabled) }
    // Cockpit's accessibility service hosts the bubble without "Display over other apps" access
    // (owner request, 19 December 2026), so either one lets the bubble show.
    fun canShowBubble() = Settings.canDrawOverlays(context) || CockpitAccessibilityService.isRunning()
    var overlayAllowed by remember { mutableStateOf(canShowBubble()) }
    var explain by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        overlayAllowed = canShowBubble()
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
                        if (canShowBubble()) VolumeBubbleService.sync(context) else explain = true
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
                Text("Edge pill and side panel", style = MaterialTheme.typography.bodyLarge)
                Text(
                    bubbleDescription(enabled, overlayAllowed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = enabled && overlayAllowed, onCheckedChange = null)
        }
    }
    VolumeKeysRow(prefs)
    if (explain) {
        AlertDialog(
            onDismissRequest = {
                explain = false
                if (!canShowBubble()) {
                    prefs.enabled = false
                    enabled = false
                }
            },
            title = { Text("Allow the edge pill over other apps") },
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

/**
 * "Volume keys open DriveLift's sliders" (owner request, 18 December 2026). It works through the
 * DriveLift Cockpit accessibility service, so turning it on without that service opens Android's
 * accessibility settings.
 */
@Composable
private fun VolumeKeysRow(prefs: VolumeBubblePrefs) {
    val context = LocalContext.current
    var on by remember { mutableStateOf(prefs.volumeKeys) }
    var health by remember { mutableStateOf(CockpitAccessibilityService.health(context)) }
    var lastKeyAt by remember { mutableStateOf(prefs.lastKeyAtMs) }
    var lastVerdict by remember { mutableStateOf(prefs.lastKeyVerdict) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        on = prefs.volumeKeys
        health = CockpitAccessibilityService.health(context)
        lastKeyAt = prefs.lastKeyAtMs
        lastVerdict = prefs.lastKeyVerdict
    }
    // A key pressed while this screen is open may not pause it before the log is written,
    // so the row follows the key log as it is written (Codex review).
    DisposableEffect(context) {
        val store = context.applicationContext.getSharedPreferences(VolumeBubblePrefs.PREFS, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == VolumeBubblePrefs.KEY_LAST_KEY_AT || key == VolumeBubblePrefs.KEY_LAST_KEY_VERDICT) {
                lastKeyAt = prefs.lastKeyAtMs
                lastVerdict = prefs.lastKeyVerdict
                health = CockpitAccessibilityService.health(context)
            }
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val keySeen = lastKeyAt > 0L && lastKeyAt >= CockpitAccessibilityService.connectedAtMs
    val description = volumeKeysDescription(
        on = on,
        health = health,
        keyFilterGranted = CockpitAccessibilityService.keyFilterGranted,
        lastKey = if (keySeen) {
            VolumeKeyLog(
                timeText = DateFormat.getTimeFormat(context).format(Date(lastKeyAt)),
                verdict = lastVerdict?.let { name -> VolumeKeyVerdict.values().firstOrNull { it.name == name } },
            )
        } else {
            null
        },
    )
    GlassPanel(Modifier.fillMaxWidth().padding(top = Tokens.Small)) {
        Row(
            Modifier.fillMaxWidth()
                .toggleable(value = on, role = Role.Switch) { wanted ->
                    prefs.volumeKeys = wanted
                    on = wanted
                    if (wanted && health != AccessibilityHealth.CONNECTED) {
                        runCatching {
                            context.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }
                    }
                }
                .padding(horizontal = Tokens.Gutter, vertical = Tokens.Row)
                .testTag("settings-volume-keys"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = Tokens.Gutter)) {
                Text("Volume keys open DriveLift's sliders", style = MaterialTheme.typography.bodyLarge)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = on, onCheckedChange = null)
        }
    }
}

/** The last volume key DriveLift saw: when, and what became of it. */
internal data class VolumeKeyLog(val timeText: String, val verdict: VolumeKeyVerdict?)

/**
 * What the volume keys row says. Owner report, 19 December 2026 on preview.90: the keys did not
 * open DriveLift's slider, and the row said all was well. It now says when DriveLift Cockpit is
 * off or stopped, when Android does not pass the keys on, and what became of the last key.
 */
internal fun volumeKeysDescription(
    on: Boolean,
    health: AccessibilityHealth,
    keyFilterGranted: Boolean?,
    lastKey: VolumeKeyLog?,
): String {
    if (!on) return "Android's own slider shows when you press the volume keys."
    return when {
        health == AccessibilityHealth.NOT_GRANTED ->
            "Turn on DriveLift Cockpit in Android's accessibility settings so the keys can reach DriveLift."
        health == AccessibilityHealth.NEEDS_REENABLE ->
            "Android has stopped DriveLift Cockpit. Switch it off and on in Android's accessibility settings, then press a volume key."
        lastKey == null && keyFilterGranted == false ->
            "Android isn't passing the volume keys to DriveLift. Switch DriveLift Cockpit off and on in Android's " +
                "accessibility settings. Until then DriveLift's sliders open beside Android's on the second press."
        else -> {
            val base = "The volume keys change media volume and open DriveLift's sliders. Calls stay Android's."
            val last = when (lastKey?.verdict) {
                null -> if (lastKey == null) " No volume key has reached DriveLift yet." else ""
                VolumeKeyVerdict.SHOWN -> " Last key at ${lastKey.timeText}: DriveLift's sliders opened."
                VolumeKeyVerdict.CALL_OR_RING -> " Last key at ${lastKey.timeText}: left to Android during a call or ringing."
                VolumeKeyVerdict.SCREEN_OFF -> " Last key at ${lastKey.timeText}: left to Android with the screen off."
                VolumeKeyVerdict.SETTING_OFF, VolumeKeyVerdict.NOT_VOLUME_KEY -> ""
            }
            base + last
        }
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
