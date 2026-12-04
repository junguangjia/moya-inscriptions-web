package com.artvenn.app.qa

import java.util.concurrent.atomic.AtomicInteger

/**
 * Counts the creations of QA sources: the fixture reads, [QaSources] and the QA image pipelines
 * (acceptance criterion 6). The P5 startup test asserts that launching the product activity
 * leaves it unchanged; only the QA entry creates any of them.
 */
internal object QaCreations {
    private val count = AtomicInteger()

    val total: Int get() = count.get()

    fun record() {
        count.incrementAndGet()
    }
}
