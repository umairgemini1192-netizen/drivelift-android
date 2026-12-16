package com.drivelift.app.feature.jarvis.harness

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.IOException

class FakeJarvisServicesTest {

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    @Test
    fun driveServiceListsUploadsTracksQuotaAndInjectsFailures() = runBlocking {
        val harness = JarvisTestHarness()
        val payload = "hello-jarvis".toByteArray()

        val uploaded = harness.drive.uploadFile(
            name = "note.txt",
            mimeType = "text/plain",
            bytes = payload,
            parentId = "folder-1",
        ).getOrThrow()

        assertEquals("note.txt", uploaded.name)
        assertEquals(payload.size.toLong(), uploaded.sizeBytes)
        assertEquals(harness.clock.nowMillis(), uploaded.modifiedAtMillis)
        assertArrayEquals(payload, harness.drive.uploadedContent(uploaded.id))

        val listed = harness.drive.listFiles("folder-1").getOrThrow()
        assertEquals(listOf(uploaded), listed)
        assertEquals(listOf<String?>("folder-1"), harness.drive.recordedListCalls)

        val quota = harness.drive.getQuota().getOrThrow()
        assertTrue(quota.usedBytes >= payload.size.toLong())

        harness.drive.nextFailure = IOException("offline")
        assertTrue(harness.drive.listFiles().isFailure)
        // One-shot failure clears after being consumed.
        assertTrue(harness.drive.listFiles().isSuccess)
    }

    @Test
    fun homeServiceListsAndTogglesDevicesAndHandlesUnknownIds() = runBlocking {
        val harness = JarvisTestHarness()
        harness.home.seedDevice(
            JarvisHomeDevice(
                id = "light-1",
                name = "Desk Lamp",
                room = "Office",
                kind = JarvisHomeDeviceKind.LIGHT,
                isOn = false,
            ),
        )

        assertEquals(1, harness.home.listDevices().getOrThrow().size)

        val toggled = harness.home.setDevicePower("light-1", true).getOrThrow()
        assertTrue(toggled.isOn)
        assertEquals(listOf("light-1" to true), harness.home.recordedCommands)

        val missing = harness.home.setDevicePower("missing", true)
        assertTrue(missing.isFailure)
    }

    @Test
    fun speechServiceUsesQueuedTranscriptsAndRecordsTts() = runBlocking {
        val harness = JarvisTestHarness()
        harness.speech.enqueueTranscript(
            Result.success(JarvisSpeechResult("turn on desk lamp", 0.91f)),
        )

        val first = harness.speech.transcribeOnce("Listening").getOrThrow()
        assertEquals("turn on desk lamp", first.transcript)

        val fallback = harness.speech.transcribeOnce().getOrThrow()
        assertEquals("check my schedule", fallback.transcript)

        harness.speech.speak(JarvisTtsRequest("Done")).getOrThrow()
        assertEquals(listOf(JarvisTtsRequest("Done")), harness.speech.spokenRequests)

        harness.speech.stopSpeaking()
        assertEquals(1, harness.speech.stopCount)
    }

    @Test
    fun cloudAiServiceRespectsAvailabilityAndZeroCostDefault() = runBlocking {
        val harness = JarvisTestHarness()
        assertTrue(harness.cloudAi.isAvailable())

        val req = JarvisAiRequest(prompt = "summarize today")
        val res = harness.cloudAi.complete(req).getOrThrow()
        assertEquals("fake-response:summarize today", res.text)
        assertEquals(0.0, res.estimatedCostUsd, 0.0)
        assertEquals(listOf(req), harness.cloudAi.recordedRequests)

        harness.cloudAi.available = false
        assertFalse(harness.cloudAi.isAvailable())
        assertTrue(harness.cloudAi.complete(req).isFailure)
    }

    @Test
    fun weatherServiceStampsSnapshotWithFakeClock() = runBlocking {
        val harness = JarvisTestHarness()
        harness.clock.advanceByHours(3L)

        val snap = harness.weather.currentWeather("Islamabad").getOrThrow()
        assertEquals("Islamabad", snap.locationName)
        assertEquals(harness.clock.nowMillis(), snap.observedAtMillis)
        assertEquals(listOf<String?>("Islamabad"), harness.weather.recordedQueries)

        harness.weather.nextFailure = IOException("timeout")
        assertTrue(harness.weather.currentWeather().isFailure)
    }
}
