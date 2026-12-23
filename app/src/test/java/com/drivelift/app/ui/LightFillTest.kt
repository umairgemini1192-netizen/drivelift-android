package com.drivelift.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LightFillTest {
    @Test
    fun statusPaletteMatchesSpec() {
        assertEquals(GlassPalette.PrimaryCyan, LightFillStatus.RUNNING.color())
        assertEquals(GlassPalette.SuccessGreen, LightFillStatus.DONE.color())
        assertEquals(GlassPalette.HudAmber, LightFillStatus.WAITING.color())
        assertEquals(GlassPalette.PausedGrey, LightFillStatus.PAUSED.color())
        assertEquals(GlassPalette.DestructiveRed, LightFillStatus.FAILED.color())
    }

    @Test
    fun normalizeClampsFiniteValuesAndDropsNonFinite() {
        assertNull(normalizeLightFillFraction(null))
        assertNull(normalizeLightFillFraction(Float.NaN))
        assertNull(normalizeLightFillFraction(Float.POSITIVE_INFINITY))
        assertNull(normalizeLightFillFraction(Float.NEGATIVE_INFINITY))
        assertEquals(0f, normalizeLightFillFraction(-0.25f)!!, 0.0001f)
        assertEquals(1f, normalizeLightFillFraction(1.4f)!!, 0.0001f)
        assertEquals(0.42f, normalizeLightFillFraction(0.42f)!!, 0.0001f)
    }

    @Test
    fun animationRunsOnlyWhenRunningAndFullMotion() {
        assertTrue(shouldLightFillAnimate(LightFillStatus.RUNNING, MotionLevel.FULL, playEntrances = true, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.RUNNING, MotionLevel.CALM, playEntrances = true, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.RUNNING, MotionLevel.STILL, playEntrances = true, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.RUNNING, MotionLevel.FULL, playEntrances = false, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.RUNNING, MotionLevel.FULL, playEntrances = true, active = false))
        assertFalse(shouldLightFillAnimate(LightFillStatus.DONE, MotionLevel.FULL, playEntrances = true, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.WAITING, MotionLevel.FULL, playEntrances = true, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.PAUSED, MotionLevel.FULL, playEntrances = true, active = true))
        assertFalse(shouldLightFillAnimate(LightFillStatus.FAILED, MotionLevel.FULL, playEntrances = true, active = true))
    }
}
