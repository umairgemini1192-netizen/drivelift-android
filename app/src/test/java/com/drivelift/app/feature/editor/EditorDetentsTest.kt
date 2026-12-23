package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Unit tests for haptic detents, aspect crop rectangles, Apply-to-all edits, and crop draft persistence. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class EditorDetentsTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "clip.mp4", 20 * s, 1_000L, 5L)

    @Test
    fun detentsSnapAndSignalEntryOnce() {
        assertEquals(100 to true, EditorDetents.speed(102, previous = 92))
        assertEquals(100 to false, EditorDetents.speed(101, previous = 100))
        assertEquals(125 to false, EditorDetents.speed(125, previous = 120))

        assertEquals(0f to true, EditorDetents.rotation(1.5f, previousDeg = 5f))
        assertEquals(0f to false, EditorDetents.rotation(1.2f, previousDeg = 0f))
        assertEquals(90f to true, EditorDetents.rotation(89f, previousDeg = 82f))
        assertEquals(180f to true, EditorDetents.rotation(178.5f, previousDeg = 170f))
        assertEquals(270f to true, EditorDetents.rotation(271.5f, previousDeg = 265f))
        assertEquals(270f to false, EditorDetents.rotation(271.0f, previousDeg = 270f))
        assertEquals(-270f to true, EditorDetents.rotation(-268.5f, previousDeg = -260f))

        assertEquals(0f, EditorDetents.roundTenth(-0.04f), 0f)
        assertEquals("0.0°", EditorDetents.formatDegrees(-0.04f))
        assertEquals("22.5°", EditorDetents.formatDegrees(22.54f))
        assertTrue(EditorDetents.isRotationDetent(270f))
        assertFalse(EditorDetents.isRotationDetent(1.4f))

        // Typing exact angles never snaps to 0/90/180/270.
        assertEquals(1.2f, EditorDetents.parseExactAngle("1.2", -180f, 360f)!!, 0.001f)
        assertEquals(89.3f, EditorDetents.parseExactAngle("89.3°", -180f, 360f)!!, 0.001f)
        assertEquals(45f, EditorDetents.parseExactAngle("70", -45f, 45f)!!, 0.001f)

        assertEquals(0f to true, EditorDetents.color(0.02f, previous = 0.2f))
        assertEquals(0f to false, EditorDetents.color(-0.01f, previous = 0f))
        assertEquals(0.4f to false, EditorDetents.color(0.4f, previous = 0.3f))
    }

    @Test
    fun cropAspectRectsFitInsideUnitSquare() {
        val portraitFromWide = EditorDetents.cropForAspect(CropAspect.RATIO_9_16, sourceAspect = 16f / 9f, currentRotationDeg = 3f)
        assertEquals(0f, portraitFromWide.top, 0.001f)
        assertEquals(1f, portraitFromWide.bottom, 0.001f)
        assertTrue(portraitFromWide.right - portraitFromWide.left < 0.4f)
        assertEquals(3f, portraitFromWide.rotationDeg, 0.001f)

        val square = EditorDetents.cropForAspect(CropAspect.RATIO_1_1, sourceAspect = 16f / 9f)
        assertTrue(square.left > 0.1f && square.right < 0.9f)
        assertEquals(0f, square.top, 0.001f)
    }

    @Test
    fun applyToAllColorSpeedAndCropAreSingleUndoableEditsAndSurviveDraft() {
        var session = EditorSession.open(EditorProject.startingWith("p1", "clip.mp4", media))
            .seek(10 * s)
            .split()
        val firstId = session.project.mainTrack.clips.first().id
        val secondId = session.project.mainTrack.clips.last().id
        session = session.selectAt(2 * s).setClipColor(ClipColor(brightness = 0.3f, contrast = -0.1f, saturation = 0.2f))
        session = session.applyColorToAll()
        assertEquals(0.3f, session.project.clip(secondId)!!.color.brightness, 0.001f)
        session = session.undo()
        assertEquals(ClipColor.NONE, session.project.clip(secondId)!!.color)

        session = session.selectAt(2 * s).setClipSpeed(150).applySpeedToAll()
        assertEquals(150, session.project.clip(firstId)!!.speedHundredths)
        assertEquals(150, session.project.clip(secondId)!!.speedHundredths)
        session = session.undo()
        assertEquals(100, session.project.clip(secondId)!!.speedHundredths)

        val crop = ClipCrop(left = 0.1f, top = 0.0f, right = 0.9f, bottom = 1.0f, rotationDeg = -4.5f, aspect = CropAspect.RATIO_4_3)
        session = session.setClipCrop(crop)
        val roundTripped = EditorDraftCodec.decode(EditorDraftCodec.encode(session.project))!!
        assertEquals(crop, roundTripped.clip(firstId)!!.crop)
        assertFalse(roundTripped.clip(firstId)!!.crop.isNone)
    }
}
