# Video editor checklist

Owner request, 20 December 2026: a precise trimmer, copy and paste on the timeline like CapCut, and a clip exporter. The brief (DriveLift_Advanced_Video_Editor_Claude.md) was approved with four changes by the owner ("Go with all four"): no outside review gate (CI and Codex, or Claude when Codex has no credits); Media3 upgraded first in its own change; stages 1 to 5 built in order, stages 6 and 7 kept here and not built now; one APK after stages 1 and 2.

Nothing below counts as device verified until it works on the owner's Pixel 8 Pro.

## Capability matrix

| Capability | State | Where |
| --- | --- | --- |
| Project time model in microseconds, start-inclusive ranges, clips as references | Built, unit tested | `feature/editor/EditorModel.kt` (stage 1) |
| Split, copy range or clips, paste insert, paste overwrite, ripple delete, lift, trim, duplicate | Built, unit tested (ED-01 to ED-04) | `feature/editor/EditorEdits.kt` (stage 1) |
| Undo and redo, no empty steps | Built, unit tested | `feature/editor/EditorHistory.kt` (stage 1) |
| ±1 s keeping fractions, ±1 frame on real frame times, typed timecode | Built, unit tested | `feature/editor/EditorTime.kt` (stage 1) |
| Editor screen: header, monitor, transport, timeline with fixed I playhead, ruler (1 s ticks, 5 s majors), thumbnails, mark and trim handles, step buttons, typed time, action bar | Built, Robolectric tested; device check pending | `ui/VideoEditor.kt` (stage 2) |
| Preview of the main strip through the shared player (one clipped item per clip) | Built; device check pending | `VideoEditorHost` (stage 2) |
| Drafts saved after each edit, last good draft kept, Resume draft | Built, Robolectric tested; device check pending | `feature/editor/EditorDrafts.kt` (stage 2) |
| Export whole timeline and export selected part (clip exporter) as new videos in Movies/DriveLift | Built; decoded output check on a phone pending | `ClipExporter.startPieces` (stage 2) |
| Roll, slip, slide, lift with gaps, groups, markers, snapping, track targeting and locking (model) | Built, unit tested (ED-05) | `feature/editor/EditorFineEdits.kt` (stage 3a) |
| Stage 3 on screen: Trim, Roll, Slip and Slide modes, Lift, groups (long press adds to the selection), markers on the ruler with Previous and Next, Snap, Lock track, screen reader actions on the timeline | Built, Robolectric tested; device check pending | `ui/VideoEditor.kt` (stage 3b) |
| Gaps left by Lift: preview plays a muted stand-in behind black; export renders black with silence | Built; preview unit tested, export pending a decoded check on a phone | `feature/editor/EditorPlayback.kt`, `ClipExporter.startPieces` (stage 3b) |
| Overlay tracks (V2 and up), picture in picture, scale, position, rotation and opacity with keyframes kept in source time (model) | Built, unit tested (ED-15 and ED-16 at model level) | `feature/editor/EditorLayers.kt` (stage 4a) |
| Stage 4 on screen: Picture tool (bigger, smaller, move, turn by 1° or 90°, fainter, stronger, keyframes, reset), Paste as picture in picture, Add and Remove layer, layer rows on the timeline with keyframe dots | Built, Robolectric tested; device check pending | `ui/VideoEditor.kt` (stage 4b) |
| Stage 4 in the picture: the main strip's settings move the monitor; layers show over it from their nearest timeline frame (a placement guide); a whole-video export composites every frame through Media3's compositor with layer sound removed | Built; preview and export pending a decoded check on a phone (ED-06, ED-15) | `EditorLayerPreview`, `ClipExporter.startPieces` with `ExportLayerPlan` (stage 4b) |
| Speed 0.05x to 2.00x in hundredths (all 196 settings), color, titles with a second language line, dissolves at cuts (model) | Built, unit tested (ED-13, model half of ED-07 and ED-16) | `feature/editor/EditorLooks.kt` (stage 5a) |
| Stage 5 on screen and in the picture: speed selector (0.05x to 2.00x in hundredths), color controls, bilingual titles (incl. Urdu and Arabic RTL), cut dissolves, shared render helpers for preview and export, effect order | Built, unit and Robolectric tested; device check pending | `feature/editor/EditorLookRender.kt`, `ui/VideoEditor.kt`, `ui/VideoClip.kt` (stage 5b) |
| Speed curves (ramps) and smooth slow motion with frame blending (§7A, §7B) | Options written for Umair decision; not built | `docs/EDITOR_STAGE5C_OPTIONS.md` (stage 5c) |
| Masks, tracking, stabilization, scopes, proxies, nested sequences, multicamera | On the list, not built now (owner decision) | stage 6 |
| Full export options (aspect, codec, bitrate, HDR), profiling, cross-device regression | On the list, not built now (owner decision) | stage 7 |

## Known limits of stage 2

- Cut and Delete close the gap; Lift (stage 3) leaves one. Roll, Slip and Slide use the step buttons and typed times; only Trim has drag handles.
- Times given to Media3 are rounded to whole milliseconds at that boundary (preview and export); the project keeps microseconds.
- A rotation while the editor is open closes it; the draft is kept and Resume draft reopens it.
- Sound: the main strip's own sound only, as the brief requires; there are no other tracks yet.

## Known limits of stage 4

- The preview draws layers from the nearest of the timeline's 24 frames per video, as a guide for placing them; the exported video renders every frame.
- Layers and picture settings render in a whole-video export. "Selected part only" exports the plain main strip.
- The compositor's direction for turns and its input order have not been checked on a phone yet (ED-15).

## Known limits of stage 5b

- On Android 11 (API 30), where `RenderEffect` is unavailable, the editor previews main-strip color through Media3's `ExoPlayer.setVideoEffects` (`RgbMatrix`) using the same `EditorLookRender.openGlRgbMatrix` math as export whenever a main-strip clip has color adjustments (untested on an Android 11 device). Android 12+ applies `RenderEffect` directly on the monitor.
- Cut dissolves cross-fade across the cut using the incoming clip's start frame and outgoing clip's end frame (exact same formula in preview and export), keeping timeline length unchanged and audio cut cleanly at the cut without requiring extra handles outside clip bounds.
- Effect order is speed, then color, then picture transform and opacity, then fixed frame size, then dissolves, then titles.

- The preview draws layers from the nearest of the timeline's 24 frames per video, as a guide for placing them; the exported video renders every frame.
- Layers and picture settings render in a whole-video export. "Selected part only" exports the plain main strip.
- The compositor's direction for turns and its input order have not been checked on a phone yet (ED-15).
