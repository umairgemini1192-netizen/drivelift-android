package com.drivelift.app.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Single consolidated source of spacing, sizes, concentric shapes, and durations across the entire
 * app (including Cockpit, Cleaner/Sleep, and App Lock). Screens never write raw dp or millisecond
 * values: they reference these tokens so design updates stay uniform everywhere.
 */
object Tokens {
    // Spacing
    val Tiny = 4.dp
    val Snug = 6.dp
    val Small = 8.dp
    val Row = 10.dp
    val Medium = 12.dp
    val RowLoose = 14.dp
    val Gutter = 16.dp
    val Edge = 20.dp
    val Section = 24.dp
    val Header = 28.dp
    val EmptyState = 40.dp

    // Sizes
    val TouchTarget = 48.dp
    val Icon = 24.dp
    val IconSmall = 18.dp
    val Badge = 20.dp
    val BadgePadding = 3.dp
    val FolderThumb = 60.dp
    val BentoIconWell = 38.dp
    val DriveFolderIconWell = 40.dp
    val DropGridIconWell = 44.dp
    val DropRemoveBadge = 28.dp
    val StatusDot = 8.dp
    val GridCell = 104.dp
    val DriveGridCell = 132.dp
    val GridGap = 2.dp
    val DriveGridGap = 8.dp
    val ViewerControl = 48.dp
    val ViewerProgressWidth = 220.dp
    val ViewerTopClearance = 92.dp
    val SwipeDismissThreshold = 120.dp
    val VideoHeaderScrimPadding = 24.dp
    val ReadableWidth = 480.dp
    val GaugeWidth = 320.dp
    val GaugeHeight = 172.dp
    val ProgressHeight = 6.dp

    /** Video player: the lead Play/Pause disc (rule 6) and the smaller wells around it (rule 7). */
    val PlayerLead = 56.dp
    val PlayerWell = 44.dp

    /** Skip seconds drawn inside a skip button's arrow; fixed so it fits at any text size. */
    val PlayerBadgeText = 10.dp

    /** Video scrubber thumb, round and joined to the track. */
    val ScrubberThumb = 20.dp

    /**
     * The video seek bar's upright I playhead (owner, 20 December 2026: "instead of ball type
     * marker use I vertical easy to move"): a thin stem with short flat caps, a little taller
     * while held, inside a touch area at least [TouchTarget] square.
     */
    val SeekStem = 3.dp
    val SeekHandleHeight = 26.dp
    val SeekHandleHeldHeight = 32.dp
    val SeekCap = 14.dp
    val SeekCapThickness = 3.dp
    val SeekTrack = 4.dp

    /** Five-second marks on the seek bar: ordinary, and every 30 seconds. */
    val SeekTick = 8.dp
    val SeekTickMajor = 14.dp
    val SeekTickWidth = 1.dp

    /** Closest two drawn marks may be; closer marks switch to a coarser step on the full track. */
    val SeekTickMinGap = 4.dp

    /**
     * Fine scrubbing: lifting the finger this far above the seek bar while dragging slows it to a
     * quarter, and twice this far to a tenth.
     */
    val SeekFineBand = 56.dp

    /**
     * Tallest a Pro tool page grows before it scrolls inside itself, so the transport and seek
     * bar above it stay in reach (about 45 percent of a 800 dp tall screen with them).
     */
    val VideoProPageMax = 168.dp

    /** The floating transport strip's widest (player brief stage 5). */
    val VideoFloatMax = 320.dp

    /** Side strips where a swipe on the video does nothing (system back gesture, volume bubble). */
    val VideoEdgeGuard = 32.dp
    val AutoScrollEdge = 72.dp

    /** How far a folder slides toward the swipe edge at the end of a predictive back gesture. */
    val BackPreviewShift = 24.dp

    /** How far a new folder or screen slides in from the side as it arrives. */
    val NavigateShift = 48.dp

    /** Width of the cyan edge around a browsed file picked for the shared file actions. */
    val SelectedEdge = 2.dp

    /** Height of the electric cyan glow around a selected thumbnail. */
    val SelectGlow = 10.dp

    // Strokes & Glass Borders
    val Hairline = 1.dp
    val GlassBorder = 1.dp
    val GlassBorderIsland = 1.25.dp
    val GlassBorderHero = 1.5.dp
    val Stroke = 2.dp
    val SelectionStroke = 3.dp
    val SelectedInset = 10.dp
    val NoInset = 0.dp
    val TagPaddingHorizontal = 5.dp

    // Glass Blur (API 31+ RenderEffect radii in pixels)
    const val GLASS_BLUR_RADIUS_PX = 24f
    const val BACKDROP_BLUR_RADIUS_PX = 32f

    // Concentric Radii & Shapes
    val PanelRadius = 20.dp
    val BarRadius = 28.dp
    val IslandRadius = 28.dp
    val HeroRadius = 28.dp
    val CardRadius = 22.dp

    /** Computes a mathematically concentric inner corner radius (`outer - inset`). */
    fun concentricRadius(outer: Dp, inset: Dp): Dp = (outer - inset).coerceAtLeast(Tiny)

    /** Builds a rounded shape concentric with an outer container of [outer] padded by [inset]. */
    fun concentricShape(outer: Dp, inset: Dp): RoundedCornerShape =
        RoundedCornerShape(concentricRadius(outer, inset))

