package com.drivelift.app.feature.volumebubble

import android.content.Intent
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

/**
 * The shape the volume panel grows out of and flows back into, in pixels of the whole screen: a
 * circle, a pill or any rounded box. Whatever opens the panel hands over its own shape, so a new
 * button needs no change in the panel.
 */
data class PanelStart(val box: Rect, val corner: Float) {
    fun writeTo(intent: Intent): Intent = intent
        .putExtra(EXTRA_BOX, floatArrayOf(box.left, box.top, box.right, box.bottom))
        .putExtra(EXTRA_CORNER, corner)

    fun movedBy(offset: Offset) = copy(box = box.translate(offset))

    companion object {
        private const val EXTRA_BOX = "com.drivelift.app.volumepanel.START_BOX"
        private const val EXTRA_CORNER = "com.drivelift.app.volumepanel.START_CORNER"

        /** The shape [intent] carries, or null when it has none or one that makes no sense. */
        fun from(intent: Intent?): PanelStart? {
            val box = intent?.getFloatArrayExtra(EXTRA_BOX)?.takeIf { it.size == 4 && it.all(Float::isFinite) } ?: return null
            if (box[2] - box[0] < 1f || box[3] - box[1] < 1f) return null
            val corner = intent.getFloatExtra(EXTRA_CORNER, 0f).takeIf(Float::isFinite) ?: 0f
            return PanelStart(Rect(box[0], box[1], box[2], box[3]), corner.coerceIn(0f, minOf(box[2] - box[0], box[3] - box[1]) / 2f))
        }

        /** Where [view] stands on the screen now, as a circle or a pill. */
        fun of(view: View): PanelStart {
            val at = IntArray(2).also(view::getLocationOnScreen)
            val box = Rect(at[0].toFloat(), at[1].toFloat(), at[0] + view.width.toFloat(), at[1] + view.height.toFloat())
            return PanelStart(box, minOf(box.width, box.height) / 2f)
        }

        /** For the volume keys and the notification: the pill's real resting box, or the keys' side when off. */
        fun pillAtEdge(
            prefs: VolumeBubblePrefs,
            density: Float,
            screenWidth: Float,
            screenHeight: Float,
        ): PanelStart {
            if (!prefs.enabled) {
                return atEdge(
                    bubbleShown = false,
                    onRight = prefs.onRight,
                    bubbleTop = prefs.y,
                    sizePx = 48f * density,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight,
                )
            }
            val size = prefs.pillSize
            val w = size.widthDp * density
            val h = size.heightDp * density
            val left = BubblePlacement.pillRestX(
                onRight = prefs.onRight,
                pillWidthPx = w.toInt(),
                restShownPx = (size.restShownDp * density).toInt(),
                screenWidthPx = screenWidth.toInt(),
            ).toFloat()
            val rawTop = if (prefs.y >= 0) prefs.y else (screenHeight / 3f).toInt()
            val top = BubblePlacement.clampPillY(rawTop, size, density, screenHeight.toInt()).toFloat()
            return PanelStart(Rect(left, top, left + w, top + h), size.rDp * density)
        }

        /** For the volume keys and the notification: the bubble's edge, or the side the keys are on. */
        fun atEdge(bubbleShown: Boolean, onRight: Boolean, bubbleTop: Int, sizePx: Float, screenWidth: Float, screenHeight: Float): PanelStart {
            val right = !bubbleShown || onRight
            val top = if (bubbleShown && bubbleTop >= 0) bubbleTop.toFloat() else screenHeight / 3f
            val left = if (right) screenWidth - sizePx / 2f else -sizePx / 2f
            return PanelStart(Rect(left, top, left + sizePx, top + sizePx), sizePx / 2f)
        }
    }
}
