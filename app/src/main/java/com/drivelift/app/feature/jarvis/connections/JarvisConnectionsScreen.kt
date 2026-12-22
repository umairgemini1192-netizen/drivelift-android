package com.drivelift.app.feature.jarvis.connections

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.Graph
import com.drivelift.app.ui.GlassPalette
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens

/**
 * Shared JARVIS Connections screen: per-feature network switches (all default off)
 * and Privacy mode (blocks every network call, including speech and cloud AI).
 */
@Composable
fun JarvisConnectionsScreen(
    onBack: () -> Unit,
    controller: JarvisConnectionsController = Graph.get(LocalContext.current).jarvisConnections,
) {
    val state by controller.state.collectAsStateWithLifecycle()
    val storageError by controller.storageError.collectAsStateWithLifecycle()
    JarvisConnectionsContent(
        state = state,
        storageError = storageError,
        onDismissStorageError = controller::clearStorageError,
        onTogglePrivacyMode = controller::setPrivacyMode,
        onToggleFeature = controller::setFeatureEnabled,
        onBack = onBack,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun JarvisConnectionsContent(
    state: JarvisConnectionsState,
    storageError: String? = null,
    onDismissStorageError: () -> Unit = {},
    onTogglePrivacyMode: (Boolean) -> Unit,
    onToggleFeature: (JarvisConnectionFeature, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = Color.Transparent,
                scrolledContainerColor = Color.Transparent,
            ),
            title = { Text("Connections") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                }
            },
        )
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Tokens.Edge)
                .padding(bottom = Tokens.Edge)
                .widthIn(max = Tokens.ReadableWidth),
        ) {
            SectionTitle("Privacy")
            if (storageError != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = Tokens.Small)
                        .clip(Tokens.PanelShape)
                        .background(MaterialTheme.colorScheme.errorContainer, Tokens.PanelShape)
                        .border(Tokens.Hairline, MaterialTheme.colorScheme.error, Tokens.PanelShape)
                        .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                        .testTag("jarvis-connections-storage-error"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.ErrorOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(Tokens.IconSmall),
                    )
                    Spacer(Modifier.width(Tokens.Small))
                    Text(
                        storageError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = onDismissStorageError) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "Dismiss",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(Tokens.IconSmall),
                        )
                    }
                }
            }
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Small)) {
                    ConnectionSwitchRow(
                        title = "Privacy mode",
                        body = "Stops every network call at once, including cloud AI and network speech. On-device features keep working.",
                        checked = state.privacyMode,
                        onChange = onTogglePrivacyMode,
                        modifier = Modifier.testTag("jarvis-privacy-mode-row"),
                    )
                    if (state.privacyMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = Tokens.Small)
                                .clip(Tokens.PanelShape)
                                .background(GlassPalette.Well, Tokens.PanelShape)
                                .border(Tokens.Hairline, GlassPalette.WellEdge, Tokens.PanelShape)
                                .padding(horizontal = Tokens.Medium, vertical = Tokens.Small)
                                .testTag("jarvis-privacy-mode-banner"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(Tokens.IconSmall),
                            )
                            Spacer(Modifier.width(Tokens.Small))
                            Text(
                                "Privacy mode is on. All network connections are blocked.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            SectionTitle("Network features")
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(horizontal = Tokens.Gutter)) {
                    JarvisConnectionFeature.entries.forEachIndexed { index, feature ->
                        val checked = state.isFeatureSwitchOn(feature)
                        val body = if (state.privacyMode && checked) {
                            "${feature.description} Blocked while privacy mode is on."
                        } else {
                            feature.description
                        }
                        ConnectionSwitchRow(
                            title = feature.title,
                            body = body,
                            checked = checked,
                            onChange = { on -> onToggleFeature(feature, on) },
                            modifier = Modifier.testTag("jarvis-connection-${feature.id}"),
                        )
                        if (index < JarvisConnectionFeature.entries.lastIndex) {
                            HorizontalDivider(
                                thickness = Tokens.Hairline,
                                color = GlassPalette.WellEdge,
                            )
                        }
                    }
                }
            }

            Text(
                "All network features start off. Switching a feature off or turning on privacy mode cancels active requests without retrying.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Tokens.Medium),
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(top = Tokens.Section, bottom = Tokens.Small),
    )
}

@Composable
private fun ConnectionSwitchRow(
    title: String,
    body: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = Tokens.Row),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier
                .weight(1f)
                .padding(end = Tokens.Gutter),
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                body,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}
