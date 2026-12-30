package com.drivelift.app.feature.cockpit.notifications

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.feature.cockpit.widget.CockpitLauncherContract
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherTransferBroadcasterTest {
    @Test
    fun sendsNothingBelowAndroid14() {
        val sent = mutableListOf<Pair<Intent, Bundle>>()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val api30 = LauncherTransferBroadcaster(context, sdkInt = Build.VERSION_CODES.R) { i, b -> sent += i to b }
        val api33 = LauncherTransferBroadcaster(context, sdkInt = Build.VERSION_CODES.TIRAMISU) { i, b -> sent += i to b }

        api30.publish(CockpitLauncherContract.STATE_ACTIVE, 42)
        api30.publish(CockpitLauncherContract.STATE_DONE, 100)
        api33.publish(CockpitLauncherContract.STATE_ACTIVE, 75)
        api33.publish(CockpitLauncherContract.STATE_IDLE, -1)

        assertTrue("below Android 14 no broadcast may be sent", sent.isEmpty())
    }

    @Test
    fun sendsExplicitMinimalIdentitySharedBroadcastOnAndroid14Plus() {
        val sent = mutableListOf<Pair<Intent, Bundle>>()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val broadcaster = LauncherTransferBroadcaster(context, sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE) { i, b ->
            sent += i to b
        }

        assertTrue(broadcaster.createShareIdentityOptions().isShareIdentityEnabled)

        broadcaster.publish(CockpitLauncherContract.STATE_ACTIVE, 42)
        broadcaster.publish(CockpitLauncherContract.STATE_ACTIVE, 42) // deduplicated
        broadcaster.publish(CockpitLauncherContract.STATE_ACTIVE, 150) // clamped to 100
        broadcaster.publish(CockpitLauncherContract.STATE_DONE, 100)
        broadcaster.publish(CockpitLauncherContract.STATE_IDLE, -1)
        broadcaster.publish("unknown", 10) // ignored

        assertEquals(4, sent.size)
        for ((intent, _) in sent) {
            assertEquals(CockpitLauncherContract.ACTION_TRANSFER_PROGRESS, intent.action)
            assertEquals(CockpitLauncherContract.LAUNCHER_PACKAGE, intent.`package`)
            assertEquals(
                setOf(CockpitLauncherContract.EXTRA_STATE, CockpitLauncherContract.EXTRA_PERCENT),
                intent.extras?.keySet(),
            )
        }
        assertEquals(CockpitLauncherContract.STATE_ACTIVE, sent[0].first.getStringExtra(CockpitLauncherContract.EXTRA_STATE))
        assertEquals(42, sent[0].first.getIntExtra(CockpitLauncherContract.EXTRA_PERCENT, -99))
        assertEquals(100, sent[1].first.getIntExtra(CockpitLauncherContract.EXTRA_PERCENT, -99))
        assertEquals(CockpitLauncherContract.STATE_DONE, sent[2].first.getStringExtra(CockpitLauncherContract.EXTRA_STATE))
        assertEquals(CockpitLauncherContract.STATE_IDLE, sent[3].first.getStringExtra(CockpitLauncherContract.EXTRA_STATE))
        assertEquals(-1, sent[3].first.getIntExtra(CockpitLauncherContract.EXTRA_PERCENT, -99))
    }

    /** Owner report, 30 December 2026: no speed of an upload or a download anywhere on Home. */
    @Test
    fun theSpeedGoesAlongAndNoMoreOftenThanItCanBeRead() {
        val sent = mutableListOf<Intent>()
        var now = 10_000L
        var isScreenOn = true
        val broadcaster = LauncherTransferBroadcaster(
            ApplicationProvider.getApplicationContext(),
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            clock = { now },
            isScreenOn = { isScreenOn },
        ) { i, _ -> sent += i }
        fun speeds() = sent.map { it.getLongExtra(CockpitLauncherContract.EXTRA_BYTES_PER_SECOND, -1L) }

        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 6, 2_300_000L, isUpload = true))
        assertTrue(sent.single().getBooleanExtra(CockpitLauncherContract.EXTRA_IS_UPLOAD, false))
        now += 500L
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 6, 2_900_000L, isUpload = true))
        assertEquals("too soon for a speed alone", listOf(2_300_000L), speeds())
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 7, 2_900_000L, isUpload = true))
        assertEquals("a new percentage takes it along at once", listOf(2_300_000L, 2_900_000L), speeds())
        now += LauncherTransferBroadcaster.SPEED_EVERY_MS
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 7, 2_910_000L, isUpload = true))
        assertEquals("the same to read", 2, sent.size)
        isScreenOn = false
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 7, 1_000_000L, isUpload = true))
        assertEquals("nobody looks", 2, sent.size)
        isScreenOn = true
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 7, 0L, isUpload = true))
        assertEquals("a speed that is not known any more is taken away", -1L, speeds().last())
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 8, 2_910_000L, isUpload = true))
        isScreenOn = false
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_ACTIVE, 8, 0L, isUpload = true))
        assertEquals("also a moment after the last figure, and with the screen off", -1L, speeds().last())
        isScreenOn = true
        broadcaster.publish(TransferSignal(CockpitLauncherContract.STATE_DONE, 100, 5_000_000L))
        assertEquals("a finished one has none", -1L, speeds().last())
    }

    /** The launcher's ball says how much is left, stands still when the transfer does, and says how long it took. */
    @Test
    fun theFiguresOfTheTransferGoAlongAndAPausedOneHasNoSpeed() {
        val sent = mutableListOf<Intent>()
        var now = 10_000L
        val broadcaster = LauncherTransferBroadcaster(
            ApplicationProvider.getApplicationContext(),
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            clock = { now },
            isScreenOn = { true },
        ) { i, _ -> sent += i }
        fun keys() = sent.last().extras?.keySet().orEmpty()
        fun long(key: String) = sent.last().getLongExtra(key, -1L)
        val running = TransferSignal(
            CockpitLauncherContract.STATE_ACTIVE, 62, 2_600_000L, isUpload = true,
            secondsLeft = 262L, bytesLeft = 684_000_000L, bytesTotal = 1_800_000_000L,
        )

        broadcaster.publish(running)
        assertEquals(262L, long(CockpitLauncherContract.EXTRA_SECONDS_LEFT))
        assertEquals(684_000_000L, long(CockpitLauncherContract.EXTRA_BYTES_LEFT))
        assertEquals(1_800_000_000L, long(CockpitLauncherContract.EXTRA_BYTES_TOTAL))
        assertTrue(CockpitLauncherContract.EXTRA_STOP !in keys())

        broadcaster.publish(running.copy(stop = CockpitLauncherContract.STOP_PAUSED))
        assertEquals("a stop does not wait", 2, sent.size)
        assertEquals(CockpitLauncherContract.STOP_PAUSED, sent.last().getStringExtra(CockpitLauncherContract.EXTRA_STOP))
        assertTrue(sent.last().getBooleanExtra(CockpitLauncherContract.EXTRA_IS_UPLOAD, false))
        assertTrue(keys().none { it == CockpitLauncherContract.EXTRA_BYTES_PER_SECOND || it == CockpitLauncherContract.EXTRA_SECONDS_LEFT })
        now += LauncherTransferBroadcaster.SPEED_EVERY_MS
        broadcaster.publish(running.copy(stop = CockpitLauncherContract.STOP_PAUSED, secondsLeft = 100L))
        assertEquals("nothing new to read", 2, sent.size)

        broadcaster.publish(running.copy(stop = CockpitLauncherContract.STOP_WAITING, isForWifi = true))
        assertTrue(sent.last().getBooleanExtra(CockpitLauncherContract.EXTRA_FOR_WIFI, false))
        broadcaster.publish(running.copy(stop = CockpitLauncherContract.STOP_FAILED, filesFailed = 3))
        assertEquals(3, sent.last().getIntExtra(CockpitLauncherContract.EXTRA_FILES_FAILED, 0))

        broadcaster.publish(running.copy(state = CockpitLauncherContract.STATE_DONE, secondsTaken = 480L))
        assertEquals(480L, long(CockpitLauncherContract.EXTRA_SECONDS_TAKEN))
        assertEquals(1_800_000_000L, long(CockpitLauncherContract.EXTRA_BYTES_TOTAL))
        assertTrue(keys().none { it == CockpitLauncherContract.EXTRA_BYTES_LEFT || it == CockpitLauncherContract.EXTRA_STOP })

        broadcaster.publish(TransferSignal.IDLE)
        assertEquals(setOf(CockpitLauncherContract.EXTRA_STATE, CockpitLauncherContract.EXTRA_PERCENT), keys())
    }

    @Test
    fun allEightCockpitWidgetLayoutsCarryAllFivePartTags() {
        val layouts = listOf(
            "cockpit_widget_compact.xml",
            "cockpit_widget_compact_large.xml",
            "cockpit_widget_master.xml",
            "cockpit_widget_master_large.xml",
            "cockpit_widget_tall.xml",
            "cockpit_widget_tall_large.xml",
            "cockpit_widget_expanded.xml",
            "cockpit_widget_expanded_large.xml",
        )
        val dir = listOf(File("src/main/res/layout"), File("app/src/main/res/layout")).first { it.isDirectory }
        for (name in layouts) {
            val file = File(dir, name)
            assertTrue("missing layout $name", file.exists())
            val xml = file.readText()
            for (tag in CockpitLauncherContract.ALL_TAGS) {
                assertTrue("$name is missing android:tag=\"$tag\"", xml.contains("android:tag=\"$tag\""))
            }
        }
    }
}
