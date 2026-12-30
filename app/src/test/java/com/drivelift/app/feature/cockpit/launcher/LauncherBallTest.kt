package com.drivelift.app.feature.cockpit.launcher

import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.drive.DriveAbout
import com.drivelift.app.feature.cockpit.hardware.LevelSample
import com.drivelift.app.feature.cockpit.launcher.LauncherBall.Companion.batteryDay
import com.drivelift.app.feature.cockpit.launcher.LauncherBall.Companion.putSignal
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActionReceiver
import com.drivelift.app.feature.cockpit.widget.CockpitWidgetActions
import com.drivelift.app.feature.cockpit.widget.MobileSignal
import com.drivelift.app.feature.cockpit.widget.MobileSignalState
import com.drivelift.app.feature.cockpit.widget.WidgetSignalState
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LauncherBallTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = context.getSharedPreferences("drive-space-test", Context.MODE_PRIVATE)

    private var now = 1_800_000_000_000L
    private var account: String? = "one@example.com"
    private var asked = 0
    private var isOffline = false

    @Before
    fun nothingKept() {
        prefs.edit().clear().commit()
    }

    private fun space() = DriveSpace(
        prefs = prefs,
        accountEmail = { account },
        about = {
            asked++
            if (isOffline) throw IOException("offline")
            DriveAbout("", account.orEmpty(), usedBytes = 118L * GB, limitBytes = 200L * GB)
        },
        clockMs = { now },
        dispatcher = Dispatchers.Unconfined,
    )

    @Test
    fun driveIsAskedAtMostOnceAnHourAndTheFiguresOutliveARestart() {
        val space = space()
        assertNull(space.state.value)
        space.renew()
        space.renew()
        assertEquals(1, asked)
        assertEquals(DriveSpaceFigures(118L * GB, 200L * GB, now), space.state.value)

        now += DriveSpace.EVERY_MS - 1L
        space().renew()
        assertEquals("another start of the app is not another hour", 1, asked)
        now += 1L
        isOffline = true
        val later = space()
        later.renew()
        later.renew()
        assertEquals("no asking again and again without a network", 2, asked)
        assertEquals("the last figures stay", 118L * GB, later.state.value?.usedBytes)
    }

    @Test
    fun anotherAccountNeverShowsTheFiguresOfTheFirst() {
        val space = space()
        space.renew()
        account = "two@example.com"
        isOffline = true
        now += DriveSpace.TRY_AGAIN_MS
        space.renew()
        assertNull(space.state.value)
        account = null
        space.renew()
        assertEquals("without an account nobody is asked", 2, asked)
        space.keep(DriveAbout("", "one@example.com", 1L, 2L))
        assertNull("an answer that comes too late belongs to nobody", space.state.value)
    }

    @Test
    fun theDayOfTheBatteryEndsNowAndSaysWhatItDoesNotKnow() {
        val hour = 60L * 60_000L
        val day = batteryDay(listOf(sample(now - 2L * hour, 80), sample(now - hour, 71), sample(now, 64)), now)
        assertEquals(48, day.size)
        assertEquals(listOf(-1, 80, 80, 71, 71, 64), day.takeLast(6))
        assertTrue(day.dropLast(5).all { it == -1 })
    }

    private fun sample(atMs: Long, percent: Int) = LevelSample(atMs, percent, charging = false, screenOn = true)

    @Test
    fun onlyASignalThatIsThereIsSent() {
        val mobile = MobileSignal(MobileSignalState.CONNECTED, level = 3, dbm = -101, networkType = "LTE")
        val wifi = WifiSignal(WifiSignalState.CONNECTED, rssi = -48)
        val both = Bundle().apply { putSignal(WidgetSignalState(mobile, wifi), "Home") }
        assertEquals(3, both.getInt(LauncherBallContract.KEY_WIFI_ARCS))
        assertEquals("Home", both.getString(LauncherBallContract.KEY_WIFI_NAME))
        assertEquals(3, both.getInt(LauncherBallContract.KEY_MOBILE_BARS))
        assertEquals("LTE", both.getString(LauncherBallContract.KEY_MOBILE_KIND))

        val none = WidgetSignalState(MobileSignal(MobileSignalState.NO_SIM), WifiSignal(WifiSignalState.OFF))
        val nothing = Bundle().apply { putSignal(none, "Home") }
        assertTrue("nor the name of a Wi-Fi it is not in", nothing.isEmpty)
    }

    private fun presses() = shadowOf(context as Application).broadcastIntents
        .filter { it.component?.className == CockpitWidgetActionReceiver::class.java.name }
        .map { it.action }

    @Test
    fun aPressDoesWhatTheSameButtonOfTheWidgetDoes() {
        val ball = LauncherBall(context)
        ball.press(LauncherBallContract.BUTTON_TORCH)
        ball.press("com.drivelift.app.cockpit.widget.LAUNCH_APP")
        ball.press(null)
        assertEquals(listOf(CockpitWidgetActions.ACTION_TOGGLE_TORCH), presses())
        assertTrue(LauncherBallContract.ACTIONS.values.all(CockpitWidgetActions::isButtonAction))
    }

    @Test
    fun aStrangerIsToldNothingAndCannotPress() {
        val answers = mutableListOf<Int>()
        val asker = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                answers += msg.what
            }
        })
        val handler = LauncherBridgeService.createHandler(context, callerVerifier = { _, _ -> false }, signalReader = { null })
        handler.handleMessage(Message.obtain(null, LauncherBallContract.MSG_WATCH).apply { replyTo = asker })
        handler.handleMessage(
            Message.obtain(null, LauncherBallContract.MSG_PRESS).apply {
                data = Bundle().apply { putString(LauncherBallContract.KEY_BUTTON, LauncherBallContract.BUTTON_DROP) }
            },
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(answers.isEmpty())
        assertTrue(presses().isEmpty())
    }

    @Test
    fun theLauncherIsToldAtOnceAndNoAccountIsInIt() {
        val answers = mutableListOf<Bundle>()
        val asker = Messenger(object : Handler(Looper.getMainLooper()) {
            override fun handleMessage(msg: Message) {
                if (msg.what == LauncherBallContract.MSG_FIGURES) answers += msg.data
            }
        })
        val handler = LauncherBridgeService.createHandler(context, callerVerifier = { _, _ -> true }, signalReader = { null })
        handler.handleMessage(Message.obtain(null, LauncherBallContract.MSG_WATCH).apply { replyTo = asker })
        val until = System.currentTimeMillis() + 10_000L
        while (answers.isEmpty() && System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(20L)
        }
        handler.stopTelling()
        val figures = answers.first()
        assertFalse(figures.getBoolean(LauncherBallContract.KEY_TORCH_ON))
        assertEquals(48, figures.getIntArray(LauncherBallContract.KEY_BATTERY_DAY)?.size)
        assertTrue(figures.keySet().none { "mail" in it || "account" in it || "name" in it && it != LauncherBallContract.KEY_WIFI_NAME })
    }

    private companion object {
        const val GB = 1_000_000_000L
    }
}
