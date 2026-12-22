# Video editor redesign

**Status:** Design committed before implementation on branch `claude/editor-redesign` (from `main`).
**Owner prompt:** Phone findings on `preview.101`: "Split button is too far, mark in & mark out should be more simple ... the editor went too complex." Vault video editing works and must keep working.

## 1. Goals and constraints

- Make the main editor screen simple enough for everyday trimming, splitting, and deleting with one thumb.
- Keep every existing capability reachable without removing features; move advanced controls into one **More** sheet.
- Keep Vault mode (decrypt in memory, export encrypted back to the vault, drafts/Compare/PiP off) and Drive mode (free-space check, mobile-data prompt, download first with shared `DotArcGauge`, export to `Movies/DriveLift`, Move to Drive back to source folder) working identically.
- Fit cleanly at 1.5x font scale and on a 320 dp wide phone without clipping labels or hiding buttons.
- Zero changes outside the editor (Dynamic Island, player outside editor, and other screens stay untouched).

## 2. New main screen layout

Top to bottom in portrait (in landscape, Preview + status sit on the left column and Timeline + main bars sit on the right column):

1. **Header** (`Done`, title + draft/vault status, `Undo`, `Export`)
   - Shows `Draft saved` / `Saving draft` / `Draft not saved, trying again` for normal and Drive videos, and `Vault mode, drafts not saved` in Vault mode.
   - Stacks onto two rows when `!landscape` and either `fontScale >= Tokens.STACK_AT_FONT_SCALE` (1.3x) or width `< Tokens.COMPACT_WIDTH_DP` (360 dp).
   - `Redo` moves into the **More** sheet so the header stays uncluttered.
2. **Preview monitor** (`EditorMonitor` with layer, dissolve, title, and live trim-edge previews).
3. **Status strip**
   - Timecode (`00:00 / 00:30`) using tabular numerals.
   - Contextual range line (`Range 00:05 to 00:12 · 7s`) only when a range is active, or live trim readout (`Start 00:05 · End 00:12 · Duration 7s`) while dragging a clip end.
   - Action/refusal message only when present.
4. **Timeline** (`Tokens.EditorTimelineHeight`)
   - Fixed center `I` playhead, pinch-to-zoom, horizontal drag-scrub, tap-to-select clip, long-press multi-select.
   - Direct drag handles are always visible on the active clip's start and end edges when no range is active, or on the active range's start and end edges when a range is active.
5. **Primary thumb-reach row** (`FlowRow`, centered)
   - **Play / Pause** (lead `FilledTonalButton`).
   - **Split** (immediately beside Play, cuts at the playhead).
   - **Delete** (removes the tapped clip or active range and closes the gap).
   - **More** (opens the single `EditorMoreSheet`).
6. **Range row** (`FlowRow`, centered)
   - **Start here** (sets range start at the playhead).
   - **End here** (sets range end at the playhead).
   - **Clear** (shown only when a range is active).
   - The old **Mark range**, **Mark in**, and **Mark out** buttons are removed from the UI.

Large-text and compact-width rules:

- All editor buttons enforce `Modifier.heightIn(min = Tokens.TouchTarget)` (48 dp) and use compact `PaddingValues(horizontal = Tokens.Medium, vertical = Tokens.Small)`.
- Action rows use `FlowRow` so buttons wrap instead of overflowing or clipping horizontally.
- Button labels omit `maxLines = 1` so multi-word labels wrap cleanly at 1.5x font scale.

## 3. Trim and delete flow

- **Direct clip trim:** Drag either edge handle on the timeline to shorten or lengthen the clip with live edge-frame preview. Releasing commits one Undo step.
- **Range trim / selection:** Scrub to the start point and tap **Start here**, scrub to the end point and tap **End here**. Drag either range handle on the timeline to fine-tune, or tap **Clear** to dismiss the range.
- **Delete and Undo:**
  - With a range active (`Start here` / `End here`), **Delete** removes that range and closes the gap (ripple delete).
  - With no range active, tap a clip on the timeline and tap **Delete** to remove it and close the gap.
  - **Undo** restores the previous state (and the cyan range highlight only draws when a range is actively open, so Undo never leaves a confusing orphan highlight).
  - Deleting the last remaining clip is still refused with a plain message.

