# DriveLift design rulebook

Every screen follows these rules. A pull request that breaks one says why in its handoff form
(New parts), or it is fixed before merge. Source of truth for values: `ui/Tokens.kt` (sizes,
spacing, shapes, durations), `ui/Theme.kt` (colours, type) and `ui/MotionKit.kt` (motion).
Extend those files; never write raw dp, colours or milliseconds in a screen.

## 1. Base

- Material 3, dark only (`DriveLiftTheme`, colour scheme `Night`), on the glass backdrop.
- Surfaces are glass (`GlassSurface` with a `GlassLevel`), never flat opaque cards.
- Type comes from `AppTypography`. Digits are tabular everywhere, so figures do not jump.

## 2. Spacing and size

- 4 and 8 dp grid: `Tokens.Tiny` (4), `Small` (8), `Medium` (12), `Gutter` (16), `Edge` (20),
  `Section` (24). Odd steps (`Snug` 6, `Row` 10, `RowLoose` 14) only where a token already uses them.
- Every touch target is at least 48 dp (`Tokens.TouchTarget`) in both directions, at every text size.
- At font scale 1.3 and above, or narrower than 360 dp, rows with text beside a button stack
  (`Tokens.STACK_AT_FONT_SCALE`, `COMPACT_WIDTH_DP`). Check 1.0x, 1.5x and 320 dp screenshots.
- Inner corners are concentric with their container (`Tokens.concentricShape`).

## 3. Colour

- Cyan (`GlassPalette.PrimaryCyan`, #00D4FF) is the accent: selection, progress, the loader, the
  bottom bar's light. Violet is the second accent. Green means done or charging. Amber means
  attention. Red is kept for errors and destructive actions only.
- Text on glass keeps at least 4.5:1 contrast. Nothing bright (waves, glows, shimmer) sits
  behind text unless it is faint enough to keep that contrast.

## 4. Reuse first (owner rule)

Use the shared part when one exists, and say so in the handoff form (Reuses):

| Need | Shared part |
| --- | --- |
| Video or audio playback | `ui/DriveVideo.kt`, `ui/SharedAudioPlayer.kt` |
| Moving files | `UnifiedMoveSheet` in `ui/MoveDestinationSheet.kt` |
| Upload to Drive | the Transfers flow in `transfer/` (`TransferWorker`) |
| Picking files | the shared selection sheet |
| Loading | `DriveLiftLoader` (never a bare `CircularProgressIndicator`) |
| Placeholder while loading | `Modifier.shimmer(active)` |
| Progress bars and cards | `LightFillCard`, `LightFillBar`, `LightFillIslandStrip` (`ui/LightFill.kt`) |
| Dashboard pieces | `DashboardParts.kt` (cards, charts, vertical pill bars, treemap, stat tiles) |
| A state as the main thing on a screen | `StateShape` (`ui/StateShape.kt`) |
| Finished job | `LocalSuccessTick.current?.show("...")` |

CI (pr-guard) fails a pull request that adds a new player, move sheet or transfer worker without a
reason in New parts.

## 5. Motion

All motion comes from `ui/MotionKit.kt` and `AppMotion`, so every guard holds everywhere.

- **Levels.** `LocalMotionLevel`: FULL plays everything; CALM (battery saver, or the phone is warm)
  stops endless loops such as shimmer and waves; STILL (Android's "Remove animations") moves
  nothing and values change at once.
- **Entrances.** Gauges sweep in, bars rise, charts draw in from the left, treemap blocks grow
  and figures count up, once, about 700 ms (`rememberEntrance`, `countUpText`).
- **Press.** Tappable cards and tiles sink a little and spring back (`Modifier.pressSpring`).
- **Loader.** One cyan loader, shown only after 300 ms, so a short load never flashes.
- **Shimmer.** Cyan light over placeholders, at most 8 s; a missing thumbnail ends on a fallback
  icon, never an endless shimmer. Drawn without recomposing, so grids stay at 120 Hz.
- **Viewer.** A viewer grows out of the tile that opened it and shrinks back on close.
- **Bottom bar.** Glass, with a cyan light that glides to the selected tab, and a light haptic tick.
- **Success.** A tick that draws itself, with a confirm haptic, after a move, a clean or an export.
- **Living glass.** The open Cockpit, its live activity cards and the volume panel (`ui/LivingParts.kt`):
  dark balls with light inside, one thing large and the rest waiting round it, a panel that grows out
  of what was touched. One clock per panel, 30 frames a second and 12 at rest; still in CALM and STILL.
  Colour and movement say what is on; every ball also has its name and state in words.
- **Waves.** Liquid chrome waves only behind the Phone page header, below the title row. AGSL shader
  on Android 13+, about 30 fps, only while on screen; a still drawing everywhere else. Never in the
  island, never behind text without contrast.
- **Edge light.** Smoke drifts round the screen edge while its light is on; it plays the
  loop the owner approved (`assets/edge_smoke`), and nothing in code tunes that look. At most 30
  redraws a second, and a still picture of the same smoke at CALM and STILL and for the heat
  light.
- **State shape.** The outline says whose turn it is: a diamond works, a square needs the person, a
  circle is calm, waits by itself or is done. The colour says how it is going, and a word and a sign
  inside say both again. A change takes 0.42 s; only the working light runs on, and only while it is
  seen. Ticks light up only for a real, known total. CALM fades between still shapes in 0.15 s and
  STILL changes at once.
- **Never** add motion to the island, playback or navigation through the kit without the owner's
  ask, and never run a loop for something off screen.
- Haptics are light: a tick for a choice, a confirm for a finished job. Nothing on scroll.

## 6. Checks before merge

- Screenshots at 1.0x, 1.5x and 320 dp look right (CI's evidence sheets).
- The handoff form is filled; CI is green.
- The owner's phone test is listed. Nothing is fixed until his phone confirms it.
