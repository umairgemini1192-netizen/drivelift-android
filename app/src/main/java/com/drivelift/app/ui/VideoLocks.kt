package com.drivelift.app.ui

import android.app.KeyguardManager
import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.core.content.ContextCompat
import com.drivelift.app.feature.desktopdrop.ui.findFragmentActivity

/**
 * The player's two locks (player brief stage 5, 20 December 2026).
 *
 * - Touch lock: the video keeps playing and every touch on the player is ignored, so a pocket or
 *   a child cannot pause, seek or close it. One Unlock button stays on screen (faint until the
 *   screen is touched), so it is never hidden and TalkBack can reach it. It is not a lock against
 *   people and never says it is.
 * - Privacy lock: the video pauses at once and a plain cover hides the picture, the name and the
 *   controls; the window is kept out of screenshots and the Recents preview. Only the phone's own
 *   check (fingerprint, face, PIN, pattern or password, the same check DriveLift's lock uses)
 *   takes it off. A cancelled or failed check keeps the cover. It survives rotation. A phone with
 *   no screen lock cannot use it, and is told how to set one up.
 *
 * While either lock is on, the player never starts background audio or picture-in-picture.
 */
internal object PlayerUnlock {
    /** Whether the phone has a check that can take a privacy lock off. */
    fun ready(context: Context): Boolean {
        val result = BiometricManager.from(context).canAuthenticate(BiometricAuthenticator.AUTHENTICATORS)
        val secure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure ?: true
        return BiometricAuthenticator.availabilityFor(result, secure) == BiometricAvailability.READY
    }

    /** Opens the phone's check. False when it could not be opened (no activity to show it in). */
    fun prompt(context: Context, onUnlocked: () -> Unit, onNotUnlocked: (String) -> Unit): Boolean {
        val activity = context.findFragmentActivity() ?: return false
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onUnlocked()

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                onNotUnlocked(privacyUnlockProblem(errorCode, errString.toString()))
            }
        }
        BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Show the video")
                .setSubtitle("Confirm it's you to take the privacy lock off.")
                .setAllowedAuthenticators(BiometricAuthenticator.AUTHENTICATORS)
                .setConfirmationRequired(false)
                .build(),
        )
        return true
    }
}

/** What the cover says after the check did not unlock. */
internal fun privacyUnlockProblem(errorCode: Int, message: String): String = when (errorCode) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    BiometricPrompt.ERROR_CANCELED,
    -> "Still locked. Tap Unlock to try again."
    BiometricPrompt.ERROR_LOCKOUT,
    BiometricPrompt.ERROR_LOCKOUT_PERMANENT,
    -> "Too many tries. Use your PIN, pattern or password, or try again later."
    else -> "Still locked: $message"
}

/** Message when privacy lock is asked for on a phone with nothing to check against. */
internal const val PRIVACY_LOCK_NEEDS_SCREEN_LOCK =
    "Privacy lock needs a screen lock. Set a PIN, pattern, password or fingerprint in the phone's Settings, under Security."

/** Background audio and picture-in-picture are allowed only with both locks off and a source that is not private. */
internal fun mayLeaveThePlayer(touchLocked: Boolean, privacyLocked: Boolean, restricted: Boolean): Boolean =
    !touchLocked && !privacyLocked && !restricted

/** Swallows every touch on the player while touch lock is on; one Unlock button stays reachable. */
@Composable
internal fun TouchLockLayer(hintShown: Boolean, onTouched: () -> Unit, onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .testTag("video-touch-lock")
            .semantics { contentDescription = "Touch lock is on. The video keeps playing." }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.any { it.pressed }) onTouched()
                        event.changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        FilledTonalButton(
            onClick = onUnlock,
            modifier = Modifier
                .padding(bottom = Tokens.Edge * 2)
                .heightIn(min = Tokens.TouchTarget)
                .alpha(if (hintShown) 1f else 0.45f)
                .testTag("video-unlock"),
        ) {
            Icon(Icons.Outlined.LockOpen, contentDescription = null)
            Spacer(Modifier.width(Tokens.Small))
            Text("Unlock touch")
        }
    }
}

/** Hides the picture, the name and the controls until the phone's own check passes. */
@Composable
internal fun PrivacyLockCover(problem: String?, onUnlock: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxSize()
            .background(GlassPalette.OledBlack)
            .testTag("video-privacy-cover")
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Tokens.Medium),
            modifier = Modifier.padding(Tokens.Edge),
        ) {
            Icon(Icons.Outlined.Lock, contentDescription = null, modifier = Modifier.size(Tokens.TouchTarget), tint = MaterialTheme.colorScheme.onSurface)
            Text("Privacy lock is on", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            if (problem != null) {
                Text(
                    problem,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("video-privacy-problem"),
                )
            }
            FilledTonalButton(onClick = onUnlock, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-privacy-unlock")) {
                Text("Unlock")
            }
        }
    }
}

/** "Resumed at 1:23" with Restart, shown for a moment when a video opens where it was left. */
@Composable
internal fun ResumeChip(positionMs: Long, onRestart: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .background(GlassPalette.Well, Tokens.PillShape)
            .padding(start = Tokens.Medium)
            .testTag("video-resume-chip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Resumed at ${formatPlaybackTime(positionMs)}",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
        TextButton(onClick = onRestart, modifier = Modifier.heightIn(min = Tokens.TouchTarget).testTag("video-resume-restart")) {
            Text("Restart")
        }
    }
}