## 4. What moves into More

All non-essential tools live inside one `ModalBottomSheet` (**More tools**) organized into scrollable sections with live tabular summaries. Nothing is removed, only moved:

| Section | Controls moved from main screen |
| --- | --- |
| Speed and slow motion | Presets (`0.05x` to `2.00x`), fine speed (`-0.10x`, `-0.01x`, `+0.01x`, `+0.10x`), ramps (`No ramp`, `Ease in`, `Ease out`, `In and out`), `Smooth slow motion` |
| Compare | `Compare with another video` (hidden in Vault mode; saves draft, exits editor, and launches shared Compare picker + `VideoCompareView`) |
| Color | `Darker`, `Brighter`, `Less contrast`, `More contrast`, `Less color`, `More color`, `Reset color` |
| Titles | `Add title`, `Edit title`, `Remove title`, title chips (opens `EditorTitleDialog`) |
| Dissolve | `Dissolve 0.5s`, `1.0s`, `1.5s`, `2.0s`, `Remove dissolve` |
| Picture and layers | `Smaller`, `Bigger`, `Left`, `Right`, `Up`, `Down`, `Turn left 1°`, `Turn right 1°`, `Turn 90°`, `Fainter`, `Stronger`, `Add keyframe`, `Remove keyframe`, `Reset picture`, `Paste as picture in picture`, `Add layer`, `Remove empty layer`, `Pick V1` / `Pick V2`... |
| Clip and history | `Redo`, `Back a frame`, `Forward a frame`, `Copy`, `Paste insert`, `Paste overwrite`, `Cut`, `Duplicate`, `Lift`, `Group`, `Ungroup` |
| Fine trim and markers | `Trim`, `Roll`, `Slip`, `Slide`, `Start`, `End`, `-1s`, `+1s`, `-1 frame`, `+1 frame`, `Type time`, `Add marker`, `Previous marker`, `Next marker`, `Remove marker`, `Snap`, `Lock track` |

## 5. Reused parts and new code

Reused without duplication:

- **Player and media engine:** `VideoPlayer` and shared `ExoPlayer` (`ui/DriveVideo.kt`).
- **Compare:** `VideoCompareView` (`ui/VideoCompare.kt`) and the existing picker launcher in `DriveVideo.kt`.
- **Editor engine:** `EditorSession`, `EditorEdits`, `EditorFineEdits`, `EditorLayers`, `EditorLooks`, `EditorLookRender`, `EditorRamps`, `EditorPlayback`, `EditorHistory`, `EditorDraftStore`, and `EditorTime` (`feature/editor/`).
- **Export and publishing:** `ClipExporter` and `saveClipToMovies` (`ui/VideoClip.kt`), `EditorExportDialog`, and `DotArcGauge` (`ui/Glass.kt`).
- **Drive flow:** `AppViewModel.downloadDriveFileToCache`, `DriveVideoEdit.kt` helpers, and Transfers queue (`AppViewModel.startFileTransfer`).
- **Vault flow:** `VaultMediaDataSource`, encrypted `VaultStore.import`, and `ClipTempStore` (`feature/vault/` and `ui/VideoClip.kt`).
- **Sheet pattern and styling:** Material 3 `ModalBottomSheet` (same pattern as `DestinationSheet.kt` and `PhoneFolderSheet.kt`), `ui/Tokens.kt`, and `ui/Theme.kt`.

New composable:

- `EditorMoreSheet` in `ui/VideoEditor.kt`, built directly on Material 3 `ModalBottomSheet`. No new player, uploader, exporter, gauge, or token file is created.
