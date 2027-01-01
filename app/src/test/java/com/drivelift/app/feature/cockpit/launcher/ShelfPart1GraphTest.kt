package com.drivelift.app.feature.cockpit.launcher

import android.app.AppOpsManager
import android.content.Context
import android.os.Process
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.Graph
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.drive.DriveClient
import com.drivelift.app.drive.DriveTokenSource
import com.drivelift.app.feature.savelink.SecretBox
import com.drivelift.app.feature.vault.VaultModule
import com.drivelift.app.feature.vault.VaultMoves
import com.drivelift.app.feature.vault.VaultViewModel
import com.drivelift.app.feature.vault.engine.SealedKeysetVaultKeys
import com.drivelift.app.feature.vault.engine.VaultImportResult
import com.drivelift.app.feature.vault.engine.VaultStore
import com.drivelift.app.feature.volumebubble.BrightnessCurve
import com.drivelift.app.transfer.Destination
import com.drivelift.app.transfer.DriveSaveToPhone
import com.drivelift.app.transfer.TransferRepository
import com.drivelift.app.transfer.TransferWorker
import com.drivelift.app.transfer.VerifyWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The Shelf's presses through the app's own graph, with the real upload and check workers. The telemetry
 * adapter is never made here, because it does not exist while the island and the widget are off.
 */