    val PanelShape = RoundedCornerShape(PanelRadius)
    val BarShape = RoundedCornerShape(topStart = BarRadius, topEnd = BarRadius)
    val IslandShape = RoundedCornerShape(IslandRadius)
    val HeroShape = RoundedCornerShape(HeroRadius)
    val ThumbShape = RoundedCornerShape(14.dp)
    val TagShape = RoundedCornerShape(4.dp)

    /** Capsule pills for compact controls (speed, Fit, Step). */
    val PillShape = RoundedCornerShape(percent = 50)
    val SelectedCorner = 8.dp

    /** At this font scale and above, a row with text beside a button stacks them instead. */
    const val STACK_AT_FONT_SCALE = 1.3f

    /** Below this screen width in dp, the same stacking applies. */
    const val COMPACT_WIDTH_DP = 360

    /** At or above this screen width in dp (when not at large font scale), Desktop Drop's Share Queue grid uses 3 columns. */
    const val DROP_GRID_THREE_COL_WIDTH_DP = 420

    /** Durations in milliseconds. */
    // Video editor (owner request, 20 December 2026): the timeline and its handles.
    val EditorTimelineHeight = 196.dp
    val EditorRulerBottom = 28.dp
    val EditorTrackTop = 32.dp
    val EditorTrackBottomInset = 54.dp
    val EditorSubStripHeight = 20.dp
    val EditorSubStripGap = 4.dp
    val EditorBadgeCorner = 4.dp
    val EditorThumbGripWidth = 24.dp
    /** The visible width of a trim handle; its touch area stays [TouchTarget] wide. */
    val EditorThinGripWidth = 6.dp
    val EditorThumbGripBarWidth = 3.dp
    val EditorThumbGripBarInset = 18.dp
    val EditorTick = 6.dp
    val EditorTickMajor = 12.dp
    val EditorClipCorner = 6.dp
    val EditorCutLine = 2.dp
    val EditorMarkLine = 3.dp
    val EditorMarkLineGap = 4.dp
    val EditorGripWidth = 24.dp
    val EditorGripInset = 14.dp
    val EditorGripStroke = 3.dp
    /** Stage 3: how far a dragged edge reaches to snap, and the marker dot on the ruler. */
    val EditorSnapReach = 12.dp
    val EditorMarkerDot = 3.dp
    /** Stage 4: a picture layer's row above the main strip, and the space inside it. */
    val EditorLayerRow = 14.dp
    val EditorLayerGap = 1.dp
    /** CapCut-style single bottom bar and quarter-screen adjustment panel. */
    val EditorBarHeight = 64.dp
    val EditorBarItemMinWidth = 60.dp
    val EditorBarIconSize = 20.dp
    val EditorPanelMaxHeight = 220.dp
    val EditorTransportHeight = 48.dp
    /** Timeline scale: pixels per second at the editing zoom, and the pinch limits. */
    const val EDITOR_PX_PER_SECOND = 48f
    const val EDITOR_MIN_PX_PER_SECOND = 4f
    const val EDITOR_MAX_PX_PER_SECOND = 600f
    const val EDITOR_SCRUB_THROTTLE_MS = 40L
    const val EDITOR_EXACT_SETTLE_MS = 90L
    const val EDITOR_MARK_ALPHA = 0.22f
    /** A locked strip is dimmed by this much. */
    const val EDITOR_LOCK_ALPHA = 0.45f
    /** Frames read per source for the timeline, and their longest side in pixels. */
    const val EDITOR_THUMB_COUNT = 24
    const val EDITOR_THUMB_PX = 120

    object Motion {
        /** Video editor: how often the playhead follows playback, the pause before a draft save and before an edge frame is read. */
        const val EDITOR_POSITION_REFRESH = 40
        const val EDITOR_SAVE_DELAY = 300
        const val EDITOR_SAVE_RETRY = 2_000
        const val EDITOR_PREVIEW_DELAY = 60

        const val SELECTION = 160
        const val PROGRESS = 300

        /** A new level (folder, Settings, another tab) sliding in, and a bottom bar rising. */
        const val NAVIGATE = 260

        /** A thumbnail fading and growing in once its picture has loaded. */
        const val THUMB_IN = 220

        /** Video player controls step aside after this long without a touch, paused or playing. */
        const val VIDEO_CONTROLS_HIDE = 3_000

        /**
         * The photo viewer's top bar and tools step aside after this long without a touch on
         * them (owner request, 10 December 2026); a tap on the picture brings them back.
         */
        const val VIEWER_CHROME_HIDE = 3_000

        /** How often the video scrubber and times are refreshed (state feedback only). */
        const val VIDEO_POSITION_REFRESH = 250

        /**
         * A step seek that has not shown its frame after this long stops holding back the next
         * step (for example a seek the player resolved without drawing a new frame).
         */
        const val VIDEO_STEP_TIMEOUT = 2_000

        /**
         * Media the player keeps behind the playing position, so stepping or skipping back a
         * little reuses what was already streamed instead of fetching it from Drive again.
         */
        const val VIDEO_BACK_BUFFER = 15_000

        /**
         * Holding the back frame-step button steps back repeatedly. The pause between steps is the
         * length of one frame at 0.2x, kept between these two so a fast clip does not flood the
         * player and a slow one still moves.
         */
        const val VIDEO_HOLD_STEP_MIN = 80
        const val VIDEO_HOLD_STEP_MAX = 400

        /** How long a gesture's readout (seek target, brightness, volume, skip total) stays up. */
        const val VIDEO_GESTURE_BADGE = 900

        /** Double taps on one side within this long add up into one shown total. */
        const val VIDEO_SKIP_STREAK = 1_500

