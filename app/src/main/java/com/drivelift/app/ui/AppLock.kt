package com.drivelift.app.ui

import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * Why the app is still locked after an attempt, shown on the locked screen.
 */
sealed interface LockProblem {
    data object Cancelled : LockProblem
    data object NotEnrolled : LockProblem

    /**
     * The phone has no screen lock (PIN, pattern or password) and no fingerprint or face, so there
     * is nothing to check against. The locked screen offers to open DriveLift anyway.
     */
    data object NoScreenLock : LockProblem
    data object Unavailable : LockProblem
    data class Lockout(val permanent: Boolean) : LockProblem
    data class Error(val message: String) : LockProblem
}

/**
 * The biometric lock for one app process.
 *
 * Session boundary (issue 19):
 * - A new process always starts locked: nothing here is ever written to storage.
 * - The session ends when the screen turns off ([lock] from the app's screen-off receiver) and
 *   when the activity really finishes (Back from the root or swiped away in Recents), so the next
 *   launch asks again even if background uploads kept the process alive.
 * - Configuration changes, Home, Recents and returning from Google authorization, Android's
 *   removal consent or an external viewer keep the session, because none of them ends it.
 *
 * Locking only hides the UI. Uploads, retries and verification carry on, and unlocking grants
 * nothing beyond showing the app: removal still needs its own confirmation.
 */
class AppLock {
    data class State(
        val unlocked: Boolean = false,
        /** The system prompt is on screen; no second one may be started. */
        val prompting: Boolean = false,
        val problem: LockProblem? = null,
        /** Increases on every lock, so each new lock gets exactly one automatic prompt. */
        val epoch: Int = 0,
        val autoPromptedEpoch: Int = -1,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun lock() = _state.update { State(epoch = it.epoch + 1) }

    /** Claims the automatic prompt for the current lock. False if it was already used. */
    fun claimAutoPrompt(): Boolean {
        var claimed = false
        _state.update {
            if (it.unlocked || it.prompting || it.autoPromptedEpoch == it.epoch) it
            else {
                claimed = true
                it.copy(autoPromptedEpoch = it.epoch)
            }
        }
        return claimed
    }

    fun onPromptShown() = _state.update { it.copy(prompting = true, problem = null) }
    fun onUnlocked() = _state.update { it.copy(unlocked = true, prompting = false, problem = null) }
    fun onProblem(problem: LockProblem) = _state.update { it.copy(prompting = false, problem = problem) }
}

enum class BiometricAvailability {
    READY,
    NOT_ENROLLED,
    UNAVAILABLE,

    /** No screen lock and no biometric at all: the app opens with a note instead of staying locked. */
    NO_SCREEN_LOCK,
}

/** Starts a biometric check. Results go to [AppLock], not to whoever asked. */
interface Authenticator {
    fun availability(context: Context): BiometricAvailability
    fun authenticate(context: Context)
}

/**
 * Android's own BiometricPrompt. DriveLift never sees, stores or sends biometric data.
 *
 * The prompt takes a fingerprint or face, or the phone's own PIN, pattern or password
 * ([AUTHENTICATORS]). Owner report, 18 December 2026: on a OnePlus 7T Pro with no fingerprint set
 * up the app asked for a biometric and could not be opened. A phone with no screen lock at all
 * reports [BiometricAvailability.NO_SCREEN_LOCK], and the locked screen offers to open the app.
 */
class BiometricAuthenticator(private val lock: AppLock) : Authenticator {
    // Held strongly for the activity's lifetime so retries and the prompt after a screen-off lock
    // always have it; released in [unbind] so the activity is never leaked.
    private var prompt: BiometricPrompt? = null
    private var owner: FragmentActivity? = null

    /**
     * Called from the activity's onCreate, as BiometricPrompt requires, so a prompt that is open
     * during a configuration change reports to the new activity.
     */
    fun bind(activity: FragmentActivity) {
        owner = activity
        prompt = BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), Callback(lock))
    }

    /** Called from the activity's onDestroy. A newer activity that already bound is left alone. */
    fun unbind(activity: FragmentActivity) {
        if (owner === activity) {
            owner = null
            prompt = null
        }
    }

    override fun availability(context: Context): BiometricAvailability =
        availabilityFor(
            result = BiometricManager.from(context).canAuthenticate(AUTHENTICATORS),
            deviceSecure = context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure ?: true,
        )

    override fun authenticate(context: Context) {
        val current = prompt
        if (current == null || context.findFragmentActivity() == null) {
            lock.onProblem(LockProblem.Error("the unlock prompt could not be opened"))
            return
        }
        lock.onPromptShown()
        current.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock DriveLift")
                .setSubtitle("Confirm it's you to see your files and transfers.")
                // With the screen lock allowed Android draws its own "Use PIN" button, and a
                // negative button is not allowed.
                .setAllowedAuthenticators(AUTHENTICATORS)
                .setConfirmationRequired(false)
                .build(),
        )
    }

    private class Callback(private val lock: AppLock) : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = lock.onUnlocked()

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
            lock.onProblem(problemFor(errorCode, errString.toString()))
        }
        // A single unrecognised finger or face keeps the prompt open; Android counts the attempts.
    }

    companion object {
        /** A fingerprint or face, or the phone's PIN, pattern or password. */
        const val AUTHENTICATORS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

        /**
         * What Android's answer for [AUTHENTICATORS] means. With the screen lock allowed,
         * "none enrolled" means the phone has no screen lock and no biometric at all. Some phones
         * (Maryam's OnePlus 7T Pro, 18 December 2026) answer "hardware unavailable" instead, which
         * left the app on a dead end: whenever the phone has no screen lock ([deviceSecure] false)
         * the app is treated as having nothing to check, whatever the biometric hardware reports.
         */
        fun availabilityFor(result: Int, deviceSecure: Boolean = true): BiometricAvailability = when {
            result == BiometricManager.BIOMETRIC_SUCCESS -> BiometricAvailability.READY
            result == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED || !deviceSecure -> BiometricAvailability.NO_SCREEN_LOCK
            else -> BiometricAvailability.UNAVAILABLE
        }

        fun problemFor(errorCode: Int, message: String): LockProblem = when (errorCode) {
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
            BiometricPrompt.ERROR_CANCELED,
            BiometricPrompt.ERROR_TIMEOUT -> LockProblem.Cancelled
            BiometricPrompt.ERROR_LOCKOUT -> LockProblem.Lockout(permanent = false)
            BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> LockProblem.Lockout(permanent = true)
            BiometricPrompt.ERROR_NO_BIOMETRICS -> LockProblem.NotEnrolled
            BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> LockProblem.NoScreenLock
            BiometricPrompt.ERROR_HW_NOT_PRESENT,
            BiometricPrompt.ERROR_HW_UNAVAILABLE -> LockProblem.Unavailable
            else -> LockProblem.Error(message)
        }
    }
}

private tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
