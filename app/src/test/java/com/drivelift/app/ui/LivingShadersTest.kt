package com.drivelift.app.ui

import com.drivelift.app.feature.volumebubble.PILL_BODY_AGSL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Keeps every living-glass AGSL program free of bare exp()/pow() calls that can underflow on Skia. */
class LivingShadersTest {
    private val programs = listOf(
        "LIVE_NOISE" to LIVE_NOISE,
        "LIVE_ORBITS" to LIVE_ORBITS,
        "LIVE_SOUND" to LIVE_SOUND,
        "LIVE_LAMP" to LIVE_LAMP,
        "LIVE_ROAD" to LIVE_ROAD,
        "LIVE_GLOBE" to LIVE_GLOBE,
        "LIVE_LIQUID" to LIVE_LIQUID,
        "LIVE_SHIELD" to LIVE_SHIELD,
        "LIVE_BODY" to LIVE_BODY,
        "PILL_BODY_AGSL" to PILL_BODY_AGSL,
    )

    private val helperDef = Regex("""float\s+(?:fall|power)\s*\([^)]*\)\s*\{[^}]*\}""")
    private val bareCall = Regex("""\b(?:exp|pow)\s*\(""")

    @Test
    fun allLivingProgramsGuardExpAndPowThroughFallAndPower() {
        for ((name, source) in programs) {
            assertTrue("$name must define fall()", source.contains("float fall(float x)"))
            assertTrue("$name must define power()", source.contains("float power(float x,float y)"))
            val helpers = helperDef.findAll(source).toList()
            assertEquals("$name must define fall and power once each", 2, helpers.size)
            val withoutHelpers = helperDef.replace(source, "")
            val bad = bareCall.findAll(withoutHelpers).map { it.value }.toList()
            assertTrue("$name contains unguarded exp(/pow( call(s): $bad", bad.isEmpty())
        }
    }
}
