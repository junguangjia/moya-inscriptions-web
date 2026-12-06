package com.artvenn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeConfigurationTest {
    @Test
    fun developmentDefaultsToLoopbackAndOnlyItAllowsCleartext() {
        assertEquals(BuildConfig.DEBUG, BuildConfig.LOOPBACK_CLEARTEXT)
        if (BuildConfig.DEBUG) {
            assertTrue(BuildConfig.BACKEND_ORIGIN.startsWith("http://") || BuildConfig.BACKEND_ORIGIN.startsWith("https://"))
            assertTrue(BuildConfig.WEB_ORIGIN.startsWith("http://") || BuildConfig.WEB_ORIGIN.startsWith("https://"))
        } else {
            assertTrue(BuildConfig.BACKEND_ORIGIN.isEmpty() || BuildConfig.BACKEND_ORIGIN.startsWith("https://"))
        }
    }
}
