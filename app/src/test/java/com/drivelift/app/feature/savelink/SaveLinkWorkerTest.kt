package com.drivelift.app.feature.savelink

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.Worker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.drivelift.app.Graph
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream

/** In-memory stand-in for the media store: remembers every file it was asked to create. */
private class MemorySink : SaveSink {
    class Saved(val kind: MediaKind, val name: String, val mime: String) : SaveTarget {
        val bytes = ByteArrayOutputStream()
        var finished = false
        var discarded = false
        override val uri: String = "content://memory/$name"
        override fun open(): OutputStream = bytes
        override fun finish() {
            finished = true
        }
        override fun discard() {
            discarded = true
        }
    }

    val created = ArrayList<Saved>()

    /** What the island read when each file was created: the save shows before its first byte. */
    val progressAtCreate = ArrayList<SaveProgress.State>()

    override fun create(kind: MediaKind, name: String, mime: String): SaveTarget {
        progressAtCreate += SaveProgress.state.value
        return Saved(kind, name, mime).also { created += it }
    }
}

/** Work the app starts by itself does nothing in this test; `run()` builds the worker under test directly. */
private object IdleWorkers : WorkerFactory() {
    override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters): ListenableWorker =
        object : Worker(appContext, workerParameters) {
            override fun doWork(): Result = Result.success()
        }
}

