package com.drivelift.app.feature.cleaner

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.util.Log
import com.drivelift.app.Graph
import com.drivelift.app.feature.automode.AdbPairingNotifier
import com.drivelift.app.feature.automode.AdbSilentExecutor
import com.drivelift.app.feature.automode.AutoModeCrashGuard
import com.drivelift.app.feature.automode.AdbTransport
import com.drivelift.app.feature.automode.AndroidAutoModeSystemGateway
import com.drivelift.app.feature.automode.AndroidKeystoreAdbKeyStorage
import com.drivelift.app.feature.automode.AutoModeAvailability
import com.drivelift.app.feature.automode.AutoModeStatusSnapshot
import com.drivelift.app.feature.automode.AutoModeWizardState
import com.drivelift.app.feature.automode.AutoModeWizardStateMachine
import com.drivelift.app.feature.automode.AutoModeWizardStep
import com.drivelift.app.feature.automode.AutoSessionOutcome
import com.drivelift.app.feature.automode.LibAdbTransport
import com.drivelift.app.feature.automode.NotificationAccessState
import com.drivelift.app.feature.automode.SharedPrefsAutoModePreferences
import com.drivelift.app.feature.cleaner.cache.GuidedPillState
import com.drivelift.app.feature.cleaner.cache.AndroidAppStorageStatsSource
import com.drivelift.app.feature.cleaner.cache.AndroidCacheMeter
import com.drivelift.app.feature.cleaner.cache.AutoCacheClearNotice
import com.drivelift.app.feature.cleaner.cache.AutoCacheClearRunner
import com.drivelift.app.feature.cleaner.cache.CacheMeter
import com.drivelift.app.feature.cleaner.cache.GuidedCleanTarget
import com.drivelift.app.feature.cleaner.cache.autoClearSummary
import com.drivelift.app.feature.cleaner.cache.evaluateTrimResult
import com.drivelift.app.feature.cleaner.cache.trimSummaryText
import com.drivelift.app.feature.cockpit.overlay.CockpitAccessibilityService
import com.drivelift.app.feature.cleaner.cache.GuidedSessionController
import com.drivelift.app.feature.cleaner.engine.AppCacheAndUsageAggregator
import com.drivelift.app.feature.cleaner.engine.CleanerCategory
import com.drivelift.app.feature.cleaner.engine.CleanerCategoryGroup
import com.drivelift.app.feature.cleaner.engine.CleanerItem
import com.drivelift.app.feature.cleaner.engine.DeepJunkScanner
import com.drivelift.app.feature.cleaner.engine.DuplicateFileFinder
import com.drivelift.app.feature.cleaner.engine.DuplicateGroup
import com.drivelift.app.feature.cleaner.engine.SafeStorageCleanupExecutor
import com.drivelift.app.feature.cleaner.ui.CleanerDashboardUiState
import com.drivelift.app.feature.cleaner.ui.CleanerScanStep
import com.drivelift.app.feature.cleaner.ui.DeepCleanCardSummary
import com.drivelift.app.feature.cleaner.ui.DeepCleanDestination
import com.drivelift.app.feature.hibernation.engine.AppDrainCandidate
import com.drivelift.app.feature.hibernation.engine.BackgroundDrainerScorer
import com.drivelift.app.feature.hibernation.engine.HibernationMode
import com.drivelift.app.feature.hibernation.engine.ProtectedAppRule
import com.drivelift.app.feature.hibernation.engine.ProtectionReason
import com.drivelift.app.feature.hibernation.engine.SleepSessionStateMachine
import com.drivelift.app.feature.hibernation.ui.SleepModeUiState
import com.drivelift.app.feature.hibernation.ui.defaultProtectedRules
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-contained coordinator wiring Storage Cleaner, Sleep Mode, Android StorageStatsManager /
 * UsageStatsManager, Built-in Auto Mode (embedded localhost Wireless Debugging ADB client), and
 * Guided Pill fallback.
 */
