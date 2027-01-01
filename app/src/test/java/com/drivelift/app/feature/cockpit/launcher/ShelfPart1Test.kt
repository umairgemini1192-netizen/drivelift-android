package com.drivelift.app.feature.cockpit.launcher

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import org.robolectric.Shadows.shadowOf
import com.drivelift.app.Graph
import com.drivelift.app.data.AppDatabase
import com.drivelift.app.data.MediaRepository
import com.drivelift.app.data.Prefs
import com.drivelift.app.data.TransferEntity
import com.drivelift.app.data.TransferStatus
import com.drivelift.app.transfer.DriveSaveToPhone
import com.drivelift.app.feature.cockpit.hardware.AppForegroundSpan
import com.drivelift.app.feature.cockpit.hardware.BatteryHistoryState
import com.drivelift.app.feature.cockpit.hardware.ChargeSession
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.hardware.HeatRiseLogState
import com.drivelift.app.feature.cockpit.hardware.HeatRiseEpisode
import com.drivelift.app.feature.cockpit.launcher.LauncherPanels.Companion.putDay
import com.drivelift.app.feature.cockpit.notifications.LauncherTransferBroadcaster
import com.drivelift.app.feature.cockpit.notifications.TransferSignal
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract
import com.drivelift.app.feature.volumebubble.BrightnessCurve
import com.drivelift.app.transfer.DriveCopyFence
import com.drivelift.app.transfer.TransferRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ShelfPart1Test {
    private lateinit var context: Context
    private lateinit var prefs: Prefs
    private lateinit var db: AppDatabase
    private lateinit var workManager: WorkManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("drivelift", Context.MODE_PRIVATE).edit().clear().commit()
        prefs = Prefs(context)
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setMinimumLoggingLevel(android.util.Log.DEBUG)
            .build()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        workManager = WorkManager.getInstance(context)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private class FakeBrightness(
        var allowed: Boolean = true,
        var auto: Boolean = false,
        var raw: Int = BrightnessCurve.settingFor(80),
    ) : CoolingBrightnessPort {
        var writes = 0
        override fun canWrite() = allowed
        override fun isAuto() = auto
        override fun rawSetting(): Int = raw
        override fun writeSetting(setting: Int, auto: Boolean): Boolean {
            if (!allowed) return false
            this.raw = setting
            this.auto = auto
            writes++
            return true
        }
    }

    private class FakeScheduler : CoolingScheduler {
        var scheduled = 0
        var cancelled = 0
        override fun scheduleCheck() { scheduled++ }
        override fun cancelCheck() { cancelled++ }
    }

    private fun sampleRow(name: String = "photo.jpg") = TransferEntity(
        mediaUri = "content://media/external/images/media/${name.hashCode()}",
        name = name,
        mime = "image/jpeg",
        size = 1024L,
        dateModifiedMs = 1_000L,
        dateTakenMs = 1_000L,
        bucketName = "Camera",
        destFolderId = null,
        destLabel = "DriveLift Backup",
        status = TransferStatus.QUEUED.name,
    )

    @Test
    fun coolDownDimsOnlyAboveFiftyAndRestoresBelow38() {
        val brightness = FakeBrightness(allowed = true, auto = true, raw = BrightnessCurve.settingFor(85))
        val originalRaw = brightness.raw
        val scheduler = FakeScheduler()
        var hold = false
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { hold = it; prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { true },
        )

        assertTrue(controller.pressCoolDown())
        assertTrue(hold)
        assertTrue(prefs.coolingDimmed.value)
        assertEquals(BrightnessCurve.settingFor(50), brightness.raw)
        assertFalse(brightness.auto)
        assertEquals(1, scheduler.scheduled)

        // Pressing twice changes nothing more.
        assertFalse(controller.pressCoolDown())
        assertEquals(1, brightness.writes)
        assertEquals(1, scheduler.scheduled)

        // 38.0 C stays held.
        controller.onTemperature(380)
        assertTrue(controller.isCooling())
        assertTrue(hold)

        // 37.9 C releases both hold and brightness (including auto mode).
        controller.onTemperature(379)
        assertFalse(controller.isCooling())
        assertFalse(hold)
        assertEquals(originalRaw, brightness.raw)
        assertTrue(brightness.auto)
        assertEquals(1, scheduler.cancelled)
    }

    @Test
    fun coolDownWhileOnlyDimmedSetsHoldWhenUploadStartsLater() {
        val brightness = FakeBrightness(allowed = true, auto = false, raw = BrightnessCurve.settingFor(90))
        val scheduler = FakeScheduler()
        var uploadRunning = false
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { uploadRunning },
        )

        // First press dims only (no upload yet).
        assertTrue(controller.pressCoolDown())
        assertFalse(prefs.heatHold.value)
        assertTrue(prefs.coolingDimmed.value)
        assertEquals(1, brightness.writes)

        // Upload starts later -> second press adds hold WITHOUT touching brightness again.
        uploadRunning = true
        assertTrue(controller.pressCoolDown())
        assertTrue(prefs.heatHold.value)
        assertTrue(prefs.coolingDimmed.value)
        assertEquals(1, brightness.writes)
    }

    @Test
    fun userSwitchedAutoBrightnessOnIsNotOverwrittenOnRelease() {
        val brightness = FakeBrightness(allowed = true, auto = false, raw = BrightnessCurve.settingFor(90))
        val scheduler = FakeScheduler()
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { false },
        )

        assertTrue(controller.pressCoolDown())
        val expectedRaw = brightness.raw
        // User leaves the numeric value identical but flips mode back to Auto.
        brightness.auto = true
        controller.onTemperature(370)

        assertEquals(expectedRaw, brightness.raw)
        assertTrue(brightness.auto)
        assertEquals(1, brightness.writes)
        assertFalse(controller.isCooling())
    }

    @Test
    fun userMovedBrightnessIsNotOverwrittenOnRelease() {
        val brightness = FakeBrightness(allowed = true, auto = false, raw = BrightnessCurve.settingFor(90))
        val scheduler = FakeScheduler()
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { false },
        )

        assertTrue(controller.pressCoolDown())
        val userRaw = BrightnessCurve.settingFor(70)
        brightness.raw = userRaw
        controller.onTemperature(370)

        assertEquals(userRaw, brightness.raw)
        assertFalse(controller.isCooling())
        assertFalse(prefs.coolingDimmed.value)
    }

    @Test
    fun noWriteSettingsPermissionStillSetsHeatHoldWithoutDimming() {
        val brightness = FakeBrightness(allowed = false, auto = false, raw = BrightnessCurve.settingFor(90))
        val originalRaw = brightness.raw
        val scheduler = FakeScheduler()
        val controller = CoolingHoldController(
            prefs = prefs,
            brightness = brightness,
            scheduler = scheduler,
            setHeatHold = { prefs.setHeatHold(it) },
            hasUploadRunningOrWaiting = { true },
        )

        assertTrue(controller.pressCoolDown())
        assertTrue(prefs.heatHold.value)
        assertFalse(prefs.coolingDimmed.value)
        assertEquals(originalRaw, brightness.raw)
        assertEquals(0, brightness.writes)
    }

    @Test
    fun transferRepositoryEnforcesAllThreeReasonsAndClearsMobileOnceWithoutAdapter() = runBlocking {
        val repo = TransferRepository(context, db, prefs, MediaRepository(context), DriveCopyFence())
        val row = sampleRow("a.jpg")
        db.transfers().insertAll(listOf(row))
        prefs.setWifiOnly(true)

        // All three reasons: user pause + heat hold + Wi-Fi rule.
        prefs.setPaused(true)
        prefs.setHeatHold(true)
        repo.kickUpload()
        val activeAfterTriple = workManager.getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
        assertTrue(activeAfterTriple.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        // Release heat hold only -> user pause still wins.
        repo.setHeatHold(false)
        assertTrue(repo.isHeld())
        repo.kickUpload()
        val afterHeatRelease = workManager.getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
        assertTrue(afterHeatRelease.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        // Allow mobile_once while user pause cleared -> network constraint becomes CONNECTED.
        prefs.setPaused(false)
        repo.allowMobileOnce()
        Thread.sleep(150)
        val afterMobile = workManager.getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
        val enqueued = afterMobile.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
        assertTrue(enqueued != null)
        assertEquals(NetworkType.CONNECTED, enqueued!!.constraints.requiredNetworkType)

        // cancelAllPending clears mobileOnce without any telemetry adapter.
        repo.cancelAllPending()
        assertFalse(prefs.mobileOnce.value)
        assertTrue(prefs.wifiOnly.value)
    }

    @Test
    fun queryDayBytesUsesTimeRangesAndDetectsOneAndTwoHourBlocks() {
        val start = 1_700_000_000_000L
        val now = start + 24L * 3_600_000L + 1_800_000L
        val hours = LongArray(25) { i -> start + i * 3_600_000L }

        // Distinct per-hour values -> block hours = 1; failed hour -> -1.
        val (oneBytes, oneBlock) = LauncherPanels.queryDayBytes(hours, now) { s, e ->
            val idx = ((s - start) / 3_600_000L).toInt()
            if (idx == 3) null else (idx + 1) * 1_000L
        }
        assertEquals(1, oneBlock)
        assertEquals(1_000L, oneBytes[0])
        assertEquals(-1L, oneBytes[3])

        // Equal halves in every pair with traffic -> block hours = 2.
        val (twoBytes, twoBlock) = LauncherPanels.queryDayBytes(hours, now) { s, _ ->
            val idx = ((s - start) / 3_600_000L).toInt()
            if (idx == 4 || idx == 5) 5_000L else 0L
        }
        assertEquals(2, twoBlock)
        assertEquals(5_000L, twoBytes[4])
        assertEquals(5_000L, twoBytes[5])
    }

    @Test
    fun hasPendingOrUploadedExcludesDriveSaveDownloadsAndMobileOnceGuardsEmptyQueue() = runBlocking {
        val repo = TransferRepository(context, db, prefs, MediaRepository(context), DriveCopyFence())
        val downloadRow = sampleRow("download.mp4").copy(mediaUri = "${DriveSaveToPhone.PREFIX}123")
        db.transfers().insertAll(listOf(downloadRow))
        assertFalse("downloads must not count as uploads", repo.hasPendingOrUploaded())

        // allowMobileOnce with no upload waiting must do nothing.
        prefs.setWifiOnly(true)
        repo.allowMobileOnce()
        Thread.sleep(150)
        assertFalse(prefs.mobileOnce.value)

        // retryFailed on empty upload queue clears mobile_once first.
        prefs.setMobileOnce(true)
        val failedRow = sampleRow("failed.jpg").copy(status = TransferStatus.FAILED.name)
        db.transfers().insertAll(listOf(failedRow))
        repo.retryFailed()
        assertFalse("retryFailed on empty upload queue must clear mobile_once", prefs.mobileOnce.value)

        // Normal photo row counts as upload waiting.
        assertTrue(repo.hasPendingOrUploaded())
    }

    @Test
    fun mobileOnceEndsOnCancelLastRecoverEmptyAndSecondQueue() = runBlocking {
        val repo = TransferRepository(context, db, prefs, MediaRepository(context), DriveCopyFence())
        val row = sampleRow("only.jpg")
        val ids = db.transfers().insertAll(listOf(row))
        prefs.setWifiOnly(true)
        prefs.setMobileOnce(true)

        // Cancel the last remaining upload -> mobile_once clears.
        repo.cancel(ids[0])
        assertFalse(prefs.mobileOnce.value)

        // recover() with nothing waiting -> mobile_once clears.
        prefs.setMobileOnce(true)
        repo.recover()
        Thread.sleep(150)
        assertFalse(prefs.mobileOnce.value)

        // enqueueRows starting a fresh queue on an empty queue -> mobile_once clears.
        prefs.setMobileOnce(true)
        repo.enqueueRows(listOf(sampleRow("fresh.jpg")))
        assertFalse(prefs.mobileOnce.value)
    }

    @Test
    fun inferBlockHoursChecksBothAlignmentsSkipsUnknownAndLastHourAndAllowsRounding() {
        // Offset 0 alignment with small rounding difference (<= 16 bytes) -> 2-hour block.
        val evenAligned = LongArray(25) { 0L }.apply {
            this[0] = 5_000L; this[1] = 5_008L
            this[2] = -1L; this[3] = 9_999L // pair with -1 ignored
            this[24] = 12_345L // last incomplete hour ignored
        }
        assertEquals(2, LauncherPanels.inferBlockHours(evenAligned))

        // Offset 1 alignment (first hour is the second half of a 2-hour block) -> 2-hour block.
        val oddAligned = LongArray(25) { 0L }.apply {
            this[0] = 1_000L
            this[1] = 4_000L; this[2] = 4_000L
            this[3] = 6_000L; this[4] = 6_004L
        }
        assertEquals(2, LauncherPanels.inferBlockHours(oddAligned))

        // Clear hourly variation -> 1-hour block.
        val hourly = LongArray(25) { 0L }.apply {
            this[0] = 1_000L; this[1] = 9_000L
        }
        assertEquals(1, LauncherPanels.inferBlockHours(hourly))
    }

    @Test
    fun transferRepositoryAllSinglesPairsAndSixTripleReleaseOrders() = runBlocking {
        // Test every single reason (3), every pair (3), and all 6 release orders of the triple.
        val repo = TransferRepository(context, db, prefs, MediaRepository(context), DriveCopyFence())
        db.transfers().insertAll(listOf(sampleRow("table.jpg")))

        val reasons = listOf("user", "heat", "wifi")
        val perms = listOf(
            listOf("user", "heat", "wifi"),
            listOf("user", "wifi", "heat"),
            listOf("heat", "user", "wifi"),
            listOf("heat", "wifi", "user"),
            listOf("wifi", "user", "heat"),
            listOf("wifi", "heat", "user"),
        )

        fun setState(u: Boolean, h: Boolean, w: Boolean) {
            prefs.setPaused(u)
            prefs.setHeatHold(h)
            prefs.setWifiOnly(w)
            prefs.setMobileOnce(false)
            workManager.cancelUniqueWork(TransferRepository.WORK_UPLOAD)
        }

        fun assertWorkMatches(u: Boolean, h: Boolean, w: Boolean, label: String) {
            repo.kickUpload(androidx.work.ExistingWorkPolicy.REPLACE)
            val infos = workManager.getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
            val enqueued = infos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
            if (u || h) {
                assertNull("$label: expected no enqueued work when held", enqueued)
            } else {
                assertTrue("$label: expected enqueued work when unheld", enqueued != null)
                val expectedNet = if (w) NetworkType.UNMETERED else NetworkType.CONNECTED
                assertEquals("$label: wrong network constraint", expectedNet, enqueued!!.constraints.requiredNetworkType)
            }
        }

        // Singles
        for ((u, h, w) in listOf(Triple(true, false, false), Triple(false, true, false), Triple(false, false, true))) {
            setState(u, h, w)
            assertWorkMatches(u, h, w, "single($u,$h,$w)")
        }
        // Pairs
        for ((u, h, w) in listOf(Triple(true, true, false), Triple(true, false, true), Triple(false, true, true))) {
            setState(u, h, w)
            assertWorkMatches(u, h, w, "pair($u,$h,$w)")
        }
        // All 6 release permutations of triple
        for (order in perms) {
            var u = true; var h = true; var w = true
            setState(u, h, w)
            assertWorkMatches(u, h, w, "triple-start-$order")
            for (step in order) {
                when (step) {
                    "user" -> { u = false; prefs.setPaused(false) }
                    "heat" -> { h = false; repo.setHeatHold(false) }
                    "wifi" -> { w = false; prefs.setWifiOnly(false) }
                }
                assertWorkMatches(u, h, w, "after-release-$step-in-$order")
            }
        }
        assertEquals(3, reasons.size)
    }

    /** Each check plans the next one from inside itself, so the real worker runs here, one after the other. */
    @Test
    fun coolingCheckWorkerChainsThreeTimesWhenWarmAndStopsWhenCool() {
        val graph = Graph.get(context)
        graph.prefs.setHeatHold(true)
        WorkManagerCoolingScheduler(context).scheduleCheck()
        fun checks() = workManager.getWorkInfosForUniqueWork(CoolingHoldController.WORK_NAME).get()

        fun stateOf(id: java.util.UUID) = checks().first { it.id == id }.state

        /** Sets the temperature, lets the 15 minutes of the waiting check pass, and comes back when it has run. */
        fun checkAt(tenths: Int): WorkInfo.State {
            val waiting = checks().single { it.state == WorkInfo.State.ENQUEUED }.id
            sayTemperature(tenths)
            if (!stateOf(waiting).isFinished) {
                androidx.work.testing.WorkManagerTestInitHelper.getTestDriver(context)!!.setInitialDelayMet(waiting)
            }
            waitFor("check $waiting to end") { stateOf(waiting).isFinished }
            return stateOf(waiting)
        }

        repeat(3) { round ->
            assertEquals("check ${round + 1}", WorkInfo.State.SUCCEEDED, checkAt(390))
            waitFor("the check after ${round + 1}") { checks().count { it.state == WorkInfo.State.ENQUEUED } == 1 }
            assertTrue(checks().none { it.state == WorkInfo.State.CANCELLED })
            assertTrue(graph.prefs.heatHold.value)
        }

        checkAt(379)
        assertFalse(graph.prefs.heatHold.value)
        assertTrue("no check is left", checks().all { it.state.isFinished })
    }

    private fun sayTemperature(tenths: Int) {
        @Suppress("DEPRECATION")
        context.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, tenths))
        shadowOf(android.os.Looper.getMainLooper()).idle()
    }

    private fun waitFor(what: String, isTrue: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000L
        while (!isTrue()) {
            assertTrue("waited in vain for $what", System.currentTimeMillis() < end)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(50)
        }
        // WorkManager tells its scheduler a moment after it has written the state.
        Thread.sleep(200)
    }

    @Test
    fun wrongSignedPackageRefusedAndRightSignedAcceptedForCoolDownAndMobileOnce() = runBlocking {
        val graph = Graph.get(context)
        val graphPrefs = graph.prefs
        graphPrefs.setMobileOnce(false)
        graphPrefs.setHeatHold(false)
        graphPrefs.setWifiOnly(true)
        graph.db.transfers().insertAll(listOf(sampleRow("auth.jpg")))

        // Register com.drivelift.launcher with a WRONG signing certificate.
        val pm = shadowOf(context.packageManager)
        val sigA = android.content.pm.Signature("01020304")
        val sigB = android.content.pm.Signature("aabbccdd")
        val selfInfo = context.packageManager.getPackageInfo(context.packageName, 0).apply {
            @Suppress("DEPRECATION")
            signatures = arrayOf(sigA)
        }
        pm.installPackage(selfInfo)
        pm.setPackagesForUid(4243, LauncherBridgeContract.LAUNCHER_PACKAGE)
        val wrongSigPkg = android.content.pm.PackageInfo().apply {
            packageName = LauncherBridgeContract.LAUNCHER_PACKAGE
            @Suppress("DEPRECATION")
            signatures = arrayOf(sigB)
        }
        pm.installPackage(wrongSigPkg)

        assertFalse("wrong signature must be rejected by real verifier", LauncherCallerVerifier.isTrustedLauncher(context, 4243))

        val service = org.robolectric.Robolectric.buildService(LauncherBridgeService::class.java).create().get()
        val handler = LauncherBridgeService.IncomingHandler(context = service)
        handler.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
            sendingUid = 4243
            data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_COOL_DOWN) }
        })
        handler.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
            sendingUid = 4243
            data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_MOBILE_ONCE) }
        })
        Thread.sleep(200)
        assertFalse("wrong cert must not set heatHold", graphPrefs.heatHold.value)
        assertFalse("wrong cert must not set mobileOnce", graphPrefs.mobileOnce.value)

        // Now register MATCHING signature -> both presses take effect.
        val matchingSigPkg = android.content.pm.PackageInfo().apply {
            packageName = LauncherBridgeContract.LAUNCHER_PACKAGE
            @Suppress("DEPRECATION")
            signatures = arrayOf(sigA)
        }
        pm.installPackage(matchingSigPkg)
        assertTrue("matching signature must pass real verifier", LauncherCallerVerifier.isTrustedLauncher(context, 4243))
        handler.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
            sendingUid = 4243
            data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_MOBILE_ONCE) }
        })
        Thread.sleep(200)
        assertTrue("trusted cert must allow mobileOnce with upload waiting", graphPrefs.mobileOnce.value)
        handler.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
            sendingUid = 4243
            data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_COOL_DOWN) }
        })
        waitFor("the heat hold of the right launcher") { graphPrefs.heatHold.value }
    }

    @Test
    fun transferRepositoryHandlesAllPausePairsAndRestart() = runBlocking {
        val repo = TransferRepository(context, db, prefs, MediaRepository(context), DriveCopyFence())
        db.transfers().insertAll(listOf(sampleRow("r.jpg")))
        prefs.setWifiOnly(true)

        // All 3 reasons set -> persist across restart with fresh Prefs & TransferRepository.
        prefs.setPaused(true)
        prefs.setHeatHold(true)
        val restartedPrefs = Prefs(context)
        val restartedRepo = TransferRepository(context, db, restartedPrefs, MediaRepository(context), DriveCopyFence())
        assertTrue(restartedPrefs.paused.value)
        assertTrue(restartedPrefs.heatHold.value)
        assertTrue(restartedPrefs.wifiOnly.value)
        assertTrue(restartedRepo.isHeld())

        // Release heat hold only -> user pause still wins.
        restartedRepo.setHeatHold(false)
        assertTrue(restartedRepo.isHeld())
        restartedRepo.kickUpload()
        val heldWork = workManager.getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
        assertTrue(heldWork.none { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING })

        // Release user pause with Wi-Fi still required -> constraint is UNMETERED.
        restartedPrefs.setPaused(false)
        restartedRepo.kickUpload()
        val wifiWork = workManager.getWorkInfosForUniqueWork(TransferRepository.WORK_UPLOAD).get()
        val enqueued = wifiWork.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
        assertTrue(enqueued != null)
        assertEquals(NetworkType.UNMETERED, enqueued!!.constraints.requiredNetworkType)
    }

    @Test
    fun wrongCertificateGetsNothingAndMsgWatchResendsPausedUpload() {
        val service = org.robolectric.Robolectric.buildService(LauncherBridgeService::class.java).create().get()
        val graphPrefs = Graph.get(context).prefs
        graphPrefs.setMobileOnce(false)
        graphPrefs.setHeatHold(false)

        // Real LauncherCallerVerifier rejects an unknown UID/package.
        assertFalse(LauncherCallerVerifier.isTrustedLauncher(context, callingUid = 99999))

        var watchCalled = 0
        val received = mutableListOf<android.os.Message>()
        val reply = android.os.Messenger(object : android.os.Handler(android.os.Looper.getMainLooper()) {
            override fun handleMessage(msg: android.os.Message) {
                received += android.os.Message.obtain(msg)
            }
        })

        val untrusted = LauncherBridgeService.IncomingHandler(
            context = service,
            callerVerifier = { ctx, uid -> LauncherCallerVerifier.isTrustedLauncher(ctx, uid) },
            onWatch = { watchCalled++ },
        )
        untrusted.handleMessage(android.os.Message.obtain(null, LauncherPanelContract.MSG_ASK).apply {
            sendingUid = 99999
            replyTo = reply
            data = Bundle().apply { putString(LauncherPanelContract.KEY_PANEL, LauncherPanelContract.PANEL_DAY) }
        })
        untrusted.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
            sendingUid = 99999
            data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_COOL_DOWN) }
        })
        untrusted.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
            sendingUid = 99999
            data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_MOBILE_ONCE) }
        })
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(received.isEmpty())
        assertFalse(graphPrefs.mobileOnce.value)
        assertFalse(graphPrefs.heatHold.value)

        // Trusted MSG_WATCH calls onWatch so paused upload is re-broadcast.
        val trusted = LauncherBridgeService.IncomingHandler(
            context = service,
            callerVerifier = { _, _ -> true },
            onWatch = { watchCalled++ },
        )
        trusted.handleMessage(android.os.Message.obtain(null, LauncherBallContract.MSG_WATCH).apply {
            sendingUid = 1234
            replyTo = reply
        })
        assertEquals(1, watchCalled)
    }

    @Test
    fun broadcasterEmitsPhaseHoldAndResendsLastOnWatch() {
        val sent = ArrayList<Intent>()
        val broadcaster = LauncherTransferBroadcaster(
            context = context,
            sdkInt = 34,
            clock = { 10_000L },
            isScreenOn = { true },
            sender = { intent, _ -> sent.add(intent) },
        )

        broadcaster.publish(
            TransferSignal(
                state = CockpitLauncherContract.STATE_ACTIVE,
                percent = 50,
                isUpload = true,
                phase = CockpitLauncherContract.PHASE_CHECKING,
            ),
        )
        assertEquals(1, sent.size)
        assertEquals(
            CockpitLauncherContract.PHASE_CHECKING,
            sent.last().getStringExtra(CockpitLauncherContract.EXTRA_PHASE),
        )

        broadcaster.publish(
            TransferSignal(
                state = CockpitLauncherContract.STATE_ACTIVE,
                percent = 50,
                isUpload = true,
                stop = CockpitLauncherContract.STOP_PAUSED,
                hold = CockpitLauncherContract.HOLD_HEAT,
            ),
        )
        assertEquals(2, sent.size)
        assertEquals(
            CockpitLauncherContract.HOLD_HEAT,
            sent.last().getStringExtra(CockpitLauncherContract.EXTRA_HOLD),
        )

        // Duplicate dropped by normal publish, re-sent by resendLast().
        broadcaster.publish(
            TransferSignal(
                state = CockpitLauncherContract.STATE_ACTIVE,
                percent = 50,
                isUpload = true,
                stop = CockpitLauncherContract.STOP_PAUSED,
                hold = CockpitLauncherContract.HOLD_HEAT,
            ),
        )
        assertEquals(2, sent.size)
        broadcaster.resendLast()
        assertEquals(3, sent.size)
    }

    @Test
    fun dayPanelOmitsUsageFieldsWithoutAccessAndHandlesDstAndMidnight() {
        val zone = ZoneId.of("America/New_York")
        val now = ZonedDateTime.of(2026, 3, 8, 12, 30, 0, 0, zone).toInstant().toEpochMilli()
        val history = BatteryHistoryState(
            sessions = listOf(ChargeSession(now - 3_600_000L, now - 1_800_000L, 40, 80, 18.0)),
            levels = listOf(
                LevelSample(now - 5_000_000L, 45, false, true, temperatureTenthsC = 360),
                LevelSample(now - 2_000_000L, 70, true, true, temperatureTenthsC = 412),
                LevelSample(now - 60_000L, 80, false, false, temperatureTenthsC = 350),
            ),
        )

        val withoutAccess = Bundle().apply {
            putDay(
                history = history,
                nowMs = now,
                zone = zone,
                hasUsageAccess = false,
                canDim = false,
                brightnessPercent = 72,
                appSpans = listOf(AppForegroundSpan("com.secret", now - 120_000L, now - 10_000L)),
                hourBytesProvider = { _, _ -> 1234L },
            )
        }
        assertEquals(now, withoutAccess.getLong(LauncherPanelContract.KEY_NOW_MS))
        assertEquals(25, withoutAccess.getLongArray(LauncherPanelContract.KEY_HOUR_START_MS)!!.size)
        assertEquals(49, withoutAccess.getIntArray(LauncherPanelContract.KEY_DAY_LEVELS)!!.size)
        assertEquals(412, withoutAccess.getInt(LauncherPanelContract.KEY_PEAK_TENTHS))
        assertEquals(now - 2_000_000L, withoutAccess.getLong(LauncherPanelContract.KEY_PEAK_AT_MS))

        // A short rise that the levels have missed, and a hotter one that is older than the day.
        fun rise(atMs: Long, peak: Int) = HeatRiseEpisode(atMs, atMs + 60_000L, peak, null, null, false, false, false, emptyList(), emptyList())
        val logged = Bundle().apply {
            putDay(
                history = history,
                nowMs = now,
                zone = zone,
                hasUsageAccess = false,
                canDim = false,
                brightnessPercent = null,
                appSpans = emptyList(),
                heatLog = HeatRiseLogState(episodes = listOf(rise(now - 90_000_000L, 460), rise(now - 3_000_000L, 431))),
            )
        }
        assertEquals(431, logged.getInt(LauncherPanelContract.KEY_PEAK_TENTHS))
        assertEquals(now - 3_000_000L, logged.getLong(LauncherPanelContract.KEY_PEAK_AT_MS))
        assertFalse(withoutAccess.containsKey(LauncherPanelContract.KEY_DAY_BYTES))
        assertFalse(withoutAccess.containsKey(LauncherPanelContract.KEY_DAY_BLOCK_HOURS))
        assertFalse(withoutAccess.containsKey(LauncherPanelContract.KEY_DAY_APPS))

        val withAccess = Bundle().apply {
            putDay(
                history = history,
                nowMs = now,
                zone = zone,
                hasUsageAccess = true,
                canDim = true,
                brightnessPercent = 72,
                appSpans = listOf(AppForegroundSpan("com.example.a", now - 120_000L, now - 10_000L)),
                hourBytesProvider = { _, _ -> 4096L },
            )
        }
        assertTrue(withAccess.containsKey(LauncherPanelContract.KEY_DAY_BYTES))
        assertEquals(2, withAccess.getInt(LauncherPanelContract.KEY_DAY_BLOCK_HOURS))
        assertEquals("com.example.a", withAccess.getStringArray(LauncherPanelContract.KEY_DAY_APPS)!![0])
        assertEquals(Instant.ofEpochMilli(now).toEpochMilli(), withAccess.getLong(LauncherPanelContract.KEY_NOW_MS))
    }

    @Test
    fun mergeAppSpansJoinsShortGapsDropsTinyAndCapsAt200() {
        val raw = mutableListOf(
            AppForegroundSpan("com.a", 0L, 40_000L),
            AppForegroundSpan("com.a", 90_000L, 120_000L),
            AppForegroundSpan("com.b", 130_000L, 150_000L),
        )
        repeat(210) { i ->
            val start = 200_000L + i * 100_000L
            raw.add(AppForegroundSpan("com.app$i", start, start + 40_000L))
        }
        val merged = LauncherPanels.mergeAppSpans(raw)
        assertEquals(200, merged.size)
        assertEquals("the newest stay", "com.app209", merged.last().packageName)

        val few = LauncherPanels.mergeAppSpans(raw.take(3))
        assertEquals("com.a", few.single().packageName)
        assertEquals(0L, few.single().startMs)
        assertEquals(120_000L, few.single().endMs)
    }

    @Test
    fun coolingSchedulerUsesAppendOrReplaceWithoutCancellingCurrentWork() {
        val scheduler = WorkManagerCoolingScheduler(context)
        scheduler.scheduleCheck()
        val first = workManager.getWorkInfosForUniqueWork(CoolingHoldController.WORK_NAME).get()
        assertEquals(1, first.size)
        assertEquals(WorkInfo.State.ENQUEUED, first[0].state)

        // Second schedule queues a follow-up rather than cancelling the first run.
        scheduler.scheduleCheck()
        val second = workManager.getWorkInfosForUniqueWork(CoolingHoldController.WORK_NAME).get()
        assertTrue(second.any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.BLOCKED })
        assertTrue(second.none { it.state == WorkInfo.State.CANCELLED })

        scheduler.cancelCheck()
        val cancelled = workManager.getWorkInfosForUniqueWork(CoolingHoldController.WORK_NAME).get()
        assertTrue(cancelled.all { it.state == WorkInfo.State.CANCELLED })
    }

    @Test
    fun unknownPanelWordStillReturnsNull() {
        val panels = LauncherPanels(context)
        val result = runBlocking { panels.read("not_a_panel") }
        assertNull(result)
    }
}
