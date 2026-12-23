package com.drivelift.app.feature.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies that exporting a Part (`selectionOnly = true`) preserves the exact same picture edits
 * as exporting Whole: transforms, crop, color, speed, per-property and legacy keyframes, overlay
 * layers, titles, dissolves, and audio/gap alignment, all shifted so the exported range starts at 0.
 *
 * Before this fix, `VideoEditor.kt` forced `layers = null` on Part exports, dropping every edit.
 */
class EditorPartExportTest {
    private val s = EditorTime.SECOND_US
    private val media = EditorMedia("m1", "content://media/1", "source.mp4", 30 * s, 10_000L, 1L, aspect = 16f / 9f)

    @Test
    fun markedRangePreservesTransformsCropColorSpeedKeyframesLayersTitlesAndDissolves() {
        val base = EditorProject.startingWith("p1", "source.mp4", media)
        val mainClip = base.mainTrack.clips.single().copy(
            transform = ClipTransform(scale = 1.4f, x = 0.08f, y = -0.05f, rotationDeg = 12f, opacity = 0.85f),
            crop = ClipCrop(left = 0.1f, top = 0.05f, right = 0.9f, bottom = 0.95f, rotationDeg = 2.5f, aspect = CropAspect.RATIO_16_9),
            color = ClipColor(brightness = 0.15f, contrast = 0.2f, saturation = -0.1f),
            propertyKeys = listOf(
                PropertyKey(5 * s, KeyframeProperty.SCALE, 1.2f, ease = KeyframeEase.SMOOTH),
                PropertyKey(15 * s, KeyframeProperty.SCALE, 1.8f, ease = KeyframeEase.EASE),
                PropertyKey(25 * s, KeyframeProperty.SCALE, 2.2f, ease = KeyframeEase.HOLD),
                PropertyKey(5 * s, KeyframeProperty.POSITION, -0.1f, 0.05f, KeyframeEase.SMOOTH),
                PropertyKey(25 * s, KeyframeProperty.POSITION, 0.1f, -0.05f, KeyframeEase.SMOOTH),
            ),
        )
        val overlayClip = EditorClip(
            id = "o1",
            mediaId = "m1",
            sourceInUs = 2 * s,
            sourceOutUs = 12 * s,
            startUs = 8 * s,
            transform = EditorLayers.PIP,
            color = ClipColor(brightness = -0.1f),
            propertyKeys = listOf(
                PropertyKey(2 * s, KeyframeProperty.OPACITY, 0.2f),
                PropertyKey(12 * s, KeyframeProperty.OPACITY, 1.0f),
            ),
        )
        val titles = listOf(
            EditorTitle("t-before", 2 * s, 8 * s, "Before"),
            EditorTitle("t-straddle-start", 8 * s, 13 * s, "Start"),
            EditorTitle("t-inside", 12 * s, 17 * s, "Inside", secondText = "Urdu"),
            EditorTitle("t-straddle-end", 18 * s, 24 * s, "End"),
            EditorTitle("t-after", 22 * s, 28 * s, "After"),
        )
        val project = base.copy(
            tracks = listOf(
                base.mainTrack.copy(clips = listOf(mainClip)),
                EditorTrack("V2", TrackKind.OVERLAY, clips = listOf(overlayClip)),
            ),
            titles = titles,
            mark = TimeRange(10 * s, 20 * s),
        )
        val session = EditorSession(EditorHistory(project), tool = EditorTool.MARK)

        val wholePlan = session.exportLayerPlan(selectionOnly = false)
        val partPlan = session.exportLayerPlan(selectionOnly = true)
        assertNotNull("Whole plan must exist for edited project", wholePlan)
        assertNotNull("Part plan must exist for edited marked range", partPlan)
        wholePlan!!
        partPlan!!

        assertEquals(10 * s, partPlan.project.durationUs)
        assertEquals(listOf(ExportPiece(media.uri, 10 * s, 20 * s, color = mainClip.color, clipId = mainClip.id, crop = mainClip.crop)), partPlan.main)
        assertEquals(partPlan.main, session.exportPieces(selectionOnly = true))

        // Input 0 is overlay V2, input 1 is main V1.
        val overlayIdx = 0
        val mainIdx = 1
        assertEquals(listOf(false, true), partPlan.layers.single().map { it.isGap })
        assertEquals(8 * s, partPlan.layers.single()[0].durationUs)
        assertEquals(2 * s, partPlan.layers.single()[1].durationUs)

        // Compare keyframes, transform, crop, and overlay at multiple moments against Whole at (10s + tOut).
        for (tOut in listOf(0L, 2_500_000L, 5 * s, 7_500_000L, 9_900_000L)) {
            val wholeT = 10 * s + tOut
            val expectedMain = wholePlan.pictureAt(mainIdx, wholeT)
            val actualMain = partPlan.pictureAt(mainIdx, tOut)
            assertEquals("main scale at $tOut", expectedMain.scale, actualMain.scale, 1e-4f)
            assertEquals("main x at $tOut", expectedMain.x, actualMain.x, 1e-4f)
            assertEquals("main y at $tOut", expectedMain.y, actualMain.y, 1e-4f)
            assertEquals("main rotation at $tOut", expectedMain.rotationDeg, actualMain.rotationDeg, 1e-4f)
            assertEquals("main opacity at $tOut", expectedMain.opacity, actualMain.opacity, 1e-4f)
            assertEquals("main crop at $tOut", wholePlan.cropAt(mainIdx, wholeT), partPlan.cropAt(mainIdx, tOut))

            val expectedOverlay = wholePlan.pictureAt(overlayIdx, wholeT)
            val actualOverlay = partPlan.pictureAt(overlayIdx, tOut)
            assertEquals("overlay opacity at $tOut", expectedOverlay.opacity, actualOverlay.opacity, 1e-4f)
            assertEquals("overlay scale at $tOut", expectedOverlay.scale, actualOverlay.scale, 1e-4f)

            val expectedTitles = EditorLooks.titlesAt(wholePlan.project, wholeT).map { it.id }
            val actualTitles = EditorLooks.titlesAt(partPlan.project, tOut).map { it.id }
            assertEquals("titles at $tOut", expectedTitles, actualTitles)
        }

        // Verify clamped title ranges shifted cleanly into [0, 10s).
        val byId = partPlan.project.titles.associateBy { it.id }
        assertEquals(setOf("t-straddle-start", "t-inside", "t-straddle-end"), byId.keys)
        assertEquals(0L to 3 * s, byId["t-straddle-start"]!!.let { it.startUs to it.endUs })
        assertEquals(2 * s to 7 * s, byId["t-inside"]!!.let { it.startUs to it.endUs })
        assertEquals(8 * s to 10 * s, byId["t-straddle-end"]!!.let { it.startUs to it.endUs })
    }