class CleanerSleepModule(
    private val app: Application,
    private val graph: Graph,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val statsSource = AndroidAppStorageStatsSource(
        context = app,
        nowMs = { graph.clock() },
    )
    private val protectionPrefs = app.getSharedPreferences("sleep_protection_prefs", android.content.Context.MODE_PRIVATE)
    private val unprotectedMessengers = MutableStateFlow<Set<String>>(
        protectionPrefs.getStringSet("unprotected_messengers", emptySet())?.toSet().orEmpty(),
    )
    private val userWhitelistPackages = MutableStateFlow<List<ProtectedAppRule>>(emptyList())

    private val autoModeKeyStorage = AndroidKeystoreAdbKeyStorage(app)
    private val autoModePrefs = SharedPrefsAutoModePreferences(app)
    val autoModeSystemGateway = AndroidAutoModeSystemGateway(app)
    private val autoModeTransport = LibAdbTransport(app, autoModeKeyStorage)
    private val autoModeWizardMachine = AutoModeWizardStateMachine()

    val adbSilentExecutor = AdbSilentExecutor(
        transport = autoModeTransport,
        systemGateway = autoModeSystemGateway,
        keyStorage = autoModeKeyStorage,
        preferences = autoModePrefs,
        protectedPackagesProvider = {
            val activeMessengers =
                com.drivelift.app.feature.hibernation.engine.BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES -
                    unprotectedMessengers.value
            userWhitelistPackages.value.map { it.packageName }.toSet() + activeMessengers
        },
    )

    private val junkScanner = DeepJunkScanner(nowMs = { graph.clock() })
    private val duplicateFinder = DuplicateFileFinder()
    private val appAggregator = AppCacheAndUsageAggregator(
        statsSource = statsSource,
        nowMs = { graph.clock() },
    )
    private val cleanupExecutor = SafeStorageCleanupExecutor()
    private val drainerScorer = BackgroundDrainerScorer()
    private val sleepStateMachine = SleepSessionStateMachine()
    private val guidedCleanController = GuidedSessionController(sleepStateMachine, nowMs = { graph.clock() })
    private val guidedSleepController = GuidedSessionController(
        sleepStateMachine = sleepStateMachine,
        nowMs = { graph.clock() },
        isAppAlreadyStopped = { pkg -> isPackageStopped(pkg) },
    )

    private var cachedDuplicateGroups: List<DuplicateGroup> = emptyList()
    private var initialScanTriggered = false
    private var activeAutoCleanJob: Job? = null

    /** Counts the cleans, so one that was replaced never takes the "cleaning" state from the next. */
    private val cleanRuns = java.util.concurrent.atomic.AtomicInteger(0)
    private var activeAutoSleepJob: Job? = null
    private var pairingDiscoveryJob: Job? = null

    /**
     * True while the Auto Mode setup screen is in the back stack (also while the owner is in
     * Android Settings for it). Step 2 work starts on its own only then, never for owners who
     * merely have Developer options on.
     */
    @Volatile
    var autoModeSetupOpen: Boolean = false
    private val autoSleepCancelRequested = AtomicBoolean(false)

    // Step 3 running now (from Finish or the pairing notification). While it runs, a status refresh
    // must not finish setup from the grant itself: that would turn Wireless debugging off under
    // the live connection.
    private val bootstrapRunning = java.util.concurrent.atomic.AtomicInteger(0)

    // Set before the wizard state below is first worked out, so a launch after setup was cut
    // short opens on the right step and says what happened.
    private val interruptedSetupMessage: String? = run {
        if (adbSilentExecutor.recoverInterruptedSessionIfNeeded()) AutoModeCrashGuard.noteInterruptedSession(app)
        val interrupted = AutoModeCrashGuard.takeInterruptedSetup(app)
        // The grant may have gone through before DriveLift closed: finish from here if so.
        if (adbSilentExecutor.completeBootstrapIfGranted()) null else interrupted
    }

    private val _autoModeWizardState = MutableStateFlow(
        autoModeWizardMachine.onEnvironmentUpdated(
            AutoModeWizardState(),
            adbSilentExecutor.environmentSnapshot(),
        ).let { state -> interruptedSetupMessage?.let { autoModeWizardMachine.onBootstrapFailed(state, it) } ?: state },
    )
    val autoModeWizardState: StateFlow<AutoModeWizardState> = _autoModeWizardState.asStateFlow()

    private val _cleanerState = MutableStateFlow(
        CleanerDashboardUiState(
            autoModeStatus = adbSilentExecutor.inspectStatus(),
        ),
    )
    val cleanerState: StateFlow<CleanerDashboardUiState> = _cleanerState.asStateFlow()

    private val _sleepState = MutableStateFlow(
        SleepModeUiState(
            autoModeStatus = adbSilentExecutor.inspectStatus(),
            protectedRules = defaultProtectedRules(),
        ),
    )
    val sleepState: StateFlow<SleepModeUiState> = _sleepState.asStateFlow()

    fun ensureInitialScan() {
        if (!initialScanTriggered) {
            initialScanTriggered = true
            runFullCleanerScan()
        }
    }

    fun runFullCleanerScan(keepCelebration: Boolean = false) {
        scope.launch {
            val status = adbSilentExecutor.inspectStatus()
            val hasUsage = statsSource.hasUsageStatsAccess()
            _cleanerState.update {
                it.copy(
                    isLoading = !keepCelebration,
                    scannedFileCount = 0,
                    scanStep = CleanerScanStep.FILES,
                    errorMessage = null,
                    needsUsageAccess = !hasUsage,
                    autoModeStatus = status,
                    celebrationReclaimedBytes = if (keepCelebration) it.celebrationReclaimedBytes else null,
                    celebrationWirelessDebuggingTurnedOff = if (keepCelebration) it.celebrationWirelessDebuggingTurnedOff else false,
                )
            }

            runCatching {
                val roots = defaultScanRoots()
                val junkResult = junkScanner.scan(roots) { count ->
                    _cleanerState.update { it.copy(scannedFileCount = count) }
                }
                _cleanerState.update { it.copy(scannedFileCount = junkResult.scannedFileCount, scanStep = CleanerScanStep.APPS) }
                val appGroups = if (hasUsage) appAggregator.aggregate() else emptyList()
                _cleanerState.update { it.copy(scanStep = CleanerScanStep.DUPLICATES) }
                val dupGroups = duplicateFinder.findDuplicates(roots)
                cachedDuplicateGroups = dupGroups

                val allGroups = mergeGroups(junkResult.groups, appGroups, dupGroups)
                val deviceStorage = statsSource.queryDeviceStorageSummary()
                val breakdown = appAggregator.buildCapacityBreakdown(
                    totalDeviceBytes = deviceStorage.totalBytes,
                    freeDeviceBytes = deviceStorage.freeBytes,
                    groups = allGroups,
                    duplicateGroups = dupGroups,
                )

                val defaultSelectedIds = allGroups.asSequence()
                    .flatMap { it.items.asSequence() }
                    .filter { it.selectedByDefault }
                    .map { it.id }
                    .toSet()

                val deepCards = buildDeepCleanCards(allGroups, dupGroups)

                _cleanerState.update {
                    it.copy(
                        isLoading = false,
                        needsUsageAccess = !hasUsage,
                        groups = allGroups,
                        selectedItemIds = if (keepCelebration) it.selectedItemIds else defaultSelectedIds,
                        breakdown = breakdown,
                        deepCleanCards = deepCards,
                        scannedFileCount = junkResult.scannedFileCount,
                        autoModeStatus = status,
                    )
                }
            }.onFailure { err ->
                _cleanerState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "Unable to complete storage scan.",
                    )
                }
            }
        }
    }

    fun toggleCategoryExpanded(category: CleanerCategory) {
        _cleanerState.update { state ->
            val next = if (category in state.expandedCategories) {
                state.expandedCategories - category
            } else {
                state.expandedCategories + category
            }
            state.copy(expandedCategories = next)
        }
    }

    fun toggleCategorySelection(category: CleanerCategory) {
        _cleanerState.update { state ->
            val group = state.groups.firstOrNull { it.category == category } ?: return@update state
            val itemIds = group.items.map { it.id }.toSet()
            val allSelected = itemIds.isNotEmpty() && itemIds.all { it in state.selectedItemIds }
            val next = if (allSelected) {
                state.selectedItemIds - itemIds
            } else {
                state.selectedItemIds + itemIds
            }
            state.copy(selectedItemIds = next)
        }
    }

    fun toggleItemSelection(itemId: String) {
        _cleanerState.update { state ->
            val next = if (itemId in state.selectedItemIds) {
                state.selectedItemIds - itemId
            } else {
                state.selectedItemIds + itemId
            }
            state.copy(selectedItemIds = next)
        }
    }

    fun focusDeepCleanCategory(destination: DeepCleanDestination) {
        val targetCategory = when (destination) {
            DeepCleanDestination.WHATSAPP -> CleanerCategory.WHATSAPP_BLOAT
            DeepCleanDestination.LARGE_FILES -> CleanerCategory.LARGE_FILE
            DeepCleanDestination.DUPLICATES -> CleanerCategory.DUPLICATE_FILES
            DeepCleanDestination.RARELY_USED -> CleanerCategory.RARELY_USED_FILES
            DeepCleanDestination.SLEEP_MODE -> return
        }
        _cleanerState.update { state ->
            state.copy(
                celebrationReclaimedBytes = null,
                expandedCategories = state.expandedCategories + targetCategory,
            )
        }
    }

    fun executeSelectedCleanup() {
        activeAutoCleanJob?.cancel()
        val run = cleanRuns.incrementAndGet()
        activeAutoCleanJob = scope.launch {
            coroutineContext.job.invokeOnCompletion {
                if (cleanRuns.get() == run) _cleanerState.update { it.copy(cleaningCount = null) }
            }
            val state = _cleanerState.value
            val selectedItems = state.groups.flatMap { it.items }.filter { it.id in state.selectedItemIds }
            if (selectedItems.isEmpty()) return@launch
            _cleanerState.update { it.copy(cleaningCount = selectedItems.size) }

            val cacheItems = selectedItems.filter {
                it.category == CleanerCategory.HIDDEN_CACHE || it.category == CleanerCategory.VISIBLE_CACHE
            }
            val filePaths = selectedItems
                .filterNot { it.category == CleanerCategory.HIDDEN_CACHE || it.category == CleanerCategory.VISIBLE_CACHE }
                .filterNot { it.category == CleanerCategory.RARELY_USED_APPS }
                .map { it.path }

            val fileResult = if (filePaths.isNotEmpty()) {
                cleanupExecutor.execute(
                    targetPaths = filePaths,
                    duplicateGroups = cachedDuplicateGroups,
                    protectedRoots = setOf(app.filesDir.absolutePath, app.noBackupFilesDir.absolutePath),
                    dryRun = false,
                )
            } else {
                null
            }

            var totalReclaimed = fileResult?.reclaimedBytes ?: 0L
            var totalDeleted = fileResult?.deletedPaths?.size ?: 0
            val clearedPackages = linkedSetOf<String>()
            var wirelessDebuggingTurnedOff = false
            var autoClearSummary: String? = null

            val status = adbSilentExecutor.inspectStatus()
            val guidedTargets = mutableListOf<GuidedCleanTarget>()
            var fallbackReason: String? = null
            var autoModeSkipNote: String? = null
            var trimNote: String? = null

            try {
                if (cacheItems.isNotEmpty()) {
                    val cacheTargets = cacheItems
                        .mapNotNull { item -> item.packageName?.let { GuidedCleanTarget(it, item.name, item.sizeBytes) } }
                        .distinctBy { it.packageName }
                    val cachePackages = cacheTargets.map { it.packageName }
                    // DriveLift closed during the last Auto Mode session (owner report on preview.96:
                    // Clean now closed the app and the island). This clean skips the Auto Mode
                    // connection once and uses the one-tap steps, so a fault there cannot close the
                    // app twice in a row, and says why. The mark stays on disk until a clean uses it.
                    val skipNote = AutoModeCrashGuard.takeInterruptedSession(app)
                    autoModeSkipNote = skipNote
                    if (status.effectiveMode == HibernationMode.AUTO_SILENT && skipNote == null) {
                        val before = cachePackages.associateWith { cacheMeter.cacheBytes(it) }
                        _cleanerState.update {
                            it.copy(
                                autoProgressMessage = "Auto Mode: trimming caches for ${cacheTargets.size} apps...",
                                autoModeStatus = status,
                            )
                        }
                        when (val outcome = adbSilentExecutor.runWithAutoSession { executor -> executor.trimCachesSilent() }) {
                            is AutoSessionOutcome.Completed -> {
                                wirelessDebuggingTurnedOff = adbSilentExecutor.lastSessionTurnedOffWirelessDebugging
                                if (outcome.value.isSuccess) {
                                    // Measured: count only apps whose cacheBytes actually dropped,
                                    // log before/after sizes, and hand remaining apps to the
                                    // accessibility runner when trim freed under 10% of what was found.
                                    val after = cachePackages.associateWith { cacheMeter.cacheBytes(it) }
                                    val trimEval = evaluateTrimResult(
                                        targets = cacheTargets,
                                        before = before,
                                        after = after,
                                        log = { msg -> Log.d(CLEANER_LOG_TAG, msg) },
                                    )
                                    totalReclaimed += trimEval.freedBytes
                                    clearedPackages += trimEval.clearedPackages
                                    trimNote = trimSummaryText(trimEval)
                                    autoClearSummary = trimNote
                                    if (trimEval.needsAccessibilityFallback) {
                                        guidedTargets.addAll(trimEval.remainingTargets)
                                        fallbackReason = trimNote
                                    }
                                } else {
                                    fallbackReason = outcome.value.exceptionOrNull()?.message
                                        ?: "Could not trim caches automatically - using guided steps this time"
                                    guidedTargets.addAll(cacheTargets)
                                }
                            }
                            is AutoSessionOutcome.FallbackToGuided -> {
                                fallbackReason = outcome.reason
                                guidedTargets.addAll(cacheTargets)
                            }
                        }
                        _cleanerState.update { it.copy(autoProgressMessage = null) }
                    } else {
                        if (skipNote != null) {
                            fallbackReason = skipNote
                        } else if (status.isConfigured && status.availability == AutoModeAvailability.NEEDS_WIFI) {
                            fallbackReason = AdbSilentExecutor.FALLBACK_REASON_NO_WIFI
                        }
                        guidedTargets.addAll(cacheTargets)
                    }
                    // No Auto Mode run, or it fell back: DriveLift's own accessibility service taps
                    // Clear cache for each app. Only the apps it could not do go to the guided steps.
                    val screen = CockpitAccessibilityService.settingsScreen(app)
                    if (guidedTargets.isNotEmpty() && screen != null) {
                        val targets = guidedTargets.distinctBy { it.packageName }
                        guidedTargets.clear()
                        AutoCacheClearNotice.stop.set(false)
                        val result = withContext(Dispatchers.Main) {
                            AutoCacheClearRunner(
                                screen = screen,
                                meter = cacheMeter,
                                log = { msg -> Log.d(CLEANER_LOG_TAG, msg) },
                            ).run(
                                targets = targets,
                                stopRequested = { AutoCacheClearNotice.stop.get() },
                                onProgress = { progress ->
                                    _cleanerState.update { it.copy(autoClear = progress) }
                                    AutoCacheClearNotice.show(app, progress)
                                },
                            )
                        }
                        AutoCacheClearNotice.clear(app)
                        totalReclaimed += result.freedBytes
                        clearedPackages += result.clearedPackages
                        autoClearSummary = listOfNotNull(autoModeSkipNote, trimNote, autoClearSummary(result)).joinToString(" ")
                        if (!result.stopped) {
                            guidedTargets.addAll(result.skipped)
                            if (guidedTargets.isNotEmpty()) {
                                fallbackReason = "DriveLift could not reach Clear cache for these apps; tap through them here"
                            }
                        }
                        _cleanerState.update { it.copy(autoClear = null) }
                    }
                }
            } catch (ce: CancellationException) {
                AutoCacheClearNotice.clear(app)
                withContext(NonCancellable) {
                    val refreshed = adbSilentExecutor.inspectStatus()
                    _cleanerState.update {
                        it.copy(
                            autoModeStatus = refreshed,
                            autoProgressMessage = null,
                            autoClear = null,
                        )
                    }
                }
                throw ce
            }

            val cleanedCount = totalDeleted + clearedPackages.size
            val refreshedStatus = adbSilentExecutor.inspectStatus()
            if (guidedTargets.isNotEmpty()) {
                // What the automatic pass and file cleanup already did is kept for the end result.
                carriedReclaimed = totalReclaimed
                carriedCount = cleanedCount
                carriedSummary = autoClearSummary
                val pill = guidedCleanController.startGuidedClean(
                    targets = guidedTargets,
                    fallbackReason = fallbackReason,
                )
                _cleanerState.update {
                    it.copy(
                        cleaningCount = null,
                        guidedPill = pill,
                        autoModeStatus = refreshedStatus,
                        autoProgressMessage = null,
                    )
                }
            } else {
                _cleanerState.update {
                    it.copy(
                        cleaningCount = null,
                        celebrationReclaimedBytes = totalReclaimed,
                        celebrationDeletedCount = cleanedCount,
                        celebrationWirelessDebuggingTurnedOff = wirelessDebuggingTurnedOff,
                        autoClearSummary = autoClearSummary,
                        selectedItemIds = emptySet(),
                        autoModeStatus = refreshedStatus,
                        autoProgressMessage = null,
                    )
                }
                runFullCleanerScan(keepCelebration = true)
            }
        }
    }

    fun cancelAutoCleanBatch() {
        activeAutoCleanJob?.cancel()
        activeAutoCleanJob = null
    }

    /** Stops a one-tap clean after the app it is on; what was cleared stays cleared. */
    fun stopAutoClear() {
        AutoCacheClearNotice.stop.set(true)
    }

    private val cacheMeter: CacheMeter by lazy { AndroidCacheMeter(app) }

    // Results of the automatic pass while guided steps finish the apps it could not reach.
    @Volatile private var carriedReclaimed = 0L
    @Volatile private var carriedCount = 0
    @Volatile private var carriedSummary: String? = null

    fun confirmGuidedCleanStep() {
        val nextPill = guidedCleanController.confirmCurrentStep()
        if (nextPill == null) endGuidedClean(confirmedLast = true) else _cleanerState.update { it.copy(guidedPill = nextPill) }
    }

    fun skipGuidedCleanStep() {
        val nextPill = guidedCleanController.skipCurrentStep()
        // Skipping the last guided app still shows what the automatic pass and the earlier
        // steps freed; the skipped app itself is not counted.
        if (nextPill == null) endGuidedClean(confirmedLast = false) else _cleanerState.update { it.copy(guidedPill = nextPill) }
    }

    private fun endGuidedClean(confirmedLast: Boolean) {
        val end = guidedCleanEnd(_cleanerState.value.guidedPill, confirmedLast, carriedReclaimed, carriedCount)
        val summary = carriedSummary
        clearCarried()
        _cleanerState.update {
            if (end != null) {
                it.copy(guidedPill = null, celebrationReclaimedBytes = end.reclaimedBytes, celebrationDeletedCount = end.count, autoClearSummary = summary)
            } else {
                it.copy(guidedPill = null)
            }
        }
        runFullCleanerScan(keepCelebration = end != null)
    }

    fun cancelGuidedCleanSession() {
        guidedCleanController.cancelActiveSession()
        // Stopping the guided steps keeps what the automatic pass already freed on screen.
        val reclaimed = carriedReclaimed
        val count = carriedCount
        val summary = carriedSummary
        clearCarried()
        val keepCelebration = count > 0 || reclaimed > 0L
        _cleanerState.update {
            if (keepCelebration) {
                it.copy(guidedPill = null, celebrationReclaimedBytes = reclaimed, celebrationDeletedCount = count, autoClearSummary = summary)
            } else {
                it.copy(guidedPill = null)
            }
        }
        runFullCleanerScan(keepCelebration = keepCelebration)
    }

    private fun clearCarried() {
        carriedReclaimed = 0L
        carriedCount = 0
        carriedSummary = null
    }

    // -------------------------------------------------------------------------
    // Built-in Auto Mode setup wizard & notification pairing flow
    // -------------------------------------------------------------------------

    fun refreshAutoModeStatus(): AutoModeStatusSnapshot {
        if (bootstrapRunning.get() == 0) adbSilentExecutor.completeBootstrapIfGranted()
        val status = adbSilentExecutor.inspectStatus()
        val env = adbSilentExecutor.environmentSnapshot()
        val previousStep = _autoModeWizardState.value.step
        _autoModeWizardState.update { current ->
            autoModeWizardMachine.onEnvironmentUpdated(current, env)
        }
        _cleanerState.update { it.copy(autoModeStatus = status) }
        _sleepState.update { it.copy(autoModeStatus = status) }
        val now = _autoModeWizardState.value
        if (autoModeSetupOpen &&
            previousStep == AutoModeWizardStep.ENABLE_DEVELOPER_OPTIONS &&
            now.step == AutoModeWizardStep.PAIR_WIRELESS_DEBUGGING &&
            now.isOnWifi
        ) {
            // Step 1 usually finishes inside Android Settings (Build number), where the setup
            // screen is not visible. Post the reply notification and start watching for the
            // pairing dialog right away, so both are ready when the owner opens Wireless debugging.
            postPairingNotificationIfNeeded()
            startPairingServiceDiscovery()
        }
        return status
    }

    /** Step 1 fallback: the owner says Developer options is on, so move on to pairing. */
    fun confirmDeveloperOptionsOn() {
        adbSilentExecutor.confirmDeveloperOptionsOn()
        refreshAutoModeStatus()
    }

    fun setKeepWirelessDebuggingOn(enabled: Boolean) {
        adbSilentExecutor.keepWirelessDebuggingOn = enabled
        refreshAutoModeStatus()
    }

    fun setPairingNeverExpires(on: Boolean) {
        adbSilentExecutor.setPairingNeverExpires(on)
        refreshAutoModeStatus()
    }

    fun postPairingNotification(): Boolean {
        refreshAutoModeStatus()
        val current = _autoModeWizardState.value
        val access = autoModeSystemGateway.notificationAccessState()
        if (access != NotificationAccessState.ALLOWED) {
            _autoModeWizardState.value = autoModeWizardMachine.onPairingNotificationBlocked(current, access)
            return false
        }
        val next = autoModeWizardMachine.onPairingNotificationPosted(current)
        if (!next.pairingNotificationPosted) {
            _autoModeWizardState.value = next
            return false
        }
        val posted = AdbPairingNotifier.showPairingPrompt(app)
        if (posted) {
            _autoModeWizardState.value = next
            return true
        }
        val rechecked = autoModeSystemGateway.notificationAccessState()
        _autoModeWizardState.value = autoModeWizardMachine.onPairingNotificationBlocked(current, rechecked)
        return false
    }

    /**
     * Posts the pairing reply notification as soon as step 2 starts, without waiting for a button
     * tap. Owners who finish step 1 inside Android Settings usually go straight on to Wireless
     * debugging from there and never press DriveLift's button, so the reply box must already be
     * waiting in the shade. Does nothing when notifications are blocked or it is already posted.
     */
    fun postPairingNotificationIfNeeded(): Boolean {
        val current = _autoModeWizardState.value
        if (current.step != AutoModeWizardStep.PAIR_WIRELESS_DEBUGGING || !current.isOnWifi) return false
        if (current.pairingNotificationPosted) return true
        if (autoModeSystemGateway.notificationAccessState() != NotificationAccessState.ALLOWED) return false
        return postPairingNotification()
    }

    /**
     * Watches for Android's pairing service for as long as step 2 is open, including while the
     * owner is in Settings. Android opens a new pairing service, on a new port, each time Pair
     * device with pairing code opens, and stops it when the dialog closes. Each time a new one
     * appears, DriveLift re-posts its reply notification with sound so it drops down over the
     * dialog, and the shown port always matches the dialog that is open now.
     */
    fun startPairingServiceDiscovery() {
        pairingDiscoveryJob?.cancel()
        val current = _autoModeWizardState.value
        if (!current.isOnWifi) return
        _autoModeWizardState.update { autoModeWizardMachine.onPairingDiscoveryStarted(it) }
        pairingDiscoveryJob = scope.launch {
            var announcedPort: Int? = null
            while (isActive) {
                val state = _autoModeWizardState.value
                if (state.step != AutoModeWizardStep.PAIR_WIRELESS_DEBUGGING || !state.isOnWifi) break
                if (state.isWorking) {
                    delay(PAIRING_WATCH_INTERVAL_MS)
                    continue
                }
                val lookTimeout = if (state.discoveredPairingPort != null) {
                    PAIRING_WATCH_RECHECK_TIMEOUT_MS
                } else {
                    AdbTransport.PAIRING_DISCOVERY_TIMEOUT_MS
                }
                val result = adbSilentExecutor.discoverPairingPortWithTimeout(lookTimeout)
                result.fold(
                    onSuccess = { port ->
                        _autoModeWizardState.update { autoModeWizardMachine.onPairingDiscoveryFound(it, port) }
                        if (port != announcedPort) {
                            announcedPort = port
                            if (autoModeSystemGateway.notificationAccessState() == NotificationAccessState.ALLOWED) {
                                AdbPairingNotifier.showPairingPrompt(
                                    app,
                                    errorHint = AdbPairingNotifier.DIALOG_OPEN_HINT,
                                    alert = true,
                                )
                                _autoModeWizardState.update { it.copy(pairingNotificationPosted = true) }
                            }
                        }
                    },
                    onFailure = { err ->
                        if (state.discoveredPairingPort != null) {
                            // The dialog closed: go back to waiting for the next one.
                            announcedPort = null
                            _autoModeWizardState.update { autoModeWizardMachine.onPairingDiscoveryStarted(it) }
                        } else {
                            val message = err.message ?: AdbSilentExecutor.PAIRING_DISCOVERY_TIMEOUT_MESSAGE
                            _autoModeWizardState.update { autoModeWizardMachine.onPairingDiscoveryTimedOut(it, message) }
                        }
                    },
                )
                delay(PAIRING_WATCH_INTERVAL_MS)
            }
        }
    }

    fun stopPairingServiceDiscovery() {
        pairingDiscoveryJob?.cancel()
        pairingDiscoveryJob = null
        _autoModeWizardState.update { it.copy(isDiscoveringPairingService = false) }
    }

    fun submitPairingCodeFromWizard(rawCode: String, rawPort: String = "") {
        val portValidation = autoModeWizardMachine.validateOptionalPairingPort(rawPort)
        if (portValidation.isFailure) {
            val msg = portValidation.exceptionOrNull()?.message
                ?: "Enter a valid pairing port between 1 and 65535."
            _autoModeWizardState.update { autoModeWizardMachine.onPairingFailed(it, msg) }
            return
        }
        val typedPort = portValidation.getOrNull()
        val explicitPort = typedPort ?: _autoModeWizardState.value.discoveredPairingPort
        scope.launch {
            performPairingAndBootstrap(
                rawCode,
                fromNotification = false,
                explicitPort = explicitPort,
                portFromDiscovery = typedPort == null,
            )
        }
    }

    suspend fun handlePairingCodeFromNotification(rawCode: String) {
        val discoveredPort = _autoModeWizardState.value.discoveredPairingPort
        performPairingAndBootstrap(
            rawCode,
            fromNotification = true,
            explicitPort = discoveredPort,
            portFromDiscovery = true,
        )
    }

    private suspend fun performPairingAndBootstrap(
        rawCode: String,
        fromNotification: Boolean,
        explicitPort: Int? = null,
        portFromDiscovery: Boolean = false,
    ) {
        val sanitized = autoModeWizardMachine.sanitizePairingCode(rawCode)
        if (sanitized == null) {
            val msg = "Enter the 6-digit pairing code shown in Wireless debugging."
            _autoModeWizardState.update { autoModeWizardMachine.onPairingFailed(it, msg) }
            if (fromNotification) {
                AdbPairingNotifier.showPairingPrompt(app, errorHint = msg)
            }
            return
        }

        _autoModeWizardState.update { autoModeWizardMachine.onPairingStarted(it) }
        if (fromNotification) {
            AdbPairingNotifier.showProgress(app, "Pairing with local Wireless debugging...")
        }

        val pairResult = adbSilentExecutor.pairWithCode(
            sanitized,
            explicitPort = explicitPort,
            portFromDiscovery = portFromDiscovery,
        )
        if (pairResult.isFailure) {
            val errMsg = pairResult.exceptionOrNull()?.message
                ?: "Pairing failed. Check the 6-digit code and try again."
            _autoModeWizardState.update { autoModeWizardMachine.onPairingFailed(it, errMsg) }
            if (fromNotification) {
                AdbPairingNotifier.showPairingPrompt(app, errorHint = errMsg)
            }
            return
        }

        _autoModeWizardState.update { autoModeWizardMachine.onPairingSucceeded(it) }
        if (fromNotification) {
            AdbPairingNotifier.showProgress(app, "Paired. Finishing one-time permission setup...")
        }

        val bootstrapResult = guardedBootstrap()
        if (bootstrapResult.isSuccess) {
            _autoModeWizardState.update { autoModeWizardMachine.onBootstrapSucceeded(it) }
            refreshAutoModeStatus()
            if (fromNotification) {
                AdbPairingNotifier.showReady(app)
            } else {
                AdbPairingNotifier.dismiss(app)
            }
        } else {
            val errMsg = bootstrapResult.exceptionOrNull()?.message
                ?: "Paired, but could not finish permission grant. Open DriveLift to tap Finish setup."
            _autoModeWizardState.update { autoModeWizardMachine.onBootstrapFailed(it, errMsg) }
            if (fromNotification) {
                AdbPairingNotifier.showPairingPrompt(app, errorHint = errMsg)
            }
        }
    }

    /**
     * Step 3 with the crash guard's mark around it, so a launch after DriveLift was closed mid-way
     * can say so. Any exception becomes a reported failure instead of ending the app.
     */
    private suspend fun guardedBootstrap(): Result<Unit> {
        bootstrapRunning.incrementAndGet()
        AutoModeCrashGuard.beginSetup(app)
        return try {
            adbSilentExecutor.runOneTimeBootstrap()
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            AutoModeCrashGuard.endSetup(app)
            bootstrapRunning.decrementAndGet()
        }
    }

    fun retryOneTimeBootstrap() {
        scope.launch {
            _autoModeWizardState.update { autoModeWizardMachine.onBootstrapStarted(it) }
            val result = guardedBootstrap()
            if (result.isSuccess) {
                _autoModeWizardState.update { autoModeWizardMachine.onBootstrapSucceeded(it) }
                AdbPairingNotifier.dismiss(app)
                refreshAutoModeStatus()
            } else {
                val errMsg = result.exceptionOrNull()?.message
                    ?: "Could not finish one-time setup. Make sure Wireless debugging is on and try again."
                _autoModeWizardState.update { autoModeWizardMachine.onBootstrapFailed(it, errMsg) }
            }
        }
    }

    fun turnOffAutoMode() {
        scope.launch {
            adbSilentExecutor.turnOffAutoMode()
            AdbPairingNotifier.dismiss(app)
            val envAfter = adbSilentExecutor.environmentSnapshot()
            _autoModeWizardState.update { current ->
                autoModeWizardMachine.onTurnedOff(current, envAfter)
            }
            val status = adbSilentExecutor.inspectStatus()
            _cleanerState.update { it.copy(autoModeStatus = status) }
            _sleepState.update { it.copy(autoModeStatus = status) }
        }
    }

    fun advanceGuidedCleanToNextApp(): String? {
        confirmGuidedCleanStep()
        return _cleanerState.value.guidedPill?.currentPackageName
    }

    fun advanceGuidedSleepToNextApp(): String? {
        confirmGuidedSleepStep()
        return _sleepState.value.guidedPill?.currentPackageName
    }

    private fun isPackageStopped(packageName: String): Boolean = runCatching {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.packageManager.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            app.packageManager.getApplicationInfo(packageName, 0)
        }
        (info.flags and ApplicationInfo.FLAG_STOPPED) != 0
    }.getOrDefault(false)

    fun dismissCelebration() {
        _cleanerState.update {
            it.copy(
                celebrationReclaimedBytes = null,
                celebrationDeletedCount = 0,
                celebrationWirelessDebuggingTurnedOff = false,
            )
        }
        runFullCleanerScan()
    }

    // -------------------------------------------------------------------------
    // Sleep Mode
    // -------------------------------------------------------------------------

    fun refreshSleepCandidates() {
        scope.launch {
            val status = adbSilentExecutor.inspectStatus()
            val hasUsage = statsSource.hasUsageStatsAccess()
            val allRules = defaultProtectedRules() + installedMessengerRules() + userWhitelistPackages.value
            _sleepState.update {
                it.copy(
                    isLoading = true,
                    needsUsageAccess = !hasUsage,
                    errorMessage = null,
                    autoModeStatus = status,
                    protectedRules = allRules,
                )
            }

            if (!hasUsage) {
                _sleepState.update {
                    it.copy(
                        isLoading = false,
                        candidates = emptyList(),
                        selectedPackages = emptySet(),
                    )
                }
                return@launch
            }

            runCatching {
                val usageSnapshots = statsSource.queryAppUsageSnapshots()
                val ranked = drainerScorer.rankCandidates(
                    snapshots = usageSnapshots,
                    userRules = allRules,
                    nowMs = graph.clock(),
                    unprotectedMessengers = unprotectedMessengers.value,
                )
                _sleepState.update {
                    it.copy(
                        isLoading = false,
                        candidates = ranked,
                        selectedPackages = ranked.map { c -> c.packageName }.toSet(),
                        protectedRules = allRules,
                        autoModeStatus = status,
                    )
                }
            }.onFailure { err ->
                _sleepState.update {
                    it.copy(
                        isLoading = false,
                        errorMessage = err.message ?: "Unable to read background usage.",
                    )
                }
            }
        }
    }

    /** Messengers on this phone, protected by default until the owner removes one. */
    private fun installedMessengerRules(): List<ProtectedAppRule> {
        val pm = app.packageManager
        val removed = unprotectedMessengers.value
        return com.drivelift.app.feature.hibernation.engine.BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES
            .filter { it !in removed }
            .mapNotNull { pkg ->
                val info = runCatching { pm.getApplicationInfo(pkg, 0) }.getOrNull() ?: return@mapNotNull null
                ProtectedAppRule(
                    packageName = pkg,
                    reason = ProtectionReason.MESSENGER,
                    label = runCatching { pm.getApplicationLabel(info).toString() }.getOrDefault(pkg),
                    immutable = false,
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    /**
     * Apps that were put to sleep leave the list, so the screen shows the work was done (owner
     * report, 23 December 2026 PKT: "Slept 26 of 26" left the same 26 apps on screen).
     */
    private fun SleepModeUiState.withoutSlept(slept: Collection<String>): SleepModeUiState {
        if (slept.isEmpty()) return this
        val gone = slept.toSet()
        return copy(
            candidates = candidates.filterNot { it.packageName in gone },
            selectedPackages = selectedPackages - gone,
        )
    }

    fun toggleSleepCandidateSelection(packageName: String) {
        _sleepState.update { state ->
            val next = if (packageName in state.selectedPackages) {
                state.selectedPackages - packageName
            } else {
                state.selectedPackages + packageName
            }
            state.copy(selectedPackages = next)
        }
    }

    fun protectApp(candidate: AppDrainCandidate) {
        val pkg = candidate.packageName
        if (pkg in com.drivelift.app.feature.hibernation.engine.BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES) {
            val next = unprotectedMessengers.value - pkg
            unprotectedMessengers.value = next
            protectionPrefs.edit().putStringSet("unprotected_messengers", next).apply()
        } else {
            val rule = ProtectedAppRule(
                packageName = pkg,
                reason = ProtectionReason.USER_WHITELIST,
                label = candidate.appLabel,
                immutable = false,
            )
            userWhitelistPackages.update { existing ->
                if (existing.any { it.packageName == rule.packageName }) existing else existing + rule
            }
        }
        _sleepState.update { state ->
            state.copy(
                candidates = state.candidates.filterNot { it.packageName == pkg },
                selectedPackages = state.selectedPackages - pkg,
                protectedRules = defaultProtectedRules() + installedMessengerRules() + userWhitelistPackages.value,
            )
        }
    }

    fun unprotectApp(packageName: String) {
        if (packageName in com.drivelift.app.feature.hibernation.engine.BackgroundDrainerScorer.DEFAULT_MESSENGER_PACKAGES) {
            val next = unprotectedMessengers.value + packageName
            unprotectedMessengers.value = next
            protectionPrefs.edit().putStringSet("unprotected_messengers", next).apply()
        }
        userWhitelistPackages.update { existing ->
            existing.filterNot { it.packageName == packageName }
        }
        refreshSleepCandidates()
    }

    fun startSleepForSelected() {
        val current = _sleepState.value
        val targets = current.selectedCandidates
        if (targets.isEmpty()) return

        val status = adbSilentExecutor.inspectStatus()
        val sessionId = "sleep-${graph.clock()}"
        if (status.effectiveMode == HibernationMode.AUTO_SILENT) {
            autoSleepCancelRequested.set(false)
            activeAutoSleepJob?.cancel()
            activeAutoSleepJob = scope.launch {
                _sleepState.update {
                    it.copy(
                        isSleepingBatch = true,
                        autoProgressMessage = "Auto Mode: connecting to sleep ${targets.size} apps...",
                        lastReport = null,
                        autoModeStatus = status,
                    )
                }
                val initial = sleepStateMachine.startSession(
                    sessionId = sessionId,
                    mode = HibernationMode.AUTO_SILENT,
                    candidates = targets,
                    nowMs = graph.clock(),
                )
                var latestState = initial
                try {
                    val outcome = adbSilentExecutor.runWithAutoSession { executor ->
                        sleepStateMachine.runSilentBatch(
                            initialState = initial,
                            executor = executor,
                            clockMs = { graph.clock() },
                            shouldCancel = { autoSleepCancelRequested.get() },
                            batchWatchdogMs = SleepSessionStateMachine.DEFAULT_BATCH_WATCHDOG_PER_APP_MS *
                                targets.size.coerceAtLeast(1),
                            onStateChange = { stepState ->
                                latestState = stepState
                                val currentApp = stepState.currentCandidate?.appLabel
                                if (currentApp != null) {
                                    _sleepState.update {
                                        it.copy(
                                            autoProgressMessage = "Auto Mode: sleeping $currentApp (${stepState.results.size + 1} of ${stepState.queue.size})",
                                        )
                                    }
                                }
                            },
                        )
                    }
                    val refreshed = adbSilentExecutor.inspectStatus()
                    when (outcome) {
                        is AutoSessionOutcome.Completed -> {
                            val report = sleepStateMachine.buildReport(
                                state = outcome.value,
                                completedAtMs = graph.clock(),
                                wirelessDebuggingTurnedOff = adbSilentExecutor.lastSessionTurnedOffWirelessDebugging,
                            )
                            _sleepState.update {
                                it.copy(
                                    isSleepingBatch = false,
                                    autoProgressMessage = null,
                                    lastReport = report,
                                    autoModeStatus = refreshed,
                                ).withoutSlept(report.sleptPackages)
                            }
                        }
                        is AutoSessionOutcome.FallbackToGuided -> {
                            val pill = guidedSleepController.startGuidedSleep(
                                sessionId = sessionId,
                                candidates = targets,
                                fallbackReason = outcome.reason,
                            )
                            _sleepState.update {
                                it.copy(
                                    isSleepingBatch = false,
                                    autoProgressMessage = null,
                                    guidedPill = pill,
                                    lastReport = guidedSleepController.lastSleepReport,
                                    autoModeStatus = refreshed,
                                )
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    withContext(NonCancellable) {
                        val cancelled = sleepStateMachine.cancelSession(
                            state = latestState,
                            nowMs = graph.clock(),
                            reason = SleepSessionStateMachine.REASON_CANCELLED_BY_USER,
                        )
                        val report = sleepStateMachine.buildReport(
                            state = cancelled,
                            completedAtMs = graph.clock(),
                            wirelessDebuggingTurnedOff = adbSilentExecutor.lastSessionTurnedOffWirelessDebugging,
                        )
                        val refreshed = adbSilentExecutor.inspectStatus()
                        _sleepState.update {
                            it.copy(
                                isSleepingBatch = false,
                                autoProgressMessage = null,
                                lastReport = report,
                                autoModeStatus = refreshed,
                            )
                        }
                    }
                    throw ce
                }
            }
        } else {
            val fallbackReason = if (status.isConfigured && status.availability == AutoModeAvailability.NEEDS_WIFI) {
                AdbSilentExecutor.FALLBACK_REASON_NO_WIFI
            } else {
                null
            }
            val pill = guidedSleepController.startGuidedSleep(
                sessionId = sessionId,
                candidates = targets,
                fallbackReason = fallbackReason,
            )
            _sleepState.update {
                it.copy(
                    guidedPill = pill,
                    lastReport = guidedSleepController.lastSleepReport,
                    autoModeStatus = status,
                )
            }
        }
    }

    fun confirmGuidedSleepStep() {
        val nextPill = guidedSleepController.confirmCurrentStep()
        _sleepState.update {
            it.copy(
                guidedPill = nextPill,
                lastReport = if (nextPill == null) guidedSleepController.lastSleepReport else it.lastReport,
            )
        }
    }

    fun skipGuidedSleepStep() {
        val nextPill = guidedSleepController.skipCurrentStep()
        _sleepState.update {
            it.copy(
                guidedPill = nextPill,
                lastReport = if (nextPill == null) guidedSleepController.lastSleepReport else it.lastReport,
            )
        }
    }

    fun cancelGuidedSleepSession() {
        guidedSleepController.cancelActiveSession()
        _sleepState.update {
            it.copy(
                guidedPill = null,
                lastReport = guidedSleepController.lastSleepReport,
            )
        }
    }

    fun cancelAutoSleepBatch() {
        autoSleepCancelRequested.set(true)
        activeAutoSleepJob?.cancel()
        activeAutoSleepJob = null
    }

    fun dismissSleepReport() {
        _sleepState.update { it.copy(lastReport = null) }
    }

    private fun defaultScanRoots(): List<File> = buildList {
        app.cacheDir?.let { add(it) }
        app.externalCacheDir?.let { add(it) }
        runCatching { Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) }
            .getOrNull()
            ?.takeIf { it.exists() && it.isDirectory }
            ?.let { add(it) }
    }

    private fun mergeGroups(
        junkGroups: List<CleanerCategoryGroup>,
        appGroups: List<CleanerCategoryGroup>,
        duplicateGroups: List<DuplicateGroup>,
    ): List<CleanerCategoryGroup> {
        val duplicateCategoryGroup = if (duplicateGroups.isNotEmpty()) {
            val dupItems = duplicateGroups.flatMap { group ->
                group.files
                    .filter { it.path != group.recommendedKeepPath }
                    .map { file ->
                        CleanerItem(
                            id = "${CleanerCategory.DUPLICATE_FILES.name}:${file.path}",
                            path = file.path,
                            name = file.name,
                            category = CleanerCategory.DUPLICATE_FILES,
                            sizeBytes = file.sizeBytes,
                            lastModifiedMs = file.lastModifiedMs,
                            adviceLabel = "Clean up carefully",
                            selectedByDefault = false,
                        )
                    }
            }
            if (dupItems.isNotEmpty()) {
                CleanerCategoryGroup(
                    category = CleanerCategory.DUPLICATE_FILES,
                    items = dupItems,
                    totalBytes = dupItems.sumOf { it.sizeBytes },
                    selectedBytes = 0L,
                    selectedCount = 0,
                )
            } else {
                null
            }
        } else {
            null
        }

        return (junkGroups + appGroups + listOfNotNull(duplicateCategoryGroup))
            .sortedWith(
                compareBy<CleanerCategoryGroup> { it.category == CleanerCategory.EMPTY_FOLDERS }
                    .thenByDescending { it.totalBytes },
            )
    }

    private fun buildDeepCleanCards(
        groups: List<CleanerCategoryGroup>,
        duplicateGroups: List<DuplicateGroup>,
    ): List<DeepCleanCardSummary> {
        fun groupFor(cat: CleanerCategory): CleanerCategoryGroup? = groups.firstOrNull { it.category == cat }

        val whatsapp = groupFor(CleanerCategory.WHATSAPP_BLOAT)
        val large = groupFor(CleanerCategory.LARGE_FILE)
        val dupBytes = duplicateGroups.sumOf { it.reclaimableBytes }
        val dupCount = duplicateGroups.sumOf { (it.files.size - 1).coerceAtLeast(0) }
        val rarelyFiles = groupFor(CleanerCategory.RARELY_USED_FILES)
        val rarelyApps = groupFor(CleanerCategory.RARELY_USED_APPS)
        val rarelyBytes = (rarelyFiles?.totalBytes ?: 0L) + (rarelyApps?.totalBytes ?: 0L)
        val rarelyCount = (rarelyFiles?.items?.size ?: 0) + (rarelyApps?.items?.size ?: 0)

        return listOf(
            DeepCleanCardSummary(
                destination = DeepCleanDestination.WHATSAPP,
                title = "WhatsApp",
                subtitle = if ((whatsapp?.items?.size ?: 0) > 0) "${whatsapp?.items?.size} items" else "Clean",
                bytes = whatsapp?.totalBytes ?: 0L,
                itemCount = whatsapp?.items?.size ?: 0,
            ),
            DeepCleanCardSummary(
                destination = DeepCleanDestination.LARGE_FILES,
                title = "Large Files",
                subtitle = if ((large?.items?.size ?: 0) > 0) "${large?.items?.size} files" else "Clean",
                bytes = large?.totalBytes ?: 0L,
                itemCount = large?.items?.size ?: 0,
            ),
            DeepCleanCardSummary(
                destination = DeepCleanDestination.DUPLICATES,
                title = "Duplicates",
                subtitle = if (dupCount > 0) "$dupCount extra copies" else "Clean",
                bytes = dupBytes,
                itemCount = dupCount,
            ),
            DeepCleanCardSummary(
                destination = DeepCleanDestination.SLEEP_MODE,
                title = "Sleep Mode",
                subtitle = "Hibernate drainers",
                bytes = 0L,
                itemCount = _sleepState.value.candidates.size,
            ),
            DeepCleanCardSummary(
                destination = DeepCleanDestination.RARELY_USED,
                title = "Rarely Used",
                subtitle = if (rarelyCount > 0) "$rarelyCount items" else "Clean",
                bytes = rarelyBytes,
                itemCount = rarelyCount,
            ),
        )
    }
}

/** Tag for before/after cache size diagnostics on a phone (`adb logcat -s DriveLiftCleaner`). */
private const val CLEANER_LOG_TAG = "DriveLiftCleaner"

/** Pause between looks for Android's pairing service while step 2 is open. */
private const val PAIRING_WATCH_INTERVAL_MS = 1_500L

/** Short re-check that the pairing dialog found earlier is still open. */
private const val PAIRING_WATCH_RECHECK_TIMEOUT_MS = 4_000L

/** What the celebration shows when the guided clean ends. */
internal data class GuidedCleanEnd(val reclaimedBytes: Long, val count: Int)

/**
 * The guided steps' own results ([last] is the pill before the end, counting the steps already
 * confirmed), plus the app confirmed just now when [confirmedLast], plus what the automatic pass
 * freed before them. Null when nothing at all was cleared, so no celebration shows.
 */
internal fun guidedCleanEnd(last: GuidedPillState?, confirmedLast: Boolean, carriedReclaimed: Long, carriedCount: Int): GuidedCleanEnd? {
    val count = (last?.completedCount ?: 0) + (if (confirmedLast) 1 else 0) + carriedCount
    val bytes = (last?.reclaimedBytes ?: 0L) + carriedReclaimed
    return if (count > 0 || bytes > 0L) GuidedCleanEnd(bytes, count) else null
}