@RunWith(RobolectricTestRunner::class)
class ShelfPart1GraphTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val app: DriveLiftApp = ApplicationProvider.getApplicationContext()
    private val graph get() = Graph.get(app)
    private val dao get() = graph.db.transfers()
    private lateinit var vault: VaultStore

    /** Nothing that the app plans by itself runs beside the worker a test starts. */
    private object IdleWorkers : WorkerFactory() {
        override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
            object : Worker(appContext, workerParameters) {
                override fun doWork(): Result = Result.success()
            }
    }

    @Before
    fun setUp() {
        val direct = SynchronousExecutor()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            app,
            Configuration.Builder().setExecutor(direct).setTaskExecutor(direct).setWorkerFactory(IdleWorkers).build(),
        )
        // A vault whose key needs no Android Keystore, so the workers read real files without a phone.
        val dir = folder.newFolder("vault")
        var next = 0
        vault = VaultStore(
            root = dir,
            keys = SealedKeysetVaultKeys(dir, MemoryBox()),
            clock = { 7_000L },
            newId = { "shelf%08d".format(++next) },
        )
        VaultModule.storeOverride = vault
        clean()
    }

    @After
    fun tearDown() {
        VaultModule.storeOverride = null
        clean()
    }

    private fun clean() = runBlocking {
        dao.cancelAllPending()
        dao.clearFinished()
        graph.prefs.setPaused(false)
        graph.prefs.setHeatHold(false)
        graph.prefs.clearCoolingDim()
        graph.prefs.setWifiOnly(false)
    }

    private fun row(uri: String, status: TransferStatus, driveFileId: String? = null, size: Long = 1_024L) = TransferEntity(
        mediaUri = uri,
        name = "photo.jpg",
        mime = "image/jpeg",
        size = size,
        dateModifiedMs = 1_000L,
        dateTakenMs = 1_000L,
        bucketName = "Camera",
        destFolderId = "folder1",
        destLabel = "DriveLift Backup",
        status = status.name,
        driveFileId = driveFileId,
    )

    private fun add(row: TransferEntity): Long = runBlocking { dao.insertAll(listOf(row)).single() }

    private fun statusOf(id: Long) = runBlocking { dao.get(id)!!.status }

    /** A run that waits for a retry would wait for ever, so it fails here instead. */
    private fun <T> soon(block: suspend CoroutineScope.() -> T): T = runBlocking { withTimeout(20_000L, block) }

    /** The row stands in the queue before mobile data is allowed, as it does on the phone. */
    private fun allowMobileData() {
        graph.prefs.setWifiOnly(true)
        graph.prefs.setMobileOnce(true)
    }

    @Test
    fun mobileDataEndsWithTheLastFileThatFailed() {
        val id = add(row("vault:gone", TransferStatus.QUEUED))
        allowMobileData()

        val result = soon { TestListenableWorkerBuilder<TransferWorker>(app).build().doWork() }

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals("the file is gone", TransferStatus.FAILED.name, statusOf(id))
        assertFalse(graph.prefs.mobileOnce.value)
        assertTrue("and his own setting stays", graph.prefs.wifiOnly.value)
    }

    @Test
    fun mobileDataEndsWithTheLastFileThatIsChecked() {
        val bytes = ByteArray(30_000) { (it % 251).toByte() }
        val entry = (vault.import(ByteArrayInputStream(bytes), "trip.mp4", "video/mp4", bytes.size.toLong()) as VaultImportResult.Verified).entry
        val before = graph.drive
        graph.drive = driveThatHolds("copy1", bytes)
        graph.prefs.accountEmail = ME
        try {
            val id = add(VaultMoves.rowFor(entry, Destination(null, VaultViewModel.AUTO_LABEL)))
            runBlocking { dao.markUploaded(id, "copy1") }
            allowMobileData()

            soon { TestListenableWorkerBuilder<VerifyWorker>(app).build().doWork() }

            assertEquals("checked, and out of the vault", TransferStatus.REMOVED.name, statusOf(id))
            assertFalse(graph.prefs.mobileOnce.value)
            assertTrue(graph.prefs.wifiOnly.value)
        } finally {
            graph.drive = before
            graph.prefs.accountEmail = null
        }
    }

    @Test
    fun mobileDataStaysWhileAnotherFileWaitsForItsCheck() {
        val failing = add(row("vault:gone", TransferStatus.QUEUED))
        add(row("content://media/external/images/media/8", TransferStatus.UPLOADED, "copy8"))
        allowMobileData()

        soon { TestListenableWorkerBuilder<TransferWorker>(app).build().doWork() }

        assertEquals(TransferStatus.FAILED.name, statusOf(failing))
        assertTrue(graph.prefs.mobileOnce.value)
    }

    private fun uploadRunForAnyNetwork() = TestListenableWorkerBuilder<TransferWorker>(app)
        .setInputData(workDataOf(TransferWorker.KEY_ANY_NETWORK to true))
        .build()

    /** What waits in the one upload queue now, and which network it waits for. */
    private fun waitingNetworks() = WorkManager.getInstance(app).getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
        .filterNot { it.state.isFinished }.map { it.constraints.requiredNetworkType }

    @Test
    fun mobileDataForThisUploadSendsNoDownloadOfDrive() {
        val save = add(row("${DriveSaveToPhone.PREFIX}1", TransferStatus.QUEUED))
        val upload = add(row("vault:gone", TransferStatus.QUEUED))
        allowMobileData()

        soon { uploadRunForAnyNetwork().doWork() }

        assertEquals("the upload had its turn", TransferStatus.FAILED.name, statusOf(upload))
        assertEquals("the download waits", TransferStatus.QUEUED.name, statusOf(save))
        assertEquals("for Wi-Fi", listOf(NetworkType.UNMETERED), waitingNetworks())
    }

    @Test
    fun aRunThatOutlivesThePermissionLeavesNewFilesToWifi() {
        allowMobileData()
        graph.transfers.clearMobileOnce()
        val later = add(row("vault:gone", TransferStatus.QUEUED))

        soon { uploadRunForAnyNetwork().doWork() }

        assertEquals("not touched", TransferStatus.QUEUED.name, statusOf(later))
        assertEquals(listOf(NetworkType.UNMETERED), waitingNetworks())
    }

    @Test
    fun aRunOverWifiTakesEverything() {
        val save = add(row("${DriveSaveToPhone.PREFIX}1", TransferStatus.CANCELLED))
        val upload = add(row("vault:gone", TransferStatus.QUEUED))
        graph.prefs.setWifiOnly(true)

        soon { TestListenableWorkerBuilder<TransferWorker>(app).build().doWork() }

        assertEquals(TransferStatus.FAILED.name, statusOf(upload))
        assertEquals(TransferStatus.CANCELLED.name, statusOf(save))
        assertEquals(emptyList<NetworkType>(), waitingNetworks())
    }

    @Test
    fun wifiIsNeededOnlyWhileMobileDataIsNotAllowedForThisUpload() {
        val prefs = graph.prefs
        prefs.setWifiOnly(true)
        assertTrue(prefs.isWifiNeeded)
        prefs.setMobileOnce(true)
        assertFalse(prefs.isWifiNeeded)
        prefs.setMobileOnce(false)
        assertTrue(prefs.isWifiNeeded)
        prefs.setWifiOnly(false)
        assertFalse(prefs.isWifiNeeded)
    }

    @Test
    fun aWaitingDownloadIsNoReasonToHoldButAWaitingUploadIs() {
        setBrightness(BrightnessCurve.settingFor(40), isAuto = false)
        add(row("${DriveSaveToPhone.PREFIX}1", TransferStatus.QUEUED))
        graph.cockpit.coolingHold.pressCoolDown()
        assertFalse(graph.prefs.heatHold.value)

        add(row("content://media/external/images/media/7", TransferStatus.QUEUED))
        graph.cockpit.coolingHold.pressCoolDown()
        assertTrue(graph.prefs.heatHold.value)
    }

    @Test
    fun resumeBringsTheBrightnessBackWithoutTheIsland() {
        allowSettings()
        val bright = BrightnessCurve.settingFor(85)
        setBrightness(bright, isAuto = true)
        add(row("content://media/external/images/media/7", TransferStatus.QUEUED))

        graph.cockpit.coolingHold.pressCoolDown()
        assertTrue(graph.prefs.heatHold.value)
        assertEquals(BrightnessCurve.settingFor(50), setting(Settings.System.SCREEN_BRIGHTNESS))
        assertEquals(Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL, setting(Settings.System.SCREEN_BRIGHTNESS_MODE))

        graph.transfers.resume()
        assertFalse(graph.prefs.heatHold.value)
        assertFalse(graph.prefs.coolingDimmed.value)
        assertEquals(bright, setting(Settings.System.SCREEN_BRIGHTNESS))
        assertEquals(Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC, setting(Settings.System.SCREEN_BRIGHTNESS_MODE))
    }

    private fun allowSettings() = shadowOf(app.getSystemService(AppOpsManager::class.java)).setMode(
        AppOpsManager.OPSTR_WRITE_SETTINGS,
        Process.myUid(),
        app.packageName,
        AppOpsManager.MODE_ALLOWED,
    )

    private fun setting(name: String) = Settings.System.getInt(app.contentResolver, name)

    private fun setBrightness(raw: Int, isAuto: Boolean) {
        Settings.System.putInt(app.contentResolver, Settings.System.SCREEN_BRIGHTNESS, raw)
        Settings.System.putInt(
            app.contentResolver,
            Settings.System.SCREEN_BRIGHTNESS_MODE,
            if (isAuto) Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC else Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
        )
    }

    /** The real client, with a Drive that has one file and a token that never asks Google. */
    private fun driveThatHolds(id: String, bytes: ByteArray): DriveClient {
        val md5 = MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }
        val answer = """{"id":"$id","name":"photo.jpg","mimeType":"image/jpeg","size":"${bytes.size}","md5Checksum":"$md5"}"""
        val fake = Interceptor { chain ->
            val isIt = chain.request().url.encodedPath == "/drive/v3/files/$id"
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(if (isIt) 200 else 404)
                .message("fake")
                .body((if (isIt) answer else "{}").toResponseBody("application/json".toMediaType()))
                .build()
        }
        val tokens = object : DriveTokenSource {
            override suspend fun tokenOrNull(account: String): String = "token"
            override suspend fun invalidate(token: String) = Unit
        }
        return DriveClient(app, graph.prefs, tokens, OkHttpClient.Builder().addInterceptor(fake).build(), {})
    }

    private class MemoryBox : SecretBox {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

        override fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            return cipher.iv + cipher.doFinal(plain)
        }

        override fun open(sealed: ByteArray): ByteArray? = runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed.copyOfRange(0, 12)))
            cipher.doFinal(sealed.copyOfRange(12, sealed.size))
        }.getOrNull()
    }

    private companion object {
        const val ME = "me@example.com"
    }
}