    @Test
    fun markedRangePreservesDissolveTransitionAndLegacyKeyframes() {
        val base = EditorProject.startingWith("p2", "source.mp4", media)
        val splitSession = EditorSession.open(base).seek(15 * s).split()
        val left = splitSession.project.mainTrack.clips[0].copy(
            keyframes = listOf(
                TransformKey(0L, ClipTransform(scale = 1.0f)),
                TransformKey(15 * s, ClipTransform(scale = 1.5f)),
            ),
        )
        val right = splitSession.project.mainTrack.clips[1]
        val dissolve = EditorTransition(left.id, right.id, durationUs = 2 * s)
        val project = splitSession.project.copy(
            tracks = listOf(splitSession.project.mainTrack.copy(clips = listOf(left, right))),
            transitions = listOf(dissolve),
            mark = TimeRange(10 * s, 20 * s),
        )
        val session = EditorSession(EditorHistory(project), tool = EditorTool.MARK)

        val wholePlan = session.exportLayerPlan(selectionOnly = false)!!
        val partPlan = session.exportLayerPlan(selectionOnly = true)!!
        assertEquals(10 * s, partPlan.project.durationUs)
        assertEquals(1, partPlan.project.transitions.size)

        for (tOut in listOf(3_500_000L, 4 * s, 4_500_000L, 5 * s, 5_500_000L, 6_500_000L)) {
            val wholeDissolve = EditorLooks.dissolveAt(wholePlan.project, 10 * s + tOut)
            val partDissolve = EditorLooks.dissolveAt(partPlan.project, tOut)
            assertEquals("dissolve presence at $tOut", wholeDissolve != null, partDissolve != null)
            if (wholeDissolve != null && partDissolve != null) {
                assertEquals(wholeDissolve.first.leftClipId, partDissolve.first.leftClipId)
                assertEquals(wholeDissolve.first.rightClipId, partDissolve.first.rightClipId)
                assertEquals("dissolve progress at $tOut", wholeDissolve.second, partDissolve.second, 1e-4f)
            }
        }
        // Legacy keyframes straddling the cut still interpolate identically at tOut = 2.5s (12.5s on Whole).
        val expected = wholePlan.pictureAt(0, 12_500_000L)
        val actual = partPlan.pictureAt(0, 2_500_000L)
        assertEquals(expected.scale, actual.scale, 1e-4f)
    }

