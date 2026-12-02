package com.artvenn.app

import android.app.Application
import com.artvenn.app.graph.AppGraph

/** Holds the lazily built [AppGraph]; nothing else runs at process start (P5). */
class ArtVennApplication : Application() {
    val graph: AppGraph by lazy { AppGraph(this) }
}
