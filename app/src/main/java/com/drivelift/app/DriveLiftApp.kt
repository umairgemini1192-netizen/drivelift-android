package com.drivelift.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.room.Room
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.drivelift.app.data.LocalFileThumbFetcher
import com.drivelift.app.data.MediaThumbnailFetcher
import com.drivelift.app.data.AppDatabase
import com.drivelift.app.data.MediaRepository
import com.drivelift.app.data.Prefs
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.transfer.Notifications
import com.drivelift.app.transfer.TransferRepository
import com.drivelift.app.ui.AppLock
import com.drivelift.app.ui.Authenticator
import com.drivelift.app.ui.BiometricAuthenticator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Process-wide singletons. Small enough that a DI framework would be overhead. */
class Graph(app: Application) {
    val db: AppDatabase = Room.databaseBuilder(app, AppDatabase::class.java, "drivelift.db")
        // Each schema step is a real migration, so an update keeps the transfer ledger. Only a
        // downgrade (an older build installed over a newer one) starts a fresh database.
        .addMigrations(*com.drivelift.app.data.ALL_MIGRATIONS)
        .fallbackToDestructiveMigrationOnDowngrade()
        .build()
    val prefs = Prefs(app)
    val media = MediaRepository(app)
    /** Replaced in tests, which have no Google sign-in. */
    var drive = DriveClient(app, prefs)
    /** Replaced in tests; production browses `/storage/emulated/0` with All-Files Access. */
    var localExplorer: com.drivelift.app.data.LocalFileExplorerSource =
        com.drivelift.app.data.FileSystemLocalExplorerSource()
    /** Reads a phone file's or folder's details for the file browser's details sheet. Replaced in tests. */
    var localDetails: com.drivelift.app.data.LocalFileDetailsReader =
        com.drivelift.app.data.LocalFileDetailsReader()
    /** The last Drive folder count, kept for the next launch (issue #14). No backup: private to this phone. */
    val driveFolderStore = com.drivelift.app.data.DriveFolderStore(java.io.File(app.noBackupFilesDir, "drive-folder-counts.txt"))
    /** Keeps a user-directed Drive trash apart from verification and phone removal (issue #36). */
    val driveCopyFence = com.drivelift.app.transfer.DriveCopyFence()
    /** Keeps phone trash requests apart from queuing, removal and kept duplicate copies (#36, #42). */
    val phoneFileFence = com.drivelift.app.transfer.PhoneFileFence()
    val transfers = TransferRepository(app, db, prefs, media, driveCopyFence, phoneFileFence).also {
        // Right before removal every verified file is compared again with its Drive copy (issue #2).
        it.removalCheck = com.drivelift.app.transfer.FreshRemovalCheck(
            remote = { id -> drive.getFile(id) },
            readLocal = { row -> com.drivelift.app.transfer.readLocalCopy(app, row.mediaUri) },
        )
        // Wired here (not inside lazy telemetryAdapter) so Resume restores brightness even if island/widget are off.
        it.onResumeCooling = { cockpit.coolingHold.restoreBrightnessIfUntouched() }
    }
    /** Pictures and videos saved from links and the share sheet; separate from Drive transfers. */
    val saveLinks = com.drivelift.app.feature.savelink.SaveLinkRepository(app, db)
    /** X's public embed address for reading a post. Replaced in tests by a local server. */
    var xEmbedBase: String = "https://cdn.syndication.twimg.com"
    /** X's web API, read with the signed-in session only. Replaced in tests by a local server. */
    var xApiBase: String = "https://x.com"
    /** The sealed X session (two cookies). Never sent anywhere except [xApiBase]. */
    val xSession = com.drivelift.app.feature.savelink.XSessionStore(
        app,
        com.drivelift.app.feature.savelink.KeystoreSecretBox(),
    )
    /** Instagram's web site, read for posts and reels. Replaced in tests by a local server. */
    var igApiBase: String = "https://www.instagram.com"
    /** Instagram's app host, where its media info lives. Replaced in tests by a local server. */
    var igAppApiBase: String = "https://i.instagram.com"
    /** The sealed Instagram session. Never sent anywhere except [igApiBase] and [igAppApiBase]. */
    val igSession = com.drivelift.app.feature.savelink.IgSessionStore(
        app,
        com.drivelift.app.feature.savelink.KeystoreSecretBox("drivelift-ig-session"),
    )
    /** Facebook's web site, read for posts, reels, videos and photos. Replaced in tests by a local server. */
    var fbApiBase: String = "https://www.facebook.com"
    /** The sealed Facebook session. Never sent anywhere except Facebook. */
    val fbSession = com.drivelift.app.feature.savelink.FbSessionStore(
        app,
        com.drivelift.app.feature.savelink.KeystoreSecretBox("drivelift-fb-session"),
    )
    /** Where saved files are written. Replaced in tests, which have no media store. */
    var saveSink: (Context) -> com.drivelift.app.feature.savelink.SaveSink =
        { com.drivelift.app.feature.savelink.MediaStoreSaveSink(it.contentResolver) }
    /** Where saves from X, Instagram and Facebook are written: the encrypted vault. Replaced in tests. */
    var vaultSaveSink: (Context) -> com.drivelift.app.feature.savelink.SaveSink =
        { com.drivelift.app.feature.savelink.VaultSaveSink(it) }
    /** Weather for the DriveLift Launcher, for a city the owner types. Asks nobody until there is one. */
    val cityWeather by lazy { com.drivelift.app.feature.cockpit.launcher.CityWeather(app) }
    /** How full Google Drive is, for the launcher's Storage ball. Asks only while the launcher shows Home. */
    val driveSpace by lazy {
        com.drivelift.app.feature.cockpit.launcher.DriveSpace(
            prefs = app.getSharedPreferences(com.drivelift.app.feature.cockpit.launcher.DriveSpace.PREFS, Context.MODE_PRIVATE),
            accountEmail = { prefs.accountEmail },
            about = { drive.about() },
        )
    }
    /** The drive to the office and home, for the launcher's ball. Asks nobody until the owner has set it up. */
    val driveTime by lazy { com.drivelift.app.feature.cockpit.launcher.DriveTime.create(app) }
    /** In memory only, so a new process starts locked. */
    val lock = AppLock()
    /** Replaced by a fake in tests; the app uses Android's BiometricPrompt. */
    var authenticator: Authenticator = BiometricAuthenticator(lock)
    /** Replaced in tests; the app asks Android whether Media management was granted. */
    var canManageMedia: (Context) -> Boolean = { com.drivelift.app.data.MediaAccess.canManageMedia(it) }
    /**
     * Builds Android's request that moves phone files to the trash (user-directed delete, issue
     * #36). Replaced in tests, which cannot show Android's dialog.
     */
    var trashRequest: (android.content.ContentResolver, List<android.net.Uri>) -> android.app.PendingIntent =
        { resolver, uris -> android.provider.MediaStore.createTrashRequest(resolver, uris, true) }
    /** Reads one file's trash state back from MediaStore after a trash request. Replaced in tests. */
    var trashState: (android.content.ContentResolver, android.net.Uri) -> com.drivelift.app.data.TrashState =
        { resolver, uri -> com.drivelift.app.data.queryTrashState(resolver, uri) }
    /**
     * Sets a phone file's name (rename, issue #42). Throws SecurityException when DriveLift does
     * not own the file and Android's write consent is needed first. Replaced in tests.
     */
    var renameMedia: (android.content.ContentResolver, android.net.Uri, String) -> Unit =
        { resolver, uri, name -> com.drivelift.app.data.updateDisplayName(resolver, uri, name) }
    /** Reads a phone file's name back from MediaStore after a rename; null if it cannot. Replaced in tests. */
    var mediaName: (android.content.ContentResolver, android.net.Uri) -> String? =
        { resolver, uri -> com.drivelift.app.data.queryDisplayName(resolver, uri) }
    /** Builds Android's write-consent request for files DriveLift does not own. Replaced in tests. */
    var writeRequest: (android.content.ContentResolver, List<android.net.Uri>) -> android.app.PendingIntent =
        { resolver, uris -> android.provider.MediaStore.createWriteRequest(resolver, uris) }
    /** Moves a phone file into another folder ([relativePath]). Replaced in tests. */
    var moveMedia: (android.content.ContentResolver, android.net.Uri, String) -> Unit =
        { resolver, uri, path -> com.drivelift.app.data.updateRelativePath(resolver, uri, path) }
    /** Reads a phone file's folder back from MediaStore after a move; null if it cannot. Replaced in tests. */
    var mediaFolder: (android.content.ContentResolver, android.net.Uri) -> String? =
        { resolver, uri -> com.drivelift.app.data.queryRelativePath(resolver, uri) }
    /** Names of the files MediaStore lists in a folder ([relativePath]), for the rename collision check. */
    var folderNames: (android.content.ContentResolver, String) -> List<String> =
        { resolver, path -> com.drivelift.app.data.queryFolderNames(resolver, path) }