        /** Playback memory writes a playing video's place at most this often (and on pause or close). */
        const val VIDEO_MEMORY_CHECKPOINT = 10_000

        /** How long "Resumed at 1:23" with Restart stays when a video opens where it was left. */
        const val VIDEO_RESUME_NOTE = 6_000

        /** Touch lock's Unlock button is full strength this long after a touch. */
        const val VIDEO_UNLOCK_HINT = 3_000

        /** How often compare checks that B still matches A's time while both play. */
        const val VIDEO_COMPARE_SYNC = 500
    }

    /**
     * The living glass (owner's go, 31 December 2026): the open Cockpit and the Volume panel. The
     * panel is as wide as the decks on the launcher's Home; everything round on it is a part of
     * [DesignWidth] and gets smaller with a narrower panel, down to [MIN_SCALE].
     */
    object Living {
        val PanelWidth = 416.dp
        val PanelRadius = 32.dp
        val PanelShape = RoundedCornerShape(PanelRadius)
        val DesignWidth = 384.dp
        const val MIN_SCALE = 0.62f

        val SwitchBall = 62.dp
        val NetworkBall = 125.dp
        val NetworkBallSmall = 50.dp
        val LevelBall = 150.dp
        val LevelBallSmall = 58.dp

        /** The narrowest a switch's column may be, for each step of text size, before two rows. */
        val SwitchColumnMin = 66.dp
        val Rim = 1.2.dp
        val Hair = 0.75.dp
        val BarHeight = 48.dp
        val SlabShape = RoundedCornerShape(20.dp)
        val StripShape = RoundedCornerShape(24.dp)
        val PinnedIcon = 44.dp

        /** A speed with its unit, the speed chart, and the header with title and buttons on one line. */
        val SpeedWidth = 74.dp
        val ChartMin = 40.dp
        val OneLineHeader = 300.dp
        const val SMALLEST_TEXT = 0.72f

        /** Under the glass: with Android's blur behind it, and without. */
        const val COVER = 0.10f
        const val COVER_NO_BLUR = 0.82f
        const val VOLUME_COVER = 0.45f

        const val VOLUME_COVER_NO_BLUR = 0.94f

        /** The ring of steps round the big level, and the two springs that spread a panel from a small shape. */
        val LevelRing = 24.dp
        const val SPREAD_WIDE_HZ = 1.60f
        const val SPREAD_WIDE_DAMPING = 0.80f
        const val SPREAD_TALL_HZ = 1.45f
        const val SPREAD_TALL_DAMPING = 0.76f
        const val GATHER_MS = 640
        const val NOTICE_MS = 1_500L

        /** Behind a panel, with Android's blur and without: how much of the screen's light is taken away. */
        const val DIM_BLUR = 0.30f
        const val DIM_NO_BLUR = 0.60f
        const val BLUR_STEPS = 6

        /** Opening: the glass comes to rest in about 0.8 s and the last part at about 1.2 s. */
        const val OPEN_DAMPING = 0.78f
        const val OPEN_STIFFNESS = 90f
        const val OPEN_SECONDS = 1.4f
        const val OPEN_MS = 1_400
        const val CLOSE_MS = 560
        const val CALM_MS = 250
        const val ARRIVE_AFTER_S = 0.25f
        const val ARRIVE_STEP_S = 0.034f
        const val ARRIVE_S = 0.42f
        const val BORDER_LIGHT_S = 1.0f

        /** Changes: a switch, the two networks or two levels trading places, a bar, a word. */
        const val SWITCH_MS = 420
        const val SWAP_MS = 700
        const val BAR_MS = 220
        const val STEP_MS = 90
        const val WORD_MS = 260
        const val BLOOM_MS = 480
        const val RING_MS = 420

        /** Frames a second while a panel is used, and from [REST_AFTER_MS] after the last touch. */
        const val LIVE_FPS = 30
        const val REST_FPS = 12
        const val REST_AFTER_MS = 10_000L

        /** The speed chart: how far back it goes and the least it is scaled to, in bytes a second. */
        const val CHART_SECONDS = 60
        const val CHART_FLOOR = 250_000f
    }

    /** Two-part edge pill and side panel dimensions, motion timings, and refresh rates. */
    object SidePill {
        const val SMALL_R_DP = 16.8f
        const val MEDIUM_R_DP = 20f
        const val LARGE_R_DP = 24f

        const val SMALL_WIDTH_DP = 34f
        const val MEDIUM_WIDTH_DP = 40f
        const val LARGE_WIDTH_DP = 48f

        const val SMALL_HEIGHT_DP = 123f
        const val MEDIUM_HEIGHT_DP = 146f
        const val LARGE_HEIGHT_DP = 175f

        const val SMALL_UPPER_DP = 74f
        const val MEDIUM_UPPER_DP = 88f
        const val LARGE_UPPER_DP = 105f

        const val SMALL_LOWER_DP = 49f
        const val MEDIUM_LOWER_DP = 58f
        const val LARGE_LOWER_DP = 69f

        const val SMALL_REST_SHOWN_DP = 23.5f
        const val MEDIUM_REST_SHOWN_DP = 28f
        const val LARGE_REST_SHOWN_DP = 33.6f

        const val SEAM_R = 0.75f
        const val HALF_HEIGHT_R = 3.64f
        const val SEAM_BAND_DP = 4f
        const val SHOWN_MARGIN_DP = 2f
        const val GLOW_PAD_DP = 12f
        const val MAX_EXCLUSION_DP = 200f
        /** The blade of glass the pill folds into, and how far its light reaches over the page. */
        const val THIN_LINE_DP = 3.2f
        const val THIN_LIGHT_DP = 22f