/** Real HTTP against a local server: quality, content types, errors, retries and shared files. */
@RunWith(RobolectricTestRunner::class)
class SaveLinkWorkerTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var server: MockWebServer
    private lateinit var sink: MemorySink
    private val graph get() = Graph.get(context)
    private val dao get() = graph.db.downloads()

    @Before
    fun setUp() {
        // The app looks for unfinished saves as it starts, on a thread of its own. When that look came
        // late it found this test's rows and started a second save beside the test's own: the two shared
        // the server's replies, and a saved row went back to the queue (CI, 24 December 2026).
        val direct = SynchronousExecutor()
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(direct).setTaskExecutor(direct).setWorkerFactory(IdleWorkers).build(),
        )
        server = MockWebServer().apply { start() }
        sink = MemorySink()
        graph.saveSink = { sink }
        // X, Instagram and Facebook saves go to the vault sink; most tests here only look at what
        // was written, so both point at the same memory sink unless a test separates them.
        graph.vaultSaveSink = { sink }
        graph.xEmbedBase = server.url("/").toString().trimEnd('/')
        runBlocking { graph.db.downloads().clearFinished() }
    }

    @After
    fun tearDown() {
        graph.xEmbedBase = "https://cdn.syndication.twimg.com"
        server.shutdown()
        runBlocking {
            dao.cancelAllPending()
            dao.clearFinished()
        }
    }

    private fun body(bytes: ByteArray): Buffer = Buffer().write(bytes)

    private fun run(): ListenableWorker.Result = runBlocking {
        TestListenableWorkerBuilder<SaveLinkWorker>(context).build().doWork()
    }

    private fun add(url: String): Long = runBlocking {
        val row = DownloadEntity(source = url, name = SaveLinkModel.fileNameFor(url, null))
        dao.insertAll(listOf(row))
        dao.bySource(url)!!.id
    }

    private fun row(id: Long) = runBlocking { dao.get(id)!! }

    @Test
    fun savesAPictureAtFullSizeAndMarksItSaved() {
        val png = ByteArray(5_000) { (it % 251).toByte() }
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(body(png)))
        val id = add(server.url("/photos/cat.png").toString())

        assertEquals(ListenableWorker.Result.success(), run())

        val saved = row(id)
        assertEquals(DownloadStatus.SAVED.name, saved.status)
        assertEquals(png.size.toLong(), saved.bytes)
        assertEquals("cat.png", saved.name)
        val target = sink.created.single()
        assertEquals(MediaKind.IMAGE, target.kind)
        assertTrue(target.finished)
        assertTrue(!target.discarded)
        assertArrayEquals(png, target.bytes.toByteArray())
        assertEquals(target.uri, saved.savedUri)
    }

    @Test
    fun theIslandShowsTheSaveWhileTheLinkIsReadAndIdlesOnceItIsSaved() {
        // Owner report, 18 December 2026: "No video downloading visibility in the island". The
        // save is published from its first moment, not only from inside the byte loop.
        val mp4 = ByteArray(2_048) { 3 }
        server.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody(body(mp4)))
        val id = add(server.url("/v/reel").toString())

        run()

        val early = sink.progressAtCreate.single()
        assertEquals(id, early.id)
        assertTrue(early.reading)
        assertEquals(row(id).let { SaveLinkModel.fileNameFor(it.source, null) }, early.name)
        assertEquals(SaveProgress.State(), SaveProgress.state.value)
    }

    @Test
    fun savesAVideoIntoTheVideoFolder() {
        val mp4 = ByteArray(2_048) { 7 }
        server.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody(body(mp4)))
        val id = add(server.url("/v/clip").toString())

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        val target = sink.created.single()
        assertEquals(MediaKind.VIDEO, target.kind)
        assertEquals("clip.mp4", target.name)
    }

    @Test
    fun aWebPageFailsOnceWithAClearReasonAndWritesNothing() {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html; charset=utf-8").setBody("<html></html>"))
        val id = add(server.url("/page").toString())

        run()

        val failed = row(id)
        assertEquals(DownloadStatus.FAILED.name, failed.status)
        assertTrue(failed.lastError.orEmpty().contains("not a picture or video"))
        assertTrue(sink.created.isEmpty())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aMissingFileFailsInsteadOfRetryingForever() {
        server.enqueue(MockResponse().setResponseCode(404))
        val id = add(server.url("/gone.jpg").toString())

        run()

        val failed = row(id)
        assertEquals(DownloadStatus.FAILED.name, failed.status)
        assertTrue(failed.lastError.orEmpty().contains("not there"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun aServerErrorIsRetriedAndThenSaved() {
        val jpg = ByteArray(1_000) { 3 }
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(body(jpg)))
        val id = add(server.url("/flaky.jpg").toString())

        run()

        val saved = row(id)
        assertEquals(DownloadStatus.SAVED.name, saved.status)
        assertEquals(1, saved.attempts)
        assertEquals(2, server.requestCount)
        assertArrayEquals(jpg, sink.created.last().bytes.toByteArray())
    }

    @Test
    fun aHalfWrittenFileIsRemovedWhenTheDownloadStopsEarly() {
        // The server promises 10 000 bytes but sends 4 000 and closes: the file must be discarded.
        val short = ByteArray(4_000) { 1 }
        server.enqueue(
            // setBody sets Content-Length to the body size, so the promised length is set after it.
            MockResponse().setHeader("Content-Type", "image/png")
                .setBody(body(short)).setHeader("Content-Length", "10000")
                .setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_END),
        )
        val good = ByteArray(10_000) { 2 }
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(body(good)))
        val id = add(server.url("/big.png").toString())

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        assertEquals(2, sink.created.size)
        assertTrue(sink.created.first().discarded)
        assertTrue(!sink.created.first().finished)
        assertTrue(sink.created.last().finished)
        assertArrayEquals(good, sink.created.last().bytes.toByteArray())
    }

    @Test
    fun aLinkOnAnotherHostIsFetchedExactlyAsGivenAndOnce() {
        // The X rewrite (name=orig, then the given address) is checked in SaveLinkModelTest; any
        // other host must be fetched exactly as pasted, with one request.
        val url = server.url("/media/Abc123?format=jpg&name=small").toString()
        assertEquals(listOf(url), SaveLinkModel.candidates(url))
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(body(ByteArray(100) { 9 })))
        val id = add(url)

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        assertEquals(1, server.requestCount)
        assertEquals("/media/Abc123?format=jpg&name=small", server.takeRequest().path)
    }

    @Test
    fun aSharedFileIsSavedFromTheCacheAndThenRemovedFromIt() {
        val file = File(context.cacheDir, "save-link-test.jpg").apply { writeBytes(ByteArray(3_000) { 5 }) }
        val row = DownloadEntity(
            source = file.toURI().toString(), name = "shared.jpg", mime = "image/jpeg", total = file.length(),
        )
        val id = runBlocking {
            dao.insertAll(listOf(row))
            dao.bySource(row.source)!!.id
        }

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        assertEquals("shared.jpg", sink.created.single().name)
        assertEquals(3_000, sink.created.single().bytes.size())
        assertTrue(!file.exists())
    }

    @Test
    fun aSharedFileThatIsNotMediaFails() {
        val file = File(context.cacheDir, "save-link-test.pdf").apply { writeBytes(ByteArray(10)) }
        val row = DownloadEntity(source = file.toURI().toString(), name = "doc.pdf", mime = "application/pdf")
        val id = runBlocking {
            dao.insertAll(listOf(row))
            dao.bySource(row.source)!!.id
        }

        run()

        assertEquals(DownloadStatus.FAILED.name, row(id).status)
        assertTrue(sink.created.isEmpty())
        file.delete()
    }

    @Test
    fun aCancelledRowIsNotSaved() {
        val id = add(server.url("/never.jpg").toString())
        runBlocking { dao.cancel(id) }

        run()

        assertEquals(DownloadStatus.CANCELLED.name, row(id).status)
        assertEquals(0, server.requestCount)
        assertNull(sink.created.firstOrNull())
        assertNotNull(row(id))
    }

    private val postLink = "https://x.com/someone/status/1234567890123"

    @Test
    fun anXPostGoesToTheVaultAndAPlainLinkToThePhoneFolder() {
        val vault = MemorySink()
        graph.vaultSaveSink = { vault }
        val pic = ByteArray(1_200) { 5 }
        val json = """{"id_str":"1234567890123","mediaDetails":[{"type":"photo","media_url_https":"${server.url("/p/x.jpg")}"}]}"""
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(json))
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(body(pic)))
        val plain = ByteArray(900) { 6 }
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(body(plain)))
        val post = add(postLink)
        val other = add(server.url("/photos/other.jpg").toString())

        run()

        assertEquals(DownloadStatus.SAVED.name, row(post).status)
        assertEquals(DownloadStatus.SAVED.name, row(other).status)
        assertArrayEquals("the X picture is written to the vault", pic, vault.created.single().bytes.toByteArray())
        assertEquals(vault.created.single().uri, row(post).savedUri)
        assertArrayEquals("a plain link still goes to the phone folder", plain, sink.created.single().bytes.toByteArray())
    }

    @Test
    fun aSharedFileMarkedForTheVaultIsSavedThroughTheVaultSinkAndRemovedFromCache() {
        val vault = MemorySink()
        graph.vaultSaveSink = { vault }
        val file = File(context.cacheDir, "save-link-vault-test.jpg").apply { writeBytes(ByteArray(3_000) { 7 }) }
        val row = DownloadEntity(
            source = SaveVaultRule.sharedVaultSource(file),
            name = "shared-vault.jpg",
            mime = "image/jpeg",
            total = file.length(),
        )
        val id = runBlocking {
            dao.insertAll(listOf(row))
            dao.bySource(row.source)!!.id
        }

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        assertTrue(sink.created.isEmpty())
        assertEquals("shared-vault.jpg", vault.created.single().name)
        assertEquals(3_000, vault.created.single().bytes.size())
        assertEquals(vault.created.single().uri, row(id).savedUri)
        assertTrue(!file.exists())
    }

    @Test
    fun anXVideoPostSavesTheHighestBitrateMp4() {
        val high = ByteArray(6_000) { 4 }
        val json = """
            {"id_str":"1234567890123","mediaDetails":[{"type":"video","video_info":{"variants":[
              {"content_type":"application/x-mpegURL","url":"${server.url("/v/master.m3u8")}"},
              {"bitrate":256000,"content_type":"video/mp4","url":"${server.url("/v/low.mp4")}"},
              {"bitrate":10368000,"content_type":"video/mp4","url":"${server.url("/v/high.mp4")}"},
              {"bitrate":2176000,"content_type":"video/mp4","url":"${server.url("/v/mid.mp4")}"}]}}]}
        """.trimIndent()
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(json))
        server.enqueue(MockResponse().setHeader("Content-Type", "video/mp4").setBody(body(high)))
        val id = add(postLink)

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        val embed = server.takeRequest()
        assertTrue(embed.path!!.startsWith("/tweet-result?id=1234567890123"))
        assertEquals("/v/high.mp4", server.takeRequest().path)
        assertEquals(2, server.requestCount)
        val target = sink.created.single()
        assertEquals(MediaKind.VIDEO, target.kind)
        assertEquals("high.mp4", target.name)
        assertArrayEquals(high, target.bytes.toByteArray())
    }

    @Test
    fun anXPostWithTwoPicturesSavesBothInTheirOwnRows() {
        val a = ByteArray(1_500) { 1 }
        val b = ByteArray(1_700) { 2 }
        val json = """
            {"id_str":"1234567890123","mediaDetails":[
              {"type":"photo","media_url_https":"${server.url("/p/a.jpg")}"},
              {"type":"photo","media_url_https":"${server.url("/p/b.jpg")}"}]}
        """.trimIndent()
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(json))
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(body(a)))
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(body(b)))
        val id = add(postLink)

        run()

        assertEquals(DownloadStatus.SAVED.name, row(id).status)
        assertEquals(2, sink.created.size)
        assertArrayEquals(a, sink.created[0].bytes.toByteArray())
        assertArrayEquals(b, sink.created[1].bytes.toByteArray())
        val second = runBlocking { dao.bySource(server.url("/p/b.jpg").toString()) }
        assertEquals(DownloadStatus.SAVED.name, second!!.status)
    }

    @Test
    fun anXPostTheEmbedCannotShowAsksForASignInAndFailsOnce() {
        server.enqueue(MockResponse().setResponseCode(404))
        val id = add(postLink)

        run()

        val failed = row(id)
        assertEquals(DownloadStatus.FAILED.name, failed.status)
        assertEquals("${XError.NEEDS_SIGN_IN.text} (code embed 404)", failed.lastError)
        assertEquals(1, server.requestCount)
        assertTrue(sink.created.isEmpty())
    }

    @Test
    fun anXReplyThatChangedShapeFailsWithASiteChangedMessage() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"unexpected":true}"""))
        val id = add(postLink)

        run()

        assertEquals(XError.SITE_CHANGED.text, row(id).lastError)
        assertEquals(DownloadStatus.FAILED.name, row(id).status)
    }

    @Test
    fun anXPostWithoutMediaFailsWithNoMedia() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"id_str":"1234567890123","text":"words only"}"""))
        val id = add(postLink)

        run()

        assertEquals(XError.NO_MEDIA.text, row(id).lastError)
    }
}
