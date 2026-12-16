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
import org.junit.platform.engine.TestDescriptor
import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.engine.UniqueId
import org.junit.platform.engine.support.descriptor.AbstractTestDescriptor
import org.junit.platform.launcher.TestIdentifier
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.channels.SocketChannel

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
    fun blocksOkHttpCallWithExplicitNoProxy() {
        val client = OkHttpClient.Builder().proxy(Proxy.NO_PROXY).build()
        val request = Request.Builder().url("https://1.1.1.1/api").build()
        try {
            client.newCall(request).execute().close()
            fail("Expected RealNetworkCallBlockedException")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("1.1.1.1", expected.uri.host)
        } finally {
            assertFalse(NetworkCallTripwire.violations().isEmpty())
            NetworkCallTripwire.clearViolations()
        }
    }

    @Test
    fun blocksOkHttpCallWithExplicitNonLoopbackProxy() {
        val explicitProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress("1.1.1.1", 8080))
        val client = OkHttpClient.Builder().proxy(explicitProxy).build()
        val request = Request.Builder().url("https://example.com/api").build()
        try {
            client.newCall(request).execute().close()
            fail("Expected RealNetworkCallBlockedException")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("1.1.1.1", expected.uri.host)
        } finally {
            assertFalse(NetworkCallTripwire.violations().isEmpty())
            NetworkCallTripwire.clearViolations()
        }
    }

    @Test
    fun blocksRawSocketAndSocketChannelConnections() {
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress("1.1.1.1", 80), 500)
            }
            fail("Expected RealNetworkCallBlockedException for Socket")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("1.1.1.1", expected.uri.host)
        } finally {
            assertEquals(1, NetworkCallTripwire.violations().size)
            NetworkCallTripwire.clearViolations()
        }

        try {
            SocketChannel.open(InetSocketAddress("1.1.1.1", 80)).close()
            fail("Expected RealNetworkCallBlockedException for SocketChannel")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("1.1.1.1", expected.uri.host)
        } finally {
            assertEquals(1, NetworkCallTripwire.violations().size)
            NetworkCallTripwire.clearViolations()
        }
    }

    @Test
    fun nestedRunWithTripwirePreservesOuterRuleAndViolations() {
        try {
            URL("https://outer-before.example/").openConnection().connect()
        } catch (_: Throwable) {
            // Recorded as an outer violation before the nested runWithTripwire block.
        }
        assertEquals(1, NetworkCallTripwire.violations().size)

        val innerResult = NetworkCallTripwire.runWithTripwire {
            "clean-inner"
        }
        assertEquals("clean-inner", innerResult)

        // Outer tripwire must still be installed and prior violation preserved.
        assertTrue(NetworkCallTripwire.isInstalled())
        assertEquals(1, NetworkCallTripwire.violations().size)
        assertEquals("outer-before.example", NetworkCallTripwire.violations().first().host)

        // Calls after runWithTripwire returns must still be intercepted by the outer rule.
        try {
            Socket().use { it.connect(InetSocketAddress("1.1.1.1", 80), 500) }
            fail("Expected RealNetworkCallBlockedException after nested runWithTripwire")
        } catch (expected: RealNetworkCallBlockedException) {
            assertEquals("1.1.1.1", expected.uri.host)
        } finally {
            assertEquals(2, NetworkCallTripwire.violations().size)
            NetworkCallTripwire.clearViolations()
        }
    }

    @Test
    fun systemPropertyAndListenerRecordCaughtFailureWithoutRule() {
        val prevEnabled = System.getProperty(NetworkCallTripwire.SYSTEM_PROPERTY)
        val prevReport = System.getProperty(NetworkCallTripwire.REPORT_PATH_PROPERTY)
        val reportFile = File.createTempFile("tripwire-report", ".txt")
        reportFile.delete()
        try {
            System.setProperty(NetworkCallTripwire.SYSTEM_PROPERTY, "true")
            System.setProperty(NetworkCallTripwire.REPORT_PATH_PROPERTY, reportFile.absolutePath)

            assertTrue(NetworkCallTripwire.installIfEnabledFromSystemProperty())
            try {
                val listener = TripwireTestExecutionListener()
                val descriptor = object : AbstractTestDescriptor(
                    UniqueId.forEngine("junit-vintage").append("test", "caughtFailureSample"),
                    "caughtFailureSample",
                ) {
                    override fun getType(): TestDescriptor.Type = TestDescriptor.Type.TEST
                }
                val identifier = TestIdentifier.from(descriptor)

                listener.executionStarted(identifier)
                try {
                    Socket().use { it.connect(InetSocketAddress("1.1.1.1", 80), 500) }
                } catch (_: Throwable) {
                    // Simulate a test without NetworkCallTripwireRule swallowing the failure.
                }
                listener.executionFinished(identifier, TestExecutionResult.successful())

                assertTrue(reportFile.exists())
                val reportText = reportFile.readText()
                assertTrue(reportText.contains("caughtFailureSample"))
                assertTrue(reportText.contains("1.1.1.1"))
            } finally {
                NetworkCallTripwire.uninstall()
                NetworkCallTripwire.clearViolations()
            }
        } finally {
            if (prevEnabled == null) {
                System.clearProperty(NetworkCallTripwire.SYSTEM_PROPERTY)
            } else {
                System.setProperty(NetworkCallTripwire.SYSTEM_PROPERTY, prevEnabled)
            }
            if (prevReport == null) {
                System.clearProperty(NetworkCallTripwire.REPORT_PATH_PROPERTY)
            } else {
                System.setProperty(NetworkCallTripwire.REPORT_PATH_PROPERTY, prevReport)
            }
            reportFile.delete()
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
