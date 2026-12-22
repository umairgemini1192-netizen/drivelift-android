package com.drivelift.app.feature.jarvis.connections

import com.drivelift.app.feature.jarvis.harness.FakeJarvisClock
import com.drivelift.app.feature.jarvis.harness.FakeJarvisCloudAiService
import com.drivelift.app.feature.jarvis.harness.FakeJarvisDriveService
import com.drivelift.app.feature.jarvis.harness.FakeJarvisHomeService
import com.drivelift.app.feature.jarvis.harness.FakeJarvisSpeechService
import com.drivelift.app.feature.jarvis.harness.FakeJarvisWeatherService
import com.drivelift.app.feature.jarvis.harness.JarvisAiRequest
import com.drivelift.app.feature.jarvis.harness.JarvisDriveItem
import com.drivelift.app.feature.jarvis.harness.JarvisDriveQuota
import com.drivelift.app.feature.jarvis.harness.JarvisDriveService
import com.drivelift.app.feature.jarvis.harness.JarvisHomeDevice
import com.drivelift.app.feature.jarvis.harness.JarvisHomeDeviceKind
import com.drivelift.app.feature.jarvis.harness.JarvisSpeechResult
import com.drivelift.app.feature.jarvis.harness.JarvisSpeechService
import com.drivelift.app.feature.jarvis.harness.JarvisTtsRequest
import com.drivelift.app.feature.jarvis.harness.NetworkCallTripwireRule
import com.drivelift.app.feature.jarvis.records.ActionRecordState
import com.drivelift.app.feature.jarvis.records.ActionRecordStore
import com.drivelift.app.feature.savelink.SecretBox
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class JarvisConnectionsControllerTest {

    @get:Rule
    val temp = TemporaryFolder()

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    private lateinit var dir: File
    private lateinit var box: InMemoryAesGcmBox
    private lateinit var clock: FakeJarvisClock
    private lateinit var actionRecords: ActionRecordStore

    @Before
    fun setUp() {
        dir = temp.newFolder("jarvis")
        box = InMemoryAesGcmBox()
        clock = FakeJarvisClock()
        actionRecords = ActionRecordStore(dir = dir, box = box, clock = clock)
    }

    private fun newController(): JarvisConnectionsController =
        JarvisConnectionsController(
            store = JarvisConnectionsStore(dir = dir, box = box),
            actionRecords = actionRecords,
        )

    @Test
    fun allFeaturesAndPrivacyModeAreOffByDefault() {
        val controller = newController()
        val state = controller.state.value

        assertFalse(state.privacyMode)
        assertTrue(state.enabledFeatures.isEmpty())
        assertFalse(state.isAnyNetworkAllowed())
        for (feature in JarvisConnectionFeature.entries) {
            assertFalse(state.isFeatureSwitchOn(feature))
            assertFalse(controller.isNetworkAllowed(feature))
        }
    }

    @Test
    fun deniedWhenFeatureOffMakesZeroNetworkCalls() = runBlocking {
        val controller = newController()
        val fakeDrive = FakeJarvisDriveService(clock)
        val fakeSpeech = FakeJarvisSpeechService()
        val fakeAi = FakeJarvisCloudAiService()
        val fakeHome = FakeJarvisHomeService(
            listOf(JarvisHomeDevice("d1", "Lamp", "Room", JarvisHomeDeviceKind.LIGHT, false)),
        )
        val fakeWeather = FakeJarvisWeatherService(clock)
        val calendarCalls = AtomicInteger(0)
        val fakeCalendar = object : JarvisCalendarSyncService {
            override suspend fun syncEvents(): Result<Int> {
                calendarCalls.incrementAndGet()
                return Result.success(1)
            }
        }

        val drive = GuardedJarvisDriveService(fakeDrive, controller)
        val speech = GuardedJarvisSpeechService(fakeSpeech, controller)
        val ai = GuardedJarvisCloudAiService(fakeAi, controller)
        val home = GuardedJarvisHomeService(fakeHome, controller)
        val weather = GuardedJarvisWeatherService(fakeWeather, controller)
        val calendar = GuardedJarvisCalendarSyncService(fakeCalendar, controller)

        assertTrue(drive.uploadFile("a.txt", "text/plain", byteArrayOf(1)).exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(speech.transcribeOnce().exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(speech.speak(JarvisTtsRequest("hi")).exceptionOrNull() is JarvisNetworkBlockedException)
        assertFalse(ai.isAvailable())
        assertTrue(ai.complete(JarvisAiRequest("hello")).exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(home.listDevices().exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(weather.currentWeather().exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(calendar.syncEvents().exceptionOrNull() is JarvisNetworkBlockedException)

        assertTrue(fakeDrive.recordedUploads.isEmpty())
        assertTrue(fakeSpeech.recordedPrompts.isEmpty())
        assertTrue(fakeSpeech.spokenRequests.isEmpty())
        assertTrue(fakeAi.recordedRequests.isEmpty())
        assertTrue(fakeHome.recordedCommands.isEmpty())
        assertTrue(fakeWeather.recordedQueries.isEmpty())
        assertEquals(0, calendarCalls.get())
    }

    @Test
    fun privacyModeBlocksAllNetworkCallsIncludingSpeechAndAi() = runBlocking {
        val controller = newController()
        for (feature in JarvisConnectionFeature.entries) {
            controller.setFeatureEnabled(feature, true)
        }
        controller.setPrivacyMode(true)

        val fakeDrive = FakeJarvisDriveService(clock)
        val fakeSpeech = FakeJarvisSpeechService()
        val fakeAi = FakeJarvisCloudAiService()

        val drive = GuardedJarvisDriveService(fakeDrive, controller)
        val speech = GuardedJarvisSpeechService(fakeSpeech, controller)
        val ai = GuardedJarvisCloudAiService(fakeAi, controller)

        for (feature in JarvisConnectionFeature.entries) {
            assertTrue(controller.state.value.isFeatureSwitchOn(feature))
            assertFalse(controller.isNetworkAllowed(feature))
        }
        assertFalse(ai.isAvailable())
        assertTrue(ai.complete(JarvisAiRequest("hello")).exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(speech.transcribeOnce().exceptionOrNull() is JarvisNetworkBlockedException)
        assertTrue(drive.uploadFile("a.txt", "text/plain", byteArrayOf(1)).exceptionOrNull() is JarvisNetworkBlockedException)

        assertTrue(fakeAi.recordedRequests.isEmpty())
        assertTrue(fakeSpeech.recordedPrompts.isEmpty())
        assertTrue(fakeDrive.recordedUploads.isEmpty())
    }

    @Test
    fun switchingFeatureOffDuringFakeUploadAndSpeechCancelsAndLogsUncertain() = runBlocking {
        val controller = newController()
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)
        controller.setFeatureEnabled(JarvisConnectionFeature.NETWORK_SPEECH, true)

        val uploadStarted = CompletableDeferred<Unit>()
        val uploadHold = CompletableDeferred<JarvisDriveItem>()
        val speechStarted = CompletableDeferred<Unit>()
        val speechHold = CompletableDeferred<JarvisSpeechResult>()
        val stopSpeakingCalls = AtomicInteger(0)

        val uploadAttempts = AtomicInteger(0)
        val speechAttempts = AtomicInteger(0)

        val uploadJob = async(Dispatchers.Default) {
            controller.executeWithRetry(
                actionIdPrefix = "upload-1",
                actionTypeId = "jarvis.drive.upload",
                feature = JarvisConnectionFeature.DRIVE,
                summary = "Upload note.txt to Drive",
                maxAttempts = 3,
            ) {
                uploadAttempts.incrementAndGet()
                markDispatched()
                uploadStarted.complete(Unit)
                Result.success(uploadHold.await())
            }
        }

        val speechJob = async(Dispatchers.Default) {
            controller.executeWithRetry(
                actionIdPrefix = "speech-1",
                actionTypeId = "jarvis.speech.transcribe",
                feature = JarvisConnectionFeature.NETWORK_SPEECH,
                summary = "Transcribe speech over network",
                maxAttempts = 3,
                onCancel = { stopSpeakingCalls.incrementAndGet() },
            ) {
                speechAttempts.incrementAndGet()
                markDispatched()
                speechStarted.complete(Unit)
                Result.success(speechHold.await())
            }
        }

        uploadStarted.await()
        speechStarted.await()

        // Turning DRIVE off cancels upload immediately, leaves speech active.
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, false)
        val uploadResult = uploadJob.await()
        assertTrue(uploadResult.isFailure)
        assertTrue(uploadResult.exceptionOrNull() is JarvisNetworkCancelledException)
        assertEquals(1, uploadAttempts.get())
        assertEquals(1, controller.activeRequestCount(JarvisConnectionFeature.NETWORK_SPEECH))

        val uploadRecord = actionRecords.get("upload-1#attempt-1")
        assertNotNull(uploadRecord)
        assertEquals(ActionRecordState.FAILED, uploadRecord!!.state)
        assertEquals("stopped, may have been sent", uploadRecord.failureReason)

        // Turning NETWORK_SPEECH off cancels speech immediately and calls stopSpeaking.
        controller.setFeatureEnabled(JarvisConnectionFeature.NETWORK_SPEECH, false)
        val speechResult = speechJob.await()
        assertTrue(speechResult.isFailure)
        assertTrue(speechResult.exceptionOrNull() is JarvisNetworkCancelledException)
        assertEquals(1, speechAttempts.get())
        assertEquals(1, stopSpeakingCalls.get())

        val speechRecord = actionRecords.get("speech-1#attempt-1")
        assertNotNull(speechRecord)
        assertEquals(ActionRecordState.FAILED, speechRecord!!.state)
        assertEquals("stopped, may have been sent", speechRecord.failureReason)
    }

    @Test
    fun turningOnPrivacyModeDuringFakeUploadAndSpeechCancelsBothWithNoRetry() = runBlocking {
        val controller = newController()
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)
        controller.setFeatureEnabled(JarvisConnectionFeature.NETWORK_SPEECH, true)

        val uploadStarted = CompletableDeferred<Unit>()
        val uploadHold = CompletableDeferred<JarvisDriveItem>()
        val speechStarted = CompletableDeferred<Unit>()
        val speechHold = CompletableDeferred<JarvisSpeechResult>()
        val stopSpeakingCalls = AtomicInteger(0)

        val speechDelegate = object : JarvisSpeechService {
            override suspend fun transcribeOnce(prompt: String?): Result<JarvisSpeechResult> {
                speechStarted.complete(Unit)
                return Result.success(speechHold.await())
            }

            override suspend fun speak(request: JarvisTtsRequest): Result<Unit> = Result.success(Unit)

            override fun stopSpeaking() {
                stopSpeakingCalls.incrementAndGet()
            }
        }
        val guardedSpeech = GuardedJarvisSpeechService(speechDelegate, controller)

        val uploadAttempts = AtomicInteger(0)
        val uploadJob = async(Dispatchers.Default) {
            controller.executeWithRetry(
                actionIdPrefix = "privacy-upload",
                actionTypeId = "jarvis.drive.upload",
                feature = JarvisConnectionFeature.DRIVE,
                summary = "Upload photo.jpg to Drive",
                maxAttempts = 3,
            ) {
                uploadAttempts.incrementAndGet()
                markDispatched()
                uploadStarted.complete(Unit)
                Result.success(uploadHold.await())
            }
        }

        val speechJob = async(Dispatchers.Default) {
            guardedSpeech.transcribeOnce("Listening")
        }

        uploadStarted.await()
        speechStarted.await()

        controller.setPrivacyMode(true)

        val uploadResult = uploadJob.await()
        val speechResult = speechJob.await()

        assertTrue(uploadResult.exceptionOrNull() is JarvisNetworkCancelledException)
        assertTrue(speechResult.exceptionOrNull() is JarvisNetworkCancelledException)
        assertEquals(1, uploadAttempts.get())
        assertEquals(1, stopSpeakingCalls.get())
        assertEquals(0, controller.activeRequestCount())

        val records = actionRecords.list()
        assertEquals(2, records.size)
        assertTrue(records.all { it.state == ActionRecordState.FAILED })
        assertTrue(records.all { it.failureReason == "stopped, may have been sent" })
    }

    @Test
    fun offlineRecoverableErrorRetriesWhenAllowedAndStopsIfRevokedBetweenAttempts() = runBlocking {
        val controller = newController()
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)

        val attempts = AtomicInteger(0)
        val recovered = controller.executeWithRetry(
            actionIdPrefix = "retry-ok",
            actionTypeId = "jarvis.drive.upload",
            feature = JarvisConnectionFeature.DRIVE,
            summary = "Retry upload",
            maxAttempts = 3,
        ) { attempt ->
            attempts.incrementAndGet()
            markDispatched()
            if (attempt == 1) Result.failure(IOException("offline"))
            else Result.success("ok")
        }
        assertTrue(recovered.isSuccess)
        assertEquals("ok", recovered.getOrNull())
        assertEquals(2, attempts.get())

        val revokedAttempts = AtomicInteger(0)
        val stopped = controller.executeWithRetry(
            actionIdPrefix = "retry-revoked",
            actionTypeId = "jarvis.drive.upload",
            feature = JarvisConnectionFeature.DRIVE,
            summary = "Retry upload then revoke",
            maxAttempts = 3,
        ) {
            revokedAttempts.incrementAndGet()
            markDispatched()
            controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, false)
            Result.failure<String>(IOException("offline"))
        }
        assertTrue(stopped.isFailure)
        assertEquals(1, revokedAttempts.get())
    }

    @Test
    fun appRestartRestoresEncryptedSwitchesAndRejectsCorruptCiphertext() {
        val first = newController()
        first.setFeatureEnabled(JarvisConnectionFeature.CLOUD_AI, true)
        first.setFeatureEnabled(JarvisConnectionFeature.WEATHER, true)
        first.setPrivacyMode(true)

        val file = File(dir, "connections.enc")
        assertTrue(file.exists())
        val raw = file.readBytes().toString(Charsets.UTF_8)
        assertFalse(raw.contains("cloud_ai"))
        assertFalse(raw.contains("weather"))

        val restarted = newController()
        assertTrue(restarted.state.value.privacyMode)
        assertEquals(
            setOf(JarvisConnectionFeature.CLOUD_AI, JarvisConnectionFeature.WEATHER),
            restarted.state.value.enabledFeatures,
        )

        // Corrupt ciphertext must throw instead of silently resetting or overwriting.
        val corrupt = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        file.writeBytes(corrupt)
        var threw = false
        try {
            JarvisConnectionsStore(dir = dir, box = box).load()
        } catch (_: JarvisConnectionsStorageException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue(file.readBytes().contentEquals(corrupt))
    }

    @Test
    fun loadThrowsStorageExceptionWhenSecretBoxReturnsNullWithoutOverwritingFile() {
        val nullOpeningBox = object : SecretBox {
            override fun seal(plain: ByteArray): ByteArray = box.seal(plain)
            override fun open(sealed: ByteArray): ByteArray? = null
        }
        val store = JarvisConnectionsStore(dir = dir, box = nullOpeningBox)
        store.save(
            JarvisConnectionsState(
                privacyMode = true,
                enabledFeatures = setOf(JarvisConnectionFeature.CLOUD_AI),
            ),
        )
        val file = File(dir, "connections.enc")
        val originalBytes = file.readBytes()

        var threw = false
        try {
            store.load()
        } catch (_: JarvisConnectionsStorageException) {
            threw = true
        }
        assertTrue(threw)
        assertTrue(file.readBytes().contentEquals(originalBytes))
    }

    @Test
    fun privacyModeAppliesAndCancelsActiveRequestsEvenWhenStoreSaveFails() = runBlocking {
        var failSeal = false
        val flakyBox = object : SecretBox {
            override fun seal(plain: ByteArray): ByteArray {
                if (failSeal) error("Keystore unavailable")
                return box.seal(plain)
            }

            override fun open(sealed: ByteArray): ByteArray? = box.open(sealed)
        }
        val controller = JarvisConnectionsController(
            store = JarvisConnectionsStore(dir = dir, box = flakyBox),
            actionRecords = actionRecords,
        )
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)

        val started = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<JarvisDriveItem>()
        val cancelCallbacks = AtomicInteger(0)
        val job = async(Dispatchers.Default) {
            controller.execute(
                actionId = "privacy-fail-save",
                actionTypeId = "jarvis.drive.upload",
                feature = JarvisConnectionFeature.DRIVE,
                summary = "Upload during storage failure",
                onCancel = { cancelCallbacks.incrementAndGet() },
            ) {
                markDispatched()
                started.complete(Unit)
                Result.success(hold.await())
            }
        }
        started.await()

        failSeal = true
        controller.setPrivacyMode(true)

        assertTrue(controller.state.value.privacyMode)
        assertFalse(controller.isNetworkAllowed(JarvisConnectionFeature.DRIVE))
        assertNotNull(controller.storageError.value)

        val result = job.await()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is JarvisNetworkCancelledException)
        assertEquals(1, cancelCallbacks.get())
    }

    @Test
    fun disablingFeatureAppliesAndCancelsActiveRequestsEvenWhenStoreSaveFails() = runBlocking {
        var failSeal = false
        val flakyBox = object : SecretBox {
            override fun seal(plain: ByteArray): ByteArray {
                if (failSeal) error("Disk full")
                return box.seal(plain)
            }

            override fun open(sealed: ByteArray): ByteArray? = box.open(sealed)
        }
        val controller = JarvisConnectionsController(
            store = JarvisConnectionsStore(dir = dir, box = flakyBox),
            actionRecords = actionRecords,
        )
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)

        val started = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<JarvisDriveItem>()
        val cancelCallbacks = AtomicInteger(0)
        val job = async(Dispatchers.Default) {
            controller.execute(
                actionId = "disable-fail-save",
                actionTypeId = "jarvis.drive.upload",
                feature = JarvisConnectionFeature.DRIVE,
                summary = "Upload during disable storage failure",
                onCancel = { cancelCallbacks.incrementAndGet() },
            ) {
                markDispatched()
                started.complete(Unit)
                Result.success(hold.await())
            }
        }
        started.await()

        failSeal = true
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, false)

        assertFalse(controller.state.value.isFeatureSwitchOn(JarvisConnectionFeature.DRIVE))
        assertFalse(controller.isNetworkAllowed(JarvisConnectionFeature.DRIVE))
        assertNotNull(controller.storageError.value)

        val result = job.await()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is JarvisNetworkCancelledException)
        assertEquals(1, cancelCallbacks.get())
    }

    @Test
    fun enablingFeatureOrDisablingPrivacyModeFailsClosedWhenStoreSaveFails() {
        var failSeal = true
        val flakyBox = object : SecretBox {
            override fun seal(plain: ByteArray): ByteArray {
                if (failSeal) error("Disk full")
                return box.seal(plain)
            }

            override fun open(sealed: ByteArray): ByteArray? = box.open(sealed)
        }
        val controller = JarvisConnectionsController(
            store = JarvisConnectionsStore(dir = dir, box = flakyBox),
            actionRecords = actionRecords,
        )

        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)
        assertFalse(controller.isNetworkAllowed(JarvisConnectionFeature.DRIVE))
        assertNotNull(controller.storageError.value)

        failSeal = false
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)
        assertTrue(controller.isNetworkAllowed(JarvisConnectionFeature.DRIVE))
        assertNull(controller.storageError.value)

        controller.setPrivacyMode(true)
        assertTrue(controller.state.value.privacyMode)

        failSeal = true
        controller.setPrivacyMode(false)
        assertTrue(controller.state.value.privacyMode)
        assertFalse(controller.isNetworkAllowed(JarvisConnectionFeature.DRIVE))
        assertNotNull(controller.storageError.value)

        controller.clearStorageError()
        assertNull(controller.storageError.value)
    }

    @Test
    fun controllerLoadFailureFailsClosedWithoutOverwritingCiphertext() {
        val store = JarvisConnectionsStore(dir = dir, box = box)
        store.save(
            JarvisConnectionsState(
                privacyMode = false,
                enabledFeatures = setOf(JarvisConnectionFeature.DRIVE, JarvisConnectionFeature.CLOUD_AI),
            ),
        )
        val file = File(dir, "connections.enc")
        val corrupt = byteArrayOf(9, 8, 7, 6, 5, 4, 3, 2)
        file.writeBytes(corrupt)

        val controller = JarvisConnectionsController(
            store = store,
            actionRecords = actionRecords,
        )

        assertTrue(controller.state.value.privacyMode)
        assertTrue(controller.state.value.enabledFeatures.isEmpty())
        for (feature in JarvisConnectionFeature.entries) {
            assertFalse(controller.isNetworkAllowed(feature))
        }
        assertNotNull(controller.storageError.value)
        assertTrue(controller.storageError.value!!.isNotBlank())
        assertTrue(file.readBytes().contentEquals(corrupt))
    }

    @Test
    fun guardedServicesUseUniqueActionIdsAcrossRestartsAndLogUncertainFailures() = runBlocking {
        suspend fun runUncertainUpload(controller: JarvisConnectionsController) {
            controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)
            val started = CompletableDeferred<Unit>()
            val hold = CompletableDeferred<JarvisDriveItem>()
            val delegate = object : JarvisDriveService {
                override suspend fun listFiles(folderId: String?): Result<List<JarvisDriveItem>> =
                    Result.failure(UnsupportedOperationException())

                override suspend fun uploadFile(
                    name: String,
                    mimeType: String,
                    bytes: ByteArray,
                    parentId: String?,
                ): Result<JarvisDriveItem> {
                    started.complete(Unit)
                    return Result.success(hold.await())
                }

                override suspend fun getQuota(): Result<JarvisDriveQuota> =
                    Result.failure(UnsupportedOperationException())
            }
            val guarded = GuardedJarvisDriveService(delegate, controller)
            val job = async(Dispatchers.Default) {
                guarded.uploadFile("doc.txt", "text/plain", byteArrayOf(1), null)
            }
            started.await()
            controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, false)
            val result = job.await()
            assertTrue(result.isFailure)
            assertTrue(result.exceptionOrNull() is JarvisNetworkCancelledException)
        }

        // First session
        runUncertainUpload(newController())
        // Simulated restart with a fresh controller and guarded service sharing the persistent ActionRecordStore
        runUncertainUpload(newController())

        val records = actionRecords.list()
        assertEquals(2, records.size)
        assertTrue(records.all { it.state == ActionRecordState.FAILED })
        assertTrue(records.all { it.failureReason == JarvisNetworkCancelledException.STOPPED_MAY_HAVE_BEEN_SENT })
    }

    @Test
    fun logFailureNeverReusesOrMutatesExistingActionRecord() = runBlocking {
        val existingId = "existing-action-1"
        actionRecords.propose(
            actionId = existingId,
            actionTypeId = "jarvis.drive.upload",
            summary = "Existing completed action",
            undoable = false,
        )
        actionRecords.transition(actionId = existingId, toState = ActionRecordState.DONE)

        val controller = newController()
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, true)

        val started = CompletableDeferred<Unit>()
        val hold = CompletableDeferred<JarvisDriveItem>()
        val job = async(Dispatchers.Default) {
            controller.execute(
                actionId = existingId,
                actionTypeId = "jarvis.drive.upload",
                feature = JarvisConnectionFeature.DRIVE,
                summary = "New upload with colliding id",
            ) {
                markDispatched()
                started.complete(Unit)
                Result.success(hold.await())
            }
        }
        started.await()
        controller.setFeatureEnabled(JarvisConnectionFeature.DRIVE, false)
        val result = job.await()
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is JarvisNetworkCancelledException)

        val original = actionRecords.get(existingId)
        assertNotNull(original)
        assertEquals(ActionRecordState.DONE, original!!.state)
        assertNull(original.failureReason)
        assertEquals("Existing completed action", original.summary)

        val records = actionRecords.list()
        assertEquals(2, records.size)
        val failureRecord = records.first { it.actionId != existingId }
        assertEquals(ActionRecordState.FAILED, failureRecord.state)
        assertEquals(
            JarvisNetworkCancelledException.STOPPED_MAY_HAVE_BEEN_SENT,
            failureRecord.failureReason,
        )
    }

    private class InMemoryAesGcmBox : SecretBox {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply {
            init(256)
        }.generateKey()

        override fun seal(plain: ByteArray): ByteArray {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val iv = cipher.iv
            val sealed = cipher.doFinal(plain)
            return byteArrayOf(iv.size.toByte()) + iv + sealed
        }

        override fun open(sealed: ByteArray): ByteArray {
            require(sealed.size > 1) { "Empty ciphertext" }
            val ivLen = sealed[0].toInt() and 0xFF
            require(sealed.size > 1 + ivLen) { "Malformed ciphertext" }
            val iv = sealed.copyOfRange(1, 1 + ivLen)
            val body = sealed.copyOfRange(1 + ivLen, sealed.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            return cipher.doFinal(body)
        }
    }
}
