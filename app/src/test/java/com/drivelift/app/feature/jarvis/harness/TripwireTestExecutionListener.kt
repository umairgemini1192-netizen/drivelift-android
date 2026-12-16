package com.drivelift.app.feature.jarvis.harness

import org.junit.platform.engine.TestExecutionResult
import org.junit.platform.launcher.TestExecutionListener
import org.junit.platform.launcher.TestIdentifier
import org.junit.platform.launcher.TestPlan
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Test-wide JUnit Platform listener wired to `-PnetworkTripwire` (`jarvis.network.tripwire=true`).
 *
 * Installs [NetworkCallTripwire] for the entire test run—covering tests that do not declare
 * [NetworkCallTripwireRule]—and records any network violations made by tests that caught the
 * exception and otherwise finished [TestExecutionResult.Status.SUCCESSFUL] so Gradle fails
 * the build at the end of the test task.
 */
class TripwireTestExecutionListener : TestExecutionListener {
    private val reportLock = Any()
    private val startIndices = ConcurrentHashMap<String, Int>()
    private var installedForPlan: Boolean = false

    override fun testPlanExecutionStarted(testPlan: TestPlan) {
        if (NetworkCallTripwire.installIfEnabledFromSystemProperty()) {
            installedForPlan = true
        }
    }

    override fun executionStarted(testIdentifier: TestIdentifier) {
        if (!testIdentifier.isTest || !NetworkCallTripwire.isEnabledBySystemProperty()) return
        if (!installedForPlan) {
            installedForPlan = NetworkCallTripwire.installIfEnabledFromSystemProperty()
        }
        startIndices[testIdentifier.uniqueId] = NetworkCallTripwire.violationCount()
    }

    override fun executionFinished(
        testIdentifier: TestIdentifier,
        testExecutionResult: TestExecutionResult,
    ) {
        if (!testIdentifier.isTest || !NetworkCallTripwire.isEnabledBySystemProperty()) return
        val startIndex = startIndices.remove(testIdentifier.uniqueId) ?: 0
        val newViolations = NetworkCallTripwire.violationsSince(startIndex)
        if (newViolations.isNotEmpty() && testExecutionResult.status == TestExecutionResult.Status.SUCCESSFUL) {
            val reportPath = System.getProperty(NetworkCallTripwire.REPORT_PATH_PROPERTY)
            if (!reportPath.isNullOrBlank()) {
                val lines = newViolations.joinToString(separator = "\n") { uri ->
                    "${testIdentifier.displayName}: $uri"
                }
                synchronized(reportLock) {
                    File(reportPath).apply {
                        parentFile?.mkdirs()
                        appendText("$lines\n")
                    }
                }
            }
        }
    }

    override fun testPlanExecutionFinished(testPlan: TestPlan) {
        if (installedForPlan) {
            NetworkCallTripwire.uninstall()
            if (!NetworkCallTripwire.isInstalled()) {
                NetworkCallTripwire.clearViolations()
            }
            installedForPlan = false
        }
        startIndices.clear()
    }
}
