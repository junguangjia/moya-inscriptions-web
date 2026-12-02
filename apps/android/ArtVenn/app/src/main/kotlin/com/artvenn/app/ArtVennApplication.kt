package com.artvenn.app

import android.app.Application
import com.artvenn.app.graph.AppGraph

/** Holds the lazily built [AppGraph]; nothing else runs at process start (P5). */
open class ArtVennApplication : Application() {
    val graph: AppGraph by lazy { createGraph() }

    /**
     * Builds the graph on its first use. The JVM startup-isolation test substitutes a graph with a
     * request observer and a fake network here (P5); the app itself never overrides it.
     */
    protected open fun createGraph(): AppGraph = AppGraph(this)
}
