package com.drivelift.app.ui

import android.util.Rational
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Background audio and picture-in-picture rules (player brief stage 6, row OS-01 and OS-02 as rules). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoBackgroundTest {
    @Test
    fun leavingPausesUnlessBackgroundAudioIsOnAndAllowed() {
        assertFalse(keepsPlayingWhenLeaving(backgroundAudio = false, touchLocked = false, privacyLocked = false, restricted = false))
        assertTrue(keepsPlayingWhenLeaving(backgroundAudio = true, touchLocked = false, privacyLocked = false, restricted = false))
        // Never through a lock, never for the vault.
        assertFalse(keepsPlayingWhenLeaving(backgroundAudio = true, touchLocked = true, privacyLocked = false, restricted = false))
        assertFalse(keepsPlayingWhenLeaving(backgroundAudio = true, touchLocked = false, privacyLocked = true, restricted = false))
        assertFalse(keepsPlayingWhenLeaving(backgroundAudio = true, touchLocked = false, privacyLocked = false, restricted = true))
    }

    @Test
    fun aSessionExistsOnlyWhileNeededAndAllowed() {
        assertFalse(wantsMediaSession(backgroundAudio = false, inPictureInPicture = false, allowed = true))
        assertTrue(wantsMediaSession(backgroundAudio = true, inPictureInPicture = false, allowed = true))
        assertTrue(wantsMediaSession(backgroundAudio = false, inPictureInPicture = true, allowed = true))
        assertFalse(wantsMediaSession(backgroundAudio = true, inPictureInPicture = true, allowed = false))
    }

    @Test
    fun theSmallWindowKeepsTheVideosShapeWithinAndroidsLimits() {
        assertEquals(Rational(1920, 1080), pipAspect(1920, 1080))
        assertEquals(Rational(1080, 1920), pipAspect(1080, 1920))
        assertEquals(Rational(239, 100), pipAspect(3000, 1000))
        assertEquals(Rational(100, 239), pipAspect(500, 3000))
        assertEquals(Rational(16, 9), pipAspect(0, 0))
    }
}
