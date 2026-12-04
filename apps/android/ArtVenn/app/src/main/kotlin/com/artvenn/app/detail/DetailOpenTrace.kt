package com.artvenn.app.detail

import android.os.Trace

/**
 * The `DetailOpen` trace section (P3), measured by slice 14: an async section from the action
 * that opens a Detail (a card or result tap, a link) to the Detail layer's first drawn frame.
 * One section is open at a time; opening another Detail first ends the previous one.
 */
internal object DetailOpenTrace {
    const val SECTION: String = "DetailOpen"

    private var open: Int? = null

    @Synchronized
    fun begin(identity: String) {
        val cookie = identity.hashCode()
        open?.let { Trace.endAsyncSection(SECTION, it) }
        open = cookie
        Trace.beginAsyncSection(SECTION, cookie)
    }

    /** Ends the section of [identity] if it is the open one; a restored layer has none. */
    @Synchronized
    fun end(identity: String) {
        val cookie = identity.hashCode()
        if (open != cookie) return
        open = null
        Trace.endAsyncSection(SECTION, cookie)
    }
}
