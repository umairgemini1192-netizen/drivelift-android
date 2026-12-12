package com.drivelift.app.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneFolderLayoutPrefsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun folderLayoutStartsAsListAndRemembersTilesAcrossLaunches() {
        assertFalse(PhoneFolderLayoutPrefs(app).tiles)
        PhoneFolderLayoutPrefs(app).tiles = true
        // A new instance stands for the next launch reading the saved choice.
        assertTrue(PhoneFolderLayoutPrefs(app).tiles)
        PhoneFolderLayoutPrefs(app).tiles = false
        assertFalse(PhoneFolderLayoutPrefs(app).tiles)
    }
}
