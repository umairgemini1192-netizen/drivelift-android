package com.drivelift.app.feature.cockpit

import android.content.pm.PackageManager
import com.drivelift.app.feature.cockpit.hardware.AndroidAutoModel
import com.drivelift.app.feature.cockpit.hardware.AndroidAutoTileState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The island's Android Auto switch (owner request, 23 December 2026 PKT). */
class AndroidAutoModelTest {
    @Test
    fun onlyTheTwoFixedCommandsForAndroidAuto() {
        assertEquals("pm disable-user --user 0 com.google.android.projection.gearhead", AndroidAutoModel.commandFor(turnOn = false))
        assertEquals("pm enable --user 0 com.google.android.projection.gearhead", AndroidAutoModel.commandFor(turnOn = true))
    }

    @Test
    fun theStateIsWhatAndroidReports() {
        assertFalse(AndroidAutoModel.isEnabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER, appInfoEnabled = true))
        assertFalse(AndroidAutoModel.isEnabled(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, appInfoEnabled = true))
        assertTrue(AndroidAutoModel.isEnabled(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, appInfoEnabled = false))
        assertTrue(AndroidAutoModel.isEnabled(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, appInfoEnabled = true))
        assertFalse(AndroidAutoModel.isEnabled(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, appInfoEnabled = false))
        assertEquals("Off", AndroidAutoTileState(installed = true, enabled = false).label)
        assertEquals("Switching", AndroidAutoTileState(installed = true, enabled = true, busy = true).label)
        assertEquals("Android Auto is on", AndroidAutoModel.confirmation(AndroidAutoTileState(installed = true, enabled = true)))
    }
}
