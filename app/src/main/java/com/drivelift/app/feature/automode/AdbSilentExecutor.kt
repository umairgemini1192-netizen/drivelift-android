package com.drivelift.app.feature.automode

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import com.drivelift.app.feature.hibernation.engine.AppDrainCandidate
import com.drivelift.app.feature.hibernation.engine.HibernationCommandBuilder
import com.drivelift.app.feature.hibernation.engine.HibernationMode
import com.drivelift.app.feature.hibernation.engine.SleepCommandExecutor
import com.drivelift.app.feature.hibernation.engine.SleepCommandTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runtime readiness of DriveLift's Built-in Auto Mode.
 */
enum class AutoModeAvailability {
    /** Paired, bootstrapped, and currently on Wi-Fi: ready to run silently. */
    READY,

    /** Paired and bootstrapped, but phone is not on Wi-Fi right now. */
    NEEDS_WIFI,

    /** Paired, but Step 3 one-time bootstrap still needs to finish. */
    BOOTSTRAP_INCOMPLETE,

    /** Not yet set up (or turned off by owner). */
    SETUP_REQUIRED,
}

/**
 * Snapshot of Auto Mode status and the effective execution mode for Cleaner and Sleep Mode.
 */
data class AutoModeStatusSnapshot(
    val availability: AutoModeAvailability,
    val effectiveMode: HibernationMode,
    val detail: String,
    val isConfigured: Boolean = availability == AutoModeAvailability.READY ||
        availability == AutoModeAvailability.NEEDS_WIFI,
)

/**
 * Result of attempting to run a batch of Cleaner or Sleep actions through Built-in Auto Mode.
 */
sealed interface AutoSessionOutcome<out T> {
    data class Completed<T>(val value: T) : AutoSessionOutcome<T>
    data class FallbackToGuided(val reason: String) : AutoSessionOutcome<Nothing>
}

/** Raw read-only CPU and thermal sensor output fetched in one Wireless debugging session. */
data class AdbHeatSnapshot(
    val cpuOutput: String,
    val thermalOutput: String,
)

/**
 * Built-in Auto Mode ADB executor implementing [SleepCommandExecutor] without Shizuku or any
 * external helper app.
 *
 * Manages:
 * - One-time pairing & bootstrap (`pm grant <appId> android.permission.WRITE_SECURE_SETTINGS`).
 *   Setup leaves Android's expiry of debugging approvals on; only the owner's switch turns it off.
 * - Fully automatic Clean/Sleep runs on Wi-Fi: enables `adb_wifi_enabled = 1` via
 *   `WRITE_SECURE_SETTINGS`, discovers the localhost TLS connect port, connects strictly to
 *   `127.0.0.1` with DriveLift's Keystore-protected key pair, executes validated commands with
 *   exit-code checking, and ALWAYS restores `adb_wifi_enabled` to its prior value when done.
 * - Deterministic fallback to Guided Pill with a plain-English reason whenever not on Wi-Fi or
 *   localhost connect fails.
 */