    /**
     * Opens the unredacted original bytes of a phone file for the duplicate check (issue #42),
     * the same read the verifier uses. Replaced in tests, which have no original-file access.
     */
    var openOriginalStream: (Context, android.net.Uri) -> java.io.InputStream = { context, uri ->
        android.os.ParcelFileDescriptor.AutoCloseInputStream(com.drivelift.app.data.MediaAccess.open(context, uri))
    }
    /** Wall clock for the times the Storage screen shows. Fixed in screenshot tests. */
    var clock: () -> Long = System::currentTimeMillis

    /** Self-contained Storage Intelligence module (local + multi-cloud analysis). */
    val storageIntelligence: com.drivelift.app.feature.storageintelligence.di.StorageIntelligenceModule by lazy {
        com.drivelift.app.feature.storageintelligence.di.StorageIntelligenceModule(app, this)
    }

    /** Self-contained Zero-Config Peer & Desktop Drop module (LAN + Hotspot file drop). */
    val desktopDrop: com.drivelift.app.feature.desktopdrop.di.DesktopDropModule by lazy {
        com.drivelift.app.feature.desktopdrop.di.DesktopDropModule(app, this)
    }

    /** Self-contained WhatsApp Quick Sender module. */
    val whatsAppSender: com.drivelift.app.feature.whatsappsender.di.WhatsAppSenderModule by lazy {
        com.drivelift.app.feature.whatsappsender.di.WhatsAppSenderModule(app, this)
    }

