package com.artvenn.reading.media

// The image taps of a post stage (B23): a single tap opens the Viewer after the double-tap window,
// a double tap likes, further taps of the same burst are absorbed, assistive activation opens at
// once, and taps are suppressed briefly after the Viewer closes or after a tap that moved the
// strip. Ported from `tap`, the `viewerOpen` effect, `onClickCapture` and the scroll handler of
// apps/web/features/authors/feed-post-stage.tsx, with the constants of feed-post-strip-geometry.ts.
// Whether a double tap may like (signed in, state known, not busy) and whether it bursts are the
// caller's decisions (A2b rulings 15 and 17).

/** What one tap does. */
public enum class PostTapResult {
    /** Assistive or keyboard activation: open the Viewer now; it never likes. */
    OPEN_VIEWER_NOW,

    /** The first tap: the Viewer opens when [PostTapGate.pendingDeadline] passes with no second tap. */
    PENDING,

    /** The second tap within the window: like (never un-like), with the burst when enabled. */
    DOUBLE_TAP,

    /** A further tap of the same burst: nothing. */
    ABSORBED,

    /** A tap right after the Viewer closed or after the strip moved under it: nothing. */
    SUPPRESSED,
}

/** One post stage's tap state, driven with a monotonic clock in milliseconds. */
public class PostTapGate {
    public companion object {
        /** FEED_POST_DOUBLE_TAP_MS: the double-tap window, and the absorption window after a double tap. */
        public const val DOUBLE_TAP_MS: Long = 300

        /** FEED_POST_CLICK_SUPPRESSION_MS: taps are ignored this long after the Viewer closes. */
        public const val SUPPRESSION_MS: Long = 500

        /** FEED_POST_TAP_TOLERANCE_PX: a touch that moves the strip this far is part of a swipe. */
        public const val TAP_TOLERANCE_PX: Double = 10.0
    }

    private var pendingAt: Long? = null
    private var lastDoubleTapAt: Long? = null
    private var suppressUntil: Long = Long.MIN_VALUE

    /** When the pending single tap opens the Viewer, or null when none is pending. */
    public val pendingDeadline: Long?
        get() = pendingAt?.plus(DOUBLE_TAP_MS)

    /** A tap on an image at [nowMillis]; [assistive] is the Web's `detail === 0` (TalkBack, keyboard). */
    public fun tap(nowMillis: Long, assistive: Boolean = false): PostTapResult {
        if (assistive) return PostTapResult.OPEN_VIEWER_NOW
        if (nowMillis < suppressUntil) return PostTapResult.SUPPRESSED
        if (pendingAt != null) {
            pendingAt = null
            lastDoubleTapAt = nowMillis
            return PostTapResult.DOUBLE_TAP
        }
        val last = lastDoubleTapAt
        if (last != null && nowMillis - last < DOUBLE_TAP_MS) {
            lastDoubleTapAt = nowMillis
            return PostTapResult.ABSORBED
        }
        pendingAt = nowMillis
        return PostTapResult.PENDING
    }

    /**
     * Whether the pending single tap is due at [nowMillis]. When it is, it is consumed and the
     * caller opens the Viewer (if the image is still shown).
     */
    public fun takeDue(nowMillis: Long): Boolean {
        val deadline = pendingDeadline ?: return false
        if (nowMillis < deadline) return false
        pendingAt = null
        return true
    }

    /** The Viewer opened over this stage: a pending single tap is dropped. */
    public fun viewerOpened() {
        pendingAt = null
    }

    /** The Viewer closed at [nowMillis]: the tap that closed it must not reopen it. */
    public fun viewerClosed(nowMillis: Long) {
        suppressUntil = nowMillis + SUPPRESSION_MS
    }

    /** A touch moved the strip by at least [TAP_TOLERANCE_PX]: its tap is part of the swipe. */
    public fun stripMoved(nowMillis: Long) {
        suppressUntil = nowMillis + SUPPRESSION_MS
        pendingAt = null
    }

    /** A control inside the stage took the tap. */
    public fun cancelPending() {
        pendingAt = null
    }

    /** The post left the screen (the exit reset): no tap revives. */
    public fun reset() {
        pendingAt = null
        lastDoubleTapAt = null
    }
}
