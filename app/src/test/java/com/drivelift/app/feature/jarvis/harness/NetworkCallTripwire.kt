package com.drivelift.app.feature.jarvis.harness

import org.junit.AssumptionViolatedException
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import java.nio.file.Paths
import java.security.Permission
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Thrown when a unit or Robolectric test attempts to reach a non-loopback network host.
 * Extends [AssertionError] so production `catch (Exception)` blocks cannot swallow it.
 */
class RealNetworkCallBlockedException(
    val uri: URI,
) : AssertionError("Real network call blocked by NetworkCallTripwire: $uri")

/**
 * Process-wide tripwire that intercepts both JVM [ProxySelector] lookups and socket/DNS
 * connections via [SecurityManager.checkConnect], failing any test that touches a non-loopback
 * network host (including raw sockets and clients configured with [Proxy.NO_PROXY] or an
 * explicit proxy) while allowing localhost/127.0.0.1/::1 so local
 * [okhttp3.mockwebserver.MockWebServer] and Ktor tests continue to work.
 */
@Suppress("DEPRECATION", "removal")
object NetworkCallTripwire {
    const val SYSTEM_PROPERTY = "jarvis.network.tripwire"
    const val REPORT_PATH_PROPERTY = "jarvis.network.tripwire.report"

    internal data class ViolationEntry(val id: Long, val uri: URI)

    private val lock = Any()
    private val nextViolationId = AtomicLong(0L)
    private val recordedViolations = CopyOnWriteArrayList<ViolationEntry>()
    private val checkingExternalListener = ThreadLocal.withInitial { false }
    private var previousSelector: ProxySelector? = null
    private var previousSecurityManager: SecurityManager? = null
    private var localHostNames: Set<String> = emptySet()
    private var installDepth: Int = 0

    fun isEnabledBySystemProperty(): Boolean =
        System.getProperty(SYSTEM_PROPERTY)?.trim()?.equals("true", ignoreCase = true) == true

    fun installIfEnabledFromSystemProperty(): Boolean {
        if (!isEnabledBySystemProperty()) return false
        install()
        return true
    }

    fun install() {
        synchronized(lock) {
            if (installDepth == 0) {
                localHostNames = resolveLocalHostNames()
                previousSelector = ProxySelector.getDefault()
                previousSecurityManager = System.getSecurityManager()
                ProxySelector.setDefault(TripwireProxySelector(previousSelector))
                System.setSecurityManager(TripwireSecurityManager(previousSecurityManager))
            }
            installDepth++
        }
    }

    fun uninstall() {
        synchronized(lock) {
            if (installDepth == 0) return
            installDepth--
            if (installDepth == 0) {
                ProxySelector.setDefault(previousSelector)
                System.setSecurityManager(previousSecurityManager)
                previousSelector = null
                previousSecurityManager = null
                localHostNames = emptySet()
            }
        }
    }

    fun isInstalled(): Boolean = synchronized(lock) { installDepth > 0 }

    internal fun installDepth(): Int = synchronized(lock) { installDepth }

    fun violations(): List<URI> = recordedViolations.map { it.uri }

    fun violationCount(): Int = recordedViolations.size

    fun violationsSince(startIndex: Int): List<URI> {
        val snapshot = recordedViolations.toList()
        if (startIndex <= 0) return snapshot.map { it.uri }
        if (startIndex >= snapshot.size) return emptyList()
        return snapshot.subList(startIndex, snapshot.size).map { it.uri }
    }

    internal fun entriesSnapshot(): List<ViolationEntry> = recordedViolations.toList()

    internal fun currentSequenceId(): Long = nextViolationId.get()

    private fun recordViolation(uri: URI) {
        recordedViolations.add(ViolationEntry(nextViolationId.getAndIncrement(), uri))
    }

    fun clearViolations() {
        recordedViolations.clear()
    }

    fun assertNoNetworkCalls() {
        assertNoNetworkCallsSince(0)
    }

    fun assertNoNetworkCallsSince(startIndex: Int) {
        val first = violationsSince(startIndex).firstOrNull()
        if (first != null) {
            throw RealNetworkCallBlockedException(first)
        }
    }

