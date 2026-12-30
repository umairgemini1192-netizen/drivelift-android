package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.Graph
import com.drivelift.app.ui.GlassPanel
import com.drivelift.app.ui.Tokens
import java.util.Locale
import kotlin.math.roundToInt

/** Where the owner types home, office and the Google key, once. Everything after that runs by itself. */
@Composable
fun DriveTimeSection() {
    val context = LocalContext.current
    val drive = remember(context) { Graph.get(context).driveTime }
    val state by drive.state.collectAsStateWithLifecycle()
    DriveTimeSectionContent(
        state = state,
        nowMs = System.currentTimeMillis(),
        onSave = drive::setUp,
        onLook = drive::lookOnce,
        onOpenMaps = { openWay(context, drive.destination(DriveWay.TO_OFFICE)) },
        onForget = drive::forget,
    )
}

private fun openWay(context: Context, destination: String) {
    runCatching { context.startActivity(DriveTimeContract.mapsIntent(context, destination)) }
}

/** The typed key is in no saved state, so Android writes it nowhere, and it is gone from the field once it is kept. */
@Composable
internal fun DriveTimeSectionContent(
    state: DriveTimeState,
    nowMs: Long,
    onSave: (home: String, office: String, key: String) -> Unit,
    onLook: () -> Unit,
    onOpenMaps: () -> Unit,
    onForget: () -> Unit,
) {
    var home by remember(state.home, state.isLoaded) { mutableStateOf(state.home) }
    var office by remember(state.office, state.isLoaded) { mutableStateOf(state.office) }
    var key by remember(state.hasKey, state.isLoaded) { mutableStateOf("") }
    val isChanged = home.trim() != state.home || office.trim() != state.office || key.isNotBlank()
    GlassPanel(Modifier.fillMaxWidth().testTag("settings-drive-time")) {
        Column(Modifier.padding(horizontal = Tokens.Gutter, vertical = Tokens.Medium), verticalArrangement = Arrangement.spacedBy(Tokens.Small)) {
            Text(
                driveStory(state, nowMs),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.testTag("drive-story").semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (state.figures != null) {
                // Google asks for its name beside each of its figures.
                Text(GOOGLE_MAPS_NAME, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Place(home, "Home", "drive-home") { home = it }
            Place(office, "Office", "drive-office") { office = it }
            OutlinedTextField(
                value = key,
                onValueChange = { key = it },
                label = { Text(if (state.hasKey) "Another Google key" else "Google key") },
                supportingText = { Text(if (state.hasKey) "A key is saved." else "From your own Google Cloud project.") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().testTag("drive-key"),
            )
            OutlinedButton(
                onClick = { if (isChanged) onSave(home, office, key) else onLook() },
                enabled = !state.isAsking && home.isNotBlank() && office.isNotBlank() && (state.hasKey || key.isNotBlank()),
                modifier = Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget).testTag("drive-save"),
            ) {
                Text(if (isChanged) "Save and check" else "Check now")
            }
            if (state.isSetUp) {
                TextButton(onOpenMaps, Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget).testTag("drive-open")) { Text("See the way in Google Maps") }
                TextButton(onForget, Modifier.fillMaxWidth().heightIn(min = Tokens.TouchTarget).testTag("drive-forget")) { Text("Remove places and key") }
            }
            Text(DRIVE_PRIVACY, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Place(typed: String, name: String, tag: String, onType: (String) -> Unit) = OutlinedTextField(
    value = typed,
    onValueChange = onType,
    label = { Text(name) },
    supportingText = { Text("Address with the city, or a Plus Code") },
    singleLine = true,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, autoCorrectEnabled = false),
    modifier = Modifier.fillMaxWidth().testTag(tag),
)

/** As Google writes it, in every language. */
internal const val GOOGLE_MAPS_NAME = "Google Maps"

internal const val DRIVE_PRIVACY =
    "Checked Monday to Friday, 9:00 to 10:30 AM to the office and 4:00 to 6:00 PM home, every 5 minutes while Home is on screen, and never more than 60 times a day. " +
        "Google gets the two places and your key. The launcher gets only the minutes. The places and the key are kept encrypted on this phone."

/** One line about the drive, or what is missing. */
internal fun driveStory(state: DriveTimeState, nowMs: Long): String {
    val figures = state.figures
    return when {
        !state.isSetUp -> "Shows on Home's ball how long the drive takes now."
        state.isAsking -> "Asking Google."
        state.problem != null -> problemStory(state.problem)
        figures == null -> "Ready. It shows on Home in the hours below."
        else -> {
            val reading = figures.reading
            val minutes = minutes(reading.seconds)
            val late = (minutes - minutes(reading.clearSeconds)).coerceAtLeast(0)
            val way = if (figures.way == DriveWay.TO_OFFICE) "Home to office" else "Office to home"
            val far = if (reading.meters > 0) String.format(Locale.US, ", %.1f km", reading.meters / 1000.0) else ""
            val ago = ((nowMs - figures.readAtMs) / 60_000L).coerceAtLeast(0L)
            val age = if (ago < 1L) "just now" else if (ago < 60L) "$ago min ago" else "${ago / 60L} h ago"
            "$way: $minutes min$far. " + (if (late > 0) "$late min of that is traffic. " else "The road is clear. ") + "Checked $age."
        }
    }
}

private fun minutes(seconds: Int): Int = (seconds / 60.0).roundToInt()

private fun problemStory(problem: DriveProblem): String = when (problem) {
    DriveProblem.KEY -> "Google does not accept this key for DriveLift. Check that it is copied whole, and that it is locked to this app."
    DriveProblem.BILLING -> "Billing is off in your Google Cloud project. Google asks for it even while the use is free."
    DriveProblem.API_OFF -> "The Routes API is off in your Google Cloud project."
    DriveProblem.PLACE -> "Google does not know one of the two places. Write the address with the city, or use its Plus Code from Google Maps."
    DriveProblem.NO_ROUTE -> "Google found no way between the two places. Write each address with the city, or use its Plus Code from Google Maps."
    DriveProblem.NOT_LIVE -> "Google had no live traffic just now. It is asked again at the next check."
    DriveProblem.LIMIT -> "The limit of checks is reached. It goes on tomorrow, or in the next month."
    DriveProblem.OFFLINE -> "No internet connection. Google is asked again at the next check."
    DriveProblem.OTHER -> "Google did not answer. It is asked again at the next check."
}
