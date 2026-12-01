package com.artvenn.app

import org.junit.Assert.assertEquals
import org.junit.Test

class DebugIdentityTest {
    @Test
    fun developmentAndReleaseUseDistinctApplicationIds() {
        val expected = if (BuildConfig.DEBUG) "com.artvenn.app.dev" else "com.artvenn.app"
        assertEquals(expected, BuildConfig.APPLICATION_ID)
    }
}