    inline fun <T> runWithTripwire(block: () -> T): T {
        val wasAlreadyInstalled = isInstalled()
        val startViolationCount = violationCount()
        install()
        return try {
            val result = block()
            assertNoNetworkCallsSince(startViolationCount)
            result
        } finally {
            uninstall()
            if (!wasAlreadyInstalled && !isInstalled()) {
                clearViolations()
            }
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

    private fun resolveLocalHostNames(): Set<String> = runCatching {
        val local = InetAddress.getLocalHost()
        setOfNotNull(local.hostName?.lowercase(), local.hostAddress?.lowercase())
    }.getOrDefault(emptySet())

    private fun enforceConnect(host: String?, port: Int) {
        if (host.isNullOrBlank()) return
        val normalized = host.trim().lowercase().removePrefix("[").removeSuffix("]")
        if (port < 0 && normalized in localHostNames) return
        if (isLoopbackHost(host)) {
            if (port <= 0 || !isExternalLoopbackListener(port)) return
        }

        val uri = buildSocketUri(host, port)
        recordViolation(uri)
        throw RealNetworkCallBlockedException(uri)
    }

    private fun isExternalLoopbackListener(port: Int): Boolean {
        if (checkingExternalListener.get()) return false
        checkingExternalListener.set(true)
        return try {
            val procTcp = File("/proc/net/tcp")
            val procSelfFd = File("/proc/self/fd")
            if (procTcp.isFile && procSelfFd.isDirectory) {
                isExternalListenerViaProc(port)
            } else {
                val os = System.getProperty("os.name").orEmpty().lowercase()
                when {
                    os.contains("win") -> isExternalListenerViaNetstat(port)
                    os.contains("mac") || os.contains("darwin") -> isExternalListenerViaLsof(port)
                    else -> false
                }
            }
        } catch (_: Throwable) {
            false
        } finally {
            checkingExternalListener.set(false)
        }
    }

    private fun isExternalListenerViaProc(port: Int): Boolean {
        val listeningInodes = HashSet<String>()
        for (path in listOf("/proc/net/tcp", "/proc/net/tcp6")) {
            val file = File(path)
            if (!file.isFile) continue
            runCatching {
                file.bufferedReader().useLines { lines ->
                    lines.drop(1).forEach { line ->
                        val tokens = line.trim().split(WHITESPACE_REGEX)
                        if (tokens.size > 9 && tokens[3] == "0A") {
                            val localPort = tokens[1].substringAfterLast(':').toIntOrNull(16)
                            if (localPort == port) {
                                listeningInodes.add(tokens[9])
                            }
                        }
                    }
                }
            }
        }
        if (listeningInodes.isEmpty()) return false

        val ownedInodes = HashSet<String>()
        runCatching {
            Files.newDirectoryStream(Paths.get("/proc/self/fd")).use { stream ->
                for (entry in stream) {
                    val target = runCatching { Files.readSymbolicLink(entry).toString() }.getOrNull()
                        ?: continue
                    if (target.startsWith("socket:[") && target.endsWith("]")) {
                        ownedInodes.add(target.substring(8, target.length - 1))
                    }
                }
            }
        }
        return listeningInodes.none { it in ownedInodes }
    }

    private fun isExternalListenerViaNetstat(port: Int): Boolean {
        val process = ProcessBuilder("netstat", "-ano")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return false
        }
        val listeningPids = HashSet<Long>()
        output.lineSequence().forEach { line ->
            val tokens = line.trim().split(WHITESPACE_REGEX)
            if (tokens.size >= 5 &&
                tokens[0].equals("TCP", ignoreCase = true) &&
                tokens[3].equals("LISTENING", ignoreCase = true)
            ) {
                val localPort = tokens[1].substringAfterLast(':').toIntOrNull()
                val pid = tokens[4].toLongOrNull()
                if (localPort == port && pid != null) {
                    listeningPids.add(pid)
                }
            }
        }
        if (listeningPids.isEmpty()) return false
        val currentPid = currentProcessPid() ?: return false
        return currentPid !in listeningPids
    }

    private fun isExternalListenerViaLsof(port: Int): Boolean {
        val process = ProcessBuilder("lsof", "-nP", "-iTCP:$port", "-sTCP:LISTEN", "-F", "p")
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        if (!process.waitFor(5, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            return false
        }
        val listeningPids = output.lineSequence()
            .filter { it.startsWith("p") }
            .mapNotNull { it.substring(1).toLongOrNull() }
            .toSet()
        if (listeningPids.isEmpty()) return false
        val currentPid = currentProcessPid() ?: return false
        return currentPid !in listeningPids
    }

    private fun currentProcessPid(): Long? {
        runCatching {
            val processHandleClass = Class.forName("java.lang.ProcessHandle")
            val current = processHandleClass.getMethod("current").invoke(null)
            processHandleClass.getMethod("pid").invoke(current) as? Long
        }.getOrNull()?.let { return it }

        runCatching {
            val mgmtFactoryClass = Class.forName("java.lang.management.ManagementFactory")
            val runtimeMxBean = mgmtFactoryClass.getMethod("getRuntimeMXBean").invoke(null)
            val name = runtimeMxBean.javaClass.getMethod("getName").invoke(runtimeMxBean) as? String
            name?.substringBefore('@')?.toLongOrNull()
        }.getOrNull()?.let { return it }

        return runCatching {
            Files.readSymbolicLink(Paths.get("/proc/self")).fileName?.toString()?.toLongOrNull()
        }.getOrNull()
    }

    private fun enforceMulticast(maddr: InetAddress?) {
        if (maddr == null) return
        val rawHost = maddr.hostAddress ?: maddr.hostName ?: return
        val cleanHost = rawHost.trim().removePrefix("[").removeSuffix("]").substringBefore('%')
        val uri = try {
            URI("multicast", null, cleanHost, -1, null, null, null)
        } catch (_: URISyntaxException) {
            URI.create("multicast://blocked-host")
        }
        recordViolation(uri)
        throw RealNetworkCallBlockedException(uri)
    }

    private fun enforcePermission(perm: Permission?) {
        when (perm?.javaClass?.name) {
            "java.net.URLPermission" -> {
                val uri = runCatching { URI(perm.name) }.getOrNull() ?: return
                if (!isAllowedUri(uri)) {
                    recordViolation(uri)
                    throw RealNetworkCallBlockedException(uri)
                }
            }
            "java.net.SocketPermission" -> {
                val actions = perm.actions
                    ?.split(',')
                    ?.map { it.trim().lowercase() }
                    .orEmpty()
                if ("connect" !in actions) return
                val (host, port) = parseSocketPermissionTarget(perm.name)
                enforceConnect(host, port)
            }
        }
    }

    private fun parseSocketPermissionTarget(target: String?): Pair<String?, Int> {
        val trimmed = target?.trim().orEmpty()
        if (trimmed.isEmpty()) return null to -1
        if (trimmed.startsWith("[")) {
            val closeIdx = trimmed.indexOf(']')
            if (closeIdx > 1) {
                val host = trimmed.substring(1, closeIdx)
                val portPart = trimmed.substring(closeIdx + 1).removePrefix(":")
                val port = portPart.substringBefore('-').toIntOrNull() ?: -1
                return host to port
            }
        }
        val colonIdx = trimmed.lastIndexOf(':')
        return if (colonIdx > 0 && trimmed.indexOf(':') == colonIdx) {
            val host = trimmed.substring(0, colonIdx)
            val port = trimmed.substring(colonIdx + 1).substringBefore('-').toIntOrNull() ?: -1
            host to port
        } else {
            trimmed to -1
        }
    }

    private fun buildSocketUri(host: String, port: Int): URI {
        val cleanHost = host.trim().removePrefix("[").removeSuffix("]")
        val scheme = if (port < 0) "dns" else "socket"
        return try {
            URI(scheme, null, cleanHost, port, null, null, null)
        } catch (_: URISyntaxException) {
            URI.create("$scheme://blocked-host")
        }
    }

    private class TripwireProxySelector(
        private val delegate: ProxySelector?,
    ) : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            if (uri != null && !isAllowedUri(uri)) {
                recordViolation(uri)
                throw RealNetworkCallBlockedException(uri)
            }
            return delegate?.select(uri) ?: listOf(Proxy.NO_PROXY)
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
            delegate?.connectFailed(uri, sa, ioe)
        }
    }

