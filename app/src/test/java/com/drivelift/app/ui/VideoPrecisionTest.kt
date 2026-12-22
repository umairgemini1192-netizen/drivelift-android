package com.drivelift.app.ui

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Review, the A-B loop and bookmarks (player brief stage 4, rows PR-01 and PR-03 as rules). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VideoPrecisionTest {

    // The brief's walkthrough: skip 4 s, at 0:16 Review loops 0:12 to 0:16.
    @Test
    fun reviewLooksBackTheSkipTimeFromWhereItStarts() {
        assertEquals(LoopRange(12_000L, 16_000L), reviewRange(16_000L, 4))
        // Near the start it begins at zero; at zero there is nothing to look back on.
        assertEquals(LoopRange(0L, 2_000L), reviewRange(2_000L, 4))
        assertNull(reviewRange(0L, 4))
    }

    @Test
    fun theAbLoopNeedsBAfterAAndJumpsBackAtTheEnd() {
        assertNull(abLoop(8_000L, null))
        assertNull(abLoop(12_000L, 8_000L))
        assertNull(abLoop(8_000L, 8_000L))
        val loop = abLoop(8_000L, 12_000L)!!
        assertNull(loopSeekTarget(11_999L, loop))
        assertEquals(8_000L, loopSeekTarget(12_000L, loop))
        assertEquals("A-B 0:08 to 0:12 (4 s)", abLabel(loop))
        // A seek outside pauses the loop; inside does not.
        assertTrue(leavesLoop(20_000L, loop))
        assertTrue(leavesLoop(7_000L, loop))
        assertFalse(leavesLoop(9_000L, loop))
        assertFalse(leavesLoop(9_000L, null))
    }

    @Test
    fun bookmarksStayInOrderSkipTheSameMomentAndSurviveARestart() {
        var marks = emptyList<Long>()
        marks = VideoBookmarks.added(marks, 16_000L)
        marks = VideoBookmarks.added(marks, 4_000L)
        marks = VideoBookmarks.added(marks, 16_100L)
        assertEquals(listOf(4_000L, 16_000L), marks)
        assertEquals("4000,16000", VideoBookmarks.encode(marks))
        assertEquals(listOf(4_000L, 16_000L), VideoBookmarks.decode("16000, 4000,x,-3,4000"))
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        VideoBookmarks.save(context, "drive:abc", marks)
        assertEquals(marks, VideoBookmarks.load(context, "drive:abc"))
        assertTrue(VideoBookmarks.load(context, "drive:other").isEmpty())
        VideoBookmarks.save(context, "drive:abc", emptyList())
        assertTrue(VideoBookmarks.load(context, "drive:abc").isEmpty())
    }

    // Codex on PR #216: a running Review survives a rotation.
    @Test
    fun aRunningReviewIsSavedAndRestored() {
        val r = ReviewSnapshot(16_000L, 1.5f, true, LoopRange(12_000L, 16_000L))
        val saved = with(ReviewSnapshotSaver) { androidx.compose.runtime.saveable.SaverScope { true }.save(r) }!!
        assertEquals(r, ReviewSnapshotSaver.restore(saved))
        assertNull(decodeReviewSnapshot(""))
        assertNull(decodeReviewSnapshot("1|0|true|5|4"))
    }
}