        /** How far in from the edge a touch still means the line: half the pill's reach, so the page beside it stays free. */
        const val THIN_TOUCH_DP = 24f
        const val OLD_BUBBLE_DP = 48f
        const val TOUCH_SCALE = 1.022f

        const val SLIDE_OUT_MS = 140L
        const val SLIDE_IN_MS = 300L
        const val THIN_MS = 500L
        const val THIN_OPEN_MS = 260L
        const val BARS_CHECK_MS = 1_000L
        const val MUTE_IN_MS = 220L
        const val MUTE_OUT_MS = 300L
        const val TOUCH_IN_MS = 100L
        const val TOUCH_OUT_MS = 250L
        const val VOLUME_STEP_MS = 90L
        const val VIBRATE_SHAKE_MS = 400L

        const val REST_FPS = 12
        const val ACTIVE_FPS = 30
        const val SAVER_FPS = 6

        val PanelWidth = 320.dp
        val PanelHeight = 588.dp
        val PanelHeightLarge = 664.dp
        val PanelRadius = 31.dp
        val PanelShape = RoundedCornerShape(PanelRadius)
        val PanelEdgeGap = 12.dp
        val HeaderPillBadge = 32.dp
        val ChoiceHeight = 30.dp
        val GridCellHeight = 74.dp
        val GridIcon = 42.dp
        val SearchDrawnHeight = 34.dp
        val SearchTouchHeight = 48.dp
        val PopupWidth = 176.dp
        val HoldPopupMaxWidth = 252.dp
        val PopupRadius = 18.dp
        val PopupShape = RoundedCornerShape(PopupRadius)
        val HeaderActionSize = 48.dp
        val HeaderActionIcon = 18.dp
        val FolderMiniIcon = 14.dp
        val FolderRadius = 22.dp
        val FolderShape = RoundedCornerShape(FolderRadius)
        val FolderSheetMaxHeight = 256.dp
        val MinusBadge = 18.dp
        val MinusReachIn = 11.dp
        val MinusReachOut = 26.dp
        val ToolCircle = 42.dp
        val TrayHeight = 146.dp
        val TrayMinGridHeight = 76.dp
        val TrayDefaultGridHeight = 148.dp
        val LetterStripHeight = 20.dp
        val EditDragEdge = 36.dp
        val SettingsChoiceCompactWidth = 148.dp
        val SettingsChoiceWideWidth = 176.dp
        const val FOLDER_OPEN_MS = 500
        const val FOLDER_HOVER_MS = 300L
        const val MOVE_HOVER_MS = 220L
        const val DRAG_GLIDE_MS = 180
        const val WAVE_STEP_MS = 22
        const val WAVE_MOVE_MS = 190
        const val WAVE_MAX_DELAY_MS = 110
        const val DRAG_LIFT = 0.14f
        const val TOOL_ACTION_DELAY_MS = 220L
        const val TOOL_SUPPRESS_MS = 1_200L

        const val BURST_COUNT = 6
        const val BURST_MS = 460
        const val BURST_STEP_MS = 24
        const val BURST_CLOSE_FACTOR = 1.3f
        val BurstStartSize = 10.dp
        val BurstEndSize = 21.dp
        val BurstStroke = 1.2.dp
    }

    /** Consolidated tokens for Cockpit Dynamic Island overlay and Home Screen Master Widget. */
    object Cockpit {
        val PillHeight = 36.dp
        val PillTouchTargetHeight = 52.dp
        val BubbleSize = 36.dp
        val PillMinWidth = 148.dp
        val PillMaxWidth = 224.dp
        val PillHardMaxWidth = 224.dp
        /**
         * Extra width the idle pill may take, still inside the status-bar side margins, when the
         * Wi-Fi arcs and dBm figure would otherwise give way to the live speeds (owner request,
         * 12 December 2026: arcs and signal always on show, a bigger island is fine).
         */
        val IdleWifiStretch = 52.dp

        /** The upright battery drawn in the island's battery chip: body width and height, and the cap on top. */
        val IslandBatteryGlyphWidth = 9.dp
        val IslandBatteryGlyphHeight = 15.dp
        val IslandBatteryGlyphCap = 2.dp

        /** The sideways liquid battery at the right end of the island (owner request, 18 December 2026). */

        /** Album art in the collapsed island and in the expanded card while music plays. */
        val IslandMediaArt = 22.dp
        val ExpandedMediaArt = 56.dp

        /** Room for a few words of the song title beside the art in the collapsed island. */
        val IslandMediaTitleWidth = 72.dp

