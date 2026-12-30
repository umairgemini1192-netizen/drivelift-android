package com.drivelift.app

import com.drivelift.app.feature.savelink.SaveProgress
import com.drivelift.app.transfer.LiveProgress
import com.drivelift.app.transfer.StandstillWatch
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** An old speed must not stay on show when the connection freezes. */
@OptIn(ExperimentalCoroutinesApi::class)
class StandstillWatchTest {
    private val time = TestScope()
    private val watch = StandstillWatch(quietMs = 5_000L, scope = time)
    private var still = 0

    @After
    fun clear() {
        LiveProgress.state.value = LiveProgress.State()
        SaveProgress.state.value = SaveProgress.State()
    }

    private fun pass(ms: Long) {
        time.advanceTimeBy(ms)
        time.runCurrent()
    }

    @Test
    fun itSpeaksOnceAndOnlyWhenNothingMoves() {
        repeat(40) {
            watch.moved { still++ }
            pass(400L)
        }
        assertEquals("data moves", 0, still)
        pass(5_000L)
        assertEquals("it froze", 1, still)
        pass(120_000L)
        assertEquals("and it does not repeat", 1, still)
        watch.moved { still++ }
        watch.stop()
        pass(10_000L)
        assertEquals("the file is over", 1, still)
    }

    @Test
    fun aFrozenUploadHasNoSpeedAndTheNextByteEndsThat() {
        val seen = LiveProgress.State(LiveProgress.Phase.UPLOADING, 4L, sent = 620L, total = 1_000L, bytesPerSec = 90L, batchBytesPerSec = 80L)
        LiveProgress.state.value = seen
        LiveProgress.tellStill(seen)
        assertTrue(LiveProgress.state.value.isStill)
        assertEquals(0L, LiveProgress.state.value.bytesPerSec + LiveProgress.state.value.batchBytesPerSec)
        assertEquals("it keeps its place", 620L, LiveProgress.state.value.sent)
        val next = seen.copy(sent = 640L)
        LiveProgress.state.value = next
        LiveProgress.tellStill(seen)
        assertEquals("a check that comes too late changes nothing", next, LiveProgress.state.value)
        LiveProgress.state.value = seen.copy(sent = 1_000L)
        LiveProgress.tellStill(LiveProgress.state.value)
        assertFalse("all of it is sent, and Drive takes its time", LiveProgress.state.value.isStill)
        assertEquals(0L, LiveProgress.state.value.bytesPerSec)
    }

    @Test
    fun aFrozenDownloadHasNoSpeedAndNoTimeLeft() {
        val seen = SaveProgress.State(9L, "clip.mp4", bytes = 10L, total = 48L, bytesPerSecond = 5L, secondsLeft = 8L)
        SaveProgress.state.value = seen
        SaveProgress.tellStill(seen)
        assertEquals(seen.copy(bytesPerSecond = 0L, secondsLeft = -1L, isStill = true), SaveProgress.state.value)
    }
}
