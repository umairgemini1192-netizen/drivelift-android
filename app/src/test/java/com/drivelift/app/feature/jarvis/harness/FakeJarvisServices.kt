package com.drivelift.app.feature.jarvis.harness

/**
 * In-memory deterministic fake implementations of all JARVIS external service interfaces.
 */

class FakeJarvisDriveService(
    private val clock: JarvisClock = FakeJarvisClock(),
    initialQuota: JarvisDriveQuota = JarvisDriveQuota(
        usedBytes = 1024L * 1024L * 128L,
        limitBytes = 15L * 1024L * 1024L * 1024L,
    ),
) : JarvisDriveService {

    private val items = LinkedHashMap<String, JarvisDriveItem>()
    private val uploadedBytes = LinkedHashMap<String, ByteArray>()
    private var nextId = 1

    var quota: JarvisDriveQuota = initialQuota
    var nextFailure: Throwable? = null

    val recordedListCalls = mutableListOf<String?>()
    val recordedUploads = mutableListOf<JarvisDriveItem>()

    fun seedItem(item: JarvisDriveItem) {
        items[item.id] = item
    }

    fun uploadedContent(id: String): ByteArray? = uploadedBytes[id]?.copyOf()

    override suspend fun listFiles(folderId: String?): Result<List<JarvisDriveItem>> {
        recordedListCalls += folderId
        consumeFailure()?.let { return Result.failure(it) }
        val filtered = items.values.filter { folderId == null || it.parentId == folderId }
        return Result.success(filtered)
    }

    override suspend fun uploadFile(
        name: String,
        mimeType: String,
        bytes: ByteArray,
        parentId: String?,
    ): Result<JarvisDriveItem> {
        consumeFailure()?.let { return Result.failure(it) }
        val id = "fake-drive-${nextId++}"
        val item = JarvisDriveItem(
            id = id,
            name = name,
            mimeType = mimeType,
            sizeBytes = bytes.size.toLong(),
            modifiedAtMillis = clock.nowMillis(),
            parentId = parentId,
        )
        items[id] = item
        uploadedBytes[id] = bytes.copyOf()
        recordedUploads += item
        quota = quota.copy(usedBytes = quota.usedBytes + bytes.size.toLong())
        return Result.success(item)
    }

    override suspend fun getQuota(): Result<JarvisDriveQuota> {
        consumeFailure()?.let { return Result.failure(it) }
        return Result.success(quota)
    }

    private fun consumeFailure(): Throwable? {
        val failure = nextFailure
        nextFailure = null
        return failure
    }
}

class FakeJarvisHomeService(
    initialDevices: List<JarvisHomeDevice> = emptyList(),
) : JarvisHomeService {

    private val devices = LinkedHashMap<String, JarvisHomeDevice>().apply {
        initialDevices.forEach { put(it.id, it) }
    }

    var nextFailure: Throwable? = null
    val recordedCommands = mutableListOf<Pair<String, Boolean>>()

    fun seedDevice(device: JarvisHomeDevice) {
        devices[device.id] = device
    }

    override suspend fun listDevices(): Result<List<JarvisHomeDevice>> {
        consumeFailure()?.let { return Result.failure(it) }
        return Result.success(devices.values.toList())
    }

    override suspend fun setDevicePower(deviceId: String, on: Boolean): Result<JarvisHomeDevice> {
        recordedCommands += deviceId to on
        consumeFailure()?.let { return Result.failure(it) }
        val existing = devices[deviceId]
            ?: return Result.failure(NoSuchElementException("Unknown device: $deviceId"))
        val updated = existing.copy(isOn = on)
        devices[deviceId] = updated
        return Result.success(updated)
    }

    private fun consumeFailure(): Throwable? {
        val failure = nextFailure
        nextFailure = null
        return failure
    }
}

class FakeJarvisSpeechService(
    private val defaultResult: JarvisSpeechResult = JarvisSpeechResult(
        transcript = "check my schedule",
        confidence = 0.98f,
    ),
) : JarvisSpeechService {

    private val queuedResults = ArrayDeque<Result<JarvisSpeechResult>>()

    var nextSpeakFailure: Throwable? = null
    val recordedPrompts = mutableListOf<String?>()
    val spokenRequests = mutableListOf<JarvisTtsRequest>()
    var stopCount: Int = 0
        private set

    fun enqueueTranscript(result: Result<JarvisSpeechResult>) {
        queuedResults.addLast(result)
    }

    override suspend fun transcribeOnce(prompt: String?): Result<JarvisSpeechResult> {
        recordedPrompts += prompt
        return if (queuedResults.isNotEmpty()) {
            queuedResults.removeFirst()
        } else {
            Result.success(defaultResult)
        }
    }

    override suspend fun speak(request: JarvisTtsRequest): Result<Unit> {
        spokenRequests += request
        val failure = nextSpeakFailure
        nextSpeakFailure = null
        return if (failure != null) Result.failure(failure) else Result.success(Unit)
    }

    override fun stopSpeaking() {
        stopCount++
    }
}

class FakeJarvisCloudAiService(
    var available: Boolean = true,
    var responder: (JarvisAiRequest) -> JarvisAiResponse = { req ->
        JarvisAiResponse(
            text = "fake-response:${req.prompt}",
            modelId = "fake-free-model",
            estimatedCostUsd = 0.0,
            fromCache = false,
        )
    },
) : JarvisCloudAiService {

    var nextFailure: Throwable? = null
    val recordedRequests = mutableListOf<JarvisAiRequest>()

    override fun isAvailable(): Boolean = available

    override suspend fun complete(request: JarvisAiRequest): Result<JarvisAiResponse> {
        recordedRequests += request
        val failure = nextFailure
        nextFailure = null
        if (failure != null) {
            return Result.failure(failure)
        }
        if (!available) {
            return Result.failure(IllegalStateException("Cloud AI unavailable"))
        }
        return Result.success(responder(request))
    }
}

class FakeJarvisWeatherService(
    private val clock: JarvisClock = FakeJarvisClock(),
) : JarvisWeatherService {

    var nextFailure: Throwable? = null
    var defaultLocation: String = "Lahore"
    var temperatureCelsius: Double = 22.0
    var condition: String = "Clear"
    var precipitationChancePercent: Int = 10

    val recordedQueries = mutableListOf<String?>()

    override suspend fun currentWeather(locationQuery: String?): Result<JarvisWeatherSnapshot> {
        recordedQueries += locationQuery
        val failure = nextFailure
        nextFailure = null
        if (failure != null) {
            return Result.failure(failure)
        }
        return Result.success(
            JarvisWeatherSnapshot(
                locationName = locationQuery?.takeIf { it.isNotBlank() } ?: defaultLocation,
                temperatureCelsius = temperatureCelsius,
                condition = condition,
                precipitationChancePercent = precipitationChancePercent,
                observedAtMillis = clock.nowMillis(),
            ),
        )
    }
}

/**
 * Convenience bundle providing a shared [FakeJarvisClock] and all five fake services.
 */
class JarvisTestHarness(
    val clock: FakeJarvisClock = FakeJarvisClock(),
) {
    val drive = FakeJarvisDriveService(clock = clock)
    val home = FakeJarvisHomeService()
    val speech = FakeJarvisSpeechService()
    val cloudAi = FakeJarvisCloudAiService()
    val weather = FakeJarvisWeatherService(clock = clock)
}