        /** The download ring in the island, big enough for the percent done inside it. */
        val DownloadRingSize = 22.dp
        val DownloadRingPercentSize = 8.sp
        val StatusBarSafeSideMargin = 68.dp
        val StatusBarCompactSideMargin = 48.dp
        val WidgetStatusPillMaxWidth = 124.dp
        val SplitGap = 8.dp
        val ExpandedMaxWidth = 348.dp
        val ExpandedDefaultHeight = 360.dp
        val PreviewBackdropHeight = 96.dp
        val StatusDot = 8.dp
        val AppShortcutTile = 44.dp
        val QuickTileMinHeight = 48.dp
        val LiquidSliderHeight = 48.dp
        val SosPillMinWidth = 68.dp
        val IconStrokeWidth = 2.dp
        val MorphBackdropHorizontalPad = 12.dp
        val MorphCollapsedCornerRadius = 22.dp
        val MorphExpandedCornerRadius = IslandRadius
        val WidgetBadgeIconSize = 14.dp
        val WidgetAppIconSize = 16.dp
        val HudOuterRadius = 26.dp
        val HudInnerRadius = concentricRadius(HudOuterRadius, Small) // 18.dp concentric
        val HudTileRadius = concentricRadius(HudOuterRadius, Row) // 16.dp concentric
        val HudControlHeight = 48.dp
        val HudControlIconSize = 18.dp
        val HudGaugeSize = 56.dp
        val HudDockIconHaloSize = 28.dp
        val HudStatusDotSize = 8.dp
        val HudWallpaperPad = 10.dp
        val HudPillSpacing = 6.dp
        val HudPagerArrowWidth = 26.dp
        val HudPagerDotGap = 3.dp
        val IdleSpeedArrow = 12.dp
        val IdleStackedSpeedArrow = 8.dp
        val IdleRateCharWidth = 7.dp
        val IdleStackedRateCharWidth = 6.dp
        val IslandReadoutTextDp = 9.5.dp
        val IslandReadoutLineHeightDp = 10.5.dp
        val IdleStackedRateTextSize = 10.sp
        val IdleStackedRateLineHeight = 11.sp
        /** Mosque icon beside the prayer countdown in the collapsed island's middle readout. */
        val IslandPrayerIcon = 11.dp
        val IdleCompactLabelWidth = 29.dp
        val IdleLabelWidth = 42.dp
        val WifiSsidMarqueeVelocity = 24.dp
        val PinnedScrollFadeWidth = 28.dp

        /** Pinned apps in the expanded island: the narrowest grid cell, the icon well and icon. */
        val PinnedAppCell = 64.dp
        val PinnedAppWell = 40.dp
        val PinnedAppIcon = 30.dp
        val NavProgressHairline = 2.dp
        val NavTripTextSize = 11.sp
        val WidgetClockTextSize = 34.sp
        val CallAvatar = 44.dp
        val CallActionButton = 48.dp
        val CallControlStandard = 52.dp
        val CallControlCompact = 44.dp
        val CallInfoButton = 36.dp
        val SatelliteIcon = 16.dp
        val WaveformHeight = 18.dp
        val WaveformBarWidth = 3.dp
        val WaveformGap = 3.dp
        val RecordingDot = 8.dp
        val RecordingStopBox = 14.dp
        val StopRingWidth = 2.dp
        val HeaderActionWell = 36.dp
        val NavTurnBadgeSize = 48.dp
        val NavHudCellRadius = 12.dp
        val PagerDot = 5.dp
        val SpecularRimWidth = GlassBorderIsland
        val IslandBadgeShape = RoundedCornerShape(18.dp)
        val QuickDeckShape = concentricShape(IslandRadius, Medium) // 16.dp concentric
        val ExpandedCardShape = IslandShape
        val WidgetCardShape = RoundedCornerShape(24.dp)
        val HudOuterShape = RoundedCornerShape(HudOuterRadius)
        val HudInnerShape = RoundedCornerShape(HudInnerRadius)
        val HudTileShape = RoundedCornerShape(HudTileRadius)

        const val RIM_PULSE_MS = 3_600

        /**
         * The island's edge glow sweeps this many times when a live activity starts or changes, then
         * holds still. A glow that never stopped redrew the island at the display's full refresh rate
         * all day (owner's battery and heat report, 16 December 2026).
         */
        const val RIM_SWEEPS = 2

        /** Where the edge glow rests once it stops: the same look the idle pill always had. */
        const val RIM_REST_PHASE = 0.25f
        const val EXPAND_SWIPE_COLLAPSE_PX = -44f
        const val COLLAPSED_SWIPE_DISMISS_PX = -24f
        const val CYCLE_SWIPE_THRESHOLD_PX = 48f
        const val OVERLAY_BLUR_RADIUS_PX = 32
        /** The collapsed pill's own width spring: a little bounce as it grows or shrinks. */
        const val PILL_MORPH_DAMPING = 0.62f
        const val PILL_MORPH_STIFFNESS = 320f

        /** Edge line widths: the alert glow and the download progress line. */
        val AlertGlowStroke = 1.6.dp
        val ProgressRingStroke = 2.dp

        /** Frame limits for the island's moving graphics: the smooth loops, then slow glows. */
        const val ISLAND_SMOOTH_FPS = 24
        const val ISLAND_GLOW_FPS = 15

        /** Island motion, in milliseconds (owner request, 18 December 2026: more animation, but robust). */
        const val PROGRESS_RING_MS = 450
        const val COMET_PERIOD_MS = 1_800L
        const val ALERT_GLOW_PERIOD_MS = 1_400L
        const val MORPH_POP_IN_MS = 110
        const val CHARGE_WAVE_PERIOD_MS = 1_600L
        const val CHARGE_BUBBLE_PERIOD_MS = 2_200L
        const val SOUND_BAR_PERIOD_MS = 1_300L
        const val READOUT_SLIDE_MS = 260
        const val DOWNLOAD_SPIN_MS = 1_200L

        /** Transfer speed bands for the pill's colour (owner request, 19 December 2026). */
        const val TRANSFER_FAST_BYTES_PER_SEC = 2_000_000L
        const val TRANSFER_SLOW_BYTES_PER_SEC = 200_000L

        /** The pill's pulse: quick and bright when fast, slow when crawling. */
        const val TRANSFER_FAST_PULSE_MS = 700L
        const val TRANSFER_SLOW_PULSE_MS = 2_400L

