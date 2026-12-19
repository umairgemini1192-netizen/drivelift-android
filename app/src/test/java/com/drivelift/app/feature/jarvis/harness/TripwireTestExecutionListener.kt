package com.drivelift.app.feature.jarvis.harness

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.TestPlan
import java.io.File
import java.net.URI
import java.util.concurrent.ConcurrentHashMap

/**
 * Test-wide JUnit Platform listener wired to `-PnetworkTripwire` (`jarvis.network.tripwire=true`).
 *
 * Installs [NetworkCallTripwire] for the entire test run—covering tests that do not declare
 * [NetworkCallTripwireRule]—and records any network violations made by tests or container lifecycle
 * callbacks (`@BeforeClass`, `@AfterClass`, `@BeforeAll`, `@AfterAll`) that caught the exception
 * and otherwise finished [TestExecutionResult.Status.SUCCESSFUL] or
 * [TestExecutionResult.Status.ABORTED] so Gradle fails the build at the end of the test task.
 */
class TripwireTestExecutionListener : TestExecutionListener {
    private val reportLock = Any()
    private val startIds = ConcurrentHashMap<String, Long>()
    private val accountedIds = ConcurrentHashMap.newKeySet<Long>()
    @Volatile
    private var planStartId: Long = 0L
    @Volatile
    private var installedForPlan: Boolean = false

    override fun testPlanExecutionStarted(testPlan: TestPlan) {
        if (!NetworkCallTripwire.isEnabledBySystemProperty()) return
        planStartId = NetworkCallTripwire.currentSequenceId()
        if (NetworkCallTripwire.installIfEnabledFromSystemProperty()) {
            installedForPlan = true
        }
    }

    override fun executionStarted(testIdentifier: TestIdentifier) {
        if (!NetworkCallTripwire.isEnabledBySystemProperty()) return
        if (!installedForPlan) {
            planStartId = NetworkCallTripwire.currentSequenceId()
            installedForPlan = NetworkCallTripwire.installIfEnabledFromSystemProperty()
        }
        startIds[testIdentifier.uniqueId] = NetworkCallTripwire.currentSequenceId()
    }

    override fun executionFinished(
        testIdentifier: TestIdentifier,
        testExecutionResult: TestExecutionResult,
    ) {
        if (!NetworkCallTripwire.isEnabledBySystemProperty()) return
        val startId = startIds.remove(testIdentifier.uniqueId) ?: planStartId
        val unaccounted = NetworkCallTripwire.entriesSnapshot()
            .filter { it.id >= startId && accountedIds.add(it.id) }
        if (unaccounted.isNotEmpty() &&
            (testExecutionResult.status == TestExecutionResult.Status.SUCCESSFUL ||
                testExecutionResult.status == TestExecutionResult.Status.ABORTED)
        ) {
            writeReportLines(testIdentifier.displayName, unaccounted.map { it.uri })
        }
    }

    override fun testPlanExecutionFinished(testPlan: TestPlan) {
        finishTestPlan()
    }

    internal fun finishTestPlan() {
        if (NetworkCallTripwire.isEnabledBySystemProperty()) {
            val unaccounted = NetworkCallTripwire.entriesSnapshot()
                .filter { it.id >= planStartId && accountedIds.add(it.id) }
            if (unaccounted.isNotEmpty()) {
                writeReportLines("testPlan", unaccounted.map { it.uri })
            }
        }
        if (installedForPlan) {
            NetworkCallTripwire.uninstall()
            if (!NetworkCallTripwire.isInstalled()) {
                NetworkCallTripwire.clearViolations()
            }
            installedForPlan = false
        }
        startIds.clear()
        accountedIds.clear()
        planStartId = 0L
    }

    private fun writeReportLines(label: String, uris: List<URI>) {
        val reportPath = System.getProperty(NetworkCallTripwire.REPORT_PATH_PROPERTY)
        if (reportPath.isNullOrBlank()) return
        val lines = uris.joinToString(separator = "\n") { uri ->
            "$label: $uri"
        }
        synchronized(reportLock) {
            File(reportPath).apply {
                parentFile?.mkdirs()
                appendText("$lines\n")
            }
        }
    }
}
