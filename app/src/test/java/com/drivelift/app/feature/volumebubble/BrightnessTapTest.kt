package com.drivelift.app.feature.volumebubble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The brightness row on the volume bubble's panel (owner request, 14 December 2026: "Add screen
 * brightness level in volume picker, along with auto, 50% 80% 90%"). Plain JUnit: a Robolectric
 * screen test of this panel stalled CI past its 20 minute limit three times on 14 December 2026.
 */
class BrightnessTapTest {
    private class FakeBrightness(var allowed: Boolean, var auto: Boolean = false, var level: Int = 80, val accept: Boolean = true) :
        BrightnessControl {
        val writes = ArrayList<String>()
        override fun canWrite() = allowed
        override fun isAuto() = auto
        override fun percent() = level
        override fun setAuto(): Boolean {
            writes += "auto"
            if (accept) auto = true
            return accept
        }
        override fun setPercent(percent: Int): Boolean {
            writes += "$percent"
            if (accept) {
                auto = false
                level = percent
            }
            return accept
        }
    }

    @Test
    fun withoutPermissionATapAsksAndChangesNothing() {
        val control = FakeBrightness(allowed = false, auto = true)
        var asked = 0
        val notices = ArrayList<String>()
        val applied = BrightnessTap.run(control, { asked++ }, { notices += it }) { control.setPercent(50) }
        assertFalse(applied)
        assertEquals(1, asked)
        assertTrue(control.writes.isEmpty())
        assertTrue(control.auto)
        assertTrue(notices.isEmpty())
    }

    @Test
    fun withPermissionPresetsAndAutoApply() {
        val control = FakeBrightness(allowed = true, level = 80)
        var asked = 0
        assertTrue(BrightnessTap.run(control, { asked++ }, {}) { control.setPercent(90) })
        assertEquals(90, control.level)
        assertEquals("90%", BrightnessCurve.label(control.auto, control.level))
        assertTrue(BrightnessTap.run(control, { asked++ }, {}) { control.setAuto() })
        assertEquals("Auto", BrightnessCurve.label(control.auto, control.level))
        assertEquals(listOf("90", "auto"), control.writes)
        assertEquals(0, asked)
    }

    @Test
    fun aRefusalIsSaidAloud() {
        val control = FakeBrightness(allowed = true, level = 80, accept = false)
        val notices = ArrayList<String>()
        assertTrue(BrightnessTap.run(control, {}, { notices += it }) { control.setPercent(50) })
        assertEquals(listOf(BrightnessTap.REFUSED), notices)
        assertEquals(80, control.level)
    }

    @Test
    fun presetsAreAutoThenFiftyEightyNinety() {
        assertEquals(listOf(50, 80, 90), BrightnessCurve.PRESETS)
    }
}
