package com.artvenn.macrobenchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.test.platform.app.InstrumentationRegistry

/**
 * The compilation the A1 gates are measured with (r5 Part 7): the benchmark build with its Baseline
 * Profile, so a build without one fails instead of measuring something else. A development run
 * without a generated profile passes the instrumentation argument
 * `artvenn.baselineProfile=optional` (apps/android/PERFORMANCE.md); its numbers are not evidence.
 */
internal val measuredCompilation: CompilationMode
    get() {
        val optional = InstrumentationRegistry.getArguments().getString(BASELINE_PROFILE_ARGUMENT) == "optional"
        return CompilationMode.Partial(if (optional) BaselineProfileMode.UseIfAvailable else BaselineProfileMode.Require)
    }

private const val BASELINE_PROFILE_ARGUMENT = "artvenn.baselineProfile"
