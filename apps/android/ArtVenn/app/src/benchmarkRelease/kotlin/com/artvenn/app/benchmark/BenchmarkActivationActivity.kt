package com.artvenn.app.benchmark

import android.app.Activity
import android.os.Bundle

/**
 * Explicitly activates the benchmark package on devices that suppress broadcasts to a stopped app.
 * Does not open MainActivity or access the app graph, so it cannot revalidate any stored account.
 */
class BenchmarkActivationActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
