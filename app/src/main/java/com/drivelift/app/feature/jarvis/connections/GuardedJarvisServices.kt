package com.drivelift.app.feature.jarvis.connections

import com.drivelift.app.feature.jarvis.harness.JarvisAiRequest
import com.drivelift.app.feature.jarvis.harness.JarvisAiResponse
import com.drivelift.app.feature.jarvis.harness.JarvisCloudAiService
import com.drivelift.app.feature.jarvis.harness.JarvisDriveItem
import com.drivelift.app.feature.jarvis.harness.JarvisDriveQuota
import com.drivelift.app.feature.jarvis.harness.JarvisDriveService
import com.drivelift.app.feature.jarvis.harness.JarvisHomeDevice
import com.drivelift.app.feature.jarvis.harness.JarvisHomeService
import com.drivelift.app.feature.jarvis.harness.JarvisSpeechResult
import com.drivelift.app.feature.jarvis.harness.JarvisSpeechService
import com.drivelift.app.feature.jarvis.harness.JarvisTtsRequest
import com.drivelift.app.feature.jarvis.harness.JarvisWeatherService
import com.drivelift.app.feature.jarvis.harness.JarvisWeatherSnapshot
import java.util.concurrent.atomic.AtomicLong

private val guardedSeq = AtomicLong(0L)
private fun nextActionId(prefix: String): String = "$prefix-${guardedSeq.incrementAndGet()}"

interface JarvisCalendarSyncService {
    suspend fun syncEvents(): Result<Int>
}

class GuardedJarvisDriveService(
    private val delegate: JarvisDriveService,
    private val controller: JarvisConnectionsController,
) : JarvisDriveService {

    override suspend fun listFiles(folderId: String?): Result<List<JarvisDriveItem>> =
        controller.execute(
            actionId = nextActionId("drive-list"),
            actionTypeId = "jarvis.drive.list",
            feature = JarvisConnectionFeature.DRIVE,
            summary = "List Drive files",
        ) {
            markDispatched()
            delegate.listFiles(folderId)
        }

    override suspend fun uploadFile(
        name: String,
        mimeType: String,
        bytes: ByteArray,
        parentId: String?,
    ): Result<JarvisDriveItem> =
        controller.execute(
            actionId = nextActionId("drive-upload"),
            actionTypeId = "jarvis.drive.upload",
            feature = JarvisConnectionFeature.DRIVE,
            summary = "Upload $name to Drive",
        ) {
            markDispatched()
            delegate.uploadFile(name, mimeType, bytes, parentId)
        }

    override suspend fun getQuota(): Result<JarvisDriveQuota> =
        controller.execute(
            actionId = nextActionId("drive-quota"),
            actionTypeId = "jarvis.drive.quota",
            feature = JarvisConnectionFeature.DRIVE,
            summary = "Check Drive quota",
        ) {
            markDispatched()
            delegate.getQuota()
        }
}

class GuardedJarvisSpeechService(
    private val delegate: JarvisSpeechService,
    private val controller: JarvisConnectionsController,
) : JarvisSpeechService {

    override suspend fun transcribeOnce(prompt: String?): Result<JarvisSpeechResult> =
        controller.execute(
            actionId = nextActionId("speech-transcribe"),
            actionTypeId = "jarvis.speech.transcribe",
            feature = JarvisConnectionFeature.NETWORK_SPEECH,
            summary = "Transcribe speech over network",
            onCancel = { delegate.stopSpeaking() },
        ) {
            markDispatched()
            delegate.transcribeOnce(prompt)
        }

    override suspend fun speak(request: JarvisTtsRequest): Result<Unit> =
        controller.execute(
            actionId = nextActionId("speech-speak"),
            actionTypeId = "jarvis.speech.speak",
            feature = JarvisConnectionFeature.NETWORK_SPEECH,
            summary = "Synthesize speech over network",
            onCancel = { delegate.stopSpeaking() },
        ) {
            markDispatched()
            delegate.speak(request)
        }

    override fun stopSpeaking() {
        delegate.stopSpeaking()
    }
}

class GuardedJarvisCloudAiService(
    private val delegate: JarvisCloudAiService,
    private val controller: JarvisConnectionsController,
) : JarvisCloudAiService {

    override fun isAvailable(): Boolean =
        controller.isNetworkAllowed(JarvisConnectionFeature.CLOUD_AI) && delegate.isAvailable()

    override suspend fun complete(request: JarvisAiRequest): Result<JarvisAiResponse> =
        controller.execute(
            actionId = nextActionId("cloud-ai"),
            actionTypeId = "jarvis.cloud_ai.complete",
            feature = JarvisConnectionFeature.CLOUD_AI,
            summary = "Cloud AI completion",
        ) {
            markDispatched()
            delegate.complete(request)
        }
}

class GuardedJarvisHomeService(
    private val delegate: JarvisHomeService,
    private val controller: JarvisConnectionsController,
) : JarvisHomeService {

    override suspend fun listDevices(): Result<List<JarvisHomeDevice>> =
        controller.execute(
            actionId = nextActionId("home-list"),
            actionTypeId = "jarvis.home.list",
            feature = JarvisConnectionFeature.HOME,
            summary = "List smart home devices",
        ) {
            markDispatched()
            delegate.listDevices()
        }

    override suspend fun setDevicePower(deviceId: String, on: Boolean): Result<JarvisHomeDevice> =
        controller.execute(
            actionId = nextActionId("home-power"),
            actionTypeId = "jarvis.home.set_power",
            feature = JarvisConnectionFeature.HOME,
            summary = "Set smart home device power",
        ) {
            markDispatched()
            delegate.setDevicePower(deviceId, on)
        }
}

class GuardedJarvisWeatherService(
    private val delegate: JarvisWeatherService,
    private val controller: JarvisConnectionsController,
) : JarvisWeatherService {

    override suspend fun currentWeather(locationQuery: String?): Result<JarvisWeatherSnapshot> =
        controller.execute(
            actionId = nextActionId("weather"),
            actionTypeId = "jarvis.weather.current",
            feature = JarvisConnectionFeature.WEATHER,
            summary = "Fetch current weather",
        ) {
            markDispatched()
            delegate.currentWeather(locationQuery)
        }
}

class GuardedJarvisCalendarSyncService(
    private val delegate: JarvisCalendarSyncService,
    private val controller: JarvisConnectionsController,
) : JarvisCalendarSyncService {

    override suspend fun syncEvents(): Result<Int> =
        controller.execute(
            actionId = nextActionId("calendar-sync"),
            actionTypeId = "jarvis.calendar.sync",
            feature = JarvisConnectionFeature.CALENDAR_SYNC,
            summary = "Sync calendar events",
        ) {
            markDispatched()
            delegate.syncEvents()
        }
}