    /** Self-contained On-Device Intelligence & Automation module (offline OCR search, Smart rules). */
    val intelligence: com.drivelift.app.feature.intelligence.IntelligenceAutomationModule by lazy {
        com.drivelift.app.feature.intelligence.IntelligenceAutomationModule(app, this)
    }

    /** Self-contained Cockpit Dynamic Island, Master Widget, Tile & Calibration Hub module. */
    private val cockpitLazy = lazy {
        com.drivelift.app.feature.cockpit.CockpitModule(app, this)
    }
    val cockpit: com.drivelift.app.feature.cockpit.CockpitModule by cockpitLazy

    /** Application-scoped background video export tracker publishing onto the Dynamic Island pill. */
    val editorExportManager: com.drivelift.app.feature.editor.EditorExportManager by lazy {
        com.drivelift.app.feature.editor.EditorExportManager(app) {
            if (cockpitLazy.isInitialized()) cockpit.coordinator else null
        }
    }

    /** Self-contained Storage Cleaner, Built-in Auto Mode, and Sleep Mode module. */
    val cleanerAndSleep: com.drivelift.app.feature.cleaner.CleanerSleepModule by lazy {
        com.drivelift.app.feature.cleaner.CleanerSleepModule(app, this)
    }

    /** Self-contained App Lock policy, biometric/PIN gate, and monitor wiring module. */
    private val appLockLazy = lazy {
        com.drivelift.app.feature.applock.AppLockModule(app, this)
    }
    val appLock: com.drivelift.app.feature.applock.AppLockModule by appLockLazy

