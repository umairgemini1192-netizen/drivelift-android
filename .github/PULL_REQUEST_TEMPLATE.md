## Handoff form

Fill all six fields. CI (pr-guard) fails the pull request while any field is empty, before the
build starts. Write each answer in plain words after the colon; the hints in comments do not count.

- **Item:** <!-- the plan item or the owner's ask this pull request delivers -->
- **Reuses:** <!-- the shared parts it uses: player (ui/DriveVideo.kt), Move to Drive sheet (UnifiedMoveSheet), Transfers, selection sheet; or none -->
- **New parts:** <!-- anything new that a shared part could not do, and why it is better; or none. A new player, move sheet or transfer worker fails CI unless this says why -->
- **Old versions left:** <!-- must be "none": delete any replaced version in the same pull request -->
- **Stable check:** <!-- what stable behaviour you checked still works (island, playback, moves, transfers) and how -->
- **Phone test:** <!-- the steps the owner follows on his Pixel to confirm it, one per line -->

When CI has failed on two earlier commits, pr-guard blocks the pull request. Stop pushing, find the
cause, then add a line `Unblocked: <what was found>` here and push again.

## Task record

- **Task:** <!-- What the owner asked for -->
- **Implementer:** <!-- One assistant or person -->
- **Reviewers:** <!-- Other assistants or people -->
- **Owner approval required before merge:** Yes

## Purpose

<!-- What outcome does this pull request deliver? -->

## Live AI handoff

```yaml
handoff_version: 1
task: ""
updated_utc: YYYY-MM-DDTHH:MM:SSZ
status: PLANNED # PLANNED | IN_PROGRESS | BLOCKED | REVIEW_READY | COMPLETED
implementer: ""
reviewers: []
objective: ""
decisions: []
files_changed: []
validation:
  commands: []
  results: []
not_verified: []
open_risks: []
next_action: ""
requires_owner_decision: false
```

## Validation evidence

- [ ] Unit tests passed (link the CI run for the head commit)
- [ ] Debug APK builds
- [ ] Invariants in `docs/AI_CONTEXT.md` still hold
- [ ] No credentials, personal data or real photos added
- [ ] Docs and this handoff match the actual diff
- [ ] What was not verified is listed under `not_verified`

## UI review evidence

For changes under `app/src/main/**/ui/`, `res/`, an Activity or the manifest, replace every
placeholder below. Remove this section for non-UI work. The head must be the full current head
SHA. Reviewers open the images before a PASS. See `docs/UI_WORKFLOW.md`.

```ui-review
{
  "head": "TODO full current PR head SHA",
  "reference": "TODO comparable existing screen and shared components inspected",
  "screenshots": {
    "standard": "TODO HTTPS link",
    "large_font": "TODO HTTPS link, at least 1.5x",
    "compact": "TODO HTTPS link, 320dp wide"
  },
  "interactions": "TODO what was actually exercised, how, and what could not be",
  "accessibility": "TODO touch targets, labels, contrast: measured, inspected or not checked",
  "reviewer": "TODO named reviewer who will open the evidence",
  "exceptions": "TODO approved differences from the design system, or none"
}
```

## Review

Follow `AI_HANDOFF.md`: `IMPLEMENTER: READY <sha>`, then `VERDICT: PASS <sha>` or
`VERDICT: CHANGES <sha>`. Do not merge until the owner approves.
