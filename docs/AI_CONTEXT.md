# DriveLift shared AI context

**Version:** 1.0
**Effective date:** 2026-11-17
**Final decision authority:** the repository owner

This file is the single, provider-neutral engineering rulebook for every assistant that works on
DriveLift (Claude, ChatGPT, or any other). `CLAUDE.md` and `AGENTS.md` only point here. Read this
file, the pull request you are working on, and the relevant source before planning or editing.

## Roles

- **Active override (Umair, 11 December 2026):** for the cockpit PR series that starts with PR-1 (`claude/cockpit-telemetry-truth`), Claude is the only implementer (no self-audit, no reviewer subagents) and Gemini is the reviewer who posts the exact-head `VERDICT: PASS <sha>` or `VERDICT: CHANGES <sha>`. This note wins over the two roles below until Umair lifts it.
- **Implementer: Antigravity** (temporary/active takeover from Claude). Writes code, tests and docs on a branch, opens the pull request, merges only after ChatGPT posts `VERDICT: PASS <sha>` for the exact current head and required CI checks pass, and publishes preview releases.
- **Reviewer: ChatGPT.** Performs independent audit and review against this file and keeps the app uniform. Does not push code or merge.
- **Owner.** Decides anything the two disagree on, and sets merge and release rules.

The protocol they use to talk to each other is in `AI_HANDOFF.md`.

## Authority order

1. The owner's current explicit instruction.
2. Current source, tests, schema, and build evidence in this repository.
3. This file.
4. The pull request description (execution state only).
5. Any assistant's memory, chat history or inference.

A lower item never silently overrides a higher one. When two sources conflict, pause the disputed
change, cite both, explain the options and risks, and ask the owner.

## Product identity

DriveLift moves the photos and videos stored on an Android phone into Google Drive, proves each
copy is intact, and only then removes the originals from the phone. It is a personal tool for one
user. `README.md` describes the product; `docs/HOW_IT_WORKS.md` describes the pipeline.

## Mandatory architecture

- Kotlin, Jetpack Compose, Material 3. Single `app` module, package `com.drivelift.app`.
- Layers by folder: `data/` (MediaStore, Room, settings), `drive/` (sign-in and Drive REST),
  `transfer/` (workers, retry, notifications), `ui/` (Compose). `ui/` never calls Drive or Room
  directly except through `AppViewModel`.
- Room is the source of truth for transfers. Byte-level progress is in memory only
  (`LiveProgress`); the database is written on real state changes.
- Background work runs in WorkManager under the unique names `drivelift-upload` and
  `drivelift-verify`.
- Drive access uses Google Identity Services `AuthorizationClient` and plain HTTPS (OkHttp). No
  client id, client secret, API key or refresh token is stored in the app or the repository.
- Shared objects come from `Graph` in `DriveLiftApp.kt`. No dependency-injection framework.

## Invariants that must never break

These protect the user's files. A change that touches them is high risk and needs an explicit
`VERDICT: PASS` for its exact commit.

1. **State machine.** `QUEUED -> UPLOADING -> UPLOADED -> VERIFIED -> REMOVED`. `FAILED` is only
   for things no retry can fix. `CANCELLED` is the user's choice. No state is skipped.
