package com.drivelift.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.Graph
import com.drivelift.app.feature.applock.AppLockModule
import com.drivelift.app.feature.desktopdrop.service.DropApprovalNotifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Issue #243, B2: the companion Home app may open six screens of DriveLift, behind DriveLift's own
 * lock, and nothing else. Every request goes through the real [MainActivity].
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class HomeRouteTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()
    private val graph get() = Graph.get(app)

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        graph.authenticator = object : Authenticator {
            override fun availability(context: Context) = BiometricAvailability.READY
            override fun authenticate(context: Context) = graph.lock.onPromptShown()
        }
        compose.mainClock.autoAdvance = false
    }

    /** Adding a screen lets every app on the phone open it, so the list only changes on purpose. */
    @Test
    fun theListHasSixScreens() {
        assertEquals(listOf("transfers", "storage", "desktop_drop", "battery", "heat", "storage_scan"), HomeRoute.entries.map { it.id })
        for (route in HomeRoute.entries) assertEquals(route, HomeRoute.of(ask(route.id)))
    }

    @Test
    fun anythingButOneScreenOfTheListIsRefused() {
        val refused = mapOf(
            "no screen" to Intent(HomeRoute.ACTION),
            "an unknown screen" to ask("vault"),
            "nearly a screen" to ask("Storage"),
            "two screens in one text" to ask("storage,battery"),
            "two screens" to ask("storage").putExtra(HomeRoute.EXTRA_SCREEN, arrayOf("storage", "battery")),
            "a number" to ask("storage").putExtra(HomeRoute.EXTRA_SCREEN, 1),
            "an address beside it" to ask("storage").setData(Uri.parse("content://media/external/images/media/1")),
            "App Lock beside it" to ask("storage").putExtra(AppLockModule.EXTRA_OPEN_APP_LOCK, true),
            "an approval beside it" to ask("desktop_drop").putExtra(DropApprovalNotifier.EXTRA_APPROVE_KNOCK, true),
            "another action" to ask("storage").setAction(Intent.ACTION_MAIN),
        )
        for ((what, intent) in refused) assertNull(what, HomeRoute.of(intent))
    }

    @Test
    fun aColdStartWaitsForTheLockAndThenShowsTheScreen() {
        allowMedia()
        for (route in HomeRoute.entries) {
            ActivityScenario.launch<MainActivity>(ask(route.id)).use {
                pump()
                compose.onNodeWithText("DriveLift is locked").assertExists()
                screen(route).assertDoesNotExist()

                graph.lock.onUnlocked()
                pump()
                screen(route).assertExists()
            }
            pump()
            assertFalse("closing ends the session", graph.lock.state.value.unlocked)
        }
    }

    @Test
    fun aRequestToTheOpenAppMakesItsScreenTheOneInFront() {
        allowMedia()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            pump()
            graph.lock.onUnlocked()
            pump()
            for (route in HomeRoute.entries) {
                // The Cockpit lies over every tab, so it has to make way.
                graph.cockpit.requestOpenHub()
                pump()
                screen(route).assertDoesNotExist()

                scenario.sendAgain(ask(route.id))
                screen(route).assertExists()
            }
        }
    }

    @Test
    fun aRequestToTheLockedAppWaitsForTheLock() {
        allowMedia()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            pump()
            scenario.sendAgain(ask("battery"))
            compose.onNodeWithText("DriveLift is locked").assertExists()
            screen(HomeRoute.BATTERY).assertDoesNotExist()

            graph.lock.onUnlocked()
            pump()
            screen(HomeRoute.BATTERY).assertExists()
        }
    }

    @Test
    fun aRefusedRequestChangesNothing() {
        allowMedia()
        val knocks = graph.desktopDrop.controller.knockPromptNonce.value
        val mixed = ask("storage")
            .putExtra(DropApprovalNotifier.EXTRA_APPROVE_KNOCK, true)
            .putExtra(AppLockModule.EXTRA_OPEN_APP_LOCK, true)
        ActivityScenario.launch<MainActivity>(mixed).use { scenario ->
            pump()
            graph.lock.onUnlocked()
            pump()
            compose.onNodeWithTag("phone-bento-grid").assertExists()

            scenario.sendAgain(ask("transfers"))
            scenario.sendAgain(mixed)
            screen(HomeRoute.TRANSFERS).assertExists()
        }
        assertEquals("no approval was asked for", knocks, graph.desktopDrop.controller.knockPromptNonce.value)
        assertFalse("App Lock was not opened", graph.appLock.openManagerPending.value)
    }

    /** Android hands over the first request again after a rotation. The owner may have moved on since. */
    @Test
    fun turningThePhoneIsNoNewRequest() {
        allowMedia()
        ActivityScenario.launch<MainActivity>(ask("transfers")).use { scenario ->
            pump()
            graph.lock.onUnlocked()
            pump()
            compose.onNodeWithText("Phone").performClick()
            pump()
            screen(HomeRoute.TRANSFERS).assertDoesNotExist()

            scenario.recreate()
            pump()
            screen(HomeRoute.TRANSFERS).assertDoesNotExist()
            compose.onNodeWithTag("phone-bento-grid").assertExists()
        }
    }

    @Test
    fun withoutMediaAccessStorageAsksForItAndTheOtherTabsStayInReach() {
        ActivityScenario.launch<MainActivity>(ask("storage")).use {
            pump()
            graph.lock.onUnlocked()
            pump()
            compose.onNodeWithText("Allow access to photos and videos").assertExists()
            compose.onNodeWithText("Transfers").performClick()
            pump()
            screen(HomeRoute.TRANSFERS).assertExists()
        }
    }

    private fun ask(screen: String): Intent =
        Intent(HomeRoute.ACTION).setClass(app, MainActivity::class.java).putExtra(HomeRoute.EXTRA_SCREEN, screen)

    /** As Android does when the activity is open already. */
    private fun ActivityScenario<MainActivity>.sendAgain(intent: Intent) {
        onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, intent) }
        pump()
    }

    private fun screen(route: HomeRoute): SemanticsNodeInteraction = when (route) {
        HomeRoute.TRANSFERS -> compose.onNodeWithText("Nothing in transit")
        HomeRoute.STORAGE -> compose.onNodeWithTag("storage-list")
        HomeRoute.DESKTOP_DROP -> compose.onNodeWithTag("dd-screen")
        HomeRoute.BATTERY -> compose.onNodeWithTag("battery-screen")
        HomeRoute.HEAT -> compose.onNodeWithTag("why-hot-sheet")
        HomeRoute.STORAGE_SCAN -> compose.onNodeWithTag("si-hub")
    }

    private fun allowMedia() = shadowOf(app).grantPermissions(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VIDEO,
        Manifest.permission.ACCESS_MEDIA_LOCATION,
    )

    private fun pump(times: Int = 15) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(20)
    }
}