    /** Encrypted, backup-excluded JARVIS action record log (j2a1). */
    val jarvisActionRecords: com.drivelift.app.feature.jarvis.records.ActionRecordStore by lazy {
        com.drivelift.app.feature.jarvis.records.ActionRecordStore(
            dir = com.drivelift.app.feature.jarvis.records.ActionRecordStore.defaultDir(app),
            box = com.drivelift.app.feature.savelink.KeystoreSecretBox(
                com.drivelift.app.feature.jarvis.records.ActionRecordStore.KEYSTORE_ALIAS,
            ),
            clock = com.drivelift.app.feature.jarvis.harness.SystemJarvisClock,
        )
    }

    internal fun onScreenOff() {
        lock.lock()
        if (appLockLazy.isInitialized()) appLock.onScreenOff()
        if (cockpitLazy.isInitialized()) cockpit.onScreenOff()
    }

    internal fun onScreenOn() {
        if (appLockLazy.isInitialized()) appLock.onScreenOn()
        if (cockpitLazy.isInitialized()) cockpit.onScreenOn()
    }

    internal fun onAppsOrHomeChanged() {
        if (appLockLazy.isInitialized()) appLock.refreshLaunchers()
    }

    companion object {
        fun get(context: Context): Graph = (context.applicationContext as DriveLiftApp).graph
    }
}

class DriveLiftApp : Application(), ImageLoaderFactory {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        // First, so nothing Auto Mode's connection library throws later can end the process.
        com.drivelift.app.feature.automode.AutoModeCrashGuard.install(this)
        graph = Graph(this)
        // Restore widget monitoring when another component starts a new app process, including
        // an existing overlay service. The widget receiver may not run again after process death.
        if (com.drivelift.app.feature.cockpit.widget.CockpitGlanceWidget.hasBoundWidgets(this)) {
            graph.cockpit.telemetryMonitor.setWidgetBound(true)
        }
        Notifications.ensureChannels(this)
        com.drivelift.app.feature.automode.AdbPairingNotifier.ensureChannel(this)
        // If a previous Auto Mode run crashed mid-session, close the Wireless debugging port immediately.
        val sessionCutShort = com.drivelift.app.feature.automode.AdbSilentExecutor.recoverInterruptedSession(
            preferences = com.drivelift.app.feature.automode.SharedPrefsAutoModePreferences(this),
            systemGateway = com.drivelift.app.feature.automode.AndroidAutoModeSystemGateway(this),
        )
        if (sessionCutShort) com.drivelift.app.feature.automode.AutoModeCrashGuard.noteInterruptedSession(this)
        // Pick up anything a reboot, crash or force-stop left unfinished.
        graph.transfers.recover()
        graph.saveLinks.recover()
        if (graph.prefs.heatHold.value || graph.prefs.coolingDimmed.value) {
            CoroutineScope(Dispatchers.Default).launch {
                runCatching { graph.cockpit.refreshLiveBattery(force = true) }
            }
        }
        // Turning the screen off ends the unlocked session (owner decision on issue 19) and
        // immediately pauses background widget, network speed, battery telemetry, and fallback
        // polling loops; waking resumes them cleanly without standby battery drain.
        val screenFilter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    when (intent.action) {
                        Intent.ACTION_SCREEN_OFF -> graph.onScreenOff()
                        Intent.ACTION_SCREEN_ON,
                        Intent.ACTION_USER_PRESENT,
                        -> graph.onScreenOn()
                    }
                }
            },
            screenFilter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        // App Lock never locks a launcher, so it has to hear at once when one is installed, updated,
        // removed or chosen. Android sends these only to receivers registered while the app runs.
        val onAppsOrHome = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = graph.onAppsOrHomeChanged()
        }
        val apps = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addDataScheme("package")
        }
        // The default Home app changed. Android has no public constant for it.
        val home = IntentFilter("android.intent.action.ACTION_PREFERRED_ACTIVITY_CHANGED")
        for (filter in listOf(apps, home)) {
            ContextCompat.registerReceiver(this, onAppsOrHome, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            // Android's cached thumbnails first; the original file is decoded only when Android
            // has none for it.
            .components {
                add(MediaThumbnailFetcher.Factory())
                // Photos and videos in the phone file browser, by path, cached by path and change time.
                add(LocalFileThumbFetcher.ThumbKeyer())
                add(LocalFileThumbFetcher.Factory())
                add(VideoFrameDecoder.Factory())
            }
            .crossfade(true)
            .build()
}
