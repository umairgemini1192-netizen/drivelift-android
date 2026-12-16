package com.drivelift.app.feature.jarvis.harness

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.net.URI
import java.net.URL

class NetworkCallTripwireTest {

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    @Test
    fun blocksRealHttpsUrlConnectionAndRecordsViolation() {
        try {
            val conn = URL("https://example.com/ping").openConnection()
            conn.connectTimeout = 500
            conn.connect()
            fail("Expected RealNetworkCallBlockedException")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("example.com", expected.uri.host)
        } finally {
            assertEquals(1, NetworkCallTripwire.violations().size)
            // Clear so the test rule's post-check passes after verifying the failure path.
            NetworkCallTripwire.clearViolations()
        }
    }

    @Test
    fun blocksRealOkHttpCall() {
        val client = OkHttpClient()
        val request = Request.Builder().url("https://example.com/api").build()
        try {
            client.newCall(request).execute().close()
            fail("Expected RealNetworkCallBlockedException")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("example.com", expected.uri.host)
        } finally {
            assertFalse(NetworkCallTripwire.violations().isEmpty())
            NetworkCallTripwire.clearViolations()
        }
    }

    @Test
    fun assertNoNetworkCallsFailsEvenWhenExceptionWasCaught() {
        try {
            URL("https://example.org/").openConnection().connect()
        } catch (_: Throwable) {
            // Simulate production code swallowing Throwable.
        }

        var failedInAssert = false
        try {
            NetworkCallTripwire.assertNoNetworkCalls()
        } catch (expected: RealNetworkCallBlockedException) {
            failedInAssert = true
            assertEquals("example.org", expected.uri.host)
        } finally {
            NetworkCallTripwire.clearViolations()
        }
        assertTrue(failedInAssert)
    }

    @Test
    fun allowsLocalhostMockWebServer() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        server.start()
        try {
            val client = OkHttpClient()
            val url = server.url("/health")
            client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals("ok", response.body?.string())
            }
            assertTrue(NetworkCallTripwire.violations().isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun uriAllowanceHandlesLoopbackAndNonNetworkSchemes() {
        assertTrue(NetworkCallTripwire.isAllowedUri(URI("http://localhost:8080/test")))
        assertTrue(NetworkCallTripwire.isAllowedUri(URI("http://127.0.0.1:8080/test")))
        assertTrue(NetworkCallTripwire.isAllowedUri(URI("http://[::1]:8080/test")))
        assertTrue(NetworkCallTripwire.isAllowedUri(URI("file:///tmp/test.txt")))
        assertFalse(NetworkCallTripwire.isAllowedUri(URI("https://api.github.com/")))
        assertFalse(NetworkCallTripwire.isAllowedUri(URI("https://1.1.1.1/")))
    }
}