        /** One red blink for a failed file, and the green fill and fade for a finished batch. */
        const val TRANSFER_FAIL_BLINK_MS = 700
        const val TRANSFER_FINISH_FILL_MS = 500
        const val TRANSFER_FINISH_FADE_MS = 1_400

        /** How long the island keeps a failed file, a failed batch and a finished batch on show. */
        const val TRANSFER_FAILED_SHOW_MS = 4_000L
        const val TRANSFER_FAILED_HOLD_MS = 8_000L
        const val TRANSFER_FINISHED_HOLD_MS = 3_000L

        /** How long each figure stays in the island's middle readout, on the charger and on battery. */
        const val READOUT_CHARGING_STEP_MS = 3_000L
        const val READOUT_BATTERY_STEP_MS = 5_000L
        const val MORPH_SPRING_DAMPING = 0.80f
        const val MORPH_SPRING_STIFFNESS = 420f
        const val TELEMETRY_TICK_INTERVAL_MS = 2_000L
        const val WIDGET_PUSH_DEBOUNCE_MS = 2_000L
        const val RAM_DELTA_THRESHOLD_GB = 0.1
        const val SHIMMER_DURATION_MS = 1_100
        const val WAVEFORM_PERIOD_MS = 1_800
        const val ANSWER_PULSE_MS = 1_100
        const val RECORDING_PULSE_MS = 1_000
        const val SWAP_SLIDE_MS = 240
        const val SWAP_DRAG_DAMPING = 0.35f
        const val COMPACT_CALL_WIDTH_DP = 300
        const val CALL_AVATAR_PX = 128
        const val TICK_INTERVAL_MS = 1_000L
        const val AUDIO_REFRESH_MS = 1_500L

        /*
         * Alert bands for the widget and island gauges (Gemini plan, 12 December 2026). Each alert
         * turns on at its ENTER value and turns off only at its CLEAR value, so a reading that
         * hovers near one line does not make the colour flicker. Alerts are amber; none is red,
         * because red is kept for destructive actions.
         */
        /** Heavy drain: amber at -1,000 mA or more drain, back to neutral at -800 mA or less. */
        const val BATTERY_HEAVY_DRAIN_ENTER_MA = -1_000
        const val BATTERY_HEAVY_DRAIN_CLEAR_MA = -800

        /** Hot battery: amber at 39.0 C or more, cleared at 36.0 C or less (tenths of a degree). */
        const val BATTERY_HOT_ENTER_TENTHS_C = 390
        const val BATTERY_HOT_CLEAR_TENTHS_C = 360

        /** Low battery while not charging: amber at 20% or less, cleared at 23% or more. */
        const val BATTERY_LOW_ENTER_PERCENT = 20
        const val BATTERY_LOW_CLEAR_PERCENT = 23

        /** RAM: amber when Android reports low memory or use reaches 93%, cleared at 88% or less. */
        const val RAM_ALERT_ENTER_PERCENT = 93
        const val RAM_ALERT_CLEAR_PERCENT = 88

        /** Wi-Fi colour: a level change needs the reading to pass the threshold by this much. */
        const val WIFI_LEVEL_HYSTERESIS_DB = 3

        /** Battery current samples older than this are dropped from the average. */
        const val BATTERY_CURRENT_SAMPLE_MAX_AGE_MS = 10_000L

        /**
         * The island's speed sampler keeps its byte baseline this long after the last idle pill
         * leaves the screen, so the expand and collapse morph (which briefly drops to no pill)
         * does not restart the figures at zero.
         */
        const val SPEED_SAMPLER_RELEASE_GRACE_MS = 1_500L

        /** Upper bound for one full widget update across all its bitmaps (Binder is shared). */
        const val WIDGET_UPDATE_MAX_BYTES = 512 * 1024

        /** A widget action broadcast gives up after this long, inside Android's ~10 s window. */
        const val WIDGET_ACTION_TIMEOUT_MS = 8_000L

        /** Battery screen (owner request, 10 December 2026): the charging liquid card and its figures. */
        val BatteryHeroMinHeight = 208.dp
        val BatteryWaveAmplitude = 7.dp
        val BatteryBubbleMinRadius = 2.dp
        val BatteryBubbleMaxRadius = 5.dp
        val BatteryStatusIcon = 18.dp

        /** Battery intelligence (owner request, 17 December 2026): the 24-hour chart, its legend and the charger badge. */
        val BatteryChartHeight = 220.dp
        val BatteryLegendDot = 8.dp
        val BatteryBadgeRadius = 8.dp
        val BatteryLevelStroke = 2.dp

        /** One sweep of the charging wave; the bubbles rise once or twice per sweep. */
        const val BATTERY_WAVE_PERIOD_MS = 2_800

        /** How often the Battery screen reads the battery again while it is open. */
        const val BATTERY_REFRESH_MS = 2_000L
        /** Minimum interval between shared live battery reads so all tiles, sections and island agree. */
        const val BATTERY_SHARED_MIN_INTERVAL_MS = 1_500L
        /** The main screen's Battery tile swaps its second line this often. */
        const val BATTERY_TILE_SWAP_MS = 5_000L

        /** How often the Battery screen reads app screen time again while it is open. */
        const val BATTERY_APPS_REFRESH_MS = 60_000L

        /** Island charging alert (owner request, 10 December 2026): the small battery that fills and moves. */
        val ChargeGlyphStroke = 1.5.dp
        const val CHARGE_GLYPH_WAVE_MS = 1_600

        /**
         * Island charging card (owner request, 12 December 2026): while the charging alert shows,
         * the island opens into a battery card with the same liquid as the Battery screen.
         */
        val ChargingIslandMinHeight = 132.dp