    @Test
    fun selectedClipPartExportShiftsEditsLayersAndTitlesToZero() {
        val base = EditorProject.startingWith("p3", "source.mp4", media)
        val split = EditorSession.open(base).seek(10 * s).split().seek(20 * s).split()
        val middle = split.project.mainTrack.clips[1].copy(
            transform = ClipTransform(scale = 1.6f, rotationDeg = -15f),
            crop = ClipCrop(left = 0.05f, right = 0.95f),
            speedHundredths = 200,
        )
        // At 200% speed, 10s of source occupies 5s on the timeline: [10s, 15s).
        val third = split.project.mainTrack.clips[2].copy(startUs = middle.endUs)
        val overlay = EditorClip(
            id = "o-sel",
            mediaId = "m1",
            sourceInUs = 0L,
            sourceOutUs = 4 * s,
            startUs = 11 * s,
            transform = EditorLayers.PIP,
        )
        val project = split.project.copy(
            tracks = listOf(
                split.project.mainTrack.copy(clips = listOf(split.project.mainTrack.clips[0], middle, third)),
                EditorTrack("V2", TrackKind.OVERLAY, clips = listOf(overlay)),
            ),
            titles = listOf(EditorTitle("t-mid", 12 * s, 14 * s, "Mid")),
            selectedClipIds = setOf(middle.id),
        )
        val session = EditorSession(EditorHistory(project))

        val partPlan = session.exportLayerPlan(selectionOnly = true)!!
        assertEquals(5 * s, partPlan.project.durationUs)
        assertEquals(200, partPlan.main.single().speedHundredths)
        assertEquals(ClipTransform(scale = 1.6f, rotationDeg = -15f), partPlan.pictureAt(1, 1 * s))
        assertEquals(ClipCrop(left = 0.05f, right = 0.95f), partPlan.cropAt(1, 1 * s))
        assertEquals(EditorLayers.PIP, partPlan.pictureAt(0, 2 * s))
        assertEquals(ExportLayerPlan.HIDDEN, partPlan.pictureAt(0, 0L))
        assertEquals(listOf("t-mid"), EditorLooks.titlesAt(partPlan.project, 3 * s).map { it.id })
    }

    @Test
    fun partWithNoEditsBehavesIdenticallyToMain() {
        val base = EditorProject.startingWith("p4", "source.mp4", media)
        val session = EditorSession.open(base)
            .chooseTool(EditorTool.MARK)
            .setMarkEdge(EditorHandle.IN, 5 * s)
            .setMarkEdge(EditorHandle.OUT, 12 * s)

        assertNull("Unedited part export must stay on the fast trim path", session.exportLayerPlan(selectionOnly = true))
        assertEquals(listOf(ExportPiece(media.uri, 5 * s, 12 * s)), session.exportPieces(selectionOnly = true))
    }

    @Test
    fun overlayOnlyMarkedRangeExportsWithAlignedGapMainTrack() {
        val base = EditorProject.startingWith("p5", "source.mp4", media)
        val mainClip = base.mainTrack.clips.single().copy(sourceInUs = 0L, sourceOutUs = 5 * s, startUs = 0L)
        val overlay = EditorClip(
            id = "o-only",
            mediaId = "m1",
            sourceInUs = 0L,
            sourceOutUs = 10 * s,
            startUs = 10 * s,
            transform = EditorLayers.PIP,
        )
        val project = base.copy(
            tracks = listOf(
                base.mainTrack.copy(clips = listOf(mainClip)),
                EditorTrack("V2", TrackKind.OVERLAY, clips = listOf(overlay)),
            ),
            mark = TimeRange(12 * s, 18 * s),
        )
        val session = EditorSession(EditorHistory(project), tool = EditorTool.MARK)

        val plan = session.exportLayerPlan(selectionOnly = true)!!
        assertEquals(6 * s, plan.project.durationUs)
        assertTrue(plan.main.all { it.isGap })
        assertEquals(6 * s, plan.main.sumOf { it.durationUs })
        assertTrue(plan.hasOverlays)
        assertEquals(plan.main, session.exportPieces(selectionOnly = true))
        assertEquals(EditorLayers.PIP, plan.pictureAt(0, 2 * s))
    }
}
