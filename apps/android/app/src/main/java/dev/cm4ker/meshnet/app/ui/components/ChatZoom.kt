package dev.cm4ker.meshnet.app.ui.components

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Temporary pinch-to-zoom for messages in a chat (parity with `apps/web/src/lib/chatZoom.ts`, #130).
 * Two fingers on the message list scale its text smoothly without changing the app's saved text
 * size setting, while keeping the line between the fingers anchored as bubbles reflow.
 */
object ChatZoom {
    const val MIN_SCALE: Float = 0.90f
    const val MAX_SCALE: Float = 3.00f

    /** Releasing within this much of the reader's usual text size snaps back to normal. */
    const val SNAP_TOLERANCE: Float = 0.06f

    /** Ignore a two-finger touch with fingers nearly stacked. */
    const val MIN_SPAN_DP: Float = 10f

    /** Ignore a two-finger touch that has barely changed span. */
    const val SLOP_DP: Float = 6f

    fun clampScale(scale: Float): Float {
        if (!scale.isFinite() || scale <= 0f) return 1f
        val rounded = (scale * 100f).roundToInt() / 100f
        return rounded.coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** The text scale for a pinch that started at [startScale] and [startSpanPx], now at [spanPx]. */
    fun pinchScale(
        startScale: Float,
        startSpanPx: Float,
        spanPx: Float,
        minSpanPx: Float = MIN_SPAN_DP
    ): Float {
        if (!startSpanPx.isFinite() || startSpanPx < minSpanPx || !spanPx.isFinite() || spanPx <= 0f) {
            return clampScale(startScale)
        }
        return clampScale(startScale * (spanPx / startSpanPx))
    }

    /** Where a pinch lands when the fingers lift: `null` once back near the reader's usual size. */
    fun settleScale(scale: Float, baseScale: Float): Float? {
        val clamped = clampScale(scale)
        return if (abs(clamped - baseScale) <= SNAP_TOLERANCE) null else clamped
    }

    /**
     * How many pixels to scroll forward after reflow so the point [ratio] of the way down an
     * anchored item stays at [targetOffsetPx] in `LazyListItemInfo.offset` coordinates.
     */
    fun anchorScrollDelta(
        itemOffsetPx: Float,
        itemSizePx: Float,
        ratio: Float,
        targetOffsetPx: Float
    ): Float = itemOffsetPx + ratio * itemSizePx - targetOffsetPx

    /**
     * Captures the visible item under [targetOffsetPx] (in `LazyListItemInfo.offset` coordinates)
     * and the fractional position [ChatZoomAnchor.ratio] inside that item.
     */
    fun findAnchor(
        visibleItems: List<ChatZoomVisibleItem>,
        targetOffsetPx: Float
    ): ChatZoomAnchor? {
        var best: ChatZoomVisibleItem? = null
        var bestDist = Float.POSITIVE_INFINITY
        for (item in visibleItems) {
            if (item.size <= 0) continue
            val top = item.offset.toFloat()
            val bottom = top + item.size.toFloat()
            if (top <= targetOffsetPx && bottom >= targetOffsetPx) {
                best = item
                break
            }
            val dist = if (targetOffsetPx < top) top - targetOffsetPx else targetOffsetPx - bottom
            if (dist < bestDist) {
                bestDist = dist
                best = item
            }
        }
        val chosen = best ?: return null
        val ratio = ((targetOffsetPx - chosen.offset) / chosen.size.coerceAtLeast(1).toFloat())
            .coerceIn(0f, 1f)
        return ChatZoomAnchor(
            key = chosen.key,
            index = chosen.index,
            ratio = ratio,
            targetOffsetPx = targetOffsetPx
        )
    }

    /**
     * Computes the scroll correction in pixels (positive scrolls forward / down the list) needed
     * to keep [anchor] at its target viewport offset after reflow, or `0f` if the item is not
     * visible or already within half a pixel.
     */
    fun computeAnchorCorrection(
        visibleItems: List<ChatZoomVisibleItem>,
        anchor: ChatZoomAnchor
    ): Float {
        val item = visibleItems.firstOrNull { it.key == anchor.key }
            ?: visibleItems.firstOrNull { it.index == anchor.index }
            ?: return 0f
        val delta = anchorScrollDelta(
            itemOffsetPx = item.offset.toFloat(),
            itemSizePx = item.size.toFloat(),
            ratio = anchor.ratio,
            targetOffsetPx = anchor.targetOffsetPx
        )
        return if (abs(delta) > 0.5f) delta else 0f
    }
}

data class ChatZoomVisibleItem(
    val key: Any,
    val index: Int,
    val offset: Int,
    val size: Int
)

data class ChatZoomAnchor(
    val key: Any,
    val index: Int,
    val ratio: Float,
    val targetOffsetPx: Float
)
