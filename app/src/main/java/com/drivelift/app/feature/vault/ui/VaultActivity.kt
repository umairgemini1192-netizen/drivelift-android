package com.drivelift.app.feature.vault.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.drivelift.app.data.PresetEntity
import com.drivelift.app.feature.vault.VaultModule
import com.drivelift.app.feature.vault.VaultMoves
import com.drivelift.app.transfer.Destination
import com.drivelift.app.ui.AppViewModel
import com.drivelift.app.ui.DriveBrowser
import com.drivelift.app.ui.MoveDestinationTarget
import com.drivelift.app.ui.MoveDriveOption
import com.drivelift.app.ui.PhoneFolderSheet
import com.drivelift.app.ui.UnifiedMoveSheet
import com.drivelift.app.feature.vault.VaultViewModel
import com.drivelift.app.feature.vault.engine.VaultEntry
import com.drivelift.app.ui.DriveLiftTheme
import kotlinx.coroutines.launch

/**
 * The encrypted vault. A window of its own so its protections apply to the vault alone:
 * - `FLAG_SECURE`: no screenshots, screen recording or Recents preview of anything in the vault.
 * - Opens only after Android's own unlock (fingerprint or face at Class 3 strength, or the phone's
 *   screen lock), and locks again whenever the window leaves the screen, except while Android's
 *   own pickers or dialogs that the vault opened are on top.
 * - Unlock state lives in memory only, so a restarted process always starts locked.
 */
class VaultActivity : FragmentActivity() {
    private val vm: VaultViewModel by viewModels()

    /** The app's own view model, for the shared player, Drive sheet and folder picker. */
    private val appVm: AppViewModel by viewModels()
    private lateinit var prompt: BiometricPrompt

    /** True while a picker, Android's trash dialog or Settings that the vault opened is on top. */
    private var awaitingExternal = false

