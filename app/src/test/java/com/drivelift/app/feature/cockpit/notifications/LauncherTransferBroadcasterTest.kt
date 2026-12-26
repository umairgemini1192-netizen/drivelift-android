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