class AdbSilentExecutor(
    private val transport: AdbTransport,
    private val systemGateway: AutoModeSystemGateway,
    private val keyStorage: AdbKeyStorage,
    private val preferences: AutoModePreferences,
    private val protectedPackagesProvider: () -> Set<String> = { emptySet() },
    private val discoveryRetryDelayMs: Long = DEFAULT_DISCOVERY_RETRY_DELAY_MS,
    private val maxConnectDiscoveryAttempts: Int = DEFAULT_CONNECT_DISCOVERY_ATTEMPTS,
    private val commandTimeoutMs: Long = DEFAULT_COMMAND_TIMEOUT_MS,
    private val pairingDiscoveryTimeoutMs: Long = AdbTransport.PAIRING_DISCOVERY_TIMEOUT_MS,
) : SleepCommandExecutor {

    private val activeAutoSession = AtomicBoolean(false)
    private val sessionReconnectCount = AtomicInteger(0)

    @Volatile
    var lastSessionTurnedOffWirelessDebugging: Boolean = false
        private set

    var keepWirelessDebuggingOn: Boolean
        get() = preferences.keepWirelessDebuggingOn
        set(value) {
            preferences.keepWirelessDebuggingOn = value
        }

    /**
     * True while Android's expiry of debugging approvals is off. It is one phone-wide setting, so
     * it covers every computer the owner has approved, not only DriveLift's own pairing.
     */
    val pairingNeverExpires: Boolean
        get() = runCatching { systemGateway.getAdbAllowedConnectionTime() }.getOrNull() == 0L

    /** The owner's switch. False when Android did not let DriveLift write the setting. */
    fun setPairingNeverExpires(on: Boolean): Boolean = runCatching {
        systemGateway.setAdbAllowedConnectionTime(if (on) 0L else ANDROID_DEFAULT_APPROVAL_MS)
    }.getOrDefault(false)

    /**
     * Startup crash-recovery check: if a previous Auto Mode run crashed before its finally block
     * could close the debug port, turn Wireless debugging off and clear the persisted session flag.
     */
    fun recoverInterruptedSessionIfNeeded(): Boolean =
        recoverInterruptedSession(preferences, systemGateway)

    /**
     * Evaluates Built-in Auto Mode readiness without throwing.
     */
    fun inspectStatus(): AutoModeStatusSnapshot {
        val hasKey = runCatching { keyStorage.hasKeyPair() }.getOrDefault(false)
        val hasWriteSecure = runCatching { systemGateway.hasWriteSecureSettings() }.getOrDefault(false)
        val onWifi = runCatching { systemGateway.isOnWifi() }.getOrDefault(false)

        if (!preferences.isEnabled || !preferences.isPaired || !hasKey) {
            return AutoModeStatusSnapshot(
                availability = AutoModeAvailability.SETUP_REQUIRED,
                effectiveMode = HibernationMode.GUIDED_PILL,
                detail = "Turn on built-in Auto Mode once to clean and sleep apps without prompts.",
                isConfigured = false,
            )
        }

        if (!preferences.isBootstrapComplete || !hasWriteSecure) {
            return AutoModeStatusSnapshot(
                availability = AutoModeAvailability.BOOTSTRAP_INCOMPLETE,
                effectiveMode = HibernationMode.GUIDED_PILL,
                detail = "Finish one-time Auto Mode setup to run Clean and Sleep automatically.",
                isConfigured = false,
            )
        }

        if (!onWifi) {
            return AutoModeStatusSnapshot(
                availability = AutoModeAvailability.NEEDS_WIFI,
                effectiveMode = HibernationMode.GUIDED_PILL,
                detail = FALLBACK_REASON_NO_WIFI,
                isConfigured = true,
            )
        }

        val readyDetail = if (preferences.keepWirelessDebuggingOn) {
            "Auto Mode is on. Runs silently on Wi-Fi and leaves Wireless debugging on after runs."
        } else {
            "Auto Mode is on. Runs silently on Wi-Fi and turns Wireless debugging back off when done."
        }
        return AutoModeStatusSnapshot(
            availability = AutoModeAvailability.READY,
            effectiveMode = HibernationMode.AUTO_SILENT,
            detail = readyDetail,
            isConfigured = true,
        )
    }

    fun environmentSnapshot(): AutoModeEnvironmentSnapshot {
        val report = runCatching { systemGateway.developerOptionsReport() }.getOrNull()
        return environmentSnapshot(report)
    }

    private fun environmentSnapshot(report: DeveloperOptionsReport?): AutoModeEnvironmentSnapshot = AutoModeEnvironmentSnapshot(
        isDeveloperOptionsEnabled = report?.isOn ?: false,
        developerOptionsConfirmedByOwner = preferences.developerOptionsConfirmedByOwner,
        developerOptionsDiagnostics = report?.diagnosticsLine,
        isOnWifi = runCatching { systemGateway.isOnWifi() }.getOrDefault(false),
        hasStoredKeyPair = runCatching { keyStorage.hasKeyPair() }.getOrDefault(false),
        isPaired = preferences.isPaired,
        hasWriteSecureSettings = runCatching { systemGateway.hasWriteSecureSettings() }.getOrDefault(false),
        isBootstrapComplete = preferences.isBootstrapComplete,
        isAutoModeEnabled = preferences.isEnabled,
        pairingNeverExpires = pairingNeverExpires,
        notificationAccess = runCatching { systemGateway.notificationAccessState() }
            .getOrDefault(NotificationAccessState.ALLOWED),
        keepWirelessDebuggingOn = preferences.keepWirelessDebuggingOn,
    )

    /** Owner override for step 1, used when Android's Developer options flag reads off. */
    fun confirmDeveloperOptionsOn() {
        preferences.developerOptionsConfirmedByOwner = true
    }

    /**
     * Discovers `_adb-tls-pairing._tcp` on this phone with a 60 s default timeout and returns a
     * plain-English error if nothing is found.
     */
    suspend fun discoverPairingPortWithTimeout(
        timeoutMs: Long = pairingDiscoveryTimeoutMs,
    ): Result<Int> {
        if (!systemGateway.isOnWifi()) {
            return Result.failure(IllegalStateException("Connect to Wi-Fi before pairing Wireless debugging."))
        }
        return transport.discoverPairingPort(timeoutMs).fold(
            onSuccess = { port -> Result.success(port) },
            onFailure = { err -> Result.failure(IOException(PAIRING_DISCOVERY_TIMEOUT_MESSAGE, err)) },
        )
    }

    /**
     * Step 2: Pair with Android's Wireless debugging service on `127.0.0.1` using a 6-digit code.
     * Never logs or persists [pairingCode].
     */
    suspend fun pairWithCode(
        pairingCode: String,
        explicitPort: Int? = null,
        portFromDiscovery: Boolean = false,
    ): Result<Unit> {
        if (!systemGateway.isOnWifi()) {
            return Result.failure(IllegalStateException("Connect to Wi-Fi before pairing Wireless debugging."))
        }
        val normalized = pairingCode.filter { it in '0'..'9' }
        if (normalized.length != AutoModeWizardStateMachine.PAIRING_CODE_LENGTH) {
            return Result.failure(IllegalArgumentException("Enter the 6-digit pairing code shown in Wireless debugging."))
        }
        if (explicitPort != null && explicitPort !in 1..65535) {
            return Result.failure(IllegalArgumentException("Enter a valid pairing port between 1 and 65535."))
        }

        // Ensure DriveLift's RSA key pair exists before pairing.
        runCatching { keyStorage.loadOrCreateKeyPair() }
            .onFailure { return Result.failure(it) }

        // Android opens a new pairing service, on a new port, every time Pair device with pairing
        // code is opened, and stops it the moment that dialog closes. A port remembered from an
        // earlier discovery may therefore be dead, so look again briefly before using it. A port
        // the owner typed by hand is used exactly as typed.
        val port = when {
            explicitPort != null && !portFromDiscovery -> explicitPort
            explicitPort != null -> transport
                .discoverPairingPort(FRESH_PAIRING_DISCOVERY_TIMEOUT_MS.coerceAtMost(pairingDiscoveryTimeoutMs))
                .getOrDefault(explicitPort)
            else -> transport.discoverPairingPort(pairingDiscoveryTimeoutMs).getOrElse { err ->
                return Result.failure(IOException(PAIRING_DISCOVERY_TIMEOUT_MESSAGE, err))
            }
        }

        val paired = transport.pair(port, normalized)
        val failure = paired.exceptionOrNull()
        if (failure != null && isConnectionRefused(failure)) {
            return Result.failure(IOException(PAIRING_DIALOG_CLOSED_MESSAGE, failure))
        }
        return paired.onSuccess {
            preferences.isPaired = true
            preferences.isEnabled = true
        }
    }

    /**
     * Step 3: After first pairing, connect once to `127.0.0.1`, grant `WRITE_SECURE_SETTINGS`,
     * and automatically turn Wireless debugging OFF once setup completes (unless keep-on is enabled).
     */
    suspend fun runOneTimeBootstrap(): Result<Unit> {
        // Android already holds the grant (an earlier Finish got that far before DriveLift was
        // closed): finish the rest from here, with no Wireless debugging connection at all.
        if (completeBootstrapIfGranted()) return Result.success(Unit)
        if (!systemGateway.isOnWifi()) {
            return Result.failure(IllegalStateException("Connect to Wi-Fi to finish Auto Mode setup."))
        }
        val appId = runCatching {
            HibernationCommandBuilder.validatePackageName(systemGateway.applicationId())
        }.getOrElse { return Result.failure(it) }

        val connectResult = connectWithDiscoveryRetries()
        if (connectResult.isFailure) {
            return Result.failure(
                connectResult.exceptionOrNull()
                    ?: IOException("Could not connect to Wireless debugging to finish setup."),
            )
        }

        var bootstrapSucceeded = false
        return try {
            val grantCmd = buildGrantWriteSecureSettingsCommand(appId)
            executeCheckedShell(grantCmd).getOrThrow()

            preferences.isPaired = true
            preferences.isBootstrapComplete = true
            preferences.isEnabled = true
            preferences.storedHibernationMode = HibernationMode.AUTO_SILENT
            bootstrapSucceeded = true
            Result.success(Unit)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            withContext(NonCancellable) {
                runCatching { transport.disconnect() }
                if (bootstrapSucceeded && !preferences.keepWirelessDebuggingOn) {
                    runCatching { systemGateway.setAdbWifiEnabled(false) }
                }
            }
        }
    }

    /**
     * Finishes step 3 without Wireless debugging when Android already granted
     * `WRITE_SECURE_SETTINGS`. See the companion [completeBootstrapIfGranted].
     */
    fun completeBootstrapIfGranted(): Boolean = completeBootstrapIfGranted(preferences, systemGateway)

    /**
     * Turns off Built-in Auto Mode, deletes DriveLift's Keystore-protected RSA key pair, and clears
     * persisted flags. Android does not allow an app to revoke WRITE_SECURE_SETTINGS from itself,
     * so DriveLift stops using it immediately.
     */
    suspend fun turnOffAutoMode() {
        runCatching { transport.disconnect() }
        (transport as? LibAdbTransport)?.resetSession()
        keyStorage.deleteKeyPair()
        preferences.clearAutoModeState()
    }

    /**
     * Runs a whole Clean or Sleep batch inside a single automatic localhost ADB session.
     *
     * Lifecycle:
     * 1. Verifies Auto Mode is configured and device is on Wi-Fi.
     * 2. Persists `isSessionOpen = true` synchronously for crash recovery, then enables
     *    `adb_wifi_enabled = 1` if it was off.
     * 3. Discovers `_adb-tls-connect._tcp` and connects strictly to `127.0.0.1`.
     * 4. Executes [block] against the live session.
     * 5. In `finally` (inside [NonCancellable]), disconnects, ALWAYS turns `adb_wifi_enabled = 0`
     *    unless `preferences.keepWirelessDebuggingOn` is enabled, and clears `isSessionOpen`.
     */
    suspend fun <T> runWithAutoSession(
        block: suspend (AdbSilentExecutor) -> T,
    ): AutoSessionOutcome<T> {
        val status = inspectStatus()
        if (!status.isConfigured) {
            return AutoSessionOutcome.FallbackToGuided(status.detail)
        }
        if (status.availability == AutoModeAvailability.NEEDS_WIFI) {
            return AutoSessionOutcome.FallbackToGuided(FALLBACK_REASON_NO_WIFI)
        }

        val previousAdbWifiEnabled = runCatching { systemGateway.isAdbWifiEnabled() }.getOrDefault(false)
        lastSessionTurnedOffWirelessDebugging = false
        preferences.isSessionOpen = true

        if (!previousAdbWifiEnabled) {
            val turnedOn = runCatching { systemGateway.setAdbWifiEnabled(true) }.getOrDefault(false)
            if (!turnedOn) {
                preferences.isSessionOpen = false
                return AutoSessionOutcome.FallbackToGuided(
                    "Could not turn on Wireless debugging automatically - using guided steps this time",
                )
            }
        }

        activeAutoSession.set(true)
        sessionReconnectCount.set(0)
        try {
            val connectResult = connectWithDiscoveryRetries()
            if (connectResult.isFailure) {
                val errMsg = connectResult.exceptionOrNull()?.message
                val reason = if (errMsg.isNullOrBlank()) {
                    FALLBACK_REASON_CONNECT_FAILED
                } else {
                    "$FALLBACK_REASON_CONNECT_FAILED ($errMsg)"
                }
                return AutoSessionOutcome.FallbackToGuided(reason)
            }
            val value = block(this)
            return AutoSessionOutcome.Completed(value)
        } finally {
            withContext(NonCancellable) {
                activeAutoSession.set(false)
                runCatching { transport.disconnect() }
                if (!preferences.keepWirelessDebuggingOn) {
                    val turnedOff = runCatching { systemGateway.setAdbWifiEnabled(false) }.getOrDefault(false)
                    lastSessionTurnedOffWirelessDebugging = turnedOff ||
                        !runCatching { systemGateway.isAdbWifiEnabled() }.getOrDefault(true)
                } else {
                    lastSessionTurnedOffWirelessDebugging = false
                }
                preferences.isSessionOpen = false
            }
        }
    }

    /**
     * Implements [SleepCommandExecutor] for [com.drivelift.app.feature.hibernation.engine.SleepSessionStateMachine].
     * Validates the package name and protection rules, then executes `am force-stop <pkg>` with a
     * per-command timeout. If a command times out or the ADB session drops inside an active batch,
     * reconnects once so subsequent apps continue cleanly.
     */
    override suspend fun sleepApp(candidate: AppDrainCandidate): Result<List<String>> {
        val command = runCatching {
            buildForceStopCommand(
                packageName = candidate.packageName,
                protectedPackages = protectedPackagesProvider(),
            )
        }.getOrElse { return Result.failure(it) }

        // Each app is read back after the commands: one that does not report background as
        // restricted did not sleep (owner report, 23 December 2026 PKT: there was no proof).
        val verified: (Result<AdbCommandResult>) -> Result<List<String>> = { res ->
            res.mapCatching { out ->
                if (!sleepVerified(out.stdout)) error("${candidate.appLabel.ifBlank { candidate.packageName }} did not stay asleep")
                listOf(command)
            }
        }
        if (activeAutoSession.get()) {
            return verified(executeInsideActiveSession(command))
        }
        if (transport.isConnected()) {
            return verified(executeCheckedShell(command))
        }

        return when (val outcome = runWithAutoSession { verified(executeInsideActiveSession(command)) }) {
            is AutoSessionOutcome.Completed -> outcome.value
            is AutoSessionOutcome.FallbackToGuided -> Result.failure(IllegalStateException(outcome.reason))
        }
    }

    /**
     * Trims application caches across the device via `pm trim-caches 999999999999`.
     * Uses the active ADB session if already connected, or opens and closes a scoped session.
     */
    /**
     * Turns Android Auto on or off for the owner (island tile, owner request 23 December 2026
     * PKT). Only the two fixed commands for that one package can run here. The caller reads the
     * package's state back from the phone before showing it. Wireless debugging is left as it was.
     */
    suspend fun setAndroidAutoEnabled(turnOn: Boolean): Result<Unit> {
        val command = com.drivelift.app.feature.cockpit.hardware.AndroidAutoModel.commandFor(turnOn)
        if (activeAutoSession.get()) {
            return executeInsideActiveSession(command).map { }
        }
        if (transport.isConnected()) {
            return executeCheckedShell(command).map { }
        }
        return when (val outcome = runWithAutoSession { executeInsideActiveSession(command).map { } }) {
            is AutoSessionOutcome.Completed -> outcome.value
            is AutoSessionOutcome.FallbackToGuided -> Result.failure(IllegalStateException(outcome.reason))
        }
    }

    suspend fun trimCachesSilent(): Result<String> {
        val command = CMD_TRIM_CACHES
        if (activeAutoSession.get()) {
            return executeInsideActiveSession(command).map { command }
        }
        if (transport.isConnected()) {
            return executeCheckedShell(command).map { command }
        }

        return when (val outcome = runWithAutoSession { executeInsideActiveSession(command).map { command } }) {
            is AutoSessionOutcome.Completed -> outcome.value
            is AutoSessionOutcome.FallbackToGuided -> Result.failure(IllegalStateException(outcome.reason))
        }
    }

    /**
     * Battery intelligence (owner request, 17 December 2026): Android's own per-app battery use since
     * the last full charge, the figures Settings > Battery shows. The command is fixed, nothing in it
     * comes from outside, and it only reads: `-c` prints the checkin format without `--checkin`'s
     * side effect of deleting Android's saved checkin file. Only the summary and per-app lines are
     * kept. Uses the active session, or opens and closes one of its own.
     */
    suspend fun readBatteryUsageStats(): Result<String> {
        val command = CMD_BATTERY_USAGE
        if (activeAutoSession.get()) {
            return executeInsideActiveSession(command).map { it.stdout }
        }
        if (transport.isConnected()) {
            return executeCheckedShell(command).map { it.stdout }
        }
        return when (val outcome = runWithAutoSession { executeInsideActiveSession(command).map { it.stdout } }) {
            is AutoSessionOutcome.Completed -> outcome.value
            is AutoSessionOutcome.FallbackToGuided -> Result.failure(IllegalStateException(outcome.reason))
        }
    }

    /**
     * Read-only: fetches live CPU users and phone thermal sensors in a single Wireless debugging
     * session for "Why is it hot?". Never alters phone state.
     */
    suspend fun readHeatDiagnostics(): Result<AdbHeatSnapshot> {
        suspend fun readBoth(exec: suspend (String) -> Result<AdbCommandResult>): Result<AdbHeatSnapshot> {
            val cpu = exec(CMD_CPU_TOP).getOrElse { return Result.failure(it) }
            val thermal = exec(CMD_THERMAL_SENSORS).getOrElse { return Result.failure(it) }
            return Result.success(AdbHeatSnapshot(cpuOutput = cpu.stdout, thermalOutput = thermal.stdout))
        }
        if (activeAutoSession.get()) {
            return readBoth(::executeInsideActiveSession)
        }
        if (transport.isConnected()) {
            return readBoth(::executeCheckedShell)
        }
        return when (val outcome = runWithAutoSession { readBoth(::executeInsideActiveSession) }) {
            is AutoSessionOutcome.Completed -> outcome.value
            is AutoSessionOutcome.FallbackToGuided -> Result.failure(IllegalStateException(outcome.reason))
        }
    }

    private suspend fun executeInsideActiveSession(command: String): Result<AdbCommandResult> {
        if (!transport.isConnected()) {
            reconnectOnceIfAllowed()
        }
        val result = executeCheckedShell(command)
        if (result.isFailure) {
            val error = result.exceptionOrNull()
            val shouldReconnect = error is SleepCommandTimeoutException || !transport.isConnected()
            if (shouldReconnect) {
                reconnectOnceIfAllowed()
            }
        }
        return result
    }

    private suspend fun reconnectOnceIfAllowed(): Boolean {
        if (!sessionReconnectCount.compareAndSet(0, 1)) {
            return false
        }
        runCatching { transport.disconnect() }
        return connectWithDiscoveryRetries().isSuccess
    }

    private suspend fun executeCheckedShell(command: String): Result<AdbCommandResult> {
        val raw = try {
            if (commandTimeoutMs > 0L) {
                withTimeout(commandTimeoutMs) {
                    transport.runShell(command)
                }
            } else {
                transport.runShell(command)
            }
        } catch (timeout: TimeoutCancellationException) {
            // Re-throw if an enclosing scope or batch watchdog cancelled us; otherwise convert
            // our per-command timeout into a structured per-app skip error.
            currentCoroutineContext().ensureActive()
            val secs = (commandTimeoutMs / 1_000L).coerceAtLeast(1L)
            return Result.failure(
                SleepCommandTimeoutException(
                    "ADB shell command timed out after ${secs}s: $command",
                    timeout,
                ),
            )
        }
        val result = raw.getOrElse { return Result.failure(it) }
        if (!result.isSuccess) {
            val snippet = result.stdout.lines().firstOrNull { it.isNotBlank() }?.take(120)
            val detail = if (snippet.isNullOrBlank()) {
                "ADB command exited with code ${result.exitCode}: $command"
            } else {
                "ADB command exited with code ${result.exitCode}: $snippet"
            }
            return Result.failure(IOException(detail))
        }
        return Result.success(result)
    }

    private suspend fun connectWithDiscoveryRetries(): Result<Unit> {
        var lastError: Throwable? = null
        val attempts = maxConnectDiscoveryAttempts.coerceAtLeast(1)
        for (attempt in 1..attempts) {
            val portResult = transport.discoverConnectPort()
            val port = portResult.getOrNull()
            if (port != null) {
                val connected = transport.connect(port)
                if (connected.isSuccess) {
                    return Result.success(Unit)
                }
                lastError = connected.exceptionOrNull()
            } else {
                lastError = portResult.exceptionOrNull()
            }
            if (attempt < attempts && discoveryRetryDelayMs > 0L) {
                delay(discoveryRetryDelayMs)
            }
        }
        return Result.failure(lastError ?: IOException("Timed out connecting to localhost ADB."))
    }

    companion object {
        const val CMD_TRIM_CACHES = "pm trim-caches 999999999999"

        /** Read-only: per-app (`pwi`) and summary (`pws`) lines of Android's battery stats. */
        const val CMD_BATTERY_USAGE = "dumpsys batterystats -c | grep -E ',(pws|pwi),' || true"

        /** Read-only: live top CPU users (falls back to dumpsys cpuinfo if top fails). */
        const val CMD_CPU_TOP = "top -b -n 1 -m 15 || dumpsys cpuinfo | head -n 25 || true"

        /** Read-only: Android thermal service sensors. */
        const val CMD_THERMAL_SENSORS = "dumpsys thermalservice || true"
        /** Android's own expiry for an unused debugging approval: 7 days. */
        const val ANDROID_DEFAULT_APPROVAL_MS = 7L * 24 * 60 * 60 * 1000

        const val FALLBACK_REASON_NO_WIFI = "Auto Mode needs Wi-Fi - using guided steps this time"
        const val FALLBACK_REASON_CONNECT_FAILED = "Could not connect to Auto Mode - using guided steps this time"
        const val PAIRING_DISCOVERY_TIMEOUT_MESSAGE =
            "Could not find the Wireless debugging pairing service within 60 seconds. " +
                "Turn on Wireless debugging, open Pair device with pairing code, or enter the pairing port manually."

        /**
         * Shown when the pairing port refuses the connection: Android stops its pairing service as
         * soon as the Pair device with pairing code dialog closes, which happens when the owner
         * switches back to DriveLift to type the code.
         */
        const val PAIRING_DIALOG_CLOSED_MESSAGE =
            "Android's pairing dialog closed, so that code no longer works. Android stops pairing " +
                "as soon as you leave the Pair device with pairing code screen. Open it again and type " +
                "the new code into the DriveLift notification, or use split screen so the dialog stays open."

        /** Short look for the current pairing port before reusing one found earlier. */
        const val FRESH_PAIRING_DISCOVERY_TIMEOUT_MS = 4_000L

        /** True when [error] or any of its causes is a refused TCP connection (ECONNREFUSED). */
        fun isConnectionRefused(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 8) {
                if (current is java.net.ConnectException) return true
                val message = current.message.orEmpty()
                if (message.contains("ECONNREFUSED") || message.contains("Connection refused", ignoreCase = true)) {
                    return true
                }
                current = current.cause
                depth++
            }
            return false
        }

        const val DEFAULT_DISCOVERY_RETRY_DELAY_MS = 600L
        const val DEFAULT_CONNECT_DISCOVERY_ATTEMPTS = 3
        const val DEFAULT_COMMAND_TIMEOUT_MS = 15_000L

        /**
         * Lightweight startup recovery invoked in `DriveLiftApp.onCreate()` so a process crash
         * during an active Auto Mode session never leaves Wireless debugging open.
         */
        fun recoverInterruptedSession(
            preferences: AutoModePreferences,
            systemGateway: AutoModeSystemGateway,
        ): Boolean {
            if (!preferences.isSessionOpen) return false
            if (!preferences.keepWirelessDebuggingOn) {
                runCatching { systemGateway.setAdbWifiEnabled(false) }
            }
            preferences.isSessionOpen = false
            return true
        }

        /**
         * Step 3 is one command: grant `WRITE_SECURE_SETTINGS`. If DriveLift is closed after the grant but before setup is saved (the owner's
         * report on preview.94: Finish closed the app and the island), the next launch would show
         * step 3 again and repeat the same connection. Once the grant is in place nothing is left
         * to run, so this finishes setup with no connection and returns true. It returns false,
         * changing nothing, when setup is already complete, the phone was never paired or the
         * grant is missing.
         */
        fun completeBootstrapIfGranted(
            preferences: AutoModePreferences,
            systemGateway: AutoModeSystemGateway,
        ): Boolean {
            if (preferences.isBootstrapComplete || !preferences.isPaired) return false
            if (!runCatching { systemGateway.hasWriteSecureSettings() }.getOrDefault(false)) return false
            preferences.isBootstrapComplete = true
            preferences.isEnabled = true
            preferences.storedHibernationMode = HibernationMode.AUTO_SILENT
            if (!preferences.keepWirelessDebuggingOn) {
                runCatching { systemGateway.setAdbWifiEnabled(false) }
            }
            return true
        }

        /**
         * One shell line that puts an app to sleep and reads it back: background running is
         * restricted (it stays restricted until the app is opened or allowed again in its battery
         * settings), the app is marked inactive, it is stopped, then its background setting is
         * read so the result can be checked. Each step runs only if the one before worked.
         */
        fun buildForceStopCommand(
            packageName: String,
            protectedPackages: Set<String> = emptySet(),
        ): String {
            val specs = HibernationCommandBuilder.buildSleepSequence(
                packageName = packageName,
                options = com.drivelift.app.feature.hibernation.engine.HibernationCommandOptions(
                    restrictBackgroundAppOp = true,
                    setInactive = true,
                    forceStop = true,
                    suspendPackage = false,
                ),
                protectedPackages = protectedPackages,
            )
            val pkg = HibernationCommandBuilder.validatePackageName(packageName)
            return (specs.map { it.commandLine } + "appops get $pkg RUN_ANY_IN_BACKGROUND").joinToString(" && ")
        }

        /**
         * True unless the read-back names the background setting without "ignore". An empty
         * answer counts as done, since the commands before it already exited cleanly.
         */
        fun sleepVerified(stdout: String): Boolean {
            val line = stdout.lines().firstOrNull { it.contains("RUN_ANY_IN_BACKGROUND") } ?: return true
            return line.contains("ignore")
        }

        fun buildGrantWriteSecureSettingsCommand(applicationId: String): String {
            val validAppId = HibernationCommandBuilder.validatePackageName(applicationId)
            return "pm grant $validAppId android.permission.WRITE_SECURE_SETTINGS"
        }

        /**
         * Builds an Android App Info settings intent for Guided Clean and Guided Sleep fallback steps.
         */
        fun createAppInfoIntent(packageName: String): Intent {
            val safePackage = HibernationCommandBuilder.validatePackageName(packageName)
            return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", safePackage, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
