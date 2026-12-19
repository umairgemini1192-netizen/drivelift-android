package com.drivelift.app.feature.googlephotos

import com.drivelift.app.feature.savelink.SaveTarget
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GooglePhotosImporterTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val requests = CopyOnWriteArrayList<RecordedRequest>()
    private var polls = 0
    private var readyAfter = 2
    private var token = "TOKEN1"

    /** Codes a media path answers before its file, one per request; a path in [alwaysFails] never sends it. */
    private val failFirst = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Int>>()
    private val alwaysFails = java.util.concurrent.ConcurrentHashMap<String, Int>()

    private class MemorySink(val existing: Set<String> = emptySet()) : PhotosSink {
        val files = LinkedHashMap<String, ByteArray>()
        override fun exists(name: String) = name in existing || name in files
        override fun create(isVideo: Boolean, name: String, mime: String): SaveTarget {
            val out = ByteArrayOutputStream()
            return object : SaveTarget {
                override val uri = "memory://$name"
                override fun open() = out
                override fun finish() { files[name] = out.toByteArray() }
                override fun discard() {}
            }
        }
    }

    private fun items(base: String) = """
        {"mediaItems":[
          {"id":"A1","type":"PHOTO","mediaFile":{"baseUrl":"${base}media/a","mimeType":"image/jpeg","filename":"IMG_1.jpg"}},
          {"id":"B2","type":"VIDEO","mediaFile":{"baseUrl":"${base}media/b","mimeType":"video/mp4","filename":"VID_2.mp4"}},
          {"id":"C3","type":"PHOTO","mediaFile":{"baseUrl":"${base}media/c","mimeType":"image/jpeg","filename":"../IMG/3.jpg"}}
        ]}
    """.trimIndent()

    @Before
    fun setUp() {
        server = MockWebServer().apply { start() }
        val base = server.url("/").toString()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requests += request
                if (request.getHeader("Authorization") != "Bearer $token") return MockResponse().setResponseCode(401)
                val path = request.path.orEmpty()
                alwaysFails[path]?.let { return MockResponse().setResponseCode(it) }
                failFirst[path]?.removeFirstOrNull()?.let { return MockResponse().setResponseCode(it) }
                return when {
                    path.startsWith("/v1/sessions/S1") && request.method == "DELETE" -> MockResponse().setBody("{}")
                    path.startsWith("/v1/sessions/S1") -> {
                        polls++
                        MockResponse().setBody("""{"id":"S1","pickerUri":"https://photos.google.com/picker/S1","mediaItemsSet":${polls >= readyAfter}}""")
                    }
                    path.startsWith("/v1/mediaItems") -> MockResponse().setBody(items(base))
                    path == "/media/a=d" -> MockResponse().setBody("photo-a")
                    path == "/media/b=dv" -> MockResponse().setBody("video-b")
                    path == "/media/c=d" -> MockResponse().setBody("photo-c")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
    }

    @After
    fun tearDown() = server.shutdown()

    private fun api() = PhotosPickerApi(OkHttpClient(), server.url("/"))

    @Test
    fun waitsForThePicksThenSavesOriginalsAndSkipsWhatIsAlreadyHere() = runBlocking {
        val ids = ImportedIdStore(temp.newFile("ids.txt"))
        ids.add("A1")
        val sink = MemorySink()
        val lines = mutableListOf<String>()
        val result = GooglePhotosImporter(api(), { token }, {}, ids, sink, pause = {}).run("S1", 10, 60_000) { lines += it }

        assertEquals(ImportResult(saved = 2, skipped = 1, failed = 0), result)
        assertEquals("2 saved, 1 already here", result.summary)
        assertEquals(setOf("VID_2.mp4", ".._IMG_3.jpg"), sink.files.keys)
        assertEquals("video-b", String(sink.files.getValue("VID_2.mp4")))
        assertTrue(ids.contains("B2") && ids.contains("C3"))
        assertEquals(2, polls)
        assertTrue(lines.first() == "Waiting for your picks" && "Saving 3 of 3" in lines)
        // Photos are read with =d (original with its details) and videos with =dv.
        assertTrue(requests.none { it.path == "/media/a=d" })
        assertTrue(requests.any { it.path == "/media/b=dv" })
        assertTrue(requests.any { it.method == "DELETE" && it.path == "/v1/sessions/S1" })

        // Picking the same photos again saves nothing new.
        polls = 0
        val again = GooglePhotosImporter(api(), { token }, {}, ids, MemorySink(), pause = {}).run("S1", 10, 60_000)
        assertEquals(ImportResult(0, 3, 0), again)
    }

    @Test
    fun aFileOfTheSameNameInTheFolderCountsAsAlreadyHere() = runBlocking {
        val sink = MemorySink(existing = setOf("IMG_1.jpg"))
        val result = GooglePhotosImporter(api(), { token }, {}, ImportedIdStore(temp.newFile("ids.txt")), sink, pause = {})
            .run("S1", 10, 60_000)
        assertEquals(ImportResult(2, 1, 0), result)
    }

    @Test
    fun aRefusedTokenIsDroppedAndAFreshOneUsed() = runBlocking {
        val tokens = ArrayDeque(listOf("OLD", "TOKEN1"))
        val dropped = mutableListOf<String>()
        val result = GooglePhotosImporter(
            api(), { tokens.removeFirstOrNull() }, { dropped += it }, ImportedIdStore(temp.newFile("ids.txt")), MemorySink(), pause = {},
        ).run("S1", 10, 60_000)
        assertEquals(listOf("OLD"), dropped)
        assertEquals(3, result.saved)
    }

    @Test
    fun noTokenAsksToSignInAgain() = runBlocking {
        val result = GooglePhotosImporter(api(), { null }, {}, ImportedIdStore(temp.newFile("ids.txt")), MemorySink(), pause = {})
            .run("S1", 10, 60_000)
        assertEquals(GooglePhotosImporter.SIGN_IN_AGAIN, result.summary)
    }

    @Test
    fun picksNotFinishedInTimeEndWithAClearLine() = runBlocking {
        readyAfter = 100
        var clock = 0L
        val result = GooglePhotosImporter(
            api(), { token }, {}, ImportedIdStore(temp.newFile("ids.txt")), MemorySink(),
            now = { clock }, pause = { clock += it },
        ).run("S1", 1_000, 500)
        assertEquals("Picking timed out. Tap to pick again.", result.summary)
        // The tile goes back to its usual line rather than keeping the timeout (owner's main screen, 17 December 2026).
        assertEquals(null, GooglePhotosStatus.lineAfter(result))
        assertEquals("2 saved", GooglePhotosStatus.lineAfter(ImportResult(2, 0, 0)))
    }

    @Test
    fun aBusyServerIsTriedAgainAfterAShortWaitInTheSamePass() = runBlocking {
        failFirst["/media/b=dv"] = ArrayDeque(listOf(503, 503))
        val waits = mutableListOf<Long>()
        val result = GooglePhotosImporter(
            api(), { token }, {}, ImportedIdStore(temp.newFile("ids.txt")), MemorySink(), pause = { waits += it },
        ).run("S1", 10, 60_000)
        assertEquals(ImportResult(3, 0, 0), result)
        assertTrue(GooglePhotosImporter.FIRST_WAIT_MS in waits && GooglePhotosImporter.FIRST_WAIT_MS * 2 in waits)
    }

    @Test
    fun picksStillUnreachableKeepTheSessionForALaterTry() = runBlocking {
        alwaysFails["/media/b=dv"] = 503
        val ids = ImportedIdStore(temp.newFile("ids.txt"))
        val result = GooglePhotosImporter(api(), { token }, {}, ids, MemorySink(), pause = {})
            .run("S1", 10, 60_000, lastTry = false)
        assertEquals(ImportResult(saved = 2, skipped = 0, failed = 0, waiting = 1), result)
        assertEquals("2 saved, 1 waiting to retry", result.summary)
        assertTrue("the session is kept for the retry", requests.none { it.method == "DELETE" })
        assertTrue(!ids.contains("B2"))

        // The later try saves only the pick that was missing, then deletes the session.
        alwaysFails.clear()
        val sink = MemorySink()
        val again = GooglePhotosImporter(api(), { token }, {}, ids, sink, pause = {}).run("S1", 10, 60_000, lastTry = false)
        assertEquals(ImportResult(1, 2, 0), again)
        assertEquals(setOf("VID_2.mp4"), sink.files.keys)
        assertTrue(requests.any { it.method == "DELETE" && it.path == "/v1/sessions/S1" })
    }

    @Test
    fun theLastTryGivesUpAndALastingErrorIsNotRetried() = runBlocking {
        alwaysFails["/media/b=dv"] = 503
        alwaysFails["/media/c=d"] = 404
        val result = GooglePhotosImporter(api(), { token }, {}, ImportedIdStore(temp.newFile("ids.txt")), MemorySink(), pause = {})
            .run("S1", 10, 60_000, lastTry = true)
        assertEquals(ImportResult(saved = 1, skipped = 0, failed = 2), result)
        assertEquals(1, requests.count { it.path == "/media/c=d" })
        assertEquals(GooglePhotosImporter.ATTEMPTS, requests.count { it.path == "/media/b=dv" })
        assertTrue(requests.any { it.method == "DELETE" && it.path == "/v1/sessions/S1" })
    }

    @Test
    fun theApiTurnedOffInTheProjectIsNamed() {
        val error = org.json.JSONObject(
            """{"code":403,"status":"PERMISSION_DENIED","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"SERVICE_DISABLED"}]}""",
        )
        assertEquals("SERVICE_DISABLED", PhotosPickerApi.reasonOf(error))
        assertEquals("The Photos Picker API is turned off in DriveLift's Google Cloud project.", PhotosPickerApi.describe(403, error))
        assertEquals(5_000L, PhotosPickerApi.durationMs("5s", 1))
        assertEquals(1_799_500L, PhotosPickerApi.durationMs("1799.5s", 1))
    }
}
