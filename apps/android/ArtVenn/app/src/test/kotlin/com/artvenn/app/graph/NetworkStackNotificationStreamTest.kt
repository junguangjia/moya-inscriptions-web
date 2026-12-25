package com.artvenn.app.graph

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.artvenn.app.StartupTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Proves the SSE clone strips the engine timeout rather than just the Ktor timeout. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = StartupTestApplication::class)
class NetworkStackNotificationStreamTest {
    @Test
    fun eventStreamSharesPoolWithoutInheritingTheJsonCallTimeout() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val stack = NetworkStack(context, NetworkConfig("http://127.0.0.1:3001", allowCleartext = true))
        val ordinary = stack.okHttp
        val stream = stack.notificationStreamOkHttp

        assertSame(ordinary.connectionPool, stream.connectionPool)
        assertSame(ordinary.dispatcher, stream.dispatcher)
        assertEquals(60_000, ordinary.callTimeoutMillis)
        assertEquals(0, stream.callTimeoutMillis)
        assertFalse(stream.followRedirects)
        assertFalse(stream.followSslRedirects)
        assertFalse(stream.retryOnConnectionFailure)
    }
}