        /** How often the island's charging card reads the battery again while it shows. */
        const val CHARGING_ISLAND_REFRESH_MS = 1_000L

        /** The island's battery chip reads the battery this often while the pill shows (owner request, 12 December 2026). */
        const val ISLAND_BATTERY_TICK_MS = 1_000L

        /** A battery card opened by tapping the battery chip closes by itself after this long. */
        const val MANUAL_CHARGING_CARD_MS = 20_000L

        /** One pulse of the amber high-drain warning on the battery chip. */
        const val ISLAND_DRAIN_PULSE_MS = 700

        /**
         * On battery the chip reads the battery every 5 s, on the 5 s marks, instead of every second;
         * it still reads every second on the charger, where the W and mA figures swap. Nothing is read
         * while the screen is off (owner's battery report, 16 December 2026).
         */
        const val ISLAND_BATTERY_IDLE_TICK_MS = 5_000L

        /** The charging wave and the amber drain pulse run this many times, then hold still. */
        const val ISLAND_CHIP_MOTION_CYCLES = 3
    }

    /** Consolidated tokens for Cleaner Dashboard, Sleep Mode, and Guided Island Pill. */
    object Cleaner {
        val HeroShape = Tokens.HeroShape
        val CardShape = RoundedCornerShape(CardRadius)
        val AccordionShape = PanelShape
        val DeepCleanCardShape = PanelShape
        val PillShape = IslandShape
        val CapacityBarShape = Tokens.PillShape
        val BadgeShape = Tokens.PillShape

        val SafetyRailWidth = 4.dp
        val CapacityBarHeight = 12.dp
        val CapacitySegmentGap = 2.dp
        val LegendDotSize = 10.dp
        val StatusDotSize = 8.dp
        val PillProgressHeight = 6.dp
        val DeepCleanCardMinWidth = 148.dp
        val ScoreBadgeMinWidth = 44.dp
        const val CompactStackWidthDp = COMPACT_WIDTH_DP

        const val ODOMETER_SPRING_DAMPING = 0.86f
        const val ODOMETER_SPRING_STIFFNESS = 180f
        const val ACCORDION_EXPAND_MS = 220
    }

    /** Consolidated tokens for App Lock Gate and App Lock Manager. */
    object AppLock {
        val GateCardShape = HeroShape
        val StatusCardShape = RoundedCornerShape(CardRadius)
        val KeyShape = CircleShape
        val ChipShape = PillShape

        val GateMaxWidth = 380.dp
        val GateShieldSize = 56.dp
        val GateShieldIconSize = 28.dp
        val PinDotSize = 14.dp
        val PinDotGap = 14.dp
        val KeypadButtonSize = 68.dp
        val KeypadButtonCompactSize = 58.dp
        val KeypadHorizontalGap = 18.dp
        val KeypadVerticalGap = 12.dp
        val KeypadCompactGap = 10.dp
        val AppIconBadgeSize = 40.dp
        val StatusDotSize = 8.dp
        val ShakeDistance = 14.dp
        const val BackdropBlurRadiusPx = BACKDROP_BLUR_RADIUS_PX

        const val KEY_PRESS_SCALE = 0.91f
        const val KEY_SPRING_DAMPING = 0.62f
        const val KEY_SPRING_STIFFNESS = 520f
        const val SHAKE_STEP_MS = 55
        const val LOCKOUT_TICK_MS = 1_000L
    }

    /** The volume keys (owner reports, 18 and 19 December 2026). */
    object VolumeKeyHud {
        /** A panel the keys opened closes this long after the last key press, unless touched. */
        const val PANEL_CLOSE_AFTER_MS = 4_000L
    }

    /** Shared dashboard components from Issue #254 (mock 01). */
    object Dashboard {
        val RingHero = 112.dp
        val RingCompact = 84.dp
        val RingStroke = 10.dp
        val RingCompactStroke = 8.dp
        val ChartHeight = 148.dp
        val ChartCompactHeight = 96.dp
        val ChartStroke = 2.5.dp
        val ChartGlowStroke = 7.dp
        val ChartDotRadius = 4.dp
        val PillBarHeight = 112.dp
        val PillBarCompactHeight = 52.dp
        val PillBarWidth = 14.dp
        val PillBarPairWidth = 10.dp
        val PillRowTrackHeight = 8.dp
        val PillRowTrackLargeHeight = 12.dp
        val ArcWidth = 188.dp
        val ArcHeight = 104.dp
        val ArcStroke = 14.dp
        val TreemapHeight = 220.dp
        val TreemapHeightLarge = 264.dp
        val TreemapGap = 8.dp
        val CardPadding = 14.dp
        val InnerCorner = 14.dp
        val DividerThickness = 1.dp
        val HighlightBorder = 1.5.dp
        val SkeletonLineHeight = 12.dp
        val SkeletonIconSize = 24.dp
        val DashLength = 6.dp
        val DashGap = 4.dp
    }

    /** Shared LightFill progress card, bar, and island strip dimensions and timing. */
    object LightFill {
        val CardMinHeight = 104.dp
        val CompactCardMinHeight = 76.dp
        val BarHeight = 12.dp
        val BarHeightLarge = 16.dp
        val ThinBarHeight = 6.dp
        val IslandStripHeight = 4.dp
        val WaveAmplitude = 6.dp
        val BarWaveAmplitude = 3.dp
        val EdgeGlowWidth = 10.dp
        val EdgeMidWidth = 4.dp
        val EdgeCoreWidth = 1.8.dp
        const val FRAME_MS = 33L
        const val FILL_MAX_ALPHA = 0.30f
        const val FILL_MIN_ALPHA = 0.14f
        const val EDGE_GLOW_ALPHA = 0.24f
        const val EDGE_MID_ALPHA = 0.50f
        const val EDGE_CORE_ALPHA = 0.90f
        const val INDETERMINATE_BAND = 0.28f
    }

