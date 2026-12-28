package io.github.zimbrel.qorvel.tv.update

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import io.github.zimbrel.qorvel.core.update.UpdateOffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import okio.Buffer
import okio.BufferedSink
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext

class UpdateDownloaderTest {

    @get:Rule
    val temp = TemporaryFolder()

    private val server = MockWebServer()
    private val okHttp = OkHttpClient()
    private val net = NetClient(okHttp, NetConfig(appVersion = "test"), Dispatchers.IO)
    private lateinit var dir: File

    private val apk = ByteArray(200_000) { (it * 31 % 251).toByte() }
    private val inspector = FakeApkInspector()
    private var freeBytes = Long.MAX_VALUE
    private var spaceMeasuredOn: List<String>? = null

    @Before
    fun setUp() {
        server.start()
        dir = File(temp.root, "updates")
    }

    @After
    fun tearDown() {
        net.close()
        okHttp.dispatcher.executorService.shutdown()
        okHttp.connectionPool.evictAll()
        server.close()
    }

    @Test
    fun aVerifiedApkIsRenamedAndAloneInTheFolder() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        val result = download(offer())

        val verified = result as UpdateDownload.Verified
        assertEquals(File(dir, "qorvel-32.apk"), verified.file)
        assertArrayEquals(apk, verified.file.readBytes())
        assertEquals(listOf("qorvel-32.apk"), files())
    }

    @Test
    fun clearingDeletesTheVerifiedApk() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())
        val downloader = UpdateDownloader(net, dir, inspector, Dispatchers.IO)
        downloader.download(offer())
        assertEquals(listOf("qorvel-32.apk"), files())

        downloader.clear()

        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun theArchiveReaderSeesTheTemporaryFileBeforeTheRename() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        download(offer())

        assertEquals("partial-32.apk", inspector.inspectedName)
        assertArrayEquals(apk, inspector.inspectedBytes)
    }

    @Test
    fun aWrongManifestDigestIsRefusedAndDeleted() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        assertRefused(DownloadRefusal.DIGEST_MISMATCH, download(offer(sha256 = sha256Of(byteArrayOf(1)))))
    }

    @Test
    fun anAssetDigestThatDiffersFromTheManifestIsRefused() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        val result = download(offer(assetDigest = "sha256:" + sha256Of(byteArrayOf(1))))

        assertRefused(DownloadRefusal.DIGEST_MISMATCH, result)
    }

    @Test
    fun aMissingAssetDigestLeavesTheManifestAlone() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        assertTrue(download(offer(assetDigest = null)) is UpdateDownload.Verified)
    }

    @Test
    fun anAssetDigestOfAnotherAlgorithmIsIgnored() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        assertTrue(download(offer(assetDigest = "sha512:" + "ab".repeat(64))) is UpdateDownload.Verified)
    }

    @Test
    fun aBodyShorterThanTheAnnouncedSizeIsRefused() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        assertRefused(DownloadRefusal.SIZE_MISMATCH, download(offer(size = apk.size + 1L)))
    }

    @Test
    fun aBodyLongerThanTheAnnouncedSizeStopsAtTheSize() = runBlocking {
        var largest = 0L
        inspector.onArchive = { fail("an oversized body reached the archive reader") }
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())
        val watching = Thread {
            while (!Thread.currentThread().isInterrupted) {
                File(dir, "partial-32.apk").length().let { if (it > largest) largest = it }
            }
        }.apply { start() }

        val result = download(offer(size = 1000L))

        watching.interrupt()
        watching.join()
        assertRefused(DownloadRefusal.SIZE_MISMATCH, result)
        assertTrue("the file grew past the size: $largest", largest <= 1000L)
    }

    @Test
    fun anInvalidOfferIsRefusedBeforeAnyRequest() = runBlocking {
        val invalid = listOf(
            offer(size = 0),
            offer(size = -1),
            offer(size = 257L * 1024 * 1024),
            offer(sha256 = "abc"),
            offer(sha256 = sha256Of(apk).uppercase()),
            offer(sha256 = "g" + sha256Of(apk).drop(1)),
            offer(assetDigest = "sha256:xyz"),
        )
        for (offer in invalid) {
            assertRefused(DownloadRefusal.INVALID_OFFER, download(offer))
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun tooLittleSpaceIsRefusedAfterTheOldFilesAreGone() = runBlocking {
        dir.mkdirs()
        File(dir, "qorvel-22.apk").writeBytes(ByteArray(10))
        freeBytes = apk.size.toLong()

        val result = download(offer())

        assertRefused(DownloadRefusal.NO_SPACE, result)
        assertEquals(emptyList<String>(), spaceMeasuredOn)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun aFileThatCannotBeWrittenIsRefusedForSpace() = runBlocking {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        val result = UpdateDownloader(net, dir, inspector, Dispatchers.IO) { folder ->
            folder.setWritable(false)
            Long.MAX_VALUE
        }.download(offer())

        dir.setWritable(true)
        assertRefused(DownloadRefusal.NO_SPACE, result)
    }

    @Test
    fun anotherCertificateIsRefused() = runBlocking {
        inspector.archiveIdentity = identity(certificate = OTHER_CERT)
        assertArchiveRefused(DownloadRefusal.OTHER_CERTIFICATE)
    }

    @Test
    fun anIllegibleArchiveCertificateIsRefused() = runBlocking {
        inspector.archiveIdentity = identity(certificate = null)
        assertArchiveRefused(DownloadRefusal.UNREADABLE_CERTIFICATE)
    }

    @Test
    fun anIllegibleInstalledCertificateIsRefused() = runBlocking {
        inspector.installedIdentity = identity(certificate = null)
        assertArchiveRefused(DownloadRefusal.UNREADABLE_CERTIFICATE)
    }

    @Test
    fun anIllegibleArchiveIsRefused() = runBlocking {
        inspector.archiveIdentity = null
        assertArchiveRefused(DownloadRefusal.UNREADABLE_ARCHIVE)
    }

    @Test
    fun anotherPackageIsRefused() = runBlocking {
        inspector.archiveIdentity = identity(packageName = "org.example.other")
        assertArchiveRefused(DownloadRefusal.OTHER_PACKAGE)
    }

    @Test
    fun anotherVersionThanTheOfferIsRefused() = runBlocking {
        inspector.archiveIdentity = identity(versionCode = 42)
        assertArchiveRefused(DownloadRefusal.OTHER_VERSION)
    }

    @Test
    fun theCertificateDecidesBeforeThePackage() = runBlocking {
        inspector.archiveIdentity = identity(packageName = "org.example.other", certificate = OTHER_CERT)
        assertArchiveRefused(DownloadRefusal.OTHER_CERTIFICATE)
    }

    @Test
    fun anHttpErrorIsANetworkRefusal() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())

        assertRefused(DownloadRefusal.NETWORK, download(offer()))
    }

    @Test
    fun aBodyCutShortIsANetworkRefusal() = runBlocking {
        val half = Buffer().write(apk, 0, apk.size / 2)
        server.enqueue(
            MockResponse.Builder().body(object : MockResponseBody {
                override val contentLength = apk.size.toLong()

                override fun writeTo(sink: BufferedSink) {
                    sink.writeAll(half)
                    sink.flush()
                }
            }).onResponseEnd(SocketEffect.ShutdownConnection).build(),
        )

        assertRefused(DownloadRefusal.NETWORK, download(offer()))
    }

    @Test
    fun aCancelledDownloadStaysACancellationAndLeavesNoFile() = runBlocking<Unit> {
        val release = CountDownLatch(1)
        server.enqueue(
            MockResponse.Builder().body(object : MockResponseBody {
                override val contentLength = apk.size.toLong()

                override fun writeTo(sink: BufferedSink) {
                    sink.write(apk, 0, apk.size / 2)
                    sink.flush()
                    release.await(5, TimeUnit.SECONDS)
                }
            }).build(),
        )
        var thrown: Throwable? = null
        val downloading = async(Dispatchers.IO) {
            try {
                download(offer())
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        val partial = File(dir, "partial-32.apk")
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (partial.length() == 0L && System.nanoTime() < deadline) Thread.sleep(10)
        assertTrue("the download never started", partial.length() > 0)

        downloading.cancel()
        release.countDown()
        downloading.join()

        assertTrue(thrown is CancellationException)
        assertEquals(emptyList<String>(), files())
    }

    @Test
    fun filesOfAnEarlierDownloadAreRemovedFirst() = runBlocking {
        dir.mkdirs()
        File(dir, "partial-22.apk").writeBytes(ByteArray(10))
        File(dir, "qorvel-22.apk").writeBytes(ByteArray(10))
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())

        download(offer())

        assertEquals(listOf("qorvel-32.apk"), files())
    }

    @Test
    fun aDownloadCancelledDuringTheRenameLeavesNoFile() = runTest {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())
        lateinit var job: Job
        val io = StandardTestDispatcher(testScheduler)
        // Cancels once the rename is done, before its result reaches the caller.
        val cancelAfterRename = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = io.dispatch(context) {
                block.run()
                if (File(dir, "qorvel-32.apk").exists()) job.cancel()
            }
        }
        job = launch { UpdateDownloader(net, dir, inspector, cancelAfterRename) { Long.MAX_VALUE }.download(offer()) }
        job.join()

        assertTrue(job.isCancelled)
        assertEquals("files left behind", emptyList<String>(), files())
    }

    @Test
    fun aSecondDownloadWaitsUntilTheFirstIsVerified() = runBlocking {
        repeat(2) { server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build()) }
        val requestsDuringChecks = mutableListOf<Int>()
        inspector.onArchive = {
            // Time for a concurrent download to clear the folder and write the same temporary file.
            Thread.sleep(300)
            requestsDuringChecks += server.requestCount
        }
        val downloader = UpdateDownloader(net, dir, inspector, Dispatchers.IO) { Long.MAX_VALUE }

        val results = List(2) { async { downloader.download(offer()) } }.awaitAll()

        assertEquals(listOf(1, 2), requestsDuringChecks)
        assertTrue(results.all { it is UpdateDownload.Verified })
        assertEquals(listOf("qorvel-32.apk"), files())
    }

    // Helpers

    private suspend fun assertArchiveRefused(reason: DownloadRefusal) {
        server.enqueue(MockResponse.Builder().body(Buffer().write(apk)).build())
        assertRefused(reason, download(offer()))
    }

    private fun assertRefused(reason: DownloadRefusal, result: UpdateDownload) {
        assertEquals(UpdateDownload.Refused(reason), result)
        assertEquals("files left behind", emptyList<String>(), files())
    }

    private suspend fun download(offer: UpdateOffer): UpdateDownload =
        UpdateDownloader(net, dir, inspector, Dispatchers.IO) { folder ->
            spaceMeasuredOn = folder.list().orEmpty().sorted()
            freeBytes
        }.download(offer)

    private fun files(): List<String> = dir.list().orEmpty().sorted()

    private fun offer(
        size: Long = apk.size.toLong(),
        sha256: String = sha256Of(apk),
        assetDigest: String? = "sha256:" + sha256Of(apk),
    ) = UpdateOffer(
        versionCode = 32,
        versionName = "0.0.3",
        abi = "arm64-v8a",
        apkUrl = server.url("/download/qorvel-0.0.3-arm64-v8a.apk").toString(),
        size = size,
        sha256 = sha256,
        assetDigest = assetDigest,
    )

    private class FakeApkInspector : ApkInspector {
        var archiveIdentity: ApkIdentity? = identity()
        var installedIdentity: ApkIdentity? = identity(versionCode = 22)
        var onArchive: () -> Unit = {}
        var inspectedName: String? = null
        var inspectedBytes: ByteArray? = null

        override fun archive(file: File): ApkIdentity? {
            onArchive()
            inspectedName = file.name
            inspectedBytes = file.readBytes()
            return archiveIdentity
        }

        override fun installed(): ApkIdentity? = installedIdentity
    }

    private companion object {
        const val PACKAGE = "io.github.zimbrel.qorvel"
        val APP_CERT = "11".repeat(32)
        val OTHER_CERT = "22".repeat(32)

        fun identity(packageName: String = PACKAGE, versionCode: Long = 32, certificate: String? = APP_CERT) =
            ApkIdentity(packageName, versionCode, certificate)

        fun sha256Of(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
