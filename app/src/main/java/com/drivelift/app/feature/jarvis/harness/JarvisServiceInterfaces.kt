package com.drivelift.app.feature.jarvis.harness

/**
 * Shared service interfaces for JARVIS Stage 2+ features.
 *
 * Production implementations are wired in later phases; tests inject deterministic fakes
 * from [com.drivelift.app.feature.jarvis.harness] so no test touches the real network.
 */

data class JarvisDriveItem(
    val id: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val modifiedAtMillis: Long,
    val parentId: String? = null,
)

data class JarvisDriveQuota(
    val usedBytes: Long,
    val limitBytes: Long,
)

interface JarvisDriveService {
    suspend fun listFiles(folderId: String? = null): Result<List<JarvisDriveItem>>
    suspend fun uploadFile(
        name: String,
        mimeType: String,
        bytes: ByteArray,
        parentId: String? = null,
    ): Result<JarvisDriveItem>
    suspend fun getQuota(): Result<JarvisDriveQuota>
}

enum class JarvisHomeDeviceKind {
    LIGHT,
    SWITCH,
    THERMOSTAT,
    LOCK,
    SENSOR,
    SPEAKER,
}

data class JarvisHomeDevice(
    val id: String,
    val name: String,
    val room: String,
    val kind: JarvisHomeDeviceKind,
    val isOn: Boolean,
    val levelPercent: Int? = null,
)

interface JarvisHomeService {
    suspend fun listDevices(): Result<List<JarvisHomeDevice>>
    suspend fun setDevicePower(deviceId: String, on: Boolean): Result<JarvisHomeDevice>
}

data class JarvisSpeechResult(
    val transcript: String,
    val confidence: Float,
    val localeTag: String = "en-US",
)

data class JarvisTtsRequest(
    val text: String,
    val localeTag: String = "en-US",
)

interface JarvisSpeechService {
    suspend fun transcribeOnce(prompt: String? = null): Result<JarvisSpeechResult>
    suspend fun speak(request: JarvisTtsRequest): Result<Unit>
    fun stopSpeaking()
}

data class JarvisAiRequest(
    val prompt: String,
    val systemInstruction: String? = null,
    val maxOutputTokens: Int = 512,
)

data class JarvisAiResponse(
    val text: String,
    val modelId: String,
    val estimatedCostUsd: Double = 0.0,
    val fromCache: Boolean = false,
)

interface JarvisCloudAiService {
    fun isAvailable(): Boolean
    suspend fun complete(request: JarvisAiRequest): Result<JarvisAiResponse>
}

data class JarvisWeatherSnapshot(
    val locationName: String,
    val temperatureCelsius: Double,
    val condition: String,
    val precipitationChancePercent: Int,
    val observedAtMillis: Long,
)

interface JarvisWeatherService {
    suspend fun currentWeather(locationQuery: String? = null): Result<JarvisWeatherSnapshot>
}
