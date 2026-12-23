package com.drivelift.app.feature.edgelight

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import com.drivelift.app.Graph
import com.drivelift.app.feature.cockpit.overlay.AccessibilityHealth
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens

/** Settings section for Edge Light. Reuses existing Accessibility/overlay permission and notification listener without asking for new ones. */
@Composable
fun EdgeLightSection() {
    val context = LocalContext.current
    val cockpit = remember(context) { runCatching { Graph.get(context).cockpit }.getOrNull() }
    val prefs = remember(context, cockpit) { cockpit?.edgeLightPrefs ?: EdgeLightPrefs(context) }
    val settings by prefs.state.collectAsState()
    val health = remember(context) { CockpitAccessibilityService.health(context) }
    val canOverlay = remember(context) { runCatching { Settings.canDrawOverlays(context) }.getOrDefault(false) }

    EdgeLightSectionContent(
        settings = settings,
        accessSummary = edgeLightAccessSummary(health, canOverlay),
        onToggleMaster = { enabled ->
            prefs.setMasterEnabled(enabled)
            cockpit?.syncOverlayService()
        },
        onToggleUploads = prefs::setForUploads,
        onToggleDownloads = prefs::setForDownloads,
        onToggleExports = prefs::setForExports,
        onToggleHeat = prefs::setForHeat,
        onPreview = { cockpit?.edgeLightController?.triggerPreview() },
        extraContent = {
            EdgeLightAlertsSectionContent(
                settings = settings,
                onToggleCalls = prefs::setForCalls,
                onToggleMessages = prefs::setForMessages,
                onToggleWake = prefs::setWakeForAlerts,
                onAddPersonColor = prefs::setPersonColor,
                onRemovePersonColor = prefs::removePersonColor,
            )
        },
    )
}

internal fun edgeLightAccessSummary(health: AccessibilityHealth, canDrawOverlays: Boolean): String = when {
    health == AccessibilityHealth.CONNECTED ->
        "Ready over other apps and lock screen using DriveLift Accessibility."
    canDrawOverlays ->
        "Ready over other apps using Display over other apps. Turn on DriveLift Accessibility for lock-screen support."
    health == AccessibilityHealth.NEEDS_REENABLE ->
        "DriveLift Accessibility needs to be switched off and back on in Android settings."
    else ->
        "Needs DriveLift Accessibility or Display over other apps (already used by Dynamic Island)."
}

