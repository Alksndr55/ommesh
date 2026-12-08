package dev.cm4ker.meshnet.app.ui.components

/**
 * Pure bottom-pinning and viewport-resize scroll policy for `ConversationScreen`,
 * matching `stuck` + `ResizeObserver` in `apps/web/src/components/ChatView.tsx`.
 */
object ChatScrollStick {
    /** Distance from the bottom edge within which a user scroll stays pinned to live messages. */
    const val STICK_THRESHOLD_DP: Float = 40f

    enum class AppendAction {
        /** Scroll to the latest item and keep pinned to bottom. */
        SCROLL_TO_BOTTOM_AND_PIN,
        /** Unpin without moving the viewport (e.g. unread messages arrived in background). */
        UNPIN_AND_STAY,
        /** Keep current scroll position and pin state unchanged. */
        KEEP_POSITION
    }

    sealed interface ViewportResizeAction {
        data object None : ViewportResizeAction

        /** Keep the live bottom anchored above the shrinking/growing composer or IME. */
        data class PinToBottom(val shrunkPx: Float) : ViewportResizeAction

        /** Shift scroll offset by [deltaPx] so the message just above the composer stays in sight. */
        data class ShiftBy(val deltaPx: Float) : ViewportResizeAction
    }

    /**
     * Distance in pixels from the bottom of the last item (including [afterContentPadding])
     * to [viewportEndOffset], or `0` when already at the end, or [Int.MAX_VALUE] when the
     * last item is not currently visible.
     */
    fun distanceFromBottomPx(
        totalItemsCount: Int,
        lastVisibleIndex: Int,
        lastVisibleOffset: Int,
        lastVisibleSize: Int,
        viewportEndOffset: Int,
        afterContentPadding: Int,
        canScrollForward: Boolean
    ): Int {
        if (totalItemsCount <= 0 || !canScrollForward) return 0
        if (lastVisibleIndex < totalItemsCount - 1) return Int.MAX_VALUE
        val contentEnd = lastVisibleOffset + lastVisibleSize + afterContentPadding
        return (contentEnd - viewportEndOffset).coerceAtLeast(0)
    }

    /** Whether a user-driven scroll landed close enough to the bottom to stay pinned. */
    fun isWithinStickThreshold(distanceFromBottomPx: Int, thresholdPx: Int): Boolean =
        distanceFromBottomPx <= thresholdPx.coerceAtLeast(0)

    /**
     * Computes how the message list should compensate when its viewport height changes
     * (e.g. IME opening/closing, multiline composer growing, reply or overflow bar appearing).
     */
    fun onViewportHeightChanged(
        prevHeightPx: Int,
        nextHeightPx: Int,
        pinnedToBottom: Boolean,
        totalItemsCount: Int,
        canScrollForward: Boolean
    ): ViewportResizeAction {
        if (prevHeightPx <= 0 || nextHeightPx <= 0 || prevHeightPx == nextHeightPx || totalItemsCount <= 0) {
            return ViewportResizeAction.None
        }
        val shrunkPx = (prevHeightPx - nextHeightPx).toFloat()
        return if (pinnedToBottom) {
            if (shrunkPx > 0f || canScrollForward) {
                ViewportResizeAction.PinToBottom(shrunkPx.coerceAtLeast(0f))
            } else {
                ViewportResizeAction.None
            }
        } else {
            if (shrunkPx > 0f || canScrollForward) {
                ViewportResizeAction.ShiftBy(shrunkPx)
            } else {
                ViewportResizeAction.None
            }
        }
    }

    /**
     * Decides whether appending new message(s) at the end of the chat should auto-scroll.
     */
    fun onItemsAppended(
        isSearching: Boolean,
        isAppForeground: Boolean,
        pinnedToBottom: Boolean,
        currentUnread: Int,
        lastIsOutgoing: Boolean
    ): AppendAction {
        if (isSearching) return AppendAction.KEEP_POSITION
        if (lastIsOutgoing) return AppendAction.SCROLL_TO_BOTTOM_AND_PIN
        if (!isAppForeground || currentUnread > 0) return AppendAction.UNPIN_AND_STAY
        return if (pinnedToBottom) AppendAction.SCROLL_TO_BOTTOM_AND_PIN else AppendAction.KEEP_POSITION
    }

    /**
     * Whether the conversation should report `atBottom = true` to the session core
     * so incoming messages stay auto-read without badge flicker during IME animation
     * or live auto-scroll.
     */
    fun effectiveAtBottom(
        isSearching: Boolean,
        pinnedToBottom: Boolean,
        layoutAtBottom: Boolean
    ): Boolean = !isSearching && (pinnedToBottom || layoutAtBottom)
}