    /** The state shape (`ui/StateShape.kt`): sizes, and the times of the look the owner approved on 30 December 2026. */
    object StateShape {
        val Radius = 104.dp
        val Sign = 30.dp

        /** The widest a figure and the word under it may be; the diamond is narrower under its middle. */
        val FigureWidth = 132.dp
        val WordWidth = 104.dp
        val DiamondWordWidth = 86.dp

        /** The glow and the light may reach this many radii from the middle. */
        const val REACH = 1.5f
        const val TICKS = 96

        /** Words inside the shape stop growing here, because the outline does not grow. */
        const val MAX_FONT_SCALE = 1.2f

        /** A change of shape, its colour, and the two lights that race down with it (seconds). */
        const val CHANGE_S = 0.42f
        const val COLOR_S = 0.26f
        const val RACE_S = 0.75f

        /** The fade between two finished shapes in Battery Saver or on a warm phone. */
        const val CALM_CHANGE_S = 0.15f

        /** A square asks with two soft beats that start here, then rests. */
        val BEATS_S = floatArrayOf(0.75f, 1.75f)

        /** After this nothing but steady work moves, so no frame is asked for. */
        const val SETTLED_S = 2.6f

        /** One round of the light while the app works. */
        const val LAP_S = 1.9f

        /** Steady work is drawn at most this often; the mist, half as often. */
        const val STEADY_STEP_S = 0.012f
        const val MIST_STEP_S = 0.030f

        const val TICK_DELAY_S = 0.10f
        const val TICK_DRAW_S = 0.38f
        const val WORDS_OUT_MS = 70
        const val WORDS_IN_MS = 280
    }

    /**
     * Full-screen Edge Light overlay dimensions and animation phase timings. Its rim is as fine as
     * every other progress edge ([LightFill.EdgeCoreWidth]).
     */
    object EdgeLight {
        val FallbackCornerRadius = 36.dp
        val CutoutClearance = 6.dp
        val NotchTouchThreshold = 2.dp
        val SparkRadius = 44.dp
        const val SPARK_CIRCLE_MS = 1000L
        const val BLOOM_STRETCH_MS = 600L
        /** The smoke starts this long before the ring lands on the screen edge, and takes this long to rise. */
        const val SMOKE_LEAD_MS = 300L
        const val SMOKE_RISE_MS = 700L
        /** The rim is lit all the way round; the part that shows progress is brighter still. */
        const val RIM_REST_ALPHA = 0.60f
        const val CLOSE_FADE_MS = 1200L
        const val CALL_PULSE_PERIOD_MS = 1400L
        const val MESSAGE_SWEEP_MS = 1800L
        /** Preview edge light: long enough to see that the smoke stays and drifts. */
        const val PREVIEW_MS = 10_000L
        const val SCREEN_WAKE_GRACE_MS = 1500L
        /** Wake screen for alerts: how long the screen stays on, and how long the sensor check may take. */
        const val WAKE_HOLD_MS = 5000L
        const val WAKE_SENSOR_TIMEOUT_MS = 300L
        const val FRAME_MS = 33L
        /** While the smoke drifts, Battery Saver, the animation setting and heat are read this often. */
        const val MOTION_RECHECK_MS = 1000L
        /**
         * Android 12 and later drop every touch under another app's window that is more opaque than
         * this, even one that takes no touches. Used when the phone does not name its own limit.
         */
        const val TOUCH_THROUGH_OPACITY = 0.8f
    }
}

/** User-selected thumbnail size / column density shared across Phone and Drive grids. */
enum class GridDensity(
    val phoneMinCell: Dp,
    val driveMinCell: Dp,
    val label: String,
) {
    LARGE(160.dp, 220.dp, "Large thumbnails"),
    MEDIUM(104.dp, 132.dp, "Medium thumbnails"),
    SMALL(78.dp, 96.dp, "Small thumbnails"),
    COMPACT(60.dp, 76.dp, "Compact thumbnails"),
    ;

    fun zoomOutward(): GridDensity = when (this) {
        COMPACT -> SMALL
        SMALL -> MEDIUM
        MEDIUM, LARGE -> LARGE
    }

    fun zoomInward(): GridDensity = when (this) {
        LARGE -> MEDIUM
        MEDIUM -> SMALL
        SMALL, COMPACT -> COMPACT
    }

    fun nextAccessible(): GridDensity = when (this) {
        LARGE -> COMPACT
        MEDIUM -> LARGE
        SMALL -> MEDIUM
        COMPACT -> SMALL
    }

    companion object {
        fun fromStored(name: String?): GridDensity =
            entries.firstOrNull { it.name == name } ?: MEDIUM
    }
}

/** True when animations should be skipped: values and layout change at once. */
val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * One place for motion: every animation uses a [Tokens.Motion] duration with a standard ease,
 * and snaps instead when the phone has animations turned off.
 */
object AppMotion {
    @Composable
    @ReadOnlyComposable
    fun <T> spec(durationMillis: Int): FiniteAnimationSpec<T> =
        if (LocalReducedMotion.current) snap() else tween(durationMillis, easing = FastOutSlowInEasing)
}
