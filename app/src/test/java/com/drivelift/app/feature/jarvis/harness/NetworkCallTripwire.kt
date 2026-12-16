package com.drivelift.app.feature.jarvis.harness

import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Thrown when a unit or Robolectric test attempts to reach a non-loopback network host.
 * Extends [AssertionError] so production `catch (Exception)` blocks cannot swallow it.
 */
class RealNetworkCallBlockedException(
    val uri: URI,
) : AssertionError("Real network call blocked by NetworkCallTripwire: $uri")

/**
 * Process-wide tripwire that intercepts JVM [ProxySelector] lookups and fails any test
 * that touches a non-loopback network host, while allowing localhost/127.0.0.1/::1
 * so local [okhttp3.mockwebserver.MockWebServer] and Ktor tests continue to work.
 */
object NetworkCallTripwire {
    private val lock = Any()
    private val recordedViolations = CopyOnWriteArrayList<URI>()
    private var previousSelector: ProxySelector? = null
    private var installed: Boolean = false

    fun install() {
        synchronized(lock) {
            if (installed) return
            previousSelector = ProxySelector.getDefault()
            ProxySelector.setDefault(TripwireProxySelector(previousSelector))
            installed = true
        }
    }

    fun uninstall() {
        synchronized(lock) {
            if (!installed) return
            ProxySelector.setDefault(previousSelector)
            previousSelector = null
            installed = false
        }
    }

    fun isInstalled(): Boolean = synchronized(lock) { installed }

    fun violations(): List<URI> = recordedViolations.toList()

    fun clearViolations() {
        recordedViolations.clear()
    }

    fun assertNoNetworkCalls() {
        val first = recordedViolations.firstOrNull()
        if (first != null) {
            throw RealNetworkCallBlockedException(first)
        }
    }

    inline fun <T> runWithTripwire(block: () -> T): T {
        clearViolations()
        install()
        return try {
            val result = block()
            assertNoNetworkCalls()
            result
        } finally {
            uninstall()
            clearViolations()
        }
    }

    internal fun isAllowedUri(uri: URI?): Boolean {
        if (uri == null) return true
        val scheme = uri.scheme?.lowercase() ?: return true
        if (scheme in NON_NETWORK_SCHEMES) return true
        return isLoopbackHost(uri.host)
    }

    internal fun isLoopbackHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return true
        val normalized = host.lowercase().trim().removePrefix("[").removeSuffix("]")
        if (normalized == "localhost" || normalized == "::1" || normalized == "0:0:0:0:0:0:0:1") {
            return true
        }
        return IPV4_LOOPBACK_REGEX.matches(normalized)
    }

    private class TripwireProxySelector(
        private val delegate: ProxySelector?,
    ) : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            if (uri != null && !isAllowedUri(uri)) {
                recordedViolations.add(uri)
                throw RealNetworkCallBlockedException(uri)
            }
            return delegate?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            delegate?.connectFailed(uri, sa, ioe)
        }
    }

    private val NON_NETWORK_SCHEMES = setOf("file", "jar", "content", "data", "android.resource")
    private val IPV4_LOOPBACK_REGEX = Regex("""^127\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)$""")
}

/**
 * JUnit 4 rule that arms [NetworkCallTripwire] for each test and fails the test
 * if any real network call was attempted, even if caught by production code.
 */
class NetworkCallTripwireRule : TestWatcher() {
    override fun starting(description: Description) {
        NetworkCallTripwire.clearViolations()
        NetworkCallTripwire.install()
    }

    override fun succeeded(description: Description) {
        NetworkCallTripwire.assertNoNetworkCalls()
    }

    override fun finished(description: Description) {
        NetworkCallTripwire.uninstall()
        NetworkCallTripwire.clearViolations()
    }
}
