package com.drivelift.app.feature.cockpit

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.DriveLiftApp
import com.drivelift.app.feature.cockpit.activities.CockpitSlotState
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkKind
import com.drivelift.app.feature.cockpit.hardware.IdleNetworkSnapshot
import com.drivelift.app.feature.cockpit.ui.CollapsedSplitIslandRow
import com.drivelift.app.feature.cockpit.ui.IslandBatteryChipOverride
import com.drivelift.app.feature.cockpit.ui.IslandMiddleReadout
import com.drivelift.app.feature.cockpit.ui.IslandPowerDisplay
import com.drivelift.app.feature.cockpit.ui.IslandPowerMode
import com.drivelift.app.feature.cockpit.ui.IslandPowerModel
import com.drivelift.app.feature.cockpit.ui.IslandReadout
import com.drivelift.app.feature.cockpit.ui.LocalIdleNetworkOverride
import com.drivelift.app.feature.cockpit.ui.LocalIslandBatteryChipOverride
import com.drivelift.app.feature.cockpit.ui.LocalIslandWifiSignalOverride
import com.drivelift.app.feature.cockpit.widget.Prayer
import com.drivelift.app.feature.cockpit.widget.WifiSignal
import com.drivelift.app.feature.cockpit.widget.WifiSignalState
import com.drivelift.app.ui.DriveLiftTheme
import com.drivelift.app.ui.LocalReducedMotion
import com.drivelift.app.ui.Tokens
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.ceil

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi")
class IslandPrayerChipTest {

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app: DriveLiftApp get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(app)
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
    }

    @After
    fun tearDown() {
        RuntimeEnvironment.setFontScale(1f)
        RuntimeEnvironment.setQualifiers("w360dp-h780dp-xhdpi")
    }

    private fun pump(times: Int = 6) = repeat(times) {
        shadowOf(Looper.getMainLooper()).idle()
        compose.mainClock.advanceTimeBy(64)
        Thread.sleep(10)
    }

    private fun powerDisplay(readout: IslandReadout) = IslandPowerDisplay(
        mode = IslandPowerMode.ON_BATTERY,
        percent = 72,
        level = 0.72f,
        isCharging = false,
        speed = null,
        readouts = listOf(readout),
        readout = readout,
        spokenDescription = "Battery 72 percent, ${readout.spoken}",
    )

    private fun assertTextFitsInFull(node: SemanticsNodeInteraction, expected: String) {
        node.assertIsDisplayed()
        assertTrue(
            "Expected text '$expected'",
            hasText(expected).matches(node.fetchSemanticsNode()),
        )
        val layouts = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val detail = "size ${layout.size}, natural width ${layout.multiParagraph.intrinsics.maxIntrinsicWidth}, " +
            "constraints ${layout.layoutInput.constraints}, lines ${layout.lineCount}"
        assertFalse("$expected is ellipsized: $detail", layout.isLineEllipsized(0))
        assertEquals("$expected must be one line: $detail", 1, layout.lineCount)
        assertTrue(
            "$expected exceeds its box width: $detail",
            ceil(layout.multiParagraph.intrinsics.maxIntrinsicWidth) <= layout.size.width,
        )
        assertFalse("$expected overflows vertically: $detail", layout.didOverflowHeight)
    }

    @Test
    fun prayerReadoutKeepsFullPrayerNamesWithoutTruncating() {
        val now = 1_700_000_000_000L
        for (prayer in Prayer.entries) {
            val readout = IslandPowerModel.prayerReadout(now, prayer.label, now + 8L * 60_000L)
            assertNotNull("Expected readout for ${prayer.label}", readout)
            assertEquals("8m", readout!!.value)
            assertEquals(prayer.label, readout.unit)
            assertEquals("${prayer.label} in 8 minutes", readout.spoken)
            assertEquals(IslandReadout.Kind.PRAYER, readout.kind)
        }

        val oneMinute = IslandPowerModel.prayerReadout(now, "Dhuhr", now + 30_000L)
        assertNotNull(oneMinute)
        assertEquals("1m", oneMinute!!.value)
        assertEquals("Dhuhr", oneMinute.unit)
        assertEquals("Dhuhr in 1 minute", oneMinute.spoken)

        val tenMinutes = IslandPowerModel.prayerReadout(now, "Maghrib", now + IslandPowerModel.PRAYER_LEAD_MS)
        assertNotNull(tenMinutes)
        assertEquals("10m", tenMinutes!!.value)
        assertEquals("Maghrib", tenMinutes.unit)
        assertEquals("Maghrib in 10 minutes", tenMinutes.spoken)

        assertNull(IslandPowerModel.prayerReadout(now, "Dhuhr", now))
        assertNull(IslandPowerModel.prayerReadout(now, "Dhuhr", now - 1_000L))
        assertNull(IslandPowerModel.prayerReadout(now, "Dhuhr", now + IslandPowerModel.PRAYER_LEAD_MS + 1L))
        assertNull(IslandPowerModel.prayerReadout(now, null, now + 60_000L))
        assertNull(IslandPowerModel.prayerReadout(now, "   ", now + 60_000L))
        assertNull(IslandPowerModel.prayerReadout(now, "Dhuhr", null))
    }

    @Test
    fun nonPrayerReadoutWidthUnchangedAndPrayerIncludesMosqueIcon() {
        assertEquals(24f, IslandPowerModel.readoutWidthDp(1f), 0.01f)
        assertEquals(36f, IslandPowerModel.readoutWidthDp(1.5f), 0.01f)
        assertEquals(24f, IslandPowerModel.readoutWidthDp(1f, IslandReadout.Kind.CURRENT), 0.01f)
        assertEquals(36f, IslandPowerModel.readoutWidthDp(1.5f, IslandReadout.Kind.POWER), 0.01f)
        assertEquals(
            Tokens.Cockpit.IslandPrayerIcon.value + Tokens.GridGap.value +
                (3 * Tokens.Cockpit.IdleStackedRateCharWidth.value),
            IslandPowerModel.readoutWidthDp(1f, IslandReadout.Kind.PRAYER),
            0.01f,
        )
    }

    @Test
    fun prayerChipShowsMosqueIconCountdownAndFullNameWhenRoomAllows() {
        val display = powerDisplay(
            IslandReadout("8m", "Dhuhr", "Dhuhr in 8 minutes", IslandReadout.Kind.PRAYER),
        )
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    DriveLiftTheme {
                        CompositionLocalProvider(LocalReducedMotion provides true) {
                            Box(Modifier.width(60.dp)) {
                                IslandMiddleReadout(display = display)
                            }
                        }
                    }
                }
            }
            pump()
            val icon = compose.onNodeWithTag("cockpit-island-prayer-icon", useUnmergedTree = true)
                .assertIsDisplayed()
            val value = compose.onNodeWithTag("cockpit-island-readout-value", useUnmergedTree = true)
                .assertIsDisplayed()
            val name = compose.onNodeWithTag("cockpit-island-prayer-name", useUnmergedTree = true)
                .assertIsDisplayed()
            assertTrue(
                "Mosque icon must appear to the left of the countdown",
                icon.getBoundsInRoot().right <= value.getBoundsInRoot().left + 0.5.dp,
            )
            assertTextFitsInFull(value, "8m")
            assertTextFitsInFull(name, "Dhuhr")
            compose.onAllNodesWithText("Dhuh", useUnmergedTree = true).assertCountEquals(0)
            compose.onAllNodes(hasContentDescription("Dhuhr in 8 minutes"))[0].assertExists()
        }
    }

    @Test
    fun prayerChipOmitsNameInsteadOfClippingWhenNarrow() {
        val cases = listOf(
            IslandReadout("8m", "Maghrib", "Maghrib in 8 minutes", IslandReadout.Kind.PRAYER) to "Magh",
            IslandReadout("8m", "Dhuhr", "Dhuhr in 8 minutes", IslandReadout.Kind.PRAYER) to "Dhuh",
        )
        for ((readout, clippedPrefix) in cases) {
            compose.mainClock.autoAdvance = false
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        DriveLiftTheme {
                            CompositionLocalProvider(LocalReducedMotion provides true) {
                                Box(Modifier.width(34.dp)) {
                                    IslandMiddleReadout(
                                        display = powerDisplay(readout),
                                        leadingGap = Tokens.Small,
                                    )
                                }
                            }
                        }
                    }
                }
                pump()
                compose.onNodeWithTag("cockpit-island-prayer-icon", useUnmergedTree = true)
                    .assertIsDisplayed()
                assertTextFitsInFull(
                    compose.onNodeWithTag("cockpit-island-readout-value", useUnmergedTree = true),
                    "8m",
                )
                compose.onAllNodesWithTag("cockpit-island-prayer-name", useUnmergedTree = true)
                    .assertCountEquals(0)
                compose.onAllNodesWithText(readout.unit, useUnmergedTree = true)
                    .assertCountEquals(0)
                compose.onAllNodesWithText(clippedPrefix, useUnmergedTree = true)
                    .assertCountEquals(0)
                compose.onAllNodes(hasContentDescription(readout.spoken))[0].assertExists()
            }
        }
    }

    @Test
    fun collapsedIslandPrayerChipShowsIconCountdownAndRespectsBoundsAtNormalAndLargeFont() {
        val quiet = IdleNetworkSnapshot(
            kind = IdleNetworkKind.WIFI,
            label = "Wi-Fi",
            uploadBytesPerSec = 0L,
            downloadBytesPerSec = 0L,
        )
        val signal = WifiSignal(WifiSignalState.CONNECTED, -68)
        for (fontScale in listOf(1f, 1.5f)) {
            RuntimeEnvironment.setFontScale(fontScale)
            compose.mainClock.autoAdvance = false

            // Case 1: Dhuhr (10m)
            val dhuhr = powerDisplay(
                IslandReadout("10m", "Dhuhr", "Dhuhr in 10 minutes", IslandReadout.Kind.PRAYER),
            )
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        DriveLiftTheme {
                            CompositionLocalProvider(
                                LocalReducedMotion provides true,
                                LocalIdleNetworkOverride provides quiet,
                                LocalIslandWifiSignalOverride provides signal,
                                LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null, dhuhr),
                            ) {
                                CollapsedSplitIslandRow(
                                    slotState = CockpitSlotState(),
                                    widthDeltaDp = 0,
                                    cutoutWidthDp = 34,
                                    onTapPrimary = {},
                                    onTapSecondary = {},
                                    onLongPressExpand = {},
                                    onCycleNext = {},
                                    onCyclePrevious = {},
                                )
                            }
                        }
                    }
                }
                pump()
                val dbm = compose.onNodeWithTag("cockpit-idle-wifi-dbm", useUnmergedTree = true)
                    .getBoundsInRoot()
                val gap = compose.onNodeWithTag("cockpit-idle-cutout-gap", useUnmergedTree = true)
                    .getBoundsInRoot()
                val icon = compose.onNodeWithTag("cockpit-island-prayer-icon", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                val valueNode = compose.onNodeWithTag("cockpit-island-readout-value", useUnmergedTree = true)
                assertTextFitsInFull(valueNode, "10m")
                val value = valueNode.getBoundsInRoot()
                assertTrue("Prayer icon must start after Wi-Fi figure at scale $fontScale", icon.left >= dbm.right - 0.5.dp)
                assertTrue("Prayer countdown must end before cutout gap at scale $fontScale", value.right <= gap.left + 0.5.dp)
                compose.onAllNodesWithText("Dhuh", useUnmergedTree = true).assertCountEquals(0)
                val nameNodes = compose.onAllNodesWithTag("cockpit-island-prayer-name", useUnmergedTree = true)
                if (nameNodes.fetchSemanticsNodes().isNotEmpty()) {
                    assertTextFitsInFull(nameNodes[0], "Dhuhr")
                    val nameBounds = nameNodes[0].getBoundsInRoot()
                    assertTrue("Prayer name must start after Wi-Fi figure at scale $fontScale", nameBounds.left >= dbm.right - 0.5.dp)
                    assertTrue("Prayer name must end before cutout gap at scale $fontScale", nameBounds.right <= gap.left + 0.5.dp)
                }
            }

            // Case 2: Maghrib (8m)
            val maghrib = powerDisplay(
                IslandReadout("8m", "Maghrib", "Maghrib in 8 minutes", IslandReadout.Kind.PRAYER),
            )
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        DriveLiftTheme {
                            CompositionLocalProvider(
                                LocalReducedMotion provides true,
                                LocalIdleNetworkOverride provides quiet,
                                LocalIslandWifiSignalOverride provides signal,
                                LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null, maghrib),
                            ) {
                                CollapsedSplitIslandRow(
                                    slotState = CockpitSlotState(),
                                    widthDeltaDp = 0,
                                    cutoutWidthDp = 34,
                                    onTapPrimary = {},
                                    onTapSecondary = {},
                                    onLongPressExpand = {},
                                    onCycleNext = {},
                                    onCyclePrevious = {},
                                )
                            }
                        }
                    }
                }
                pump()
                val dbm = compose.onNodeWithTag("cockpit-idle-wifi-dbm", useUnmergedTree = true)
                    .getBoundsInRoot()
                val gap = compose.onNodeWithTag("cockpit-idle-cutout-gap", useUnmergedTree = true)
                    .getBoundsInRoot()
                val icon = compose.onNodeWithTag("cockpit-island-prayer-icon", useUnmergedTree = true)
                    .assertIsDisplayed()
                    .getBoundsInRoot()
                val valueNode = compose.onNodeWithTag("cockpit-island-readout-value", useUnmergedTree = true)
                assertTextFitsInFull(valueNode, "8m")
                val value = valueNode.getBoundsInRoot()
                assertTrue("Prayer icon must start after Wi-Fi figure at scale $fontScale", icon.left >= dbm.right - 0.5.dp)
                assertTrue("Prayer countdown must end before cutout gap at scale $fontScale", value.right <= gap.left + 0.5.dp)
                compose.onAllNodesWithTag("cockpit-island-prayer-name", useUnmergedTree = true)
                    .assertCountEquals(0)
                compose.onAllNodesWithText("Magh", useUnmergedTree = true).assertCountEquals(0)
            }

            // Case 3: Non-prayer readout stays unchanged
            val charging = IslandPowerDisplay(
                mode = IslandPowerMode.CHARGING,
                percent = 87,
                level = 0.87f,
                isCharging = true,
                speed = null,
                readouts = listOf(IslandReadout("1807", "mA", "1807 milliamps in", IslandReadout.Kind.CURRENT)),
                readout = IslandReadout("1807", "mA", "1807 milliamps in", IslandReadout.Kind.CURRENT),
                spokenDescription = "Battery 87 percent, 1807 milliamps in",
            )
            ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    activity.setContent {
                        DriveLiftTheme {
                            CompositionLocalProvider(
                                LocalReducedMotion provides true,
                                LocalIdleNetworkOverride provides quiet,
                                LocalIslandWifiSignalOverride provides signal,
                                LocalIslandBatteryChipOverride provides IslandBatteryChipOverride(null, charging),
                            ) {
                                CollapsedSplitIslandRow(
                                    slotState = CockpitSlotState(),
                                    widthDeltaDp = 0,
                                    cutoutWidthDp = 34,
                                    onTapPrimary = {},
                                    onTapSecondary = {},
                                    onLongPressExpand = {},
                                    onCycleNext = {},
                                    onCyclePrevious = {},
                                )
                            }
                        }
                    }
                }
                pump()
                compose.onAllNodesWithTag("cockpit-island-prayer-icon", useUnmergedTree = true)
                    .assertCountEquals(0)
                compose.onAllNodesWithTag("cockpit-island-prayer-name", useUnmergedTree = true)
                    .assertCountEquals(0)
                if (fontScale <= 1f) {
                    compose.onNodeWithText("1807", useUnmergedTree = true).assertIsDisplayed()
                }
            }
        }
    }
}
