package com.drivelift.app.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.FragmentActivity
import com.drivelift.app.Graph
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SwapVert
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.drivelift.app.data.MediaAccess
import com.drivelift.app.data.PresetEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.transfer.Notifications

class MainActivity : FragmentActivity() {
    companion object {
        /** Opens Storage Cleaner behind LockGate (from side panel Tools). */
        const val EXTRA_OPEN_CLEANER = "com.drivelift.app.sidepanel.OPEN_CLEANER"
    }

    private val vm: AppViewModel by viewModels()

    /** Set when Back leaves the root screen; the session ends once the app is off screen. */
    private var leavingFromRoot = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app is always dark, so system bar icons are always light.
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        routeIntent(intent, isNew = savedInstanceState == null && !fromRecents)
        val graph = Graph.get(this)
        (graph.authenticator as? BiometricAuthenticator)?.bind(this)
        // Registered before any Compose BackHandler, so it only runs when nothing inside the app
        // (a folder, Settings, a viewer) handles Back. Since Android 12 that Back sends a root
        // launcher activity to the background instead of finishing it, so onDestroy alone would
        // miss it. The lock is applied in onStop, after the app has left the screen, so no prompt
        // appears while it animates away. Home and other apps never set the flag.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                leavingFromRoot = true
                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
                isEnabled = true
            }
        })
        setContent {
            DriveLiftTheme {
                GlassBackdrop {
                    // Outside the lock gate: a phone trash request keeps its result handler if the
                    // app locks while Android's dialog is open (issue #36). The same holds for
                    // Android's write consent for a rename (issue #42).
                    PhoneTrashHost(vm)
                    PhoneRenameHost(vm)
                    PhoneMoveHost(vm)
                    LockGate(graph.lock, graph.authenticator) { AppRoot(vm) }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        leavingFromRoot = false
        Graph.get(this).desktopDrop.controller.setAppInForeground(true)
    }

    override fun onStop() {
        if (leavingFromRoot) Graph.get(this).lock.lock()
        leavingFromRoot = false
        Graph.get(this).desktopDrop.controller.setAppInForeground(false)
        super.onStop()
    }

    override fun onDestroy() {
        // Back from the root or a swipe in Recents ends the UI session; uploads may keep the
        // process alive, so the lock is reset here rather than relying on a process restart.
        val graph = Graph.get(this)
        if (isFinishing && !isChangingConfigurations) graph.lock.lock()
        (graph.authenticator as? BiometricAuthenticator)?.unbind(this)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        routeIntent(intent)
    }

    /** @param isNew false when Android hands over an earlier intent again: after a rotation, or from Recents. */
    private fun routeIntent(intent: Intent?, isNew: Boolean = true) {
        if (intent != null && intent.action == HomeRoute.ACTION) {
            // Home can only open a screen of its list, so none of the extras below is looked at.
            if (isNew) HomeRoute.of(intent)?.let { vm.homeRoute.value = it }
            return
        }
        when {
            isNew && intent?.getBooleanExtra(EXTRA_OPEN_CLEANER, false) == true ->
                vm.openCleanerPending.value = true
            intent?.getBooleanExtra(Notifications.EXTRA_OPEN_TRANSFERS, false) == true ->
                vm.tab.value = AppViewModel.TAB_TRANSFERS
            intent?.getBooleanExtra(Notifications.EXTRA_OPEN_SAVE_LINKS, false) == true ->
                Graph.get(this).saveLinks.requestOpen()
            intent?.getBooleanExtra(
                com.drivelift.app.feature.desktopdrop.service.DropApprovalNotifier.EXTRA_APPROVE_KNOCK,
                false,
            ) == true -> {
                vm.tab.value = TAB_DESKTOP_DROP
                Graph.get(this).desktopDrop.controller.requestKnockPrompt()
            }
            intent?.getBooleanExtra(
                com.drivelift.app.feature.desktopdrop.service.DesktopDropService.EXTRA_OPEN_DESKTOP_DROP,
                false,
            ) == true ->
                vm.tab.value = TAB_DESKTOP_DROP
            intent?.getBooleanExtra(
                com.drivelift.app.feature.applock.AppLockModule.EXTRA_OPEN_APP_LOCK,
                false,
            ) == true ->
                Graph.get(this).appLock.requestOpenManager()
            intent?.getBooleanExtra(
                com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService.EXTRA_OPEN_AUTO_MODE,
                false,
            ) == true ->
                Graph.get(this).cockpit.requestOpenAutoMode()
            intent?.getBooleanExtra(
                com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService.EXTRA_OPEN_COCKPIT,
                false,
            ) == true || intent?.action == android.service.quicksettings.TileService.ACTION_QS_TILE_PREFERENCES -> {
                val cockpit = Graph.get(this).cockpit
                if (intent?.getBooleanExtra(
                        com.drivelift.app.feature.cockpit.overlay.CockpitOverlayService.EXTRA_OPEN_BATTERY,
                        false,
                    ) == true
                ) {
                    cockpit.requestOpenBattery()
                }
                cockpit.requestOpenHub()
            }
        }
    }
}

@Composable
fun AppRoot(vm: AppViewModel) {
    val context = LocalContext.current
    var hasPermission by remember { mutableStateOf(MediaAccess.hasPermission(context)) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermission = MediaAccess.hasPermission(context)
        if (hasPermission) vm.refreshMedia()
    }
    val consentLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result -> vm.onConsentResult(result.data) }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) {
        vm.consentRequests.collect {
            consentLauncher.launch(IntentSenderRequest.Builder(it.intentSender).build())
        }
    }
    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }
    // A browser knocking at the Desktop Drop address opens the phone's biometric prompt on any tab.
    com.drivelift.app.feature.desktopdrop.ui.DropKnockBiometricHost()
    // Settings > Removal > Auto-remove verified files: removes verified batches on any tab.
    AutoRemoveRunner(vm)
    // Brings the floating volume bubble back after DriveLift was closed, when it is switched on.
    LaunchedEffect(Unit) { com.drivelift.app.feature.volumebubble.VolumeBubbleService.sync(context) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasPermission = MediaAccess.hasPermission(context)
        vm.refreshMedia()
        if (vm.driveConn.value != DriveConn.CONNECTED) vm.connectDrive(interactive = false)
    }

    val tab by vm.tab.collectAsStateWithLifecycle()
    val selection by vm.selection.collectAsStateWithLifecycle()
    val media by vm.media.collectAsStateWithLifecycle()
    val counts by vm.counts.collectAsStateWithLifecycle()
    var showDestination by rememberSaveable { mutableStateOf(false) }
    var pickingDestination by rememberSaveable { mutableStateOf(false) }
    var savedSelectionIds by rememberSaveable { mutableStateOf(LongArray(0)) }
    var selectionSynced by remember { mutableStateOf(false) }
    var viewingDriveFile by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showCockpit by rememberSaveable { mutableStateOf(false) }
    var showAppLock by rememberSaveable { mutableStateOf(false) }
    // Favorites opens over the Phone or Drive tab; Back returns there (issues #36 and #42).
    var showFavorites by rememberSaveable { mutableStateOf(false) }
    var phoneStackEncoded by rememberSaveable { mutableStateOf("") }
    val phoneStack = remember(phoneStackEncoded) { PhoneBackStack.decode(phoneStackEncoded) }
    fun setPhoneStack(next: List<String>) {
        phoneStackEncoded = PhoneBackStack.encode(next)
    }
    fun pushPhoneRoute(route: String) = setPhoneStack(PhoneBackStack.push(phoneStack, route))
    fun popPhoneRoute() = setPhoneStack(PhoneBackStack.pop(phoneStack))
    var whatsAppPayload by remember { mutableStateOf<com.drivelift.app.feature.whatsappsender.model.WhatsAppSendPayload?>(null) }
    val openSavePending by remember(context) { Graph.get(context).saveLinks.openPending }.collectAsStateWithLifecycle()
    LaunchedEffect(openSavePending) {
        // A save notification was tapped: show Save to DriveLift over the Phone tab.
        if (openSavePending) {
            vm.tab.value = AppViewModel.TAB_PHONE
            pushPhoneRoute(PhoneBackStack.SAVE_LINK)
            Graph.get(context).saveLinks.consumeOpen()
        }
    }
    val openCockpitPending by remember(context) { Graph.get(context).cockpit.openHubPending }.collectAsStateWithLifecycle()
    LaunchedEffect(openCockpitPending) {
        if (openCockpitPending) {
            showCockpit = true
            Graph.get(context).cockpit.consumeOpenHubRequest()
        }
    }
    // Every screen drawn ahead of the tabs closes, so the one that was asked for is what shows. The
    // Drive destination picker and its sheet draw ahead of every tab too.
    fun closeScreensOverTabs() {
        showCockpit = false
        showAppLock = false
        showSettings = false
        showFavorites = false
        pickingDestination = false
        showDestination = false
    }
    val openAutoModePending by remember(context) { Graph.get(context).cockpit.openAutoModePending }.collectAsStateWithLifecycle()
    LaunchedEffect(openAutoModePending) {
        // The island's Private DNS tile asked for Auto Mode's one-time setup: show Auto Mode over the Phone tab.
        if (openAutoModePending) {
            closeScreensOverTabs()
            vm.tab.value = AppViewModel.TAB_PHONE
            setPhoneStack(listOf(PhoneBackStack.AUTO_MODE))
            Graph.get(context).cockpit.consumeOpenAutoModeRequest()
        }
    }
    val homeRoute by vm.homeRoute.collectAsStateWithLifecycle()
    val openCleanerPending by vm.openCleanerPending.collectAsStateWithLifecycle()
    LaunchedEffect(openCleanerPending) {
        if (openCleanerPending) {
            closeScreensOverTabs()
            vm.tab.value = AppViewModel.TAB_PHONE
            setPhoneStack(listOf(PhoneBackStack.CLEANER))
            vm.openCleanerPending.value = false
        }
    }
    LaunchedEffect(homeRoute) {
        // This runs inside the lock gate, so a request from Home waits here until DriveLift is unlocked.
        val route = homeRoute ?: return@LaunchedEffect
        closeScreensOverTabs()
        when (route) {
            HomeRoute.TRANSFERS -> vm.tab.value = AppViewModel.TAB_TRANSFERS
            HomeRoute.DESKTOP_DROP -> vm.tab.value = TAB_DESKTOP_DROP
            HomeRoute.STORAGE -> {
                vm.tab.value = AppViewModel.TAB_PHONE
                // Without media access the Phone tab itself asks for it, with the other tabs in reach.
                setPhoneStack(if (hasPermission) listOf(PhoneBackStack.STORAGE) else emptyList())
            }
            HomeRoute.BATTERY -> {
                vm.tab.value = AppViewModel.TAB_PHONE
                setPhoneStack(listOf(PhoneBackStack.BATTERY))
            }
            HomeRoute.HEAT -> {
                vm.tab.value = AppViewModel.TAB_PHONE
                setPhoneStack(listOf(PhoneBackStack.BATTERY_HEAT))
            }
            HomeRoute.STORAGE_SCAN -> {
                vm.tab.value = AppViewModel.TAB_PHONE
                setPhoneStack(if (hasPermission) listOf(PhoneBackStack.STORAGE, PhoneBackStack.STORAGE_INTELLIGENCE) else emptyList())
            }
        }
        vm.homeRoute.value = null
    }
    val openAppLockPending by remember(context) { Graph.get(context).appLock.openManagerPending }.collectAsStateWithLifecycle()
    LaunchedEffect(openAppLockPending) {
        if (openAppLockPending) {
            showAppLock = true
            Graph.get(context).appLock.consumeOpenManagerRequest()
        }
    }
    val currentPhoneRoute = if (tab == AppViewModel.TAB_PHONE) phoneStack.lastOrNull() else null
    val activeBucketId = PhoneBackStack.bucketOf(currentPhoneRoute)
    val inFolder = tab == AppViewModel.TAB_PHONE && activeBucketId != null && hasPermission
    val inCockpit = showCockpit
    val inAppLock = showAppLock && !inCockpit
    // Settings opens from the gear on the main (Phone) page, over whichever tab is showing.
    val inSettings = showSettings && !inCockpit && !inAppLock
    val inFavorites = showFavorites && (tab == AppViewModel.TAB_PHONE || tab == AppViewModel.TAB_DRIVE)
    val inBattery = currentPhoneRoute == PhoneBackStack.BATTERY || currentPhoneRoute == PhoneBackStack.BATTERY_HEAT
    val inAutoMode = currentPhoneRoute == PhoneBackStack.AUTO_MODE
    val dropRunning by remember(context) { Graph.get(context).desktopDrop.controller.isServerRunning }.collectAsStateWithLifecycle()
    val autoModeWizard by remember(context) { Graph.get(context).cleanerAndSleep.autoModeWizardState }.collectAsStateWithLifecycle()

    LaunchedEffect(selection) {
        if (!selectionSynced) {
            selectionSynced = true
            if (selection.isEmpty() && savedSelectionIds.isNotEmpty()) {
                vm.setSelected(savedSelectionIds.toList(), true)
                return@LaunchedEffect
            }
        }
        savedSelectionIds = selection.toLongArray()
        if (selection.isEmpty()) {
            showDestination = false
            pickingDestination = false
        }
    }

    // Favorites belongs to the Phone and Drive tabs; leaving for Transfers or Drop closes it.
    LaunchedEffect(tab) {
        if (tab == AppViewModel.TAB_TRANSFERS || tab == TAB_DESKTOP_DROP) showFavorites = false
    }

    // A step up one level: always pops strictly one screen back to the screen you came from.
    // The predictive back gesture previews it (BackPreview.kt).
    val canPopPhone = tab == AppViewModel.TAB_PHONE && currentPhoneRoute != null && (hasPermission || inBattery || inAutoMode) && (!inFolder || selection.isEmpty())
    val upBack = rememberUpBack(
        enabled = !pickingDestination && (inCockpit || inAppLock || inSettings || canPopPhone),
    ) {
        when {
            inCockpit -> showCockpit = false
            inAppLock -> showAppLock = false
            inSettings -> showSettings = false
            canPopPhone -> popPhoneRoute()
        }
    }
    // Back while selecting in a folder clears the selection; it is not a step up, so no preview.
    BackHandler(enabled = inFolder && !pickingDestination && selection.isNotEmpty()) { vm.clearSelection() }

    // The level shown now and how it arrived: a step down into a folder or a screen opened over
    // a tab, a step back up, or a move across to another tab (Motion.kt).
    val level = listOf(tab, currentPhoneRoute, phoneStack.size, inCockpit, inAppLock, inSettings, inFavorites, pickingDestination, hasPermission)
    val depth = listOf(inCockpit, inAppLock, inSettings, inFavorites, pickingDestination).count { it } +
        if (tab == AppViewModel.TAB_PHONE) phoneStack.size else 0
    var lastLevel by remember { mutableStateOf(Pair(tab, depth)) }
    val levelStep = when {
        tab != lastLevel.first -> NavStep.ACROSS
        depth >= lastLevel.second -> NavStep.DEEPER
        else -> NavStep.UP
    }
    SideEffect { lastLevel = Pair(tab, depth) }

    val inFlight = (counts[TransferStatus.QUEUED.name]?.count ?: 0) +
        (counts[TransferStatus.UPLOADING.name]?.count ?: 0)

    // Viewers draw through this root slot, outside the Scaffold's system-bar padding, so they fill
    // the whole screen (see FullScreenOverlay).
    val overlay = remember { FullScreenOverlayState() }
    // The success tick after a move, a clean or an export (shared motion kit).
    val successTick = remember { SuccessTickState() }
    // A batch of moves to Drive that finishes with no new failure shows the tick once.
    val failedNow = counts[TransferStatus.FAILED.name]?.count ?: 0
    var lastInFlight by remember { mutableIntStateOf(inFlight) }
    var failedAtBatchStart by remember { mutableIntStateOf(failedNow) }
    LaunchedEffect(inFlight) {
        if (lastInFlight == 0 && inFlight > 0) failedAtBatchStart = failedNow
        if (lastInFlight > 0 && inFlight == 0 && failedNow <= failedAtBatchStart) successTick.show("Moved to Drive")
        lastInFlight = inFlight
    }
    CompositionLocalProvider(LocalFullScreenOverlay provides overlay) {
      SuccessTickHost(successTick) {
        Box(Modifier.fillMaxSize().recordTapOrigin()) {
            Scaffold(
                // Transparent, so the backdrop drawn at the root shows through the glass.
                containerColor = Color.Transparent,
                contentColor = MaterialTheme.colorScheme.onSurface,
                contentWindowInsets = WindowInsets.safeDrawing,
                // While a viewer fills the screen, messages show above it instead (below).
                snackbarHost = { if (overlay.content == null) SnackbarHost(snackbar) },
                bottomBar = {
                    val onPhoneSubScreen = tab == AppViewModel.TAB_PHONE && currentPhoneRoute != null
                    if (!onPhoneSubScreen && !inCockpit && !inAppLock && !inSettings && !inFavorites && !pickingDestination && !viewingDriveFile) {
                        // Glass bar with a light that glides to the selected tab (shared motion kit).
                        val navIndex = when (tab) {
                            AppViewModel.TAB_PHONE -> 0
                            AppViewModel.TAB_DRIVE -> 1
                            TAB_DESKTOP_DROP -> 2
                            else -> 3
                        }
                        NavigationBar(modifier = Modifier.glassBar().navLight(navIndex, 4), containerColor = Color.Transparent) {
                            NavigationBarItem(
                                selected = tab == AppViewModel.TAB_PHONE,
                                onClick = { vm.tab.value = AppViewModel.TAB_PHONE },
                                icon = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
                                label = { Text("Phone") },
                            )
                            NavigationBarItem(
                                selected = tab == AppViewModel.TAB_DRIVE,
                                onClick = { vm.tab.value = AppViewModel.TAB_DRIVE },
                                icon = { Icon(Icons.Outlined.Cloud, contentDescription = null) },
                                label = { Text("Drive", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                            NavigationBarItem(
                                selected = tab == TAB_DESKTOP_DROP,
                                onClick = { vm.tab.value = TAB_DESKTOP_DROP },
                                icon = {
                                    BadgedBox(badge = { if (dropRunning) Badge() }) {
                                        Icon(Icons.Outlined.Devices, contentDescription = null)
                                    }
                                },
                                label = { Text("Drop", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                            NavigationBarItem(
                                selected = tab == AppViewModel.TAB_TRANSFERS,
                                onClick = { vm.tab.value = AppViewModel.TAB_TRANSFERS },
                                icon = {
                                    BadgedBox(badge = { if (inFlight > 0) Badge { Text("$inFlight") } }) {
                                        Icon(Icons.Outlined.SwapVert, contentDescription = null)
                                    }
                                },
                                label = { Text("Transfers", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            )
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).backPreview(upBack).arriveOnChange(level, levelStep)) {
                    when {
                        // Render the folder picker directly inside the root Activity window instead of a
                        // nested Dialog above the bottom sheet, so edge-to-edge system bars and display
                        // cutouts are measured and respected consistently across Android versions.
                        pickingDestination -> DriveBrowser(
                            vm = vm,
                            pickMode = true,
                            onClose = {
                                pickingDestination = false
                                showDestination = true
                            },
                            onPick = { dest, pin ->
                                if (pin && dest.folderId != null) {
                                    vm.pin(PresetEntity(dest.folderId, dest.label.substringAfterLast(" / "), dest.label))
                                }
                                pickingDestination = false
                                showDestination = false
                                setPhoneStack(PhoneBackStack.clearFolders(phoneStack))
                                vm.startTransfer(dest)
                            },
                        )
                        inCockpit -> com.drivelift.app.feature.cockpit.ui.CockpitSetupScreen(
                            onBack = { showCockpit = false },
                        )
                        inAppLock -> com.drivelift.app.feature.applock.ui.AppLockManagerScreen(
                            onBack = { showAppLock = false },
                        )
                        inSettings -> SettingsScreen(
                            vm = vm,
                            onBack = { showSettings = false },
                        )
                        inFavorites -> FavoritesScreen(
                            vm = vm,
                            onBack = { showFavorites = false },
                            onOpenPhoneFolder = { bucketId ->
                                showFavorites = false
                                vm.tab.value = AppViewModel.TAB_PHONE
                                pushPhoneRoute(PhoneBackStack.folder(bucketId))
                            },
                            onOpenDriveFolder = { file ->
                                showFavorites = false
                                vm.openDriveFolder(file)
                            },
                        )
                        tab == AppViewModel.TAB_PHONE -> when {
                            inBattery -> key(currentPhoneRoute) {
                                com.drivelift.app.feature.cockpit.ui.BatteryDetailsScreen(
                                    onBack = { popPhoneRoute() },
                                    handleBack = false,
                                    beginsWithHeat = currentPhoneRoute == PhoneBackStack.BATTERY_HEAT,
                                )
                            }
                            // Without media access only Auto Mode shows; it needs none.
                            inAutoMode && !hasPermission -> com.drivelift.app.feature.automode.ui.AutoModeSetupScreen(
                                onBack = { popPhoneRoute() },
                            )
                            !hasPermission -> PermissionGate(
                                onGrant = { permissionLauncher.launch(MediaAccess.runtimePermissions()) },
                                onOpenSettings = { showSettings = true },
                            )
                            activeBucketId != null -> FolderScreen(
                                vm = vm,
                                bucketId = activeBucketId,
                                onBack = {
                                    vm.clearSelection()
                                    popPhoneRoute()
                                },
                                onMove = { showDestination = true },
                                onSendWhatsApp = { selectedItems, folderTitle ->
                                    whatsAppPayload = com.drivelift.app.feature.whatsappsender.model.WhatsAppSendPayload(
                                        title = folderTitle,
                                        items = com.drivelift.app.feature.whatsappsender.data.LocalMediaAdapter.fromMediaItems(selectedItems),
                                        isFolderSource = false,
                                        sourceBucketId = activeBucketId,
                                        mediaItemIds = selectedItems.map { it.id },
                                    )
                                },
                            )
                            PhoneBackStack.explorerOf(currentPhoneRoute) != null -> LocalFileExplorerScreen(
                                vm = vm,
                                initialCategory = com.drivelift.app.data.LocalFileCategory.entries
                                    .firstOrNull { it.name == PhoneBackStack.explorerOf(currentPhoneRoute) }
                                    ?: com.drivelift.app.data.LocalFileCategory.ALL,
                                onBack = { popPhoneRoute() },
                            )
                            currentPhoneRoute == PhoneBackStack.SAVE_LINK -> com.drivelift.app.feature.savelink.SaveLinkScreen(
                                onBack = { popPhoneRoute() },
                                appVm = vm,
                            )
                            currentPhoneRoute == PhoneBackStack.WHATSAPP -> com.drivelift.app.feature.whatsappsender.ui.WhatsAppQuickSenderScreen(
                                vm = vm,
                                onBack = { popPhoneRoute() },
                                onOpenPayload = { whatsAppPayload = it },
                            )
                            currentPhoneRoute == PhoneBackStack.STORAGE_INTELLIGENCE -> com.drivelift.app.feature.storageintelligence.ui.StorageIntelligenceHubScreen(
                                appViewModel = vm,
                                onBack = { popPhoneRoute() },
                                onRevealLocalFolder = { bucketId -> pushPhoneRoute(PhoneBackStack.folder(bucketId)) },
                                onRevealDriveFolder = { folder, highlightId, openFile ->
                                    // The Phone tab stays on Storage intelligence, so Back on the
                                    // Drive tab's folder returns here one step at a time.
                                    vm.openDriveFolder(folder, highlightId = highlightId, openFile = openFile)
                                },
                            )
                            currentPhoneRoute == PhoneBackStack.INTELLIGENCE -> com.drivelift.app.feature.intelligence.ui.IntelligenceHubScreen(
                                appViewModel = vm,
                                onBack = { popPhoneRoute() },
                            )
                            inAutoMode -> com.drivelift.app.feature.automode.ui.AutoModeSetupScreen(
                                onBack = { popPhoneRoute() },
                            )
                            currentPhoneRoute == PhoneBackStack.SLEEP_MODE -> com.drivelift.app.feature.hibernation.ui.SleepModeScreen(
                                onBack = { popPhoneRoute() },
                                onOpenAutoMode = { pushPhoneRoute(PhoneBackStack.AUTO_MODE) },
                            )
                            currentPhoneRoute == PhoneBackStack.CLEANER -> com.drivelift.app.feature.cleaner.ui.CleanerDashboardScreen(
                                onBack = { popPhoneRoute() },
                                onOpenSleepMode = { pushPhoneRoute(PhoneBackStack.SLEEP_MODE) },
                                onOpenAutoMode = { pushPhoneRoute(PhoneBackStack.AUTO_MODE) },
                            )
                            currentPhoneRoute == PhoneBackStack.STORAGE -> StorageScreen(
                                vm = vm,
                                onBack = { popPhoneRoute() },
                                onOpenIntelligence = { pushPhoneRoute(PhoneBackStack.STORAGE_INTELLIGENCE) },
                                onOpenWhatsAppQuickSender = { pushPhoneRoute(PhoneBackStack.WHATSAPP) },
                                onOpenCleaner = { pushPhoneRoute(PhoneBackStack.CLEANER) },
                                onOpenPhoneFolder = { bucketId -> pushPhoneRoute(PhoneBackStack.folder(bucketId)) },
                            )
                            else -> PhoneScreen(
                                vm = vm,
                                onOpenFavorites = { showFavorites = true },
                                onOpen = { pushPhoneRoute(PhoneBackStack.folder(it)) },
                                onOpenStorage = { pushPhoneRoute(PhoneBackStack.STORAGE) },
                                onOpenAppLock = { showAppLock = true },
                                onOpenCockpit = { showCockpit = true },
                                onOpenCleaner = { pushPhoneRoute(PhoneBackStack.CLEANER) },
                                onOpenAutoMode = { pushPhoneRoute(PhoneBackStack.AUTO_MODE) },
                                autoModeOn = autoModeWizard.isReady,
                                onOpenExplorer = { category -> pushPhoneRoute(PhoneBackStack.explorer(category.name)) },
                                onOpenDrive = { vm.tab.value = AppViewModel.TAB_DRIVE },
                                onOpenIntelligence = { pushPhoneRoute(PhoneBackStack.INTELLIGENCE) },
                                onMoveFolder = {
                                    vm.selectFolder(it)
                                    showDestination = true
                                },
                                onOpenWhatsAppQuickSender = { pushPhoneRoute(PhoneBackStack.WHATSAPP) },
                                onOpenSaveLink = { pushPhoneRoute(PhoneBackStack.SAVE_LINK) },
                                onOpenSettings = { showSettings = true },
                                onOpenBattery = { pushPhoneRoute(PhoneBackStack.BATTERY) },
                                onSendFolderToWhatsApp = { bucketId ->
                                    val folder = vm.folders.value.firstOrNull { it.bucketId == bucketId }
                                    if (folder != null) {
                                        whatsAppPayload = com.drivelift.app.feature.whatsappsender.data.LocalMediaAdapter.fromFolder(
                                            folder,
                                            vm.media.value,
                                        )
                                    }
                                },
                            )
                        }
                        tab == AppViewModel.TAB_DRIVE -> DriveBrowser(
                            vm = vm,
                            pickMode = false,
                            onViewingFileChange = { viewingDriveFile = it },
                            onOpenFavorites = { showFavorites = true },
                        )
                        tab == TAB_DESKTOP_DROP -> com.drivelift.app.feature.desktopdrop.ui.DesktopDropScreen(
                            appViewModel = vm,
                        )
                        else -> TransfersScreen(vm)
                    }
                }
            }
            FullScreenOverlayHost(overlay)
            // Viewer feedback (for example a saved frame) stays visible above the full-screen
            // viewer, clear of the system bars.
            if (overlay.content != null) {
                SnackbarHost(
                    snackbar,
                    Modifier
                        .align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing),
                )
            }
        }
      }
    }

    if (showDestination && !pickingDestination && selection.isNotEmpty()) {
        val selectedItems = remember(selection, media) { media.filter { it.id in selection } }
        val selectedBytes = remember(selectedItems) { selectedItems.sumOf { it.size } }
        val sourceBuckets = remember(selectedItems) {
            selectedItems.map { it.bucketId }.toSet().let { if (it.size == 1) it else emptySet() }
        }
        UnifiedMoveSheet(
            vm = vm,
            title = if (selection.size == 1) "Move 1 item" else "Move ${selection.size} items",
            subtitle = formatBytes(context, selectedBytes),
            autoDriveOption = MoveDriveOption(
                id = "auto",
                label = "Auto-organize by phone folder",
                destination = com.drivelift.app.transfer.Destination.Auto,
                subtitle = "My Drive / ${com.drivelift.app.transfer.Destination.AUTO_ROOT}",
            ),
            excludePhoneBucketIds = sourceBuckets,
            showVaultOption = true,
            onDismiss = {
                showDestination = false
                // A whole-folder move started from the list has no visible selection to keep.
                if (!inFolder) vm.clearSelection()
            },
            onBrowseDrive = {
                showDestination = false
                pickingDestination = true
            },
            onPick = { target ->
                showDestination = false
                when (target) {
                    is MoveDestinationTarget.DriveFolder -> {
                        setPhoneStack(PhoneBackStack.clearFolders(phoneStack))
                        vm.startTransfer(target.destination)
                    }
                    is MoveDestinationTarget.PhoneFolder -> {
                        vm.moveSelectionToPhoneFolder(target.bucketId, target.path, target.name, target.volume)
                    }
                    MoveDestinationTarget.Vault -> {
                        val uris = selectedItems.map { it.uri }
                        if (uris.isNotEmpty()) {
                            com.drivelift.app.feature.vault.ui.VaultActivity.launchMoving(context, uris)
                            vm.clearSelection()
                        }
                    }
                }
            },
        )
    }

    whatsAppPayload?.let { payload ->
        com.drivelift.app.feature.whatsappsender.ui.WhatsAppSenderSheet(
            payload = payload,
            onDismiss = { whatsAppPayload = null },
            onSent = { message ->
                whatsAppPayload = null
                vm.clearSelection()
                vm.messages.tryEmit(message)
            },
            onHandoffToDrive = { mediaIds ->
                whatsAppPayload = null
                setPhoneStack(PhoneBackStack.remove(phoneStack, PhoneBackStack.WHATSAPP))
                vm.clearSelection()
                vm.setSelected(mediaIds, true)
                showDestination = true
            },
            onHandoffToDesktopDrop = { items ->
                val dropItems = items.map { item ->
                    com.drivelift.app.feature.desktopdrop.model.SharedDropItem(
                        id = item.id,
                        name = item.name,
                        relativePath = item.relativeFolderPath,
                        sizeBytes = item.sizeBytes,
                        mimeType = item.mimeType,
                        sourceUri = item.uriString,
                        localFilePath = item.filePath,
                        addedAtMs = Graph.get(context).clock(),
                    )
                }
                Graph.get(context).desktopDrop.controller.addSharedMediaFiles(dropItems)
                whatsAppPayload = null
                setPhoneStack(PhoneBackStack.clearFolders(PhoneBackStack.remove(phoneStack, PhoneBackStack.WHATSAPP)))
                vm.clearSelection()
                vm.tab.value = TAB_DESKTOP_DROP
                vm.messages.tryEmit(
                    if (dropItems.size == 1) "Added ${dropItems.first().name} to Desktop Drop"
                    else "Added ${dropItems.size} files to Desktop Drop",
                )
            },
        )
    }
}

private const val TAB_DESKTOP_DROP = 3

/** Pure LIFO back stack for Phone-tab pages so edge back always returns strictly one step. */
internal object PhoneBackStack {
    const val BATTERY = "battery"
    const val BATTERY_HEAT = "battery-heat"
    const val STORAGE = "storage"
    const val STORAGE_INTELLIGENCE = "storage-intelligence"
    const val CLEANER = "cleaner"
    const val SLEEP_MODE = "sleep-mode"
    const val AUTO_MODE = "auto-mode"
    const val WHATSAPP = "whatsapp"
    const val SAVE_LINK = "save-link"
    const val INTELLIGENCE = "intelligence"

    fun folder(bucketId: Long): String = "folder:$bucketId"
    fun explorer(categoryName: String): String = "explorer:$categoryName"

    fun bucketOf(route: String?): Long? =
        route?.takeIf { it.startsWith("folder:") }?.removePrefix("folder:")?.toLongOrNull()

    fun explorerOf(route: String?): String? =
        route?.takeIf { it.startsWith("explorer:") }?.removePrefix("explorer:")

    fun decode(encoded: String): List<String> =
        if (encoded.isBlank()) emptyList() else encoded.split('\n').filter { it.isNotBlank() }

    fun encode(stack: List<String>): String = stack.joinToString("\n")

    fun push(stack: List<String>, route: String): List<String> =
        if (stack.lastOrNull() == route) stack else stack.filterNot { it == route } + route

    fun pop(stack: List<String>): List<String> =
        if (stack.isEmpty()) emptyList() else stack.dropLast(1)

    fun remove(stack: List<String>, route: String): List<String> = stack.filterNot { it == route }

    fun clearFolders(stack: List<String>): List<String> = stack.filterNot { it.startsWith("folder:") }
}

@Composable
private fun PermissionGate(onGrant: () -> Unit, onOpenSettings: () -> Unit = {}) {
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = Tokens.Section),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text("Your photos, moved to Drive", style = MaterialTheme.typography.displaySmall)
        Text(
            "DriveLift needs to see the photos and videos on this phone to list your folders. " +
                "Nothing leaves the phone until you choose files and a Drive folder.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Tokens.Medium, bottom = Tokens.Section).widthIn(max = Tokens.ReadableWidth),
        )
        Button(onClick = onGrant) { Text("Allow access to photos and videos") }
        // Settings lives on this main page now, so it stays reachable before media access is given.
        TextButton(onClick = onOpenSettings, modifier = Modifier.padding(top = Tokens.Small)) { Text("Settings") }
    }
}
