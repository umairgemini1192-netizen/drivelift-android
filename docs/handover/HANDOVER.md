# DriveLift hand-over for Antigravity (written 20 December 2026, ~19:30 UTC)

**Claude Stance for Umair:** The editor is in a good state to hand over. Stages 1 to 4b are on main (stage 4b, picture in picture and layers, merged as `93e992e` after 18 Codex findings were fixed and Codex gave a clean receipt). Stage 5a's model is written on a branch with no PR. None of stages 3 to 5 has been tested on a phone, and the layer export rests on Media3 behaviour that only a phone run can confirm (see "Known risks"). I would phone-test preview.98 and the stage 4b build before adding anything.

## 1. Where main stands
- main latest: `fb56276` (merge of PR #233, vault gauge). Before it `93e992e` (PR #232, editor stage 4b), all four main checks green there, launch smoke included. Version in `app/build.gradle.kts`: versionCode 90, versionName `1.0.0-preview.98`. The last APK released is preview.98 (main `c3ad645` at release time; later merges are code only, no version bump).
- Repo: `umairgemini1192-netizen/drivelift-android`. CI: CircleCI project `circleci/7LCNmcF1N66T983atTpVfF/JRsbFK29pkeEHRjQMvZv8J`.
- No PR of mine is open. Nothing is half done on main.

## 2. Phone-test findings (from Umair, preview.98) — handle these first
1. **Vault to Drive had no gauge arc.** The vault's moving card (`VaultMoveCard` in `feature/vault/ui/VaultScreen.kt`) drew a plain `LinearProgressIndicator`, while Transfers and the Downloader use the shared `DotArcGauge` (`ui/Glass.kt`). Fixed in **PR #233**, merged as `fb56276`: the card now uses `DotArcGauge`, the outer arcs for the run of vault files and the inner arcs for the current file. `VaultMoveProgress` gains `batch`, `fileFraction` and `fraction`. Needs a phone check.
2. **Finger-drag seek moves only on finger-up.** Umair wants the picture to follow the finger live while dragging. Where it is handled, in the shared player `ui/DriveVideo.kt`:
   - Swipe on the video: the pointer loop near line 1396 (`SwipeMode.SEEK`) only computes `swipeTarget` (`swipeSeekTarget` in `ui/VideoGestures.kt`) and the badge text while dragging; `seekTo(swipeTarget)` runs once after release (near line 1419).
   - Seek bar scrub: `ui/VideoSeekBar.kt` behaves the same: during a drag it only moves `dragTarget`; `currentOnSeek(dragTarget)` runs once on lift (near line 315). A tap seeks at once (near line 262).
   - Suggested fix: while dragging, seek throttled (for example every 100 to 150 ms) with `SeekParameters.CLOSEST_SYNC` for speed, then one exact `seekTo` on lift. Keep `noteUserSeek` and the `isSeeking` guard so the position poller does not fight the drag. Apply it to both paths so they feel the same.
3. **Sharing from Google Photos should go to the vault.** Today the share-sheet target "Save to DriveLift" (`feature/savelink/SaveToDriveLiftActivity.kt`, manifest filters for SEND and SEND_MULTIPLE with `image/*` and `video/*`) copies each shared file into `cacheDir/save-link/` (`copyToCache`) and queues it with `SaveLinkRepository.enqueueFiles`, with `source` set to the cached file's `file:` address. `SaveLinkWorker.sinkFor` sends a row to the vault only when `SaveVaultRule.toVault(source)` is true (`feature/savelink/SaveVault.kt`), and that rule matches only X, Instagram and Facebook web addresses, so shared files go to the phone's media store (Gallery) instead.
   - Reuse: the same vault path the X, Instagram and Facebook saves use, `VaultSaveSink` (writes to no-backup storage, then `VaultStore.import`, which reads the encrypted copy back and checks size and SHA-256 before listing it, then removes the plain file).
   - Suggested fix: mark shared-file rows as vault saves (for example a `vault` flag on `DownloadEntity`, or a reserved source prefix that `SaveVaultRule.toVault` accepts) and let `sinkFor` route them to `vaultSink`. Decide with Umair whether every shared file goes to the vault or only shares from Google Photos (the sending app is not reliably known; `Intent.EXTRA_REFERRER` or `getReferrer()` can hint at it). Update the share target's toast to say "Saving to the vault".
4. **Clean now: hidden caches not freed.** Good news first: Clean now with Auto Mode on no longer closes the app (the preview.97 fix, PR #224, is confirmed on his phone). Problem: Hidden app caches showed 517 MB in 122 items; after Clean now the result said "Cleaned 122 items" with 45 kB freed, and the Caches bar still showed 517 MB.
   - Measured: `AppCacheAndUsageAggregator` builds the HIDDEN_CACHE group from `StorageStatsManager.queryStatsForPackage(...).cacheBytes` per app.
   - Cleared: `CleanerSleepModule` (around line 345) runs `AdbSilentExecutor.trimCachesSilent()`, which sends `pm trim-caches 999999999999` over the wireless debugging session. The target is already about 1 TB, so the idea that a small target freed nothing because the phone has 28 GB free does not apply here. Check it on the phone anyway: run the same command over wireless debugging and compare `dumpsys diskstats` or the per-app cache sizes before and after.
   - Freed figure: measured as the drop in each app's `cacheBytes` straight after the command (`measuredFreed`), which is honest, and it says almost nothing was cleared. Likely causes to check, none verified: Android 14 and later free only caches above each app's cache quota through `freeStorage`, so most app caches survive a trim; or the stats are read before Android updates them.
   - The count is wrong: on a successful command it adds all 122 items as cleaned (`totalDeleted += cacheItems.size`) whether or not anything was freed. Count only apps whose cache actually dropped.
   - No rescan: the result screen does not rescan the categories after a clean, so the bar keeps the old 517 MB. Rescan after every clean and show the real freed bytes.
   - Fallback that does work per app: DriveLift's own accessibility runner (`AutoCacheClearRunner` in `feature/cleaner/cache/AutoCacheClear.kt`) taps Clear cache in each app's Settings page. Today it runs only when Auto Mode is off or fails. Suggested: if the trim frees little (for example under 10 percent of what was found), hand the remaining apps to that runner.
   - More findings may follow from Umair; add them here.

## 3. Every place that shows progress, and whether it uses the shared gauge
Transfer-like progress (should look the same, per Umair's reuse rule):
- Transfers screen header (`ui/TransfersScreen.kt` ~line 267): `DotArcGauge` (the reference).
- Downloader panel (`feature/savelink/SaveBatchPanel.kt`): `DotArcGauge`.
- Vault Move to Drive card (`feature/vault/ui/VaultScreen.kt`, `VaultMoveCard`): `DotArcGauge` once PR #233 merges.
- Island pill (`feature/cockpit/ui/IslandEffects.kt`, `islandProgressRing`): its own small ring, by design (tiny pill).
- Transfers list rows (`TransferRow`, `TransfersScreen.kt` ~line 428): per-row `LinearProgressIndicator` (row level, fine as a bar).
- Downloader tiles (`feature/savelink/SaveLinkGrid.kt` ~line 625): `CircularProgressIndicator` ring per tile.
- Vault import card (`VaultScreen.kt` ~line 700, `VaultBusyCard`): `LinearProgressIndicator`. **Not the shared gauge**; candidate to switch.
- Desktop Drop transfers (`feature/desktopdrop/ui/DesktopDropScreen.kt` ~line 1376): `LinearProgressIndicator`. **Not the shared gauge**; candidate.
- WhatsApp sender zipping (`feature/whatsappsender/ui/WhatsAppSenderSheet.kt` ~line 466): `LinearProgressIndicator`. Candidate.
- Clip export (`ui/VideoClip.kt` ~line 280) and editor export (`ui/VideoEditor.kt` ~line 729): `LinearProgressIndicator`. Candidates.
Other spinners (`CircularProgressIndicator` while a list or page loads, in PhoneScreens, DriveBrowser, viewers, sign-in pages) are loading signs, not transfers, and can stay.

## 4. Open PRs and branches
- **#232** merged as `93e992e` (head `0bbd7ae`, all checks green, Codex receipt: no major issues). 18 Codex findings were fixed along the way (forced tracks for leading gaps, one-input picture effects, full-length inputs, gap cover order, move range, long layers in preview, fitted-frame move, paste and Split on the selected layer, layers-only export, playlist refresh, fixed output size, HDR tone mapping, preview clipping, trim edge frames, accessible layer picking).
- **#233** merged as `fb56276` (head `4f89056`, all checks green, Codex receipt: no major issues). 6 Codex findings fixed: outer arc keeps finished uploads, an SQL count of vault rows still to upload (`TransferDao.countToUploadWithPrefix`), the live figure counted only while its row uploads, the run total keeps every file seen, the last upload kept apart from a check shown beside it, and only vault files of the run count.
- **`claude/editor-stage5-model-draft`** (no PR, commit `d6b7bc0`, stacked on #232's earlier head `b94e784`) — stage 5a model only: `ClipColor`, `EditorTitle`, `EditorTransition`, new `feature/editor/EditorLooks.kt` (speed 0.05x to 2.00x with ripple, color, titles in two languages, dissolves with `fitTransitions`), drafts fields `color`, `titles`, `transitions`, tests `EditorLooksTest` plus a drafts round trip. 56 model tests pass locally. Merge main (now with #232) into it (no rebase or force push on a pushed branch), open a PR, run CI and Codex.
- Leave alone: #126, #140 (owner said so); #176, #178, #203 (JARVIS work, not mine).

## 5. What the editor has, and where (all under `app/src/main/java/com/drivelift/app/`)
- `feature/editor/EditorModel.kt` — project, tracks (`TrackKind.MAIN`, `OVERLAY`), clips (`groupId`, `transform`, `keyframes`, speed), markers, `targetTrackId`, `ClipTransform` (scale 0.1 to 8, move limited to half the frame each way `MAX_MOVE`, turn, opacity).
- `EditorEdits.kt` — split, paste insert/overwrite, delete, ripple, duplicate, `targetTrackId`.
- `EditorFineEdits.kt` (stage 3a) — roll, slip, slide, group/ungroup, markers, snapping, lock.
- `EditorLayers.kt` (stage 4a) — overlay tracks V2 to V5, picture in picture paste (`PIP` half size lower right), keyframes, `transformAt`, `layersAt`.
- `EditorSession.kt` — the screen's state machine: tools (MARK, TRIM, PICTURE), trim modes (TRIM, ROLL, SLIP, SLIDE), nudges, export pieces, `ExportLayerPlan` (every input padded to the full timeline; empty layers hidden).
- `EditorPlayback.kt` — preview playlist slots; gaps are muted stand-ins behind black; padded to the full timeline.
- `EditorHistory.kt`, `EditorTime.kt`, drafts store (`EditorDraftStore`, JSON VERSION 1 with optional fields).
- `ui/VideoEditor.kt` — the screen (`VideoEditorWorkspace`, `EditorTimeline`, `EditorMonitor`, `EditorLayerPreview`, `EditorEdgeFrame`, `EditorPictureControls`), over the **shared player**.
- `ui/VideoClip.kt` — `ClipExporter.startPieces`: plain sequences, gaps (`addGap` with forced tracks when a gap leads), one-input picture effects (`mainPictureEffects`: `MatrixTransformation` + `RgbMatrix` fade), multi-input compositor (`overlayFor` → `StaticOverlaySettings`), fixed output size (`frameSizeOf`), HDR tone-mapped to SDR when layers are composited.
- `docs/EDITOR_CHECKLIST.md` — stage-by-stage rows, known limits, stage 6–7 checklist (not built).
- Media3 is 1.8.0 (PR #225).

## 6. Known risks (need a phone run)
- Turn direction and input order of composited layers (checklist ED-06, ED-15).
- Main-only picture effects assume effect frame times equal timeline times.
- Gaps in export (`addGap`) have never run on a phone.
- The editor's layer preview is approximate (nearest of 24 thumbnails); the export renders every frame.
- Selection export ignores layers and picture settings (documented).
- Stage 5c (speed curves, smooth slow motion) is not built: Media3 has no frame blending, so it needs Umair's decision.

## 7. Shared parts new work must reuse (Umair's rule, top priority)
- Video playback: the shared player `ui/DriveVideo.kt` (and `ui/SharedAudioPlayer.kt` for audio). `SharedPartsRuleTest` fails the build if `ExoPlayer.Builder` appears anywhere else.
- Moving to Drive: `SelectionActionBar`, `DestinationSheet`, `DriveBrowser(pickMode = true)`, then `TransferRepository.enqueueRows` → Transfers (`TransferWorker`, `VerifyWorker`). Never a separate uploader.
- Progress: `DotArcGauge` (`ui/Glass.kt`) for transfer-like progress.
- Saving clips: `ClipExporter` (`ui/VideoClip.kt`) and `saveClipToMovies`.
- Design: sizes and timings only in `ui/Tokens.kt`, raw colours only in `ui/Theme.kt`, panels and bars from `ui/Glass.kt`. Rules in `docs/AI_CONTEXT.md` (Native design system) and `AGENTS.md`.
- Each release: check the Dynamic Island still behaves (no regressions).

## 8. CI and merge steps (no local Gradle, ever)
- Never run `./gradlew` locally (owner rule). All builds and tests run on CircleCI. Do not cancel `main` builds; batch pushes because each push starts a ~25 minute build.
- PR checks: `android-build`, `ui-evidence-sheets`, `android-ui-contract`. Main also runs `android-launch-smoke` and then `android-sign-release`.
- A PR that changes UI carries one fenced `ui-review` JSON block (see `docs/UI_WORKFLOW.md` and the PR template) with the full head SHA and links to three evidence sheets (`standard`, `large_font`, `compact`) on the `evidence` branch at `<sha>/_sheet-<variant>.png`. Get the sheets from the `ui-evidence-sheets` job's artifacts (`evidence/_sheet-*.png`), commit them under `<sha>/` on the `evidence` branch, and point the block at that SHA. `android-ui-contract` checks the block against the PR's current head, so an older run fails once a new commit is pushed; that is expected.
- Codex: comment `@codex review`, fix valid findings, reply on each thread, wait for a clean receipt (Codex adds a thumbs-up reaction, or its summary says no findings on the current head). Do not resolve Codex threads yourself.
- Merge with a merge commit only after all required checks are green and the exact-head `VERDICT: PASS <sha>` requirement in `docs/AI_CONTEXT.md` (Engineering rules) and `AI_HANDOFF.md` is satisfied (a Codex reaction or clean receipt alone does not replace an explicit full-SHA verdict, except when Umair explicitly waives reviewer review). Commits end with a `Co-Authored-By` line naming the agent.
- No force push, no history rewrite on pushed branches, no empty commits, never skip or disable a test.

## 9. How a release kit is built (only when Umair asks for an APK)
1. Release PR: bump `versionCode` and `versionName` in `app/build.gradle.kts`, update the build labels in the tests that assert them (`ScreenshotTest`, `CockpitUiScreenshotTest`: "DriveLift 1.0.0-preview.N (build M"), add a release paragraph to `docs/AI_CONTEXT.md`. CI plus Codex, then merge.
2. On main's run, wait for every job including `android-launch-smoke` and `android-sign-release`.
3. Download `drivelift-release/drivelift-release.apk` from main's `android-sign-release` artifacts. Check it against `SHA256SUMS.txt`, and check `signed-from.sha256` equals `launch-smoke/launched-apk.sha256`. Never ship a debug APK (`docs/RELEASE_SIGNING.md`).
4. Put the kit in `/mnt/project-files/releases/v1.0.0-preview.N/`: `drivelift-1.0.0-preview.N.apk`, `SHA256SUMS.txt`, `release-notes.md` (opens with a Claude Stance block, plain English, no dashes, then a numbered phone test list).
5. Nothing counts as fixed until Umair's phone confirms it.

## 10. Night run (21 Dec 2026)

Antigravity Stance for Umair: Autonomous overnight run executed from `origin/main` at `fb562763744556e0714b871df97c6bd16beab77d` (after PR #233). No local `./gradlew` run, no APK or version bump, no force push, and PRs #126, #140, #176, #178, and #203 were left untouched. All Python checks (`glass_lint.py` and 49 unit tests under `.github/gate`) passed locally on edited branches.

Note on UI PRs (#234, #236, #237, #240): CircleCI builds and generates contact sheets (`ui-evidence-sheets=SUCCESS`), but `EVIDENCE_PUSH_TOKEN` is not configured in CircleCI, so CircleCI leaves `_sheet-{standard,large_font,compact}.png` in job artifacts instead of pushing them to branch `evidence` (still at `ddb7a81d` from PR #233). This overnight session had no `CIRCLE_TOKEN` and no active Chrome remote debugging port, so it could not download those artifacts or inspect CircleCI failure logs. As a result, `android-ui-contract` timed out after 30 minutes on #234, #236, and #237 without bypassing any check.

### Summary table

| Item | PR | Branch | Head SHA | Merged | Merge commit | CI and Codex status | Blocker / next step |
| --- | --- | --- | --- | --- | --- | --- | --- |
| A1: Live drag seek | #234 | `fix/live-drag-seek` | `6acb0a1f969a23fddbcc1b4c26c73ce24f285b68` | No (open) | - | `android-build=SUCCESS`, `ui-evidence-sheets=SUCCESS`, `android-ui-contract=FAILURE` (30-min timeout), Codex clean | Merge `origin/main` first, run CI, publish the new head's 3 sheets to `evidence/<new-sha>/`, update `ui-review` block, get fresh review, merge |
| A2: Hidden caches not freed | #235 | `fix/cleaner-hidden-caches` | `b2362f8f801e695ce114329e1a971765a2f402e6` | Yes | `ba6113992c1500f7496a0e04ddf7c7c5e7f9d1cc` | All 3 CI checks green, Codex clean | Merged; needs phone check |
| A3: Shared media to vault | #236 | `fix/shared-media-to-vault` | `da6a244c20c25e4d9548d82ee3cd23d90a7b64be` | No (open) | - | `android-build=SUCCESS`, `ui-evidence-sheets=SUCCESS`, `android-ui-contract=FAILURE` (30-min timeout), Codex clean | Merge `origin/main` first, run CI, publish the new head's 3 sheets to `evidence/<new-sha>/`, update `ui-review` block, get fresh review, merge |
| A4: Vault to Drive gauge check | #233 | `claude/vault-move-gauge` | `4f890564f2102b18f2a0ad515d087b70fe931ae6` | Already on `main` | `fb562763744556e0714b871df97c6bd16beab77d` | Already green before run | Verified intact and untouched across all branches |
| B: Shared `DotArcGauge` progress | #237 | `feat/unify-progress-gauges` | `51a6cc8a49a9afee8891d0b9c6b5c727540ad176` | No (open) | - | `android-build=SUCCESS`, `ui-evidence-sheets=SUCCESS`, `android-ui-contract=FAILURE` (30-min timeout), Codex clean | Merge `origin/main` first, run CI, publish the new head's 3 sheets to `evidence/<new-sha>/`, update `ui-review` block, get fresh review, merge |
| C1: Editor stage 5a model | #238 | `claude/editor-stage5-model-draft` | `e00816de4c4646a465f6276432dd8e267b0bc2b1` | Yes | `525ce1740e3214c5666de450601761d74fcbf3b2` | All 3 CI checks green, Codex clean | Merged (includes lock check fix in `EditorLooks.removeTransition`) |
| C2: Editor stage 5b screen/preview/export | #240 | `feat/editor-stage5-screen` (retargeted to `main`) | `a6b1d52698032779010f9d1b1450d1b4a8eb42a6` | No (draft) | - | `android-build=FAILURE` after ~18m 35s, Codex clean | Open CircleCI job `1f35334c-1449-4c4a-aafb-52bce45a77be`, fix failure, merge `origin/main`, publish evidence sheets |
| C3 / C5 note: Editor stage 5c options | #239 | `docs/editor-stage5c-options` | `a992346e0f57a2fd67bf494efa54f064f43a5a25` | Yes | `933280603544c8ac86838651e43767e115e19a27` | All 3 CI checks green, Codex clean | Merged (`docs/EDITOR_STAGE5C_OPTIONS.md`); awaits Umair decision before building stage 5c |
| HANDOVER + Night run summary | #241 | `docs/handover` | Updated in this PR commit | Pending CI | - | Prior head `0341b064` was green + Codex clean | Will merge once this final commit passes CI and Codex |

### Key fixes made during Codex review
- **PR #234 (A1):** paused loop-message jumps while seeking and synced Compare pane B during live drag previews (plus still fallback and cancel rollback).
- **PR #235 (A2):** tracked union of `clearedPackages` so a partially trimmed app cleared by fallback is counted once; fixed `GuidedCleanTarget.cacheBytes` compile error from earlier attempts.
- **PR #237 (B):** added `indeterminate` sweep mode and accessibility state to `DotArcGauge` for unknown-progress states; kept `displaySmall` scaling inside narrow dialogs.
- **PR #238 (C1):** refused `EditorLooks.removeTransition` when the track is locked.
- **PR #240 (C2):** bounded single-transition dissolve and title bitmap caches; moved main-strip dissolves before layer compositing; removed double `pieceStartUs` offset; applied boundary-time `ClipTransform` (including moving `mainPictureEffects` onto main items when layers coincide with dissolves); reused `GlassPalette` theme colors for titles; routed `SelectTitle` through player seek; removed `speedOnOpen` disposal overwrite of `DriveVideo.exitEditor`; unified monitor/bitmap/dissolve/export color adjustments in linear RGB via Media3 `RgbMatrix` and row-by-row `applyLinearColor` on Android 11+; made title text/padding/gap/radius proportional to frame dimensions; decoded exact dissolve preview boundary frames off the main thread via `decodeSourceFrame`; initialized Media3 effects sink on open and cleared it synchronously in `DriveVideo.exitEditor`; replaced no-op same-position seek on paused color change with `stop()` / `seekTo` / `prepare()`.

### Morning actions needed from Umair
1. For PRs #234, #236, and #237 (one at a time, since branch protection requires each PR to be up to date with `main`): merge `origin/main` into the PR branch first, let CircleCI run, then publish that new head's `_sheet-{standard,large_font,compact}.png` from `ui-evidence-sheets` artifacts to `evidence/<new-sha>/` (or configure `EVIDENCE_PUSH_TOKEN` in CircleCI so it publishes automatically) and update the PR's `ui-review` block to `<new-sha>` before requesting fresh review and merging.
2. Open the failed CircleCI job on PR #240: `https://app.circleci.com/workflow/fb21b842-e8ab-4b8d-8f81-613e6070c5b8/job/1f35334c-1449-4c4a-aafb-52bce45a77be` (failed on `a6b1d526` after ~18m 35s), and either paste the failing test/log or set `CIRCLE_TOKEN` so the failure can be fixed directly.
3. Read `docs/EDITOR_STAGE5C_OPTIONS.md` (merged in PR #239) and pick the desired option for stage 5c (speed curves / smooth slow motion).
4. Note: `main` still sits at `versionCode 90` / `versionName 1.0.0-preview.98`; no APK has been built yet. Request a release kit only after the PRs you want included are merged.

### Phone-test steps (after merging and releasing a new preview APK)
1. **A2 Cleaner hidden caches (already merged in PR #235):**
   - Open Cleaner, run a scan, note the Hidden app caches size and item count.
   - Run Clean now with Auto Mode on.
   - Confirm the result count matches only apps whose cache bytes actually dropped (not all scanned apps), the category bar rescans and reflects the real remaining cache size, and if `pm trim-caches` frees under 10% of measured cache bytes, the remaining apps are handed to `AutoCacheClearRunner`.
   - Check logcat tag `DriveLiftCleaner` for before/after cache sizes if needed.
2. **A4 Vault to Drive gauge (already merged in PR #233):**
   - Move multiple files from the Vault to Drive.
   - Confirm the moving card uses `DotArcGauge` (outer arc for the run, inner arc for the active file).
3. **A1 Live drag seek (PR #234, once merged):**
   - Open a local video in the shared player.
   - Drag the seek bar slowly back and forth and confirm the picture previews live every ~120 ms and settles on the exact frame on lift.
   - Swipe sideways on the video picture and confirm the same live preview behavior.
   - Test with an A-B loop active (confirm the loop does not jump during drag) and with Compare mode paused (confirm pane B tracks live previews).
4. **A3 Shared media to vault (PR #236, once merged):**
   - Share a photo and a video from Google Photos (or another app) to "Save to DriveLift".
   - Confirm the toast says "Saving to the vault..." and the item lands in the encrypted Vault (not Gallery / MediaStore), showing the vault lock instead of a plain thumbnail in the Downloader.
5. **B Unified `DotArcGauge` progress (PR #237, once merged):**
   - Check Vault import (`VaultBusyCard`), Desktop Drop active/paused transfers, WhatsApp sender zipping, Clip export, and Editor export.
   - Confirm all five show the shared `DotArcGauge` (with a sweeping indeterminate arc when total/progress is unknown) and text fits cleanly without clipping at large font size.
   - Confirm Transfers list rows, Downloader tile rings, Dynamic Island ring, and loading spinners are unchanged.
6. **C2 Editor stage 5b (PR #240, once fixed and merged):**
   - Open a video in the editor, tap Speed, test `0.50x` and `+0.01x`; confirm duration updates, playback slows to match, and leaving the editor restores the player's prior speed (including non-1x speeds).
   - Tap Color while paused and while playing; test Brighter, More contrast, and Reset color; confirm live preview updates on the monitor and matches the exported MP4.
   - Tap Titles, add an English line plus an Urdu or Arabic second line; confirm RTL letters join cleanly, compact preview sizing matches export, and tapping a title chip seeks the video to that title.
   - Split a clip, tap Dissolve, choose `1.0s`; confirm timeline length stays unchanged, audio cuts cleanly at the cut, picture layers stay above the dissolve, clip transforms/colors apply cleanly to both sides, and preview/export cross-fade smoothly.
   - Export the edited video (including multiple cuts/titles) and confirm it opens cleanly in `Movies/DriveLift`.
7. **Dynamic Island check:** Confirm the Dynamic Island still behaves normally with no regressions after release.