    private class TripwireSecurityManager(
        private val delegate: SecurityManager?,
    ) : SecurityManager() {
        override fun checkPermission(perm: Permission?) {
            enforcePermission(perm)
            delegate?.checkPermission(perm)
        }

        override fun checkPermission(perm: Permission?, context: Any?) {
            enforcePermission(perm)
            delegate?.checkPermission(perm, context)
        }

        override fun checkConnect(host: String?, port: Int) {
            enforceConnect(host, port)
            delegate?.checkConnect(host, port)
        }

        override fun checkConnect(host: String?, port: Int, context: Any?) {
            enforceConnect(host, port)
            delegate?.checkConnect(host, port, context)
        }

        override fun checkMulticast(maddr: InetAddress?) {
            enforceMulticast(maddr)
            delegate?.checkMulticast(maddr)
        }

        @Deprecated("Deprecated in Java")
        override fun checkMulticast(maddr: InetAddress?, ttl: Byte) {
            enforceMulticast(maddr)
            delegate?.checkMulticast(maddr, ttl)
        }
    }

    private val NON_NETWORK_SCHEMES = setOf("file", "jar", "content", "data", "android.resource")
    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val IPV4_LOOPBACK_REGEX = Regex("""^127\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)\.(?:25[0-5]|2[0-4]\d|[01]?\d\d?)$""")
}

/**
 * JUnit 4 rule that arms [NetworkCallTripwire] for each test and fails the test
 * if any real network call was attempted, even if caught by production code.
 */
class NetworkCallTripwireRule : TestWatcher() {
    private var startViolationCount: Int = 0

    override fun starting(description: Description) {
        startViolationCount = NetworkCallTripwire.violationCount()
        NetworkCallTripwire.install()
    }

    override fun succeeded(description: Description) {
        NetworkCallTripwire.assertNoNetworkCallsSince(startViolationCount)
    }

    override fun skipped(e: AssumptionViolatedException, description: Description) {
        NetworkCallTripwire.assertNoNetworkCallsSince(startViolationCount)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    @Deprecated("Deprecated in JUnit TestWatcher")
    override fun skipped(
        e: org.junit.internal.AssumptionViolatedException,
        description: Description,
    ) {
        NetworkCallTripwire.assertNoNetworkCallsSince(startViolationCount)
    }

    override fun finished(description: Description) {
        NetworkCallTripwire.uninstall()
        if (!NetworkCallTripwire.isInstalled()) {
            NetworkCallTripwire.clearViolations()
        }
    }
}
