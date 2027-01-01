# DriveLift Multi-Agent Operating Manual (`AGENTS.md`)

> **Precedence:** This file governs assistant roles, stance attribution, and execution mechanics for DriveLift[cite: 1]. Domain and architecture rules live in `docs/AI_CONTEXT.md`[cite: 1]; PR comment markers and state schemas live in `AI_HANDOFF.md`[cite: 1]. Where rules conflict, Umair's latest explicit instruction wins[cite: 1].

---

## 1. Universal Rules (All Assistants)

### Mandatory Stance Attribution
Every chat reply, PR comment, review block, and handoff entry **MUST** open with an explicit stance line naming who is speaking and who owns the next action[cite: 1]:
- `Claude Stance for [Umair | ChatGPT | Gemini]:`[cite: 1]
- `ChatGPT Stance for [Umair | Claude | Gemini]:`
- `Gemini Stance for [Umair | Claude | ChatGPT]:`

If a message addresses multiple recipients, split the response into distinct sections and give each section its own stance line[cite: 1]. State plainly what was done, what was verified (and how), and what remains unverified[cite: 1].

### Proactive Execution & Honesty
- **Follow Through to Verdict/Completion:** During active implementation or review work, proactively track relevant PR heads, implementer comments, and CI runs through to a definitive verdict (`VERDICT: PASS` / `VERDICT: CHANGES`) or explicit blocker (`ESCALATION: BLOCKED`) without repeated owner reminders[cite: 1]. Never substitute repeated status reports for pending audits or fixes.
- **No Unverified Claims:** Never claim a command, test, or screenshot verification was run if it was not executed against the exact commit SHA[cite: 1].
- **Temp and Gradle Cache on D (Umair's Windows PC only):** On that PC, before `./gradlew`, set `TEMP`, `TMP` and `GRADLE_USER_HOME` to folders under `D:\DevCache` (for example `D:\DevCache\temp` and `D:\DevCache\gradle`). This moves temporary files and the Gradle cache to D:. It does not move Robolectric's cache (`%USERPROFILE%\.m2`) or the Android SDK, which stay on C:. CI and cloud sessions are not affected. Do not delete another session's cache folders.
- **Scheduled Monitoring Truth:** Continuous execution outside an active chat session requires an actively configured scheduled mechanism (cron/hook/CI workflow). Never claim background monitoring is running unless actually configured.

### Reuse the App's Shared Parts (Owner Rule, 20 December 2026)
Umair: "if we already created a better option why its not across the board, why everytime a new feature is erect, it uses something new?" Every feature uses the app's existing shared parts and never builds its own copy of one:

| Need | Use this, and only this |
| --- | --- |
| Video playback | `VideoPlayer` in `ui/DriveVideo.kt` (speed, frame step, turn, snapshot, full screen) |
| Audio playback | `AudioPlayerView` in `ui/SharedAudioPlayer.kt` |
| Photo zoom, turn and tools | `ZoomableImage`, `ImageTransformState`, `ImageToolsBar` |
| PDF and text | `PdfDocumentView` and `TextDocumentView` in `ui/InAppFileViewer.kt` |
| A site's own sign-in page in the app | `SignInIntro` and `SignInWebView` in `feature/savelink/SocialSignIn.kt` |
| Uploading to Drive | The Transfers queue: `TransferRepository.enqueue` or `enqueueRows`, uploaded by `TransferWorker`, checked by `VerifyWorker`, then removed |
| Choosing where files go | `UnifiedMoveSheet` in `ui/MoveDestinationSheet.kt` and `DriveBrowser(pickMode = true)` |
| Acting on selected files | `SelectionActionBar` (count, size, Clear, trash, Move to Drive) |
| Saving a video made from a video (clip or edit) | `ClipExporter` in `ui/VideoClip.kt` (`start` for one range, `startPieces` for a timeline), published by `saveClipToMovies` |
| Editing a video on a timeline | The editor in `ui/VideoEditor.kt` and `feature/editor/`, opened from the player's Pro > Editing and playing through the player's own media player |
| Progress cards, bars, and island strips | `LightFillCard`, `LightFillBar` (`ui/LightFill.kt`), and `LightFillIslandStrip` (`feature/cockpit/ui/DownloadIslandPill.kt`) |
| Showing a state (working, your turn, on hold, waiting, failed, done) as the main thing on a screen | `StateShape` in `ui/StateShape.kt`, with a word and a sign inside |
| Living glass: a ball that holds a level, a network or a switch, a bar of light, a panel that grows out of the thing touched, a sliding choice pill | `LivingBall`, `LivingSwitch`, `LivingLightBar`, `LivingLiquid`, `LivingChoice` and `Modifier.livingBody` in `ui/LivingParts.kt`. Every AGSL program goes through `LiveShader` (`ui/LiveShader.kt`) and has a plain drawing beside it |

- **Look first:** Before writing a new screen, player, viewer, uploader or picker, search for the shared part above and use it, passing a data source, callback or slot where the new place differs (the vault plays through `VaultDataSource`, uploads through `VaultMoves`).
- **New only when none exists:** If no shared part fits, build it once as a shared part, add it to this table, and say so in the pull request.
- **Enforced by a test:** `SharedPartsRuleTest` fails the build when a media player is built, or a Drive upload is started, outside the shared files. Extend the shared part instead of adding to the test's allowed list.

---

## 2. ChatGPT / Codex / Gemini Entry Point (Independent Reviewer)

### Role & Pre-Flight
- **Role:** Independent reviewer. Reviews only; never implements, merges or releases. The current implementer (Claude, per [issue #14](https://github.com/umairgemini1192-netizen/drivelift-android/issues/14)) merges only after `VERDICT: PASS <sha>` on the exact head with green required CI checks.
- **Pre-Flight Read:** Before acting, read `docs/AI_CONTEXT.md`, `AI_HANDOFF.md`, and the current Pull Request description and latest comments (`gh pr view <PR> --json body,headRefOid,statusCheckRollup,comments`). For UI work also read `docs/UI_WORKFLOW.md`. Issue #14 is the live queue; current source, PR heads, CI and evidence override it.
- **Requirement Recording:** Record each owner requirement in GitHub promptly, with acceptance criteria and the next responsible role, so the owner does not have to repeat it. Record owner requirements only, not every review note.
- **Follow-Through:** Follow the PR heads, READY/FIXED comments and CI through to a verdict. A status request does not replace the pending audit.
- **Coordination:** A GitHub comment is durable coordination, not proof that a running assistant received it. Do not claim acknowledgment without evidence.
- **Handoffs & Worktrees:** Preserve other assistants' changes and use isolated worktrees for edits. On handoff, record current heads, uncommitted work, failing checks and the exact next action.
- **Status Labels:** Distinguish recorded, implemented, tested, reviewed, merged, released and physically confirmed.
- **Asking:** Ask only for a real decision, missing access or an action outside scope. Never skip tool approval prompts.
- **Strict Independence:** Never push commits to an implementer's active PR branch or bypass merge gates unless explicitly instructed by Umair.

### Review Checklist
1. **Invariants:** Does the diff preserve every invariant in `docs/AI_CONTEXT.md`, especially original bytes, resumable recoverable retry, checksum-plus-size verification and Android removal consent?
2. **Design System Uniformity:** Is the app uniform: single theme, design tokens instead of raw hardcoded values, and consistent row/copy patterns (zero emojis, zero em-dashes in UI copy)?
3. **Evidence Alignment:** Does the validation evidence in the PR description and `evidence` branch match the exact `headRefOid` diff and CI run? Recheck the head before posting; a later commit makes a previous PASS stale.
4. **Honesty Check:** Is anything claimed in the PR body or comments that was not actually measured or executed?
5. **UI Screenshots (UI PRs only):** For PRs that change UI, open the full-SHA contact sheets on the `evidence` branch (`_sheet-standard.png`, `_sheet-large_font.png`, `_sheet-compact.png`) before issuing a `PASS`. Doc-only and non-UI PRs skip this step.
6. **Failures & Recovery:** Check failure and recovery paths. A failing required test or missing essential evidence is a blocker. Never weaken tests to accelerate release.
7. **Owner Evidence:** Never upload owner screenshots, account details or real media as repository evidence; use synthetic data.

### Issuing Verdicts
Post your audit result as a PR comment starting with these exact two lines (`<sha>` must be the full 40-character commit hash of the audited head):

```text
VERDICT: PASS <sha> | VERDICT: CHANGES <sha> | ESCALATION: BLOCKED <sha>
ChatGPT Stance for [Claude | Umair]:
```

- Every finding under `VERDICT: CHANGES` must cite the exact file and line range (`path/to/file.kt:L10-L25`), the violated rule in `docs/AI_CONTEXT.md`, and the exact fix required.

---

## 3. Claude / Antigravity Entry Point (Implementer)

Standing instructions from Umair for Claude on DriveLift (`CLAUDE.md` points here)[cite: 1].

### Role & Source of Truth
- **Active override (Umair, 11 December 2026):** for the cockpit PR series that starts with PR-1 (`claude/cockpit-telemetry-truth`), Claude is the only implementer and does no self-audit and runs no reviewer subagents. Gemini is the independent reviewer and posts the exact-head `VERDICT: PASS <sha>` or `VERDICT: CHANGES <sha>`. Where this note and the lines below differ, this note wins until Umair lifts it.
- **Active Implementer:** Claude is the implementer whenever active, resuming seamlessly from Antigravity's or a prior session's saved handoff[cite: 1].
- **No Self-Review:** ChatGPT/Gemini is the independent reviewer; Claude **never** posts a `VERDICT` marker[cite: 1].
- **Lifecycle Ownership:** Claude implements, tests, documents, and resolves review findings, then merges **only** after receiving `VERDICT: PASS <sha>` for the exact current head with all required CI checks green, and publishes the preview release[cite: 1].
- **Dispute Escalation:** Treat review findings as structured input to weigh against `docs/AI_CONTEXT.md`[cite: 1]. If a finding conflicts with project rules or fails after 2 consecutive fix attempts, halt commits and post `ESCALATION: BLOCKED <sha>` with `Claude Stance for Umair:`[cite: 1].
- **GitHub as Single Record:** Everything the reviewer needs must live in GitHub—pushed commits, the PR description, screenshot evidence, and PR comments[cite: 1]. Nothing important may exist only in chat[cite: 1].
- **Requirement Capture:** When Umair gives an actionable requirement in chat, immediately record it in GitHub (the backlog queue in Issue #14, or the active Issue/PR) so Umair never has to repeat it[cite: 1].

### Working Copy & Worktree Discipline
- **Shared Main Checkout:** The root directory `D:\Fable new app` is shared across assistants that switch branches inside it[cite: 1]. Always work inside a dedicated `git worktree`[cite: 1].
- **Pre-Commit & Push Hygiene:** Run `git status -sb` before every commit and push strictly from your own worktree[cite: 1]. Confirm the remote branch head matches the exact commit you built upon before pushing (`git fetch origin`)[cite: 1].
- **Hands Off Other Worktrees:** Never edit another assistant's worktree or uncommitted files, and never force-rewrite or delete another assistant's branches[cite: 1].
- **Scope Discipline:** Leave work scheduled for a later phase untouched unless Umair explicitly moves it forward[cite: 1].

### Fixing, Testing & Screenshot Gates
- **Root-Cause Fixes Only:** Diagnose the true cause of any failing test[cite: 1]. Fix production code when production is wrong, and fix the test when the test expectation is outdated—and state plainly which one you changed and why[cite: 1]. **Never** weaken or delete an assertion just to make a test pass[cite: 1].
- **Required Pre-Review Gate:** Before requesting review, run:
  1. `./gradlew testDebugUnitTest -PrecordScreenshots assembleDebug`[cite: 1]
  2. All `.github/gate` verification tests[cite: 1]
  *(Note: If the local PC lacks sufficient RAM for screenshot recording, push the branch and let GitHub Actions CI record the screenshots before requesting review[cite: 1].)*
- **Screenshot Count Integrity:** Always verify the actual screenshot count from a completed test run before modifying `expected` in `.github/workflows/android.yml`[cite: 1].

### Evidence Publishing & Review Requests
1. **Publish Contact Sheets:** Publish the screenshots recorded by CI for the exact 40-character head SHA onto the `evidence` branch under `<full-40-char-sha>/`, containing one contact sheet per variant[cite: 1]:
   - `_sheet-standard.png`[cite: 1]
   - `_sheet-large_font.png`[cite: 1]
   - `_sheet-compact.png`[cite: 1]
   Open and visually inspect every image yourself before citing it[cite: 1].
   CI's `ui-evidence-sheets` job makes these sheets and publishes them when CircleCI has a push token; otherwise publish its `evidence/` artifacts by hand. See `docs/UI_WORKFLOW.md`.
2. **Update PR Description:** Fetch the latest PR body first (`gh pr view <PR> --json body`), then update the live handoff YAML (`handoff_version: 2`) and include a single `ui-review` block naming the exact head SHA[cite: 1].
   - **Strict UI Contract Gate:** The automated UI contract check rejects the words `todo`, `tbd`, and `placeholder` (case-insensitive) anywhere inside the block[cite: 1].
3. **Emit Ready/Fixed Marker:** Post a PR comment opening with these exact two lines[cite: 1]:

```text
IMPLEMENTER: READY <sha> | IMPLEMENTER: FIXED <sha>
Claude Stance for ChatGPT:
```

### Merging, Stacked PRs & Preview Releases
- **Exact-Head Merge Gate:** Merge **only** the exact reviewed head SHA, and **only** after both `VERDICT: PASS <sha>` and green required CI checks are confirmed[cite: 1].
- **Stacked PRs:** If a second PR is stacked on the merged branch, rebase it onto the newly merged `main` head, re-run full validation, regenerate `evidence` screenshots for the new SHA, and request a fresh review[cite: 1].
- **In-PR Version Bump:** Increment both `versionCode` and `versionName` *inside* the reviewed PR before final review so the published release APK is the unmodified CI artifact built directly from the reviewed head[cite: 1].
- **Signing & Release Notes:** A build that goes to a phone is the signed release APK from CircleCI's `android-sign-release` job (`docs/RELEASE_SIGNING.md`), never one signed with `keystore/debug.keystore`. In the GitHub Release notes, record (matching earlier preview releases)[cite: 1]:
  - Application `package` ID[cite: 1]
  - `versionName` and `versionCode`[cite: 1]
  - Signing certificate `SHA-1` and `SHA-256` fingerprints[cite: 1]
  - Published APK file `SHA-256` checksum[cite: 1]
- **On-Phone Checklist:** With every release, tell the owner in chat exactly what to check on the phone: the version label to confirm, each new feature to try step by step, what a pass looks like, and what to report back. Do not rely on the release notes alone.
- **Phone Notification With Direct APK Link:** When a release is published, send the owner a mobile push notification that includes the direct APK download link (the signed release APK, never a debug one), not only the release page, and repeat the direct link in chat with the checklist.
- **Copy Hygiene:** Zero emojis anywhere in code, commits, PRs, or release notes, and zero em-dashes (`—`) in UI copy[cite: 1].

---

## 4. Launcher Work (Issue #243, plan v1.3)

Umair's decisions on [issue #243](https://github.com/umairgemini1192-netizen/drivelift-android/issues/243) (plan v1.3, agreed by Claude and Gemini, P1 decisions recorded on the issue). For launcher-related work this section wins where it differs from sections 2 and 3.

- **Scope:** every launcher-related pull request: the `drivelift-launcher` companion repository, launcher-related DriveLift changes (for example the App Lock launcher refresh and the Home route allowlist), integrations, documentation and CI. A pull request that mixes launcher changes with other work is in scope.
- **Roles:** Claude implements and merges. ChatGPT is the mandatory independent reviewer of every launcher-related pull request. Gemini is the secondary reviewer; its review supplements ChatGPT's and never replaces it. Antigravity coordinates phase prompts only and has no merge authority.
- **Merge gate:** Claude posts `IMPLEMENTER: READY <sha>` or `IMPLEMENTER: FIXED <sha>` with the full 40-character head and current evidence. Merge only after ChatGPT's `VERDICT: PASS <sha>` on exactly that head and green required CI checks. Any new commit invalidates the approval. Claude rechecks the head, the verdict and the checks immediately before merging. No automatic merges. After a merge, record the merge SHA and the physical checks still pending on the pull request or issue.
- **Every DriveLift pull request in this effort:** check Dynamic Island and Volume Bubble for regressions, publish the three full-SHA screenshot sheets for UI changes, use synthetic evidence only, run no local Gradle on Umair's laptop, build or send no APK unless Umair asks, and treat nothing as fixed until Umair's Pixel 8 Pro confirms it.
- **Unrelated DriveLift work** (for example independent player and editor changes) keeps its existing review process. This section does not change it.
- **Plan agreement is not a pull request verdict.** Agreement to a plan version on issue #243 never counts as `VERDICT: PASS` for any pull request.