2. **Nothing is removed unverified.** Only `VERIFIED` rows are ever offered for removal, and
   `VERIFIED` requires both the size and the MD5 checksum of the phone file to equal Drive's.
   A file that could not be compared is never shown as verified or removed. A file that cannot
   be read right now is retried, not treated as gone.
   **Fresh check before removal (audit issue #2, 14 December 2026):** `VERIFIED` is history, not
   proof for now. Right before a removal request (and again when the text-only list is confirmed)
   every file is checked anew (`FreshRemovalCheck`): the Drive copy must exist with the signed-in
   account, be out of the trash and equal the phone file's current size and MD5. A changed file
   or a gone or trashed copy moves to `FAILED` with the reason and both copies are kept; a file
   that cannot be checked now (offline, unreadable) stays `VERIFIED` and is left out this time.
   A row is closed as `REMOVED` without a request only when the phone listing succeeded, the app
   sees all media, and MediaStore confirms the file's absence by its own address; a failed listing
   never reads as an empty phone. After Android's prompt, only files MediaStore confirms are gone
   are marked `REMOVED` and counted. Each request has its own id and reservations, saved with the
   screen across rotation, and ends only its own reservations (audit issue #36).
3. **Removal is confirmed by the user.** Deletion goes through `MediaStore.createDeleteRequest`.
   When the owner has granted Android's Media management access (`MANAGE_MEDIA`, owner decision
   on issue #24), DriveLift first shows its own text-only confirmation listing the verified files
   and Android then completes the request without its picture preview; otherwise Android's own
   dialog confirms. The app never deletes media without that confirmation and never asks for
   broad storage management access (`MANAGE_EXTERNAL_STORAGE`).
   **Opt-in exception (owner decision, 12 December 2026):** Settings > Removal has an
   "Auto-remove verified files" switch, off by default. Turning it on shows one warning and is
   itself the owner's standing confirmation: while it is on, verified files are removed without
   DriveLift's text-only dialog. Only `VERIFIED` files (Drive copy matched in size and checksum)
   are ever included, deletion still goes through `MediaStore.createDeleteRequest`, and without
   Media management Android's own dialog still appears. Each auto removal posts a notification
   with the count and the space freed.
   **Scope (issue #36):** invariants 2 and 3 govern migration cleanup, the removal of uploaded
   originals offered on Transfers. A user-directed delete from the Phone file manager is a
   separate operation: the user selects the files, DriveLift names them with count and size, and
   they go to Android's trash through `MediaStore.createTrashRequest` (recoverable for a limited
   time), never deleted outright. Confirmation follows invariant 3 (DriveLift's text-only dialog
   with Media management, otherwise Android's). It needs no Drive copy or `VERIFIED` status and
   never implies one exists. Files in a `QUEUED`, `UPLOADING`, `UPLOADED` or `VERIFIED` transfer
   are left out and named, so no transfer or removal step acts on a trashed source.
   **Phone folder move (owner request, 19 November 2026):** the user may move phone files to
   another phone folder through the move pill. Only the folder (`RELATIVE_PATH`) changes; the
   MediaStore URI, name and bytes stay, nothing is copied or deleted, and no Drive copy is
   involved or implied. DriveLift names the files, count, size and destination and asks first;
   files a transfer depends on (`QUEUED`, `UPLOADING`, `UPLOADED`, `VERIFIED`), files whose name
   is taken in the destination (any letter case), files already there and files on another
   storage volume (`VOLUME_NAME`; a folder move never changes it) are left out and named.
   Transfer rows are read again right before each file, Android's write consent is asked for
   files DriveLift does not own, and each moved file's folder is read back before it counts.
   Duplicate cleanup on the Storage screen (issue #42) is this same user-directed delete: the
   user picks copies inside a group of files with equal size and SHA-256, at least one copy of
   each group always stays, and the picked and kept copies are read again right before the
   request. Duplicates are candidates, never presented as safe to delete; nothing is removed
   automatically.
   **Smart Folder rules (owner request, 21 November 2026):** a rule the user creates and switches
   on may copy or move files between folders the user picked with Android's folder picker, or
   queue phone media for upload through the normal transfer pipeline. A move copies first,
   compares the written byte count with the original, and only then removes the original from
   the picked folder; on any mismatch or error the original stays and the file is logged as
   failed. A rule never removes MediaStore media (phone photos and videos listed through
   MediaStore), never touches files changed in the last 60 seconds or held by a `QUEUED`,
   `UPLOADING`, `UPLOADED` or `VERIFIED` transfer, starts switched off, offers a dry-run preview,
   and logs every file it handles or skips. Its code lives in `feature/intelligence/`.
4. **Retries have no limit.** Recoverable errors are retried forever with capped backoff. A
   dropped connection resumes from the byte Drive confirms, never from an assumed offset.
5. **A bad copy is never left looking good.** A size or checksum mismatch trashes the Drive copy
   and only then requeues the file. The Drive reference is kept until the trash call succeeds.
6. **Original bytes.** Only the unredacted original is uploaded. There is no fallback to a
   location-stripped stream.
7. **One row per phone file.** `mediaUri` is unique in `transfers`.

Enforce these in code and tests, not only in this document.

## Explicitly prohibited

- Reading or writing the Google Photos cloud library (not available to third-party apps).
- Any deletion on Google Drive other than (a) automatically trashing a copy that failed
  verification, or (b) moving files the user selected to Drive's trash after a confirmation that
  names them (file manager, issue #36). Permanent deletion and emptying the trash are never
  requested. Folders, and files a transfer still depends on (`UPLOADING`, `UPLOADED`,
  `VERIFIED`), are left out of (b).
- Analytics, crash reporting, ads, trackers, or any network call to a host other than Google's APIs,
  with one exception. **Owner decision, 29 November 2026 (Save to DriveLift):** a download the user
  starts (a pasted link, or a link or picture shared to DriveLift) may be fetched from any http or
  https host. Nothing else changes: no analytics, no ads, no trackers, no unprompted background
  calls, and DriveLift never contacts a host the user did not choose by saving a link.
- Storing tokens, passwords, or account identifiers anywhere except the account email kept in
  app-private preferences to pin background token requests. **Scope (issue #42):** a Drive
  favorite records a one-way SHA-256 of that email in the app-private database, so it opens and
  is looked up only for the account it was starred with; the email itself is not stored there.
  **Owner decision, 29 November 2026 (social sign-ins for Save to DriveLift):** the one other thing
  that may be stored is a social-media sign-in session (X first, other platforms later). It is kept
  encrypted with Keystore-backed storage, scoped to that platform's own domain, never logged and
  never sent anywhere else, and each one has a sign-out that wipes it. Passwords are never stored:
  the user signs in on the platform's own page in a web view and only the session is kept.
- Emoji anywhere (UI, code, comments, docs, commit messages). Em-dashes in UI copy.

## Save to DriveLift (owner request, 29 November 2026)

A picture or video can be saved from a pasted link, or shared to DriveLift from another app. It
always saves the largest original quality the link offers; there is no quality picker (for X
pictures it asks for `name=orig`). Files are written to the phone's media store, in
`Pictures/DriveLift` or `Movies/DriveLift`, with no storage permission. The queue is its own
`downloads` table and worker (`drivelift-save`), apart from Drive transfers: a saved file is
ordinary phone media, never a Drive copy and never `VERIFIED`, and no transfer or removal step
treats it differently from other phone files. Recoverable errors retry with a growing wait and no
limit; a link that is not a picture or video, or that the site refuses, fails once with a reason
and can be retried by hand. Code lives in `feature/savelink/`. Pictures are asked for at the original
size and a video or GIF uses its highest-bitrate mp4 variant.

**Owner decision, 30 November 2026 (X sign-in, route A).** "Sign in to X" opens X's own login page
in a web view inside DriveLift. DriveLift never sees, stores or logs the password. Only the two X
session cookies (`auth_token`, `ct0`) are kept, sealed with an Android Keystore key
(`XSessionStore`, `KeystoreSecretBox`), and sent only to X's own host. "Sign out of X" wipes them
and removes X's cookies from the web view. With a session, an X post is read through X's web API
(`statuses/show`); without one, through X's public embed address (`cdn.syndication.twimg.com`), which
answers only public posts. Both sit behind one interface (`XPostSource`) so another route can be
added later. A post that needs a sign-in, when the user is not signed in, says so and offers "Sign in
to X". A session that X refuses says so and asks the user to sign in again. Shared links to one post
are stored under one address, so the same post added twice is "already in the list".

**Owner requests, 12 and 13 December 2026 (Instagram and Facebook savers).** Instagram posts, reels
and videos (`IgModel`, `IgSource`, `IgSessionStore`) and Facebook posts, reels, videos and photo posts
(`FbModel`, `FbSource`, `FbSessionStore`) save the same way as X: public ones without a sign-in, others
through a sealed session (Instagram `sessionid`/`csrftoken`, Facebook `c_user`/`xs`) sent only to that
platform's own hosts, with redirects followed by hand and never to another site. Videos are the
progressive mp4 the site plays, which carries the sound. Both sign-in pages share `SocialSignIn.kt`:
only the top page is held to the platform's domain (frames load; a rule that also blocked frames left
Instagram's page white on a Pixel 8 Pro in preview.68), and a page that finishes without drawing a
field or text shows a failure bar with a diagnostic line and Retry, which opens another entry address.
preview.69 still showed a white page on that phone with no bar, because the page reported that it had
loaded. Since preview.70 the screen trusts what it shows, not what the page says: a timer from screen
open takes a small picture of the web view as shown (`PixelCopy`) and, unless something visible
appears within 15 seconds, shows the bar. Retry builds a fresh web view another way
(`SignInRenderMode`: standard, then software drawing with a dark page on black, then software with a
light page), a renderer crash is caught, and a grey status line under the title always shows the last
page event, host, view size, field count, screen state, mode and WebView version for phone reports.
preview.70 on the phone: Facebook had its two login fields in the page but never drew them in any mode,
and Instagram drew its landing page, then went blank after Log in. Since preview.71 the modes are
software then standard drawing with the web view's own user agent ("wv" kept), and only the third try
says Chrome: the spoofed Chrome identity is the leading suspect for Meta's login scripts failing in a
web view. Instagram opens `accounts/login` directly; Facebook tries m., www., then mbasic login. The
probe counts fields actually shown (visibility, display and opacity up the tree) and whether the page
thinks it is hidden, page script errors (console ERROR) are counted with the last one shown with
addresses cut to their host, and the blank watchdog keeps running after the page first showed.

**Settings location (owner request, 13 December 2026):** Settings opens from a gear at the top of the
main (Phone) page header (testTag `phone-settings`) and from a button on the photo access screen, over
any tab; Transfers has no gear. Back returns to where Settings was opened.

**Volume bubble edge and ring (owner request, 13 December 2026):** the bubble rests half behind the
screen edge (`BubblePlacement.dockedX`), slides fully out while touched (`shownX`) and tucks back
`TUCK_DELAY_MS` after the last touch. `BubbleRingDrawable` draws its ring from `bubbleRing()`: red
while media is muted or at 0, cyan top half and red bottom half when the ringer is also silent.
After preview.71 the owner asked for no new APK until he says so: merge on green, but build no release kit.

## Encrypted vault (owner request, 10 December 2026)

The Vault chip on the Phone screen opens `VaultActivity`, a window of its own with `FLAG_SECURE`
(no screenshots, recording or Recents preview). It opens only after Android's own unlock
(`BiometricPrompt` with Class 3 fingerprint or face, or the phone's screen lock as fallback; it does
not use the DriveLift App Lock PIN) and locks again whenever the window leaves the screen, except
while a picker, Android's trash dialog or Settings that the vault opened is on top. Unlock state is
in memory only, so a restarted process starts locked. Code lives in `feature/vault/`.

Files are encrypted with Tink streaming AEAD (`AES256_GCM_HKDF_1MB`, pinned `tink-android:1.15.0`)
into `noBackupFilesDir/vault`: `vault-key.bin` (the Tink keyset, sealed with the Android Keystore
key `drivelift-vault-key`, not tied to fingerprints or the screen lock), `index.bin` (the encrypted
list of names, types, sizes and SHA-256), and `items/<id>.data` and `.thumb`. Associated data binds
each file to its id and role. Files are shown by decrypting in memory as they are read (images,
video and audio through a seekable channel, PDF through an anonymous `memfd`, text); no decrypted
copy is written to storage. Export writes a normal, unencrypted copy to a document the user creates
and checks its size and SHA-256.

Invariants:
- Adding a file never touches the original. An entry is listed only after the encrypted copy was
  read back and its size and SHA-256 match what was read from the source.
- Originals are removed only by an explicit, confirmed step after that check, through Android's
  trash request (recoverable), leaving out files a Drive transfer holds (QUEUED, UPLOADING,
  UPLOADED, VERIFIED) and files that are not phone media. The check against transfers and the
  vault list is repeated right before the request, and each file's trash state is read back.
- Deleting from the vault is permanent and always asks first.
- An existing key file is never replaced; a new key is made only when the vault holds no files. An
  index that cannot be read is never overwritten.
- The vault is not backed up and does not move to a new phone. Uninstalling DriveLift, clearing its
  storage or a factory reset deletes the vault and its key for good. The screens say so.

## Native design system

One theme, one source of truth. Every screen follows these rules. The look was set by the owner
on 17 November 2026 and consolidated in PR #92: futuristic dark glass with unified semantic tokens.

1. **One dark theme.** A deep indigo night sky that warms to violet at the bottom, with deep
   navy/charcoal translucent glass surfaces on it. There is no light theme. All raw colour values
   live in `ui/Theme.kt` and nowhere else; screens read `MaterialTheme.colorScheme` and
   `GlassPalette`. Android XML resources cannot read Compose colours, so the launcher icon, widget
   drawables, and window theme repeat values from `ui/Theme.kt`; `LauncherIconTest` fails if the
   icon uses any other.
2. **Colour by meaning.** Electric cyan (`#00D4FF`, `primary`) marks primary actions and lead
   interactive highlights. Soft violet (`#A78BFA`, `secondary`) provides secondary accents and
   atmosphere. Neon green (`#34F5A0`, `tertiary` / `SuccessGreen`) marks live, charging, verified,
   and success states. Red outline and glow (`#FF4D6D`, `error` / `DestructiveRed`) is reserved
   strictly for stop and destructive actions (never for neutral body text or inactive tiles).
3. **Single shared GlassSurface.** `GlassBackdrop` is drawn once at the root, and once more inside
   a full-screen dialog because a dialog is its own window. Screens and scaffolds on it are
   transparent. Every glass surface uses `GlassSurface` in `ui/Glass.kt` with one of four levels:
   `Panel`, `Bar`, `Island`, and `Hero` (deep navy/charcoal 70-85% opacity, 1-1.5 dp top-left lit
   border, real backdrop blur via `RenderEffect` on API 31+ with denser glass fallback on API 30).
   `GlassPanel`, `Modifier.glass`, and `Modifier.glassBar` delegate to this single implementation.
   Glance RemoteViews widgets use the matching `GlassWidgetStyle` in `ui/GlassWidgetStyle.kt`
   (translucent gradient, hairline border, top-left highlight). Sheets, dialogs, and menus stay
   solid (`surfaceContainer` roles) so text on them is readable. Never nest glass inside glass:
   nested `GlassSurface` calls degrade to flat semantic control wells (`GlassPalette.Well` and
   `GlassPalette.WellEdge`). Screens must not define ad-hoc local glass variants or local blur
   effects (enforced by `.github/gate/glass_lint.py`).
4. **Consolidated tokens and concentric corners.** All spacing, sizes, shapes, motion durations,
   and feature-specific dimensions (`Tokens`, `Tokens.Cockpit`, `Tokens.Cleaner`, `Tokens.AppLock`)
   live in `ui/Tokens.kt`. No raw `dp` or millisecond values in screens, and no scattered
   per-feature `*Tokens.kt` objects. Nested rounded surfaces derive concentric corner radii using
   `Tokens.concentricRadius` / `Tokens.concentricShape` (`inner = outer - inset`). A new token
   needs a reason stated in the pull request.
5. **Motion.** State feedback (selection, progress) and navigation: a new level slides and fades
   in, bottom bars (selection bar, move pill) rise and sink, thumbnails fade and grow in as their
   picture arrives, and the predictive back gesture previews a step up (owner decision, 19
   November 2026: full motion). Durations come from `Tokens.Motion` through `AppMotion.spec` and
   `ui/Motion.kt`, so everything snaps when the phone has animations turned off. Nothing loops or
   moves on its own: no animated backdrop, no auto-scrolling marquee SSID text, nothing that runs
   without a change of state. **Owner decision, 10 December 2026 (Battery screen):** the one
   exception is the charging liquid on Cockpit Hub's Battery screen. Its waves and bubbles loop
   only while the phone is charging and that screen is on view; on battery, when full, or with
   animations turned off it rests at the battery level with a still surface. The loop is read only
   while drawing (no recomposition per frame), and the figures refresh every 2 seconds only while
   the screen is resumed. The island's charging alert follows the same rule: its small battery
   icon fills to the level and its liquid edge rolls for the few seconds the alert shows, and rests
   with animations turned off.
6. **One thing leads** on each screen: the display-size figure, title or the dot gauge on
   Transfers, or the Play/Pause control on the video player. Glow and gradient are reserved
   for the backdrop, that lead element, a selected thumbnail's electric cyan glow, and destructive
   stop controls' red outline and glow. Ordinary panels, wells, and pills use plain token borders
   and no glow.
7. Every interactive element has a touch target of at least `Tokens.TouchTarget` (48 dp) and a
   content description or visible label. A secondary circular well or compact pill may draw a
   smaller visual container (40 to 44 dp) only when its touch target is still at least 48 dp
   (`Modifier.minimumInteractiveComponentSize()` or equivalent padding).
8. Layout must hold at font scale 1.5 and on a 320 dp wide phone. A row with text beside a
   button stacks them from `Tokens.STACK_AT_FONT_SCALE`.
9. Every screen handles loading, empty, error and populated states.
10. UI copy is plain and specific: what happened, why, what to do. No marketing words.
11. **Tabular digits.** Every timecode, playback speed, transfer figure (bytes, rate, time
    left, percentage) and numeric counter uses tabular numerals (`fontFeatureSettings = "tnum"`,
    set in the theme's text styles or a shared style), so digits do not shift as they change.
12. **Text emphasis by token.** Secondary and muted text uses the theme's colour roles (for
    example `onSurfaceVariant`), never an ad hoc opacity on a colour.
13. **Layout follows the content.** Vertical list screens (Transfers, Settings, folder lists)
    stay lists; no dashboard or Bento grid is imposed on them. Design guidance written for
    other products (currency, analytics, subscription examples) does not apply here.

The owner's reference image set a direction, not a feature list. Do not add subscriptions,
upgrade prompts, other cloud providers or iOS chrome because a reference shows them.

How to build and prove a UI change is in `docs/UI_WORKFLOW.md`.

## Engineering rules

- One concern per pull request. No unrelated refactors.
- Every change goes through a branch and a pull request. `main` is updated by merging a pull request only after ChatGPT posts `VERDICT: PASS <sha>` for the exact current head and required CI checks pass.
- Pin dependency versions. State deliberate upgrades in the pull request.
- Do not claim something works without evidence: a test, a build, a screenshot, or a device run.
  State plainly what was not checked.
- Failed validation means status `BLOCKED` with the failing output, never "done".
- Never commit credentials, tokens, personal data, or real photos. Test data is synthetic.

## Open decision: debug signing key in the repository

`keystore/debug.keystore` is committed so builds from a PC and from GitHub Actions share one
SHA-1 fingerprint, which is what the Google Cloud OAuth client is bound to. This is a deliberate,
documented exception to "never commit signing material". It holds while the repository is private
and the app is not published. The alternative is to store the keystore as a GitHub Actions
secret. Changing this is the owner's decision; do not change it in passing.

## What is not verified yet

Keep this list honest and update it when it changes.

- The app has not been run on a physical phone or against a real Google account.
- Colour contrast and touch-target sizes have not been measured.
- Screenshot tests render on the JVM. Thumbnails are generated gradient pictures and the Drive
  listing is made-up entries from a fake. They do not show real photographs or video frames,
  the real Drive service, animation, scrolling, or Android's own dialogs (permission, Google
  consent, removal).
- Battery screen and island charging alert: the figures are tested only against a fake battery
  broadcast. Current, charge counter, cycle count and charger rating differ by phone maker and
  have not been checked on a physical phone, nor has the animation's battery cost been measured.
- X sign-in (Save to DriveLift): the signed-in web API read and the sign-in page are tested only against
  local fixtures and a local server. They have not been checked against live X on a phone yet.
- Instagram and Facebook savers: post parsing and routes are tested only against local fixtures and a
  local server, and the sign-in pages only as pure rules. Live Instagram and Facebook pages change
  often and have not been checked on a phone yet.
- Encrypted vault: the encryption engine is tested on the JVM with an in-memory key; Android Keystore,
  BiometricPrompt with the screen-lock fallback, the media trash request, video playback through
  the decrypting data source and PDF rendering from memory have not been checked on a phone yet.
- Cellular signal: the serving cell is chosen from registered cells (data network kind first, then 5G, then any with a real dBm), and the GSM -51 dBm ceiling is kept only for a registered cell with a level above 0. This is tested only against made-up cell readings, not against a real modem on a phone.
- Glass uses `RenderEffect` blur on API 31+ with denser glass fallback on API 30; hardware GPU blur
  compositing has not been verified on a physical phone yet.

Sign-in pages after the preview.71 phone test (13 December 2026, 5:54 PM, Pixel 8 Pro, WebView 159): both Instagram and Facebook still showed a white page, though the page reported 2 text boxes shown and Facebook's script stopped with "Cannot read properties of undefined (reading 'get…". The next change (no APK until Umair asks) fills in navigator.credentials before the page's scripts (androidx.webkit document-start script, plus a fallback in onPageStarted), turns on the page database, stops the X-Requested-With header, and gives the web view a pale grey background so a screenshot tells "the page drew white" from "the page drew nothing". The grey status line now shows the first script error whole with its host and line, the page's own size, what covers the first text box, and whether the web view's own drawing (apart from the screen) shows the page. Retry order: standard drawing in the app, then the page on a plain screen of its own outside Compose (SignInPlainActivity), then software, then Chrome's identity.

Release preview.72 (build 64, 13 December 2026): built at Umair's request from main with the sign-in fix (PR #149) and the volume bubble edge and ring (PR #148). APKs are held again after this until he asks.

Instagram saving after the preview.72 phone test (13 December 2026, 1:15 AM PKT 14 December, Pixel 8 Pro): the sign-in worked, but saving a public reel failed with "info not json, page 404, gql 403, open 404", while another downloader on the same phone saved it. IgSource now asks Instagram the way its own web site does: a computer Chrome's name (`IgSource.USER_AGENT`) with the web app id, X-ASBD-ID 198387 and X-IG-WWW-Claim 0; signed in, the media info on i.instagram.com (`Graph.igAppApiBase`) then www, then the web post query (GET `graphql/query/?doc_id=…`) with the session; every visitor then gets Instagram's own anonymous `csrftoken` (from `api/v1/web/get_ruling_for_content`, or the post page, or a fresh random token sent as both cookie and header) and asks the same query with it; the old `?__a=1` page reply is last. The session goes only to www and i.instagram.com; no request follows a redirect. A reply that is a web page in place of JSON is coded "html" or "html login". Signed in, a visitor route turned away no longer makes the message ask for a sign-in.

Facebook sign-in after the preview.72 phone test (same evening): m.facebook.com drew white in every mode under the web view's name, with 2 fields on the page covered by the html layer and "Cannot read properties of undefined (reading 'getElementsByTagName')" at z-m-static.xx.fbcdn.net:74. `SignInSite.identityFor` now sets the browser name by address (`SignInIdentity`): Facebook opens www.facebook.com/login under a computer Chrome's name (zoom on), then m.facebook.com/login under phone Chrome's name, never the web view's; mbasic is dropped. The status line names the identity used.

Release preview.73 (build 65, 13 December 2026): Instagram saving after sign-in and Facebook sign-in under Chrome's name (PR #151), retry when Instagram is busy while giving the visitor token (PR #152, Codex review). Umair lifted the APK hold the same evening: once a batch of fixes is merged and main is green, build and release the APK without asking. Before merging any PR, read every Codex review comment and fix the valid ones in the same PR.

Instagram saving after the preview.73 phone test (14 December 2026, 5:05 PM PKT, Pixel 8 Pro, signed in): post Dg2mnA6xlJU failed with "info shape, web info html, gql 302, open gql 401 login, open 404". The app host answered JSON that was not a post to a computer browser's name, and the web query GET was redirected. Signed in, IgSource now asks i.instagram.com the way Instagram's own iPhone app does (`IgSource.APP_USER_AGENT`, app id `IPHONE_APP_ID`, `IG-Intended-User-ID`, the session cookies), then the www media info with the web headers (always, also when both hosts are one in tests), then the web query as a GET and then as the form POST Instagram's web site sends (`variables`, `doc_id`, `server_timestamps`). Failure codes now say more without any secret: "shape" carries Instagram's own short reason (`IgModel.shapeCode`, letters, digits and spaces, 32 characters at most) and a redirect that is not a log-in says where it pointed ("to /", "to p", "elsewhere"; `IgSource.redirectHint`), never the address.

Release preview.74 (build 66, 14 December 2026): Instagram saving asks the app host as Instagram's app and posts the web query (PR #154, Codex found nothing). Released without asking under the lifted APK hold.

Instagram saving after the preview.74 phone test (14 December 2026, 7:28 PM PKT, signed in): "info shape were sorry but something went wr, web info html, gql 302 to /, gql post 302 to /, open gql 401 login, open 404". Instagram sent every signed-in query home: only sessionid, csrftoken and ds_user_id went with it, under a computer's browser name, while the sign-in was made by the phone's Chrome with Instagram's device cookies (mid, ig_did, datr and the rest). `IgCookies.browserCookies` now keeps every other plain Instagram cookie from the sign-in page (sealed with the session; names `[A-Za-z0-9_]`, printable values without spaces, commas or semicolons, 4,000 characters in all), and IgSource sends them all. Signed-in web routes go out as the sign-in browser (`SaveLinkWorker.signInBrowserName`, the web view's Chrome name through `XWebUserAgent.build`) with the phone web site's app id `MOBILE_WEB_APP_ID`; the order is web info, app info (iPhone app headers), web query GET, web query POST. A sign-in saved before preview.75 has no browser cookies and fails as "sign-in expired … old sign-in" so the user signs in again.

Main page tiles and Save to DriveLift (owner requests, 14 December 2026, PR #157): the "Save link" button in the Folders heading became a Downloader tile, beside a new Google Photos tile in a row above the vault. On Save to DriveLift the "Paste a link" card is a drop-down, closed when there is a list (search bar and tiles first) and open on an empty list. The Google Photos tile uses Google's Photos Picker API (an app can no longer read the whole library since March 2025): DriveLift asks for the photospicker.mediaitems.readonly scope through Google Identity Services (same OAuth client as Drive, pinned to the Drive account), creates a picking session, opens Google's picking page in a Chrome tab over DriveLift, and a background worker (GooglePhotosImportWorker) waits for the picks and saves the originals to Pictures/DriveLift/Google Photos, skipping items already imported (by Google's item id, or a file of the same name there). The Photos Picker API has to be enabled in the Google Cloud project that holds DriveLift's Android OAuth client; until then Google answers SERVICE_DISABLED and the tile says so.

Release preview.75 (build 67, 14 December 2026): Instagram sends every sign-in cookie as the sign-in browser (PR #156, one Codex finding fixed), the Downloader and Google Photos tiles and the Paste a link drop-down (PR #157, one Codex finding fixed: picks that meet no connection are retried and the picking session is kept). Released without asking under the lifted APK hold. The Google Photos tile needs the Photos Picker API enabled in the Google Cloud project that holds the Android OAuth client.

Release preview.76 (build 68, 14 December 2026): the ChatGPT audit fixes (PR #158): #2 a fresh Drive check right before any removal and a failed phone listing never read as an empty phone; #36 one removal request at a time with its own id and reservations, saved across rotation and released on cancel, leave or cancellation; #29 the frame-step hold ends when the press is cancelled; #110 the collapsed call island keeps its timer whole; #14 CI checks real PNGs, a non-zero JUnit count and a second launch with no permissions (a current-Android emulator skipped for cost). Codex found four more edge cases across two rounds, all fixed, then a clean review. Auto-remove stays off by default. The Photos Picker API was enabled by the owner on 15 December 2026, 12:04 AM PKT.

Instagram saving after the preview.76 phone test (14 December 2026, signed in, then signed out and in again): post DghNllfApL5 failed with "web info html, info shape were sorry but something went wr, gql 400, gql post 400, open gql 401 login, open 404". The same reel plays in a plain browser that is signed out, so the post is public and the sign-in was never the cause: Instagram turns away the queries DriveLift built by hand (a copied query id that Instagram has retired, and none of the page tokens its own page sends). Guessing request shapes, as previews 72 to 76 did, cannot keep up because Instagram changes them without notice. `IgPageReader` now opens the post page in a web view nobody sees (in its own web view profile "drivelift-ig-reader" with its own cookie jar, so it never touches the sign-in screens' cookies; the signed-in cookies are set for that load only and that jar is emptied after; on a web view too old for profiles it reads the public page signed out), lets Instagram's own page fetch the post, and reads the post JSON from what the page received (`IgPageCapture`: fetch and XHR answers and the page's embedded JSON, posted back over a web message listener limited to the Instagram origin and main frame). The old `IgSource` queries stay as the fallback, and a failure lists the page reader's code first ("page nothing", "page no post", "page old web view", "page error"). Test posts: DghNllfApL5 and DgNGaxOAVmC.

Screen brightness on the volume panel (owner request, 14 December 2026): a brightness row under the stream sliders with a 1 to 100% slider and Auto, 50%, 80% and 90% chips. Percent maps to Android's 0 to 255 setting on Android's own brightness slider curve (`BrightnessCurve`, from Android's BrightnessUtils), so 50% here matches 50% on Android's slider. Changing it needs "Modify system settings" (WRITE_SETTINGS); the first tap without it opens Android's page for DriveLift and changes nothing.

Release preview.77 (build 69, 15 December 2026): charging current in mA alternates with watts in the island pill and the charging card adds Current (PR #161); a download shows its own island pill with a progress ring, time left and size left over total, and its open button goes to the Downloader (PR #162); the closed Paste a link card is one slim row (PR #162); screen brightness with Auto, 50%, 80% and 90% on the volume panel, asking for the Modify system settings permission in the app (PR #163); Instagram posts are read through Instagram's own page (PR #163). Codex found six edge cases across PRs #162 and #163 (stale progress during retries, the download open button, a reel taken as its cover, the reader sharing the sign-in cookie jar, a lost drawing process closing the app, a half-loaded carousel), all fixed, then clean reviews. The volume panel is not on the evidence sheets: its screen test stalled CI, so the brightness tap is covered by plain unit tests (`BrightnessTapTest`). Not phone-tested at release.

Facebook passkey screen (preview.77 phone test, 15 December 2026): signing in to Facebook under Chrome's name, Facebook offered the account's saved passkey ("Use face scan, fingerprint or screen lock"), the web view answered "Error connecting to Credential Management service" and the page froze greyed out (Continue and Try another way did nothing). Passkeys cannot work in DriveLift's web view: Android only lets listed browsers use a passkey for another site inside a web view. `SIGN_IN_PAGE_HELPERS` now removes `PublicKeyCredential` and turns any passkey request (`publicKey`, or conditional mediation) down at once with NotAllowedError, as a cancelled prompt would, so the site goes on to the password. Other credential requests reach the web view unchanged.

Release preview.78 (build 70, 15 December 2026): preview.77 plus the Facebook passkey fix (PR #165): sign-in pages no longer offer passkeys, so Facebook goes on to the password instead of freezing on its passkey screen. Codex review clean. Instagram saving on preview.77 was confirmed working on the owner's Pixel 8 Pro on 15 December 2026. Not phone-tested at release.

Facebook passkey screen, second round (preview.78 phone test, 15 December 2026): Facebook still opened on its passkey screen for the remembered account ("Umair Sheikh · Facebook"). The page no longer froze, but Continue did nothing (the passkey request is turned down) and "Try another way" led back to the same greyed screen. Facebook went there because the sign-in web view kept cookies from earlier tries and Facebook remembered the account. Now (`SignInSite.startClean`, Facebook only) every Facebook attempt starts with the sign-in web view's cookies and page stores wiped, so Facebook shows its email and password form; the sealed session is kept apart and is not touched. Facebook's phone page under phone Chrome's name is first again (its preview.72 script error came before the page helpers), the computer page second. When a page still asks for a passkey with no text box shown (the probe's 8th value), a bar under the status line says a passkey can't work inside DriveLift and offers "Password page", which opens the next way, clean. The status line also no longer shows an old "web view drew blank" reading once the screen shows the page (preview.78 showed it beside a drawn page). The bar stacks its text above the button at large font scales and on compact phones (`SignInPasskeyBarTest`). The plain sign-in screen (attempt 1, its own page) shows the same text and "Password page" button when its probe sees a passkey page; that button closes the screen with `EXTRA_PASSWORD_PAGE`, and the sign-in moves on to its next clean attempt.

Release preview.81 (build 73, 16 December 2026): preview.80 plus PR #171 (Facebook share links and photo posts read through Facebook's own page while signed in), PR #172 (download speed on the island pill and saving tile, heat sign beside the download ring, time left from an 8 second speed window) and PR #173 (Downloader progress panel in the Transfers style, two-arc gauge with the outer arc for the batch and the inner arc for the current file, Transfers gauge no longer jumps between files). Codex review clean. Not phone-tested at release.

Release preview.80 (build 72, 16 December 2026): preview.79 plus PR #169: a Private DNS on/off tile in the expanded island (setup through Auto Mode if needed), battery and heat fixes (island animations stop after a few cycles and pause with the screen off, Unrestricted battery now optional), a prominent heat warning on the island at 40 °C and above, and an end to the constant location use (the signal chip no longer reads location-guarded cell and Wi-Fi details every 3 seconds). Codex review clean. Not phone-tested at release.

Release preview.79 (build 71, 15 December 2026): preview.78 plus the second Facebook passkey fix (PR #167): every Facebook sign-in attempt starts with the sign-in web view wiped so Facebook shows its email and password form, the phone page opens first, and a passkey page offers a "Password page" button on both sign-in screens. Codex review clean. The charging W/mA pill was confirmed working on the owner's Pixel 8 Pro on preview.78 (449 mA). Not phone-tested at release.

Battery and heat (owner's report, 16 December 2026): the Pixel 8 Pro's Battery page said "DriveLift is using a lot of battery in the background" and the phone ran hot. Likely causes found in code, not yet measured on a device: the island stays composed while the screen is off (it is only hidden with View.GONE), so the battery chip's one-second loop kept reading the battery and writing battery history all night; and the island's edge glow (during any live activity, and always on the small second bubble) plus the battery chip's charging wave and drain pulse were infinite transitions read in composition, so the island recomposed at the display's refresh rate nonstop. Fixes: the battery chip and the charging card read nothing while the screen is off, and the chip reads every 5 s on battery (every second on the charger, where W and mA swap); the glow, wave and pulse now run a few times when an activity starts or changes, then hold still (rememberBoundedLoopPhase), and the glow's phase is read only in the draw phase. Not called fixed until the owner's phone shows the Pixel warning gone.

Battery setting (16 December 2026): after the owner set DriveLift's background battery to Optimised (it had been Unrestricted), the battery fell from 42.6 °C to 34 °C. The island does not need Unrestricted, since it pauses with the screen off, so the cockpit setup row now calls Unrestricted battery optional and says Optimised runs cooler.

Location use (16 December 2026): the owner's privacy panel showed "Location: In use by DriveLift" all the time. Three reads that Android counts as location access ran every few seconds with the screen on: the signal chip called TelephonyManager.getAllCellInfo and WifiManager.getConnectionInfo on every 3 second telemetry tick, and the quick controls kept a NetworkCallback with FLAG_INCLUDE_LOCATION_INFO registered for the whole service life, so every Wi-Fi signal change was a location check. Now CockpitSignalReader takes cells from SignalStrength and the Wi-Fi RSSI from the network's capabilities (no location access), the callback has no location flag, and the Wi-Fi name is read from WifiManager once per network and only with the screen on (CockpitQuickControlsController.lookUpSsidOnce). The only location listener left is the passive one for the speed readout, registered only while a Google Maps navigation activity is showing. CockpitLocationUseTest covers this.

Private DNS switch (owner's request, 16 December 2026): a full-width Private DNS tile in the expanded island's quick deck. A tap turns Private DNS off, or back on to the provider hostname used last (remembered from Android's own setting, never hard-coded); a long press opens network settings. Writing private_dns_mode and private_dns_specifier needs WRITE_SECURE_SETTINGS, which Auto Mode's one-time setup grants on the phone; without it a tap changes nothing, says "Set up Auto Mode once so DriveLift can switch Private DNS" and opens Auto Mode (no computer steps). The tile reads the settings only when the island expands, so it adds no background work. The same tile works in the Cockpit Hub's island preview (CockpitSetupScreen passes onTapDns and onLongPressDns; there a missing grant calls requestOpenAutoMode()). MainActivity's Auto Mode request closes every screen drawn ahead of Auto Mode, the Drive destination picker and its sheet included, and switches to the Phone tab, so the setup always shows. Auto Mode does not need photo and video access: when that access is missing, the Phone tab shows Auto Mode (if asked for) ahead of the media permission screen.

Heat warning (owner request, 16 December 2026): at a battery temperature of 40 °C or more the island shows a red warning sign. Collapsed, the battery chip turns into a red triangle with an exclamation mark and the temperature ("43°" over "hot"), ahead of every other chip state; expanded, a full-width red banner reads "Phone is hot: 42.6 °C" with a line on letting it cool. It clears only once the battery falls below 39 °C (HeatWarningTracker), so it does not flicker at about 40 °C. The temperature comes from the battery reading the chip already takes, so it adds no reading and stops with the screen off like the rest. A call, screen recording, navigation or download keeps the whole collapsed pill, so then the sign shows in the expanded island only: the banner sits above the dedicated call, recording and navigation cards as well as the regular card.

Facebook post saving (preview.80 phone test, 16 December 2026): signed in to Facebook in DriveLift, saving a Facebook post failed with "Facebook changed its site ... (code desktop no media, phone no media)". `FbSource` read the post page outside a browser (OkHttp) with only the two session cookies, and the page held no video or photo DriveLift knew. Three changes, the same lesson as Instagram's: (1) `FbPageReader` opens the post page in a web view nobody sees, in its own web view profile "drivelift-fb-reader" (the shared sign-in jar is never touched; the profile's jar is emptied after each load; a web view too old for profiles reads signed out), under a computer Chrome's name, and `FbPageCapture` reads the post from the page's fetch and XHR answers, its embedded JSON and its Open Graph tags, posted back over a web message listener limited to Facebook's own origins and the main frame. An HD video is taken as soon as it arrives (a smaller file only once the page is done, in case the HD one comes later), and for a reel or video link only video data that names that id (another reel's data is never saved for it; a share link such as /share/v/... takes the id from the address the page redirects to); pictures, gathered from every text the page sent (a photo link takes its own photo), only after the page's done mark four seconds after load, and a reel or video link is never saved as its cover picture. A turn to Facebook's log-in page ends the read ("page login"); signed in, that reports the sign-in as expired so Umair signs in again. `FbSource` stays as the fallback, and a failure lists the page reader's code first ("page nothing", "page no media", "page login", "page old web view", "page error"). (2) `FbModel` also reads Facebook's newer video list (`progressive_urls` with `metadata.quality` HD) and signed-in photo data (`"__typename":"Photo"` with `image.uri`, only the linked photo for a photo link). (3) The Facebook sign-in now keeps Facebook's browser cookies (`datr`, `sb`, `fr` and the like) and the sign-in page's browser name, sealed with the session as Instagram's are; sign-ins made before preview.81 still open with just the two session cookies. The sandbox cannot reach facebook.com, so live posts were not tried before release; FbPageCaptureTest and FbSaverTest cover the shapes above with fixtures.

Battery intelligence (owner request, 17 December 2026; PR #179, preview.82): the Battery screen adds a charger check, a 24-hour chart, an apps section and a 7-day list. `BatteryHistoryModel` keeps a week of `LevelSample`s (level, on charger, screen on; a new one only when one of the three changes, and on every screen on or off from `CockpitModule`), stored as compact rows under "levels". `BatteryTimelineModel` gives hourly buckets (charged, used with the screen on, used with it off; a change counts in the hour of the later sample), daily buckets, and drain per hour by screen state on battery (gaps over 6 hours left out). A reading up to 10 minutes older than the last sample is ignored; a bigger step back resets the record (clock set back). `ChargerCheckModel` says Peak (60% or more of the rating going into the battery), Moderate (30% to 60%), Slow (under 30%, or a USB port), or Optimal when full, paused by the phone, at 40 °C or more, or at 80% or more; without a rating it uses 15 W and 7.5 W. Each charge keeps its peak watts and the charger's rating. Per-app use is an estimate: each hour's screen-on drain shared by screen time from UsageStatsManager events (Usage access). Android's own per-app figures (system-only through the API) are read on request through Auto Mode with the fixed read-only command `dumpsys batterystats -c` filtered to `pws` and `pwi` lines; never use `--checkin`, which deletes Android's saved checkin file.

Pixel 8 Pro report and main-screen Battery tile (owner request, 17 December 2026; PR #181, preview.83): the island's left cluster now drops the Wi-Fi arcs (keeping the coloured dBm figure) before the battery chip loses its W/mA text (`IslandLeftClusterMath.plan`). Days before the first battery reading show "No data" (`DayBucket.hasData`). The charger check calls a low figure the phone's doing, not the cable's, when this charge peaked higher earlier or the battery is at 37 °C or more; it suggests another cable only when the whole charge stayed low. Apps whose label lookup fails get a readable name (`AppBatteryModel.fallbackLabel`, e.g. Pixel Launcher; a `<queries>` HOME intent lets the launcher resolve). The Battery card shows a health estimate: capacity now against the design capacity for known Pixel models (`BatteryDetailsModel.DESIGN_CAPACITY_MAH`). The Phone tab's grid is now [Vault | Favorites] and [Battery | All Files]; the Battery tile (`BatteryHomeTile.kt`) shows the level and alternates W and mA with the charger check and temperature, and opens the Battery screen. A timed-out Google Photos pick no longer stays as the tile's subtitle (`GooglePhotosStatus.lineAfter`).

Island download visibility (owner report, 18 December 2026: "No video downloading visibility in the island"; PR #183, preview.84): `SaveLinkWorker` published `SaveProgress.state` only from inside `write()`'s byte loop, every 400 ms, and reset it after each item. Reading an Instagram or Facebook post (page readers, resolve calls) takes seconds before the first byte, and a short video then arrives in a second or two, so the island pill rarely showed. Now `save()` publishes a `reading` state (name or host) before the link is read, and `write()` publishes zero bytes as soon as the file opens. `DownloadFigures.reading` makes the pill show the turning ring with "Reading" over "link", the expanded island "Reading the link. The download starts next.", and its own spoken text.

Battery chart and home screen widget (owner reports, 18 December 2026: "Chart is not cool, lack basic information, what should I do with these bars only", "Widget icons are too small, what else can be done to fill blank spaces", "Can I've all if them"; PR #185, preview.85): the Battery screen's 24-hour chart now draws the battery level as a line on a 100/50/0% scale over the hourly use bars (their own scale), with hour labels, a legend, a readout for the tapped hour and the busiest hours. The tall and expanded widgets gain an info row (next prayer with countdown and later times, worked out offline in `PrayerTimes.kt` by the University of Islamic Sciences, Karachi method with Hanafi Asr; a 24-hour battery sparkline with time to full or empty), live download and upload speed on the active network's signal line (tall widget at normal text, 320 dp wide or more), and a media row with previous, play/pause and next when something plays (`CockpitWidgetExtras.kt`, media actions through the notification listener). Dock icons are about 1.5 times bigger. Each responsive layout sizes its rows by the smallest launcher size that selects it (`WidgetExtrasData.forVariant`), and `extraRowMinHeightsDp` hides rows that would not fit; `CockpitWidgetExtraRowsLayoutTest` measures the real needs and fails on clipped or squeezed rows. Media controls are 48 dp touch targets; the battery trend card takes no taps.

Dynamic Island redesign, screen lock fallback and volume keys (owner reports, 18 December 2026: "Now its nice, what about dynamic island? What changes required? To make it standout & robust, more animations & graphics", "All of them", "One more thing i can use this on Maryams mobile because it asked for biometric which OnePlus 7T pro doesn't have right now", "She has setup pattern, but its not working on DriveLift", "when I press volume keys it opens standard or custom sliders, I want mine", "It hides the speed, why I can't have all information on the island", "I've also noticed I'm not seeing battery stats on idle island"; PR #187 merged as 3591cf3, preview.86): the idle pill is balanced round the camera (`BalancedIslandMath`): signal and a middle readout that cycles current, power, temperature and time left (`IslandPowerModel`, every 3 s on the charger and 5 s on battery, with alert and prayer countdown readouts) on the left, live speeds and a liquid battery with percent on the right (`IslandPowerBattery`, wave coloured by charge speed). `IslandEffects.kt` adds the download progress line round the pill edge, a breathing glow for heat (red), low battery (amber, 20/23% hysteresis) and prayer time (green), and a spring pop when the content changes; `IslandMedia.kt` and `CockpitMediaIsland` show album art, a sound wave and media controls. All moving graphics run on `rememberIslandTicker` (24 or 15 frames a second, stopped with the screen off, Reduce motion or inspection) and read the clock only while drawing; their timings and stroke widths live in `Tokens.Cockpit`. The download pill shows the percent in its ring, time left over speed, and size left of total; when only one line fits, the time left stays and shrinks to fit rather than blank out. The expanded card puts up to two header buttons inline and lays pinned apps in a grid that never clips. App lock accepts the screen lock (`BIOMETRIC_WEAK or DEVICE_CREDENTIAL`), so a phone with only a pattern or PIN opens DriveLift; with no screen lock at all the lock screen offers Open DriveLift (rechecked first) and Set a screen lock, the vault and laptop approval have matching fallbacks. Volume keys can open DriveLift's own slider (`VolumeKeyHud`, setting in the volume bubble screen, needs the Cockpit accessibility service with key filtering); sizes and timing live in `Tokens.VolumeKeyHud`.

Shared file actions in the phone's file browser (owner, 20 December 2026, on Files > APKs & ZIPs, whose details sheet had only Open and Close: "No option for delete or move?"). `LocalFileExplorerScreen` now uses the app's `SelectionActionBar`: a long press on a file picks it (a cyan edge, `selectedEdge`), taps then add or remove files, Back or Clear ends the pick, and the bar offers the trash, Rename (one file), Move to another folder on this phone, Move to Drive, then Details (one file), Send to WhatsApp and Move to Vault. The details sheet (`LocalFileDetailsSheet`, new `actions` slot) shows the same bar for its file; a folder's long press still opens its details. `LocalFileActions` turns a browsed path into what the shared actions take: Android's media store address (`mediaUriFor`, found by path or added by a scan) for Move to Drive (one Transfers row per file through `TransferRepository.enqueueRows` and `AppViewModel.startFileTransfer`, so upload, verify and the removal prompt work as for Phone screen files; the destination is the shared `DestinationSheet` and `DriveBrowser` folder picker), the trash (Android's own `createTrashRequest`), the vault (`VaultActivity.launchMoving`) and WhatsApp (`WhatsAppSenderSheet`, `LOCAL_FILE` items). Rename (`renameProblem` checked first, never over another file) and Move here (hold, open the target folder, tap Move here; never over an existing file, a copy across storage is read back by size before the original goes) work on the path and tell Android with a media scan. A file a transfer still needs is never trashed, moved, renamed or queued twice, matched by its media store id under every address (`sameFileAddresses`, `AppViewModel.filesHeldByTransfers`), since the Phone screen and the browser name the same file differently. Tests: `LocalFileActionsTest`, `LocalExplorerGridTest` (long press picks, the bar's actions, Details).

Upload pill, transfer state colours and full-battery figures (owner report and request, 19 December 2026, from a screen recording of preview.86: the island showed no upload progress, the time left read 3, 19, 44, 20 then 2 minutes inside a minute, the full-battery card showed "Battery full" beside -4,687 mA and 20.4 W, the middle stayed empty, the pill covered the recorder's timer, Recent charges lines ended in dots; "All six"; PR #189 merged as 85bad6d, preview.87): `UploadBatchTracker` turns Drive uploads into the island's transfer pill from one batch's settled-byte increases and the queue, with live bytes counted only while `TransferDao.observeLedger()` marks their file uploading; the verify phase shows as Checking and never opens a batch; failures count from the ledger on every reading, before, during and after a batch. `DownloadFigures` carries direction and state (active, checking, paused, failed, finished); `DownloadIslandModel.tone` gives cyan normal, green fast (2 MB/s and up), amber slow (under 200 kB/s), grey paused, red failed, green finished, each with its own ring icon and an up or down badge, and `islandProgressRing` pulses, blinks once or fills and fades to match. `BatchRateMeter` in `TransferWorker` eases the whole run's speed over about 20 seconds for the time left on Transfers and the island. `BatteryCurrentSign` learns the raw current sign while charging and applies it when full on the charger; the card title then says topping up or using battery, and the island readout shows mA and W at 100%. No pill stretches while a screen recording runs; Recent charges lines wrap.

Media keeps out of the collapsed island; the media panel's buttons work (owner report, 19 December 2026, from a preview.87 screenshot: "I don't want this playing thing, it hides all the relevant & important analytics", and the pause and next buttons did nothing; "Tapping should open what's playing"; PR #191 merged as e15064b, preview.88): `collapsedIslandPrimary` shows the idle analytics when the focused activity is media and `collapsedIslandSecondary` gives media no satellite bubble, while the coordinator's focus stays on the media so a tap opens its card. `CockpitWidgetExtras.mediaRoute` sends a transport control only when the session lists that action and a media key otherwise, to the session of the app the card shows (`controllerFor`); the art and the open button send the session's `sessionActivity` first. Media shows only while it really plays (owner report the same day: "I'm not playing anything but it still shows", a Facebook video on the card; PR #193 merged as 0e5acba): `CockpitMediaIsland.showsSession` needs playing or buffering, a posted media notification (`CockpitNotificationListener.postedMediaSessions`) and `AudioManager.isMusicActive`, so paused, stopped and leftover sessions drop out; while a session claims to play the island reads it again every 15 seconds with the screen on; `CockpitWidgetExtras.playsOrBuffers` is the one buffering rule for the card, the widget and commands.

One-tap cache clean (owner, 20 December 2026: Clean "not working at all", "Its not automated, for each app I've to tap a thing disaster"; the Clean button opened Guided Clean, 1 of 49). Android gives an ordinary app no way to clear another app's cache, so Clean now uses whichever of two ways the phone has, with no second service: Built-in Auto Mode trims every cache in one command (unchanged), and otherwise the island's own accessibility service (`CockpitAccessibilityService.settingsScreen`) opens each selected app's App info, taps Storage & cache, then Clear cache, and moves on (`AutoCacheClearRunner`, `decideClearStep`, labels in `CacheClearLabels`). A greyed-out Clear cache counts as already empty; an app whose screen does not appear within 6 seconds is skipped and only those go to the guided steps. A notification with Stop (`AutoCacheClearStopReceiver`) and the Cleaner's progress pill (`cleaner-auto-clear`) show "Clearing caches, 3 of 49: Chrome"; DriveLift comes back in front at the end. What was freed is measured (`CacheMeter`, StorageStatsManager before and after each app, also for the Auto Mode trim, which used to add up the sizes found before), and the hero now says "Caches and junk found" before and "Space freed, measured" after. The accessibility config now sets `canRetrieveWindowContent="true"`; content is read only during a clean and only in Android Settings, and the service description says so. Tests: `AutoCacheClearTest`.

One DriveLift notification (owner request, 19 December 2026, from a preview.88 notification shade showing "Volume bubble is on" beside Android's "DriveLift is displaying over other apps"; "Yes do it"; PR #194 merged as c817b20, preview.89): the volume bubble's window is `VolumeBubbleWindow`, hosted by whichever service runs, as `bubbleHost` decides: `CockpitAccessibilityService` first, as a `TYPE_ACCESSIBILITY_OVERLAY` with no notification and no app overlay window (so Android's overlay notice has nothing to report); else `CockpitOverlayService`, whose notification gains "Volume panel" and "Turn off bubble"; else `VolumeBubbleService` with its own notification. `VolumeBubbleService.sync` moves it when a host starts or stops, and the Settings switch counts the accessibility host as allowed without overlay access. After an update or a restart `CockpitBootReceiver` calls `VolumeBubbleService.sync`, so the bubble returns without opening DriveLift (owner report the same day: "the volume bubble is gone" after installing preview.88; PR #196).

No battery icon on the island (owner request, 19 December 2026, from a preview.88 screenshot: "Why I'm seeing battery icon there is no need to for this"; PR #197 merged as 2d5c475, preview.90): `IslandPowerBattery` draws only the percent, coloured as before and still opening the battery card; `IslandLiquidBattery` is gone and `BalancedIslandPlan` has no `showBattery`. Short of room the readout gives way first, then the percent.

Auto Mode Finish setup no longer closes DriveLift (owner report on preview.94, 20 December 2026: "When i tap finish app shut down even island", "Whenever i tap finish it closes all"). Step 3 is the one place DriveLift opens a Wireless debugging connection itself, through libadb-android and Conscrypt, which read on threads of their own; an exception there was caught by nothing and Android ended the whole process, island included. `AutoModeCrashGuard` (installed first in `DriveLiftApp.onCreate`) records an uncaught background-thread exception whose stack passes through the ADB library, Conscrypt or `feature.automode` and lets that thread go, so the step reports a failure instead; main-thread errors, out-of-memory errors and everything else still go to Android's handler. Step 3 runs between `beginSetup` and `endSetup` marks, so a launch after DriveLift was closed mid-way says so on the setup screen with the last recorded problem (`auto-mode-last-problem.txt` in app files: class, message, frames, nothing private). `AdbSilentExecutor.completeBootstrapIfGranted` finishes setup with no connection when Android already holds `WRITE_SECURE_SETTINGS` (writes `adb_allowed_connection_time 0` itself, turns Wireless debugging back off unless kept on), on launch, on every status refresh and at the start of Finish, so the step never loops. The underlying exception is still unknown until a phone run records it. Tests: `AutoModeCrashGuardTest`, three new cases in `AdbSilentExecutorTest`.

No battery percent on the island either, and the default view is one swipe away (owner report, 19 December 2026 on preview.90, with a screen recording: "still battery % is there taking space, when I screen record on n swapping it's not changing to default view as is earlier working"): `IslandPowerBattery` and `IslandPowerModel.batteryWidthDp` are gone, `BalancedIslandPlan` holds only `showReadout`, and the middle readout now opens the battery card. Beside another activity the collapsed pill shows the battery chip only as a heat warning. The swipe regression: while recording the queue held only the recorder, so the pill had nothing to swipe to; in preview.88 and 89 a lingering media page (drawn as the default figures since PR #191) had been the swipe target, and PR #193 rightly stopped paused media joining the queue. `CockpitStateCoordinator.pagesLocked` now adds the default view (`IdleQuickDockActivity`) as the last swipe page whenever an activity shows, except while a call rings or media is in the queue (its page already shows the default figures); `CockpitSlotState.pageCount` counts the pages for the swipe, the pager dots and the swap button. On the default view `visibleQueue` still lists the activities (so the pill keeps clear of the recorder's timer), the satellite bubble steps aside, a new higher-priority activity takes focus and the default view returns when it ends. PR #199 merged as 0494f14, released as preview.91 (build 83).

Volume keys that do not reach DriveLift (owner report, 19 December 2026 on preview.90: "tapping volume key did not opening my DriveLift volum sliders"). No code change since preview.86 touched the key path (`CockpitAccessibilityService.onKeyEvent` to `VolumeKeyHud`), and without the phone the cause could not be pinned down: the likely ones are Android not passing keys to the service (filter flag or capability not granted, or the service stopped after an update) or the setting being off. So the fix makes the keys work either way and tells the owner which case it is: `applyVolumeKeys` reads back `serviceInfo` into `keyFilterGranted`; while the setting is on the service listens for `VolumeKeyRules.VOLUME_CHANGED_ACTION` on media, and `VolumeKeyHud.onMediaVolumeChanged` shows DriveLift's slider on that change until a key has once arrived (`keysArrive`), never while `VolumePanelActivity.isOpen`; each volume key press is logged (`VolumeBubblePrefs.recordKey`, a `VolumeKeyVerdict`); and the volume keys row (`volumeKeysDescription`) says when DriveLift Cockpit is off or stopped, when Android does not pass the keys on, and what became of the last key. Tests: `VolumeKeyHudTest`. PR #201 merged, released as preview.92 (build 84); preview.91 (build 83) was built but held back, so preview.92 is the first phone build with the battery percent removal and the recording swipe fix too.

Volume keys open the whole panel (owner report, 19 December 2026 on preview.92: the key showed only the small media slider and "I need to tap that green thing" for his sliders; in the Claude app one press showed Android's own panel). `VolumeKeyHud` no longer draws a slider: a key press (or, while keys never arrive, a media volume change) opens `VolumePanelActivity` with `EXTRA_FROM_KEYS` and changes media volume; while the panel shows, further presses change the volume and the panel's sliders follow (`changes` counter bumped by a volume, mute or ringer broadcast). A panel the keys opened closes 4 seconds after the last press (`Tokens.VolumeKeyHud.PANEL_CLOSE_AFTER_MS`) unless touched, then stays like the bubble's. `onKeyEvent` answers at once and posts its work, because Android gives a key to its own panel when an accessibility service answers late. Android's first press, when its own panel is closed and nothing plays, only opens that panel without changing the volume, so the fallback path can only react on the second press.

Downloads vault and Send to Drive (owner request, 19 December 2026: "I want all files downloaded from X.com, Instagram, and Facebook to be stored in a vault and kept out of my Gallery and Google Photos. The vault should also make it easy to transfer files to Google Drive."). `SaveVaultRule.toVault` sends every save whose link host is X, Twitter, twimg.com, Instagram, cdninstagram.com, Facebook, fb.com, fb.watch or fbcdn.net (the post links and the media rows a post adds) to `Graph.vaultSaveSink`, a `VaultSaveSink`; other links and files shared from other apps keep `MediaStoreSaveSink` (Pictures/DriveLift, Movies/DriveLift). `VaultSaveSink` writes to `noBackupFilesDir/vault-incoming` (never MediaStore), then `finish()` encrypts it with `VaultStore.import` (read back, size and SHA-256 checked) and deletes the plain file only after that; the row's `savedUri` becomes `vault:<id>`. A vault that cannot be opened fails the save once (`PermanentSaveException`); leftovers are cleared at the start of each worker run. In the Downloader a vault save shows a lock (no thumbnail outside the vault) and opens `VaultActivity`; `folderOf` names "Vault". Earlier saves from these sites stay where they are: on unlock the vault counts those still in the media store (`DownloadDao.savedInMediaStore`) and offers "Move into the vault" (the usual checked import, then the usual trash question); a moved download row is repointed to its vault id (`repointSaved`) only once its original is confirmed in Android's trash; until then the vault id waits in the `vault_gallery_moves` preferences, the save is still offered, and moving it again only asks about the trash (no second vault copy). A Drive copy that does not match the vault copy is recorded (`driveBadFileId`) and moved to Drive's trash before any new upload starts. Each waiting file is bound to the account that confirmed the send (`driveAccount`); `DriveClientVaultTarget` makes every call for that account only (`tokenFor`, `AccountChangedException`), waiting vault sends block an account switch (`AppViewModel.accountSwitchBlockers`), and a file whose account is no longer connected fails without anything going to the other account. A vault copy that cannot be read just now keeps waiting; only one that reads back different ends the wait. `SaveVaultRule` also takes the savers' own host rules (`IgModel.isInstagramHost`, so `instagr.am`; `FbModel.isFacebookHost`; `XModel.postId`). In the vault a long press picks files; the selection bar has Select all and Send to Drive, which asks first (Drive copies are not encrypted) and marks the files as waiting (`VaultStore.queueForDrive`, `VaultEntry.driveQueuedAtMs` in the encrypted index, so the work request carries no ids and any number can wait), then queues `VaultDriveWorker` (unique work, network required, exponential backoff). `VaultDrive` reads the vault copy in full (size and SHA-256 must match), streams it decrypted into a resumable upload (`DriveClient.uploadStream`, no plain file on disk) to My Drive/DriveLift Backup/Vault, keeps the session in the index (`driveSession`) and on the next try resumes from Drive's offset or accepts a session Drive already finished (no duplicate), checks Drive's size and MD5 against the vault copy, and only then stores the done mark (`driveFileId`, `sentToDriveAtMs`, shown as a cloud tick on the tile) and stops waiting. Connection and temporary Drive errors keep the file waiting and the worker returns retry; a refusal a retry cannot fix (for example Drive full) stops waiting for that file. A file already on Drive with the same size and MD5 is skipped; a missing Drive sign-in stops the send, the files keep waiting, and opening the vault resumes them (`VaultDriveWorker.resume`, KEEP). Its notification (`Notifications.ID_VAULT_DRIVE`) names no file. Tests: `SaveVaultTest`, `VaultDriveTest`, `SaveLinkWorkerTest`, `VaultUiScreenshotTest`. PR #206 (13 Codex fixes), released as preview.94 (build 86).
Volume keys open the whole panel (owner report, 19 December 2026 on preview.92: the key showed only the small media slider and "I need to tap that green thing" for his sliders; in the Claude app one press showed Android's own panel). `VolumeKeyHud` no longer draws a slider: a key press (or, while keys never arrive, a media volume change) opens `VolumePanelActivity` with `EXTRA_FROM_KEYS` and changes media volume; while the panel shows, further presses change the volume and the panel's sliders follow (`changes` counter bumped by a volume, mute or ringer broadcast). A panel the keys opened closes 4 seconds after the last press (`Tokens.VolumeKeyHud.PANEL_CLOSE_AFTER_MS`) unless touched, then stays like the bubble's. `onKeyEvent` answers at once and posts its work, because Android gives a key to its own panel when an accessibility service answers late. Android's first press, when its own panel is closed and nothing plays, only opens that panel without changing the volume, so the fallback path can only react on the second press. PR #204 (2 Codex fixes: every press keeps the panel up, a touched panel stays after rotation), released as preview.93 (build 85).

Silent button in the volume panel (owner request, 20 December 2026, with a screenshot of the panel showing only "Media muted" and "Vibrate": "There's no silent mode, i want a mode where even vibration is off"). `VolumePanel` adds a Silent chip with the crossed bell of the Pixel lock screen's own silent shortcut beside them (`volume-panel-silent`, the chips now wrap in a `FlowRow`): a tap sets `RINGER_MODE_SILENT` (no sound, no vibration) and a tap while silent goes back to normal ring (`silentTap`, `ringerNotice`). Android lets an app turn on silent only with Do Not Disturb access, so without it (`VolumeReader.canSilence`, `NotificationManager.isNotificationPolicyAccessGranted`) the tap changes nothing, says why (`SILENT_NEEDS_ACCESS`) and opens Android's Do Not Disturb access screen; the manifest already holds `ACCESS_NOTIFICATION_POLICY`. `AudioVolumes.setRingerMode` now reads the mode back, so a change Android ignored is reported as refused. Tests: `VolumeSilentTest`. PR #207, released as preview.94 (build 86).

Vault on the app's shared parts (owner reports, 20 December 2026, after preview.94: "moving to Drive options are limited; not a chance to move to Drive? Secondly, the player for the vault is not the common one that is used across the app?", "if we already created a better option why its not across the board", "So once moved from vault to drive the file should be verfied & removed as already working in the app"). The vault's own sender (`VaultDrive`, `VaultDriveWorker`, `VaultDriveProgress`, its notification and the waiting fields' mutators) is removed. Move to Drive in the vault uses the Phone screen's parts: `SelectionActionBar` (shared with `FolderScreen`), `DestinationSheet` (the shared overload with title, body and Auto-organize wording; Auto-organize puts vault files in My Drive/DriveLift Backup/Vault) and `DriveBrowser(pickMode = true)`, then `TransferRepository.enqueueRows` queues one Transfers row per file (`VaultMoves.rowFor`, address `vault:<id>`, name "Vault video"/"Vault photo"/"Vault file", since real names never leave the encrypted vault list). `TransferWorker` uploads it with the same session, resume and progress code as a phone file, reading the real name from the vault and streaming the decrypted bytes (`DriveClient.uploadStream`, no plain file). `VerifyWorker` checks it like a phone file, reading the vault copy in full (`VaultMoves.readCopy`: size and SHA-256 must match the vault list, then size and MD5 against Drive's copy); only a VERIFIED row leaves the vault (`VaultMoves.finish`: the Drive copy is reserved in `DriveCopyFence`, `VaultStore.delete`, then the row is REMOVED), so Transfers shows the usual Waiting, To verify, Verified and Removed counts. A VERIFIED vault row from an earlier run is checked again (vault copy reread, Drive copy looked up) before the vault file goes; a missing, trashed or different Drive copy keeps the vault file and fails the row with the reason. Vault rows never enter Android's removal prompt (`prepareRemoval` leaves them out). Pause, Wi-Fi only, the account-switch guard and retry with backoff apply as to any transfer. Sends still waiting from preview.94's Send to Drive are ended (`VaultStore.clearLegacyDriveQueue`) and the owner is told to move them again. The vault viewer uses the app's viewers: videos play in `VideoPlayer` through `VaultDataSource` (a snapshot is encrypted into the vault via `VaultViewModel.saveFrame`, never Pictures), audio in `AudioPlayerView` (moved out of `InAppFileViewer`), photos in `ZoomableImage` with `ImageToolsBar`, PDFs in `PdfDocumentView` (from an in-memory memfd copy) and text in `TextDocumentView`. `VaultActivity` holds its own `AppViewModel` for these parts and shows its messages as vault notices. `SharedPartsRuleTest` fails the build if a media player is built or a Drive upload started outside the shared files; the rule and the table of shared parts are in `AGENTS.md`. PR #209 (7 Codex fixes over four rounds), released as preview.95 (build 87).

Player seek bar, speeds and gestures (owner, 20 December 2026: "Video seeker should yave 5 sec marks, instead of ball type marker use I vertical easy to move", "0.5x should have more options from very least", "Tapping middle of the video zoom in & vis versa", and the player brief's stages 2 and 3, with these decisions: a DOUBLE tap in the middle zooms, 0.5x stays one tap). `VideoSeekBar` replaces the Material slider in `VideoControls` (tag `video-scrubber` kept): a track with played, loaded and unplayed parts, a mark every five seconds (`fiveSecondTicks`, taller every 30 s; an 88 s clip has 17, ends excluded), and an upright I playhead (`Tokens.SeekStem`, caps, taller while held) in a 48 dp touch area. A press within half a touch target of the stem grabs it without moving it; elsewhere it jumps to the finger; the target time and signed change show while dragging; lifting seeks once; a cancelled drag seeks nothing. Lifting the finger one or two `SeekFineBand`s above the bar slows the drag to a quarter or a tenth (re-anchored, so no jump; milliseconds shown). On a video too long for five-second marks on the full track (`overviewTickStepMs`), the track draws a coarser step and a magnified ruler with every five-second mark appears while dragging (`localRulerWindow`, `video-seek-ruler`). Set progress still works for TalkBack. Speeds: a tap on 0.5x sets 0.5x as before; a tap while slow lists 0.1x, 0.2x, 0.25x, 0.5x and 0.75x (`SLOW_SPEEDS`, the button then shows the slow speed playing); the second button still steps 1x, 1.5x, 2x and shows a custom speed as it is; More > Playback speed lists 0.1x to 3x (`ALL_SPEEDS`), so the More button now always shows. Gestures (`VideoGestures.kt`): single tap shows or hides the controls; a double tap in the left or right third skips by the Skip time and a run of them shows its total ("+20 s"); a double tap in the middle third zooms 2x centred on the tapped point and the next one restores the earlier view exactly (a hand zoom goes back to the whole picture first; a pinch, Fit / Fill or another video forgets it); a sideways swipe seeks in whole seconds (one width is 60 s or the whole clip) with the target shown, and More > Sideways swipe switches it back to next or previous file (`Prefs.videoSwipeSeek`, default seek); an up or down swipe on the left half sets this window's brightness (given back when the player closes), on the right half the media volume through the volume panel's `AudioVolumes`; swipes starting in the 32 dp side strips (`Tokens.VideoEdgeGuard`: Android's back gesture, the volume bubble) do nothing; a second finger cancels a swipe; while zoomed a drag pans. Readouts show in `VideoGestureBadge`. Tests: `VideoSeekAndGesturesTest`, `VideoChromeTest` updated (More always offers Playback speed).

Player levels (player brief stage 1, 20 December 2026: "Collapse the interface, never the feature set"). Cinema is the picture alone (controls hidden by a tap or the 3-second timer). Quick is the compact panel: the file line (wrapping, owner decision #32), one row with elapsed time, the I seek bar and remaining time, the five transport buttons (frame back, skip back, Play, skip forward, frame forward) and a shortcut row (0.5x, speed, Save frame, full screen, Rotate, Turn, More, and Expand). Pro (`expanded`) keeps the seek row and transport and adds six named tabs (`ProTab`: Playback, Precision, Editing, Display, Utilities, File) with one page at a time, scrolling inside `Tokens.VideoProPageMax`; every action has its home there (`ProAction`): all speeds 0.1x to 3x, Skip time, Repeat video (`Player.REPEAT_MODE_ONE`), frame steps, Go to time (`parsePlaybackTime`, `GoToTimeDialog`), Save frame, Fit or Fill, full screen, Rotate the screen and Turn the picture as separate actions, Reset zoom when zoomed, Sideways swipe, and on File the whole file line and the host's menu actions (Share, Favorite, trash, open elsewhere). Collapse, a swipe down on the handle (`VideoPanelHandle`, `handleDragResult`), Back or a tap on the picture goes from Pro to Quick; Pro never times out. A new video opens in Quick; the chosen tab is kept. The seek bar's drag readout and long-video ruler are now drawn above the bar without taking room in the panel. Hosts that pass no `proActions` keep the compact panel without Expand. Tests: `VideoLevelsTest`.

Player precision (player brief stage 4, 20 December 2026). On the Precision page (`VideoPlayer` adds them as `ProAction`s): Review last N s (N is the Skip time) loops the N seconds before the moment it started at 0.5x and plays; Exit review puts back exactly the position, speed and play state from before (`ReviewSnapshot`), Stay here ends it where it is at the earlier speed; an explicit seek outside the range ends Review there (`noteUserSeek`). Set A, Set B (B must be after A) and Loop A-B run the loop [A, B); an explicit seek outside pauses it and keeps its ends; Clear A-B removes them. Only one loop runs: Review takes over while it runs. The loop jumps back through a player message at its end (`createMessage`, repeated each pass), with the position poll as a backstop 300 ms late. Bookmark this moment and Bookmarks (N) (go, remove with Undo, `BookmarksDialog`) keep a video's moments in app preferences by its identity (`VideoBookmarks`, one bookmark per 250 ms). The seek bar draws the loop as a band with its two ends and bookmarks as squares (`VideoSeekBar` `marks`, `loop`). Save frame on a file on this phone now decodes the frame from the file itself at its own resolution (`decodeSourceFrame`, `MediaMetadataRetriever.OPTION_CLOSEST`), with the screen copy as fallback. `VideoSource.restricted` (set by the vault viewer) fails closed: no bookmarks and no frame read outside the player for vault files. Tests: `VideoPrecisionTest`.

Release preview.96 (build 88, owner request, 20 December 2026: "process all the stages after 95, then 96 or whatever single apk I want all these changes without delay"). One APK for the eight stages of the collapsible player brief and three fixes, each in its own reviewed PR and merged together through the release PR so main builds once: player seek and gestures (#213), levels and Pro tabs (#215), precision, A-B loop, Review and bookmarks (#216), video memory and locks (#218), quick shortcuts and the floating strip (#219), background audio and picture-in-picture (#220), clip export (#221), compare (#222), Auto Mode Finish (#210), Storage Cleaner one-tap automatic clean (#211) and file actions in the browser (#214).

Release preview.97 (build 89, owner report on preview.96, 20 December 2026: "Still same problem app shut down", with a screen recording). The recording shows Storage Cleaner with Auto Mode on: Clean now, confirm, the "Auto Mode: trimming caches" line, and within half a second DriveLift and the island close. Cause: each Wireless debugging port look made its own NSD callback executor and shut it down as soon as the port was found; Android still delivers later answers (the unregistration it was asked for, late address updates) on its own NSD thread to that executor, the refusal is thrown on Android's thread and the process ends. preview.94's Finish setup crash took the same first step. Fix: one process-lifetime `NsdCallbackExecutor` that is never shut down and drops a throwing callback; the crash guard also contains errors on `android.net.nsd.` frames; after a launch that finds an Auto Mode session cut short, the next clean uses the one-tap steps once and says why, with the recorded problem.

Release preview.98 (build 90, owner request, 20 December 2026: "could we add video editing features, including an intuitive trimmer for precise, second-by-second cuts and the ability to copy and paste clips directly on the timeline", then "Go with all four" and "there should be a clip exporter as well"). One APK for the video editor's stages 1 and 2, after Media3 moved from 1.4.1 to 1.8.0 in its own PR (#225). Stage 1 (#226): a pure timeline model (clips, tracks, mark, split, copy range or clips, paste insert or overwrite, ripple delete and cut, trim with ripple, duplicate) with undo and redo of 100 steps and typed times. Stage 2 (#227): the editor screen opened from the player's Pro tools (Edit timeline, Resume draft) on the shared player, with a fixed I playhead timeline, Mark and Trim handles stepped by a second or by real frames, Copy, Paste insert, Paste overwrite, Cut, Split, Duplicate, Delete, drafts saved in the app's own files, and export of the whole edit or only the marked part or selected clips as a new video through the shared ClipExporter and the safe Movies save; the source is never changed. Stages 3 to 5 are next; 6 and 7 stay on docs/EDITOR_CHECKLIST.md.

Release preview.99 (build 91, owner request, 21 December 2026: "wait for all I need final apk with all features"). One APK for the editor's stages 3 to 5 and the preview.98 phone-test fixes: editor stage 3 fine trims, groups, markers, snapping and lock (#229, #230), stage 4 picture in picture, layers, keyframed picture settings and composited export (#231, #232), stage 5 speed, color, titles in two languages and dissolves in model, screen, preview and export (#238, #240), stage 5c recorded as not built (#239); the vault's Move to Drive card on the shared gauge (#233), live picture while dragging the seek bar or swiping on the video (#234), the Storage Cleaner hidden caches fix (#235), every image or video shared to DriveLift saved in the vault (#236), and the shared dotted gauge on vault import, Desktop Drop, WhatsApp zipping, clip and editor export (#237). The island's prayer chip mosque icon is noted for a later release.

Release preview.100 (build 92, owner request, 21 December 2026: "I need APK"). Adds the island prayer chip's mosque icon (#244): the chip shows a mosque icon and the countdown, and the prayer's full name under it only when it fits, so names are never cut short (the "Dhuh" clip on preview.99). The rest of the island is unchanged. Also includes the launcher roles note in AGENTS.md and CLAUDE.md (#245). Noted for a later release: the editor for vault videos and for Drive videos.

Release preview.101 (build 93, owner request, 22 December 2026: "do it all noted items now", "I need final apk"). Adds vault video editing (#246: decrypted only in memory, exports back into the vault, no drafts), Drive video editing (#247: download with the shared gauge and a mobile data ask, export to Movies then Move to Drive back to the source folder), vault Move to a phone folder (#249: the Phone screen's move-to-folder button, copy checked against the vault copy before it leaves the vault), and stage 5c speed ramps and Smooth slow motion for clips shot at 60 fps or more (#250). Stage 5c AI frame generation was not built: it needs an AI model inside the app, its own decode and encode engine and minutes of hot phone time per few seconds; GL frame blending is the lighter option if wanted.

Release preview.102 (build 94, owner request, 22 December 2026: "Split button is too far, mark in & mark out should be more simple ... we need to redesign the editor", "deleting a marked clip or range should also be there"). Adds the simpler video editor (#252, built by Antigravity, reviewed and fixed here): the main screen holds Play with Split beside it, Delete, More, Undo and Export; clip ends drag straight on the timeline; Start here and End here set a range in place of Mark in and Mark out; Delete removes the tapped clip or the range and closes the gap, and Undo brings it back; every other tool (speed, ramps, color, titles, dissolves, picture and layers, clipboard, fine trim, markers, Compare) sits in one More sheet. Vault and Drive editing paths are unchanged.

Release preview.103 (build 95, owner request, 22 December 2026: "Start reviewing now", then merge the overhaul and build one APK). Carries the visual overhaul from Issue #254, built by Antigravity and reviewed and fixed here: the editor More sheet as six icon tabs in a grid (#255), shared dashboard parts and one shared move sheet on the glass panels (#256), the new Phone page with every earlier entry still reachable (#257), Battery with "est." on every estimate and values that shrink rather than split a unit from its number (#258), Storage and Cleaner dashboards with the Drive folder map (#259), Vault filters, sort, pinch to resize and Move through the shared sheet (#260), and a downloader that never lists vault saves and deletes no files (#261). Vault and Drive video editing and the island are unchanged.

Release preview.104 (build 96, owner request, 22 December 2026: review, merge and release Antigravity's PRs #263 to #270). Fixes from the preview.103 phone test (#263: Storage rows open their phone folder, one step back on every screen, Vault Filter menu, Drive pill with free space, player spacing), one shared battery reading with spike filtering and clearer charts (#264), a CapCut style editor with an always visible preview, transport bar and a three level bottom bar in place of the More sheet, with drafts and resume (#265), a dynamic ruler, Fit zoom, sub strips, badges, snapping and live scrubbing (#266), preview gestures with haptic detents, Original hold, Apply to all and a Crop screen (#267), an export sheet with resolution, frame rate and Phone, Vault or Drive destinations that keeps rendering in a foreground service while DriveLift is in the background (#268), on device AI tools (captions through the phone's offline speech recognizer, 9:16 auto reframe, cut silences) as the bar's last group (#269), and Person only in the same group, which keeps nothing about people after the scan (#270).