@Composable
internal fun EdgeLightSectionContent(
    settings: EdgeLightSettings,
    accessSummary: String,
    onToggleMaster: (Boolean) -> Unit,
    onToggleUploads: (Boolean) -> Unit,
    onToggleDownloads: (Boolean) -> Unit,
    onToggleExports: (Boolean) -> Unit,
    onToggleHeat: (Boolean) -> Unit,
    onPreview: () -> Unit,
    extraContent: (@Composable () -> Unit)? = null,
) {
    GlassPanel(Modifier.fillMaxWidth().testTag("settings-edge-light")) {
        Column(Modifier.padding(horizontal = Tokens.Gutter)) {
            EdgeLightToggleRow(
                title = "Edge light",
                description = "Draws a glowing border around the screen edge without blocking touches.",
                checked = settings.masterEnabled,
                tag = "edge-light-master",
                onToggle = onToggleMaster,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            EdgeLightToggleRow(
                title = "Uploads",
                description = "Fills as files upload to Google Drive.",
                checked = settings.forUploads,
                enabled = settings.masterEnabled,
                tag = "edge-light-uploads",
                onToggle = onToggleUploads,
            )
            EdgeLightToggleRow(
                title = "Downloads",
                description = "Fills for Save to Phone and link downloads.",
                checked = settings.forDownloads,
                enabled = settings.masterEnabled,
                tag = "edge-light-downloads",
                onToggle = onToggleDownloads,
            )
            EdgeLightToggleRow(
                title = "Video export",
                description = "Fills while exporting a video from the editor.",
                checked = settings.forExports,
                enabled = settings.masterEnabled,
                tag = "edge-light-exports",
                onToggle = onToggleExports,
            )
            EdgeLightToggleRow(
                title = "Phone getting warm",
                description = "Turns red using the island's battery temperature readings.",
                checked = settings.forHeat,
                enabled = settings.masterEnabled,
                tag = "edge-light-heat",
                onToggle = onToggleHeat,
            )
            if (extraContent != null) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                extraContent()
            }
            Spacer(Modifier.height(Tokens.Small))
            Text(
                accessSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Tokens.Small))
            OutlinedButton(
                onClick = onPreview,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = Tokens.TouchTarget)
                    .padding(bottom = Tokens.Medium)
                    .testTag("edge-light-preview"),
            ) {
                Text("Preview edge light")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EdgeLightAlertsSectionContent(
    settings: EdgeLightSettings,
    onToggleCalls: (Boolean) -> Unit,
    onToggleMessages: (Boolean) -> Unit,
    onAddPersonColor: (String, EdgeLightColorChoice) -> Unit,
    onRemovePersonColor: (String) -> Unit,
    onToggleWake: (Boolean) -> Unit = {},
) {
    var draftName by remember { mutableStateOf("") }
    var draftColor by remember { mutableStateOf(EdgeLightColorChoice.ROSE) }

    Column(Modifier.fillMaxWidth().testTag("edge-light-alerts")) {
        EdgeLightToggleRow(
            title = "Incoming calls",
            description = "Pulses until answered or ringing stops. Quiet during Do Not Disturb.",
            checked = settings.forCalls,
            enabled = settings.masterEnabled,
            tag = "edge-light-calls",
            onToggle = onToggleCalls,
        )
        EdgeLightToggleRow(
            title = "Messages",
            description = "Sweeps once in the sending app's colour. Quiet during Do Not Disturb.",
            checked = settings.forMessages,
            enabled = settings.masterEnabled,
            tag = "edge-light-messages",
            onToggle = onToggleMessages,
        )
        EdgeLightToggleRow(
            title = "Wake screen for alerts",
            description = "Turns the screen on for a few seconds when a call or message arrives, so the light shows. Not when the phone is face down, in a pocket or on Do Not Disturb. Uses a little battery.",
            checked = settings.wakeForAlerts,
            enabled = settings.masterEnabled && (settings.forCalls || settings.forMessages),
            tag = "edge-light-wake",
            onToggle = onToggleWake,
        )
        Spacer(Modifier.height(Tokens.Small))
        Text("People colours", style = MaterialTheme.typography.titleSmall)
        Text(
            "Only names and colours are saved. Message text is never read or stored.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Tokens.Hairline),
        )
        Spacer(Modifier.height(Tokens.Small))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            OutlinedTextField(
                value = draftName,
                onValueChange = { draftName = it },
                placeholder = { Text("Contact name") },
                singleLine = true,
                enabled = settings.masterEnabled,
                modifier = Modifier.weight(1f).testTag("edge-light-person-input"),
            )
            OutlinedButton(
                onClick = {
                    val clean = draftName.trim()
                    if (clean.isNotEmpty()) {
                        onAddPersonColor(clean, draftColor)
                        draftName = ""
                    }
                },
                enabled = settings.masterEnabled && draftName.trim().isNotEmpty(),
                modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("edge-light-person-add"),
            ) {
                Text("Add")
            }
        }
        Spacer(Modifier.height(Tokens.Small))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
            verticalArrangement = Arrangement.spacedBy(Tokens.Small),
        ) {
            EdgeLightColorChoice.entries.forEach { choice ->
                val selected = choice == draftColor
                Box(
                    modifier = Modifier
                        .size(Tokens.Icon)
                        .clip(CircleShape)
                        .background(choice.color, CircleShape)
                        .border(
                            width = if (selected) Tokens.Dashboard.HighlightBorder else Tokens.Hairline,
                            color = if (selected) MaterialTheme.colorScheme.onSurface else GlassPalette.WellEdge,
                            shape = CircleShape,
                        )
                        .clickable(enabled = settings.masterEnabled) { draftColor = choice },
                )
            }
        }
        if (settings.personColors.isNotEmpty()) {
            Spacer(Modifier.height(Tokens.Small))
            settings.personColors.forEach { (person, choice) ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = Tokens.Tiny),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Tokens.Small),
                ) {
                    Box(Modifier.size(Tokens.Small).clip(CircleShape).background(choice.color, CircleShape))
                    Text(
                        "$person · ${choice.label}",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { onRemovePersonColor(person) }) {
                        Icon(Icons.Outlined.Close, contentDescription = "Remove $person")
                    }
                }
            }
        }
        Spacer(Modifier.height(Tokens.Small))
        Text(
            EdgeLightAlerts.ANDROID_17_SCREEN_OFF_NOTE,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = Tokens.Small).testTag("edge-light-a17-note"),
        )
    }
}

@Composable
internal fun EdgeLightToggleRow(
    title: String,
    description: String,
    checked: Boolean,
    tag: String,
    onToggle: (Boolean) -> Unit,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onToggle)
            .padding(vertical = Tokens.Row)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Tokens.Medium),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
