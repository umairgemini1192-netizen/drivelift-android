package com.drivelift.app.feature.cockpit

import com.drivelift.app.feature.cockpit.hardware.BatteryChargeStatus
import com.drivelift.app.feature.cockpit.hardware.BatteryDetails
import com.drivelift.app.feature.cockpit.hardware.BatteryHeatModel
import com.drivelift.app.feature.cockpit.hardware.BatteryPlug
import com.drivelift.app.feature.cockpit.hardware.HeatEstimateInputs
import com.drivelift.app.feature.cockpit.hardware.HeatRiseLogState
import com.drivelift.app.feature.cockpit.hardware.HeatSourceKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unit tests for "Why is it hot?" parsers, honest estimates, and >40 C rise logging. */
// Robolectric: the rise log round-trips through org.json, which the plain JVM only stubs.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BatteryHeatDiagnosticsTest {
    private val sampleBattery = BatteryDetails.Unknown.copy(
        percent = 65,
        status = BatteryChargeStatus.CHARGING,
        plug = BatteryPlug.WIRELESS,
        currentMilliAmps = 2_800,
        voltageMilliVolts = 4_400,
        temperatureTenthsC = 412,
    )

    @Test
    fun parsesTopAndCpuInfoOutputs() {
        val top = """
            Tasks: 312 total, 2 running
              PID USER         PR  NI VIRT  RES  SHR S[%CPU] %MEM     TIME+ ARGS
             4123 u0_a211      20   0 15G  410M 200M R 84.5   3.4   4:12.11 com.example.camera
             4999 u0_a188      20   0 12G  210M 100M S 31.2   1.7   1:02.00 com.example.maps
             5001 shell        20   0  1G   10M   5M R  5.0   0.1   0:00.05 top -b -n 1 -m 15
             5010 u0_a100      20   0  1G   10M   5M S  0.0   0.1   0:00.00 com.example.idle
        """.trimIndent()
        val parsedTop = BatteryHeatModel.parseTopCpuUsers(top) { proc ->
            if (proc == "com.example.camera") "Camera" else proc
        }
        assertEquals(2, parsedTop.size)
        assertEquals("Camera", parsedTop[0].label)
        assertEquals(84.5f, parsedTop[0].cpuPercent, 0.01f)
        assertEquals("com.example.maps", parsedTop[1].processName)

        val cpuInfo = """
            Load: 8.1 / 7.2 / 6.0
              42.3% 1200/com.example.video: 30% user + 12.3% kernel
              11.0% 2400/system_server: 8% user + 3% kernel
        """.trimIndent()
        val parsedInfo = BatteryHeatModel.parseTopCpuUsers(cpuInfo)
        assertEquals(2, parsedInfo.size)
        assertEquals("com.example.video", parsedInfo[0].processName)
        assertEquals(42.3f, parsedInfo[0].cpuPercent, 0.01f)
    }

    @Test
    fun parsesThermalServiceTemperatures() {
        val output = """
            Current temperatures from HAL:
              Temperature{mValue=41.2, mType=2, mName=battery, mStatus=2}
              Temperature{mValue=54.8, mType=0, mName=cpu-big, mStatus=3}
              Temperature{mValue=45.0, mType=3, mName=skin, mStatus=2}
              Temperature{mValue=52.1, mType=0, mName=cpu-big, mStatus=2}
              Temperature{mValue=999.0, mType=0, mName=bogus, mStatus=0}
        """.trimIndent()
        val sensors = BatteryHeatModel.parseThermalSensors(output)
        assertEquals(3, sensors.size)
        assertEquals("CPU", sensors[0].type)
        assertEquals("cpu-big", sensors[0].name)
        assertEquals(54.8f, sensors[0].celsius, 0.01f)
        assertEquals("Severe", sensors[0].status)
        assertEquals("Skin", sensors[1].type)
        assertEquals("Battery", sensors[2].type)
    }

    @Test
    fun estimateIsAlwaysLabelledAsEstimateAndListsAllSignals() {
        val inputs = HeatEstimateInputs(
            battery = sampleBattery,
            openAppPackage = "com.example.maps",
            openAppLabel = "Maps",
            brightnessPercent = 88,
            weakSignalDetail = "Weak 5G signal",
            activeDriveLiftJobs = listOf("Drive upload", "Video export"),
        )
        val diagnosis = BatteryHeatModel.buildEstimateDiagnosis(inputs, nowMs = 1_000L)
        assertEquals(HeatSourceKind.ESTIMATE, diagnosis.source)
        assertTrue(diagnosis.badgeLabel.contains("Estimate", ignoreCase = true))
        val titles = diagnosis.estimateFactors.map { it.title }.joinToString(" | ")
        assertTrue(titles.contains("Open app: Maps"))
        assertTrue(titles.contains("Wireless charger"))
        assertTrue(titles.contains("Screen brightness: 88%"))
        assertTrue(titles.contains("Weak 5G signal"))
        assertTrue(titles.contains("Drive upload"))
        assertTrue(titles.contains("Video export"))

        val measured = BatteryHeatModel.buildMeasuredDiagnosis(
            cpuOutput = "40.0% 100/com.example.camera: 40% user",
            thermalOutput = "Temperature{mValue=44.5, mType=3, mName=skin, mStatus=2}",
            nowMs = 2_000L,
        )
        assertEquals(HeatSourceKind.MEASURED, measured.source)
        assertTrue(measured.badgeLabel.contains("Measured", ignoreCase = true))
    }

    @Test
    fun logsRisesAbove40CWithHysteresisRepeatOffendersAndJsonRoundTrip() {
        val coolInputs = HeatEstimateInputs(
            battery = BatteryDetails.Unknown,
            openAppPackage = "com.example.camera",
            openAppLabel = "Camera",
            brightnessPercent = 85,
            weakSignalDetail = null,
            activeDriveLiftJobs = emptyList(),
        )
        var log = HeatRiseLogState()
        log = BatteryHeatModel.onBatteryReading(log, nowMs = 1_000L, tempTenthsC = 385, inputs = coolInputs)
        assertNull(log.active)
        assertTrue(log.episodes.isEmpty())

        // Cross 40.0 C -> starts episode
        log = BatteryHeatModel.onBatteryReading(log, nowMs = 2_000L, tempTenthsC = 402, inputs = coolInputs)
        assertNotNull(log.active)
        assertEquals(402, log.active!!.peakTenthsC)

        // 39.5 C stays active (hysteresis below 40.0 C, above 39.0 C)
        log = BatteryHeatModel.onBatteryReading(
            log,
            nowMs = 3_000L,
            tempTenthsC = 395,
            inputs = coolInputs.copy(activeDriveLiftJobs = listOf("Video export")),
        )
        assertNotNull(log.active)
        assertTrue("DriveLift: Video export" in log.active!!.culprits)

        // Higher peak recorded
        log = BatteryHeatModel.onBatteryReading(log, nowMs = 4_000L, tempTenthsC = 421, inputs = coolInputs)
        assertEquals(421, log.active!!.peakTenthsC)

        // Drop below 39.0 C closes episode
        log = BatteryHeatModel.onBatteryReading(log, nowMs = 5_000L, tempTenthsC = 389, inputs = coolInputs)
        assertNull(log.active)
        assertEquals(1, log.episodes.size)

        // Second rise with Camera again makes Camera the top repeat offender
        log = BatteryHeatModel.onBatteryReading(log, nowMs = 6_000L, tempTenthsC = 405, inputs = coolInputs)
        log = BatteryHeatModel.onBatteryReading(log, nowMs = 7_000L, tempTenthsC = 380, inputs = coolInputs)

        val restored = BatteryHeatModel.fromJson(BatteryHeatModel.toJson(log))
        assertEquals(2, restored.episodes.size)
        val offenders = BatteryHeatModel.repeatOffenders(restored)
        assertEquals("Camera", offenders[0].name)
        assertEquals(2, offenders[0].count)
        assertEquals(421, offenders[0].maxPeakTenthsC)
    }
}