    private lateinit var pickFiles: ActivityResultLauncher<Array<String>>
    private lateinit var createDocument: ActivityResultLauncher<VaultEntry>
    private lateinit var trashRequest: ActivityResultLauncher<IntentSenderRequest>
    private lateinit var securitySettings: ActivityResultLauncher<Intent>
    private lateinit var driveConsent: ActivityResultLauncher<IntentSenderRequest>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        window.decorView.filterTouchesWhenObscured = true
        val bars = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)

        pickFiles = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            awaitingExternal = false
            if (uris.isNotEmpty()) vm.importUris(uris)
        }
        createDocument = registerForActivityResult(CreateExportDocument()) { uri ->
            awaitingExternal = false
            vm.onExportTargetPicked(uri)
        }
        trashRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            awaitingExternal = false
            vm.onTrashAnswered()
        }
        securitySettings = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            awaitingExternal = false
            vm.setCanUnlock(canUnlock())
        }
        // Google's own consent screen, when the Drive sheet asks to connect Drive.
        driveConsent = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            awaitingExternal = false
            appVm.onConsentResult(result.data)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    appVm.consentRequests.collect {
                        awaitingExternal = true
                        driveConsent.launch(IntentSenderRequest.Builder(it.intentSender).build())
                    }
                }
                launch { appVm.messages.collect { vm.showMessage(it) } }
            }
        }

        if (savedInstanceState == null) {
            @Suppress("DEPRECATION")
            val moving = intent?.getParcelableArrayListExtra<android.net.Uri>(EXTRA_MOVE_URIS)
            if (!moving.isNullOrEmpty()) vm.queueMove(moving)
        }

        prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    vm.onUnlocked()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    // Cancelled or failed: the vault stays locked and shows its Unlock button.
                    vm.prompting = false
                }
            },
        )

        setContent {
            DriveLiftTheme {
                val state by vm.state.collectAsStateWithLifecycle()
                val store = VaultModule.store(this)
                VaultScreen(
                    state = state,
                    actions = VaultActions(
                        onUnlock = ::authenticate,
                        onOpenSecuritySettings = {
                            awaitingExternal = true
                            securitySettings.launch(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        },
                        onOpenWithoutLock = {
                            // Only when the phone truly has nothing to check (owner report,
                            // 18 December 2026: a phone without a screen lock had no way in).
                            if (!canUnlock() && !isDeviceSecure()) vm.onUnlocked()
                        },
                        onClose = ::finish,
                        onAdd = {
                            awaitingExternal = true
                            pickFiles.launch(arrayOf("*/*"))
                        },
                        onOpen = vm::open,
                        onCloseViewer = vm::closeViewer,
                        onExport = { entry ->
                            vm.pendingExport = entry
                            awaitingExternal = true
                            createDocument.launch(entry)
                        },
                        onAskDelete = vm::askDelete,
                        onConfirmDelete = vm::confirmDelete,
                        onCancelDelete = vm::cancelDelete,
                        onTrashOriginals = {
                            lifecycleScope.launch {
                                val sender = vm.prepareTrash() ?: return@launch
                                awaitingExternal = true
                                trashRequest.launch(IntentSenderRequest.Builder(sender).build())
                            }
                        },
                        onKeepOriginals = vm::keepOriginals,
                        onDismissNotice = vm::dismissNotice,
                        onToggleSelect = vm::toggleSelected,
                        onSelectAll = vm::selectAll,
                        onClearSelection = vm::clearSelection,
                        onMoveToDrive = vm::askMoveToDrive,
                        onCancelMove = vm::cancelMoveToDrive,
                        onBrowseFolders = vm::browseDriveFolders,
                        onCloseFolders = vm::closeDriveFolders,
                        onMoveTo = { dest -> pinIfAsked(dest); vm.moveToDrive(dest) },
                        onMoveToPhone = vm::askMoveToPhone,
                        onCancelMoveToPhone = vm::cancelMoveToPhone,
                        onChoosePhoneFolder = vm::choosePhoneFolder,
                        onConfirmMoveToPhone = vm::confirmMoveToPhone,
                        onCancelPhoneMoveConfirm = vm::cancelPhoneMoveConfirm,
                        onMoveGallerySaves = vm::moveGallerySaves,
                        onDismissGallerySaves = vm::dismissGallerySaves,
                    ),
                    loadThumbnail = { entry -> loadVaultThumbnail(store, entry) },
                    viewer = { entry, chromeActions ->
                        VaultViewer(
                            appVm,
                            store,
                            entry,
                            chromeActions,
                            saveFrame = vm::saveFrame,
                            saveEditedVideo = { file, name, isCancelled, beforeCommit ->
                                vm.saveEditedVideo(file, name, isCancelled, beforeCommit)
                            },
                        )
                    },
                    driveParts = VaultDriveParts(
                        destinationSheet = { title, warning, onDismiss, onBrowse, onChosenDrive, onChosenPhone ->
                            UnifiedMoveSheet(
                                vm = appVm,
                                title = title,
                                warningText = warning,
                                autoDriveOption = MoveDriveOption(
                                    id = "auto",
                                    label = "Auto-organize into ${VaultViewModel.AUTO_LABEL}",
                                    destination = Destination.Auto,
                                    subtitle = "My Drive / ${Destination.AUTO_ROOT} / ${VaultMoves.FOLDER}",
                                ),
                                onDismiss = onDismiss,
                                onBrowseDrive = onBrowse,
                                onConfirm = { target ->
                                    when (target) {
                                        is MoveDestinationTarget.DriveFolder -> onChosenDrive(target.destination)
                                        is MoveDestinationTarget.PhoneFolder -> onChosenPhone(target.name, target.path, target.volume)
                                        MoveDestinationTarget.Vault -> Unit
                                    }
                                },
                            )
                        },
                        phoneFolderSheet = { title, body, onDismiss, onChosen ->
                            PhoneFolderSheet(vm = appVm, title = title, body = body, onDismiss = onDismiss, onChosen = onChosen)
                        },
                        folderPicker = { onClose, onPick ->
                            DriveBrowser(
                                vm = appVm,
                                pickMode = true,
                                onClose = onClose,
                                onPick = { dest, pin ->
                                    pendingPin = pin
                                    onPick(dest)
                                },
                            )
                        },
                    ),
                )
            }
        }
    }

    /** Set by the folder picker's "pin as preset" switch, read when the destination is used. */
    private var pendingPin = false

    private fun pinIfAsked(dest: Destination) {
        if (pendingPin && dest.folderId != null) {
            appVm.pin(PresetEntity(dest.folderId, dest.label.substringAfterLast(" / "), dest.label))
        }
        pendingPin = false
    }

    override fun onResume() {
        super.onResume()
        val can = canUnlock()
        vm.setCanUnlock(can)
        val state = vm.state.value
        if (!state.unlocked && can && !vm.prompting && !vm.autoPrompted && !awaitingExternal) {
            vm.autoPrompted = true
            authenticate()
        }
    }

    override fun onStop() {
        super.onStop()
        // Android's own unlock screen (screen lock) and the vault's own pickers cover this window
        // without leaving the vault; anything else locks it.
        if (!isChangingConfigurations && !vm.prompting && !awaitingExternal) vm.lock()
    }

    private fun isDeviceSecure(): Boolean =
        getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure ?: true

    private fun canUnlock(): Boolean =
        BiometricManager.from(this).canAuthenticate(AUTHENTICATORS) == BiometricManager.BIOMETRIC_SUCCESS

    private fun authenticate() {
        if (vm.prompting || !canUnlock()) {
            vm.setCanUnlock(canUnlock())
            return
        }
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock vault")
            .setSubtitle("Use your fingerprint, face or screen lock")
            .setAllowedAuthenticators(AUTHENTICATORS)
            .build()
        vm.prompting = true
        prompt.authenticate(info)
    }

    /** Asks Android for a new document to export to, named and typed like the vault file. */
    private class CreateExportDocument : ActivityResultContract<VaultEntry, android.net.Uri?>() {
        override fun createIntent(context: Context, input: VaultEntry): Intent =
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(input.mime.ifBlank { "application/octet-stream" })
                .putExtra(Intent.EXTRA_TITLE, input.name)

        override fun parseResult(resultCode: Int, intent: Intent?): android.net.Uri? =
            if (resultCode == Activity.RESULT_OK) intent?.data else null
    }

    companion object {
        private const val AUTHENTICATORS = BIOMETRIC_STRONG or DEVICE_CREDENTIAL

        /** Phone files to encrypt into the vault once it is unlocked ("Move to Vault"). */
        const val EXTRA_MOVE_URIS = "com.drivelift.app.vault.MOVE_URIS"

        fun launch(context: Context) {
            context.startActivity(Intent(context, VaultActivity::class.java))
        }

        /**
         * Opens the vault to move [uris] into it. After the unlock each file is encrypted and
         * checked; the originals stay on the phone until the owner chooses to send them to the trash.
         */
        fun launchMoving(context: Context, uris: List<android.net.Uri>) {
            context.startActivity(
                Intent(context, VaultActivity::class.java)
                    .putParcelableArrayListExtra(EXTRA_MOVE_URIS, ArrayList(uris)),
            )
        }
    }
}
