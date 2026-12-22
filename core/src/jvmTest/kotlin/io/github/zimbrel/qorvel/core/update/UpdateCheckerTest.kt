package io.github.zimbrel.qorvel.core.update

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

// Fictive GitHub answers only, served by a local MockWebServer: never the real api.github.com.
class UpdateCheckerTest {

    private val server = MockWebServer()
    private val github = FakeGitHub()

    @BeforeTest
    fun startServer() {
        server.dispatcher = github
        server.start()
    }

    @AfterTest
    fun stopServer() = server.close()

    // Stable channel

    @Test
    fun stableChannelReadsOnlyTheLatestReleaseAndOffersTheInstalledAbi() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32), armv7(31)))

        val result = check(UpdateChannel.STABLE, installed = 22)

        val offer = assertIs<UpdateCheck.Offer>(result).offer
        assertEquals(32, offer.versionCode)
        assertEquals("0.0.3", offer.versionName)
        assertEquals("arm64-v8a", offer.abi)
        assertEquals(1000L + 32, offer.size)
        assertEquals(sha(32), offer.sha256)
        assertEquals("sha256:${sha(32)}", offer.assetDigest)
        assertEquals(downloadUrl("v0.0.3", "qorvel-32.apk"), offer.apkUrl)
        val api = github.requests.filter { it.url.encodedPath.startsWith("/repos/") }
        assertEquals(listOf("/repos/zimbrel/qorvel/releases/latest"), api.map { it.url.encodedPath })
        assertEquals("application/vnd.github+json", api.single().headers["Accept"])
        assertEquals("QorveL/0.0.2", api.single().headers["User-Agent"])
    }

    @Test
    fun stableChannelNeverOffersAPrerelease() = runBlocking<Unit> {
        github.releases += release("v0.0.4-rc1", prerelease = true, apks = listOf(arm64(42)))
        github.releases += release("v0.0.3", apks = listOf(arm64(32)))

        val offer = assertIs<UpdateCheck.Offer>(check(UpdateChannel.STABLE, installed = 22)).offer

        assertEquals(32, offer.versionCode)
    }

    @Test
    fun stableChannelDropsAPrereleaseEvenIfLatestReturnsOne() = runBlocking<Unit> {
        github.releases += release("v0.0.4-rc1", prerelease = true, apks = listOf(arm64(42)))
        github.apiAnswer = MockResponse.Builder().body(github.releaseJson(github.releases.single())).build()

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun theBenchmarkApkAsksNothingOfGitHub() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)))

        UpdateChannel.entries.forEach { assertEquals(UpdateCheck.UpToDate, check(it, installed = 29)) }

        assertEquals(0, github.requests.size)
    }

    // Test channel

    @Test
    fun testChannelReadsTheReleaseListAndAStableNewerThanTheRcWins() = runBlocking<Unit> {
        github.releases += release("v0.0.4-rc1", prerelease = true, apks = listOf(arm64(42)))
        github.releases += release("v0.0.5", apks = listOf(arm64(52)))

        val offer = assertIs<UpdateCheck.Offer>(check(UpdateChannel.TEST, installed = 22)).offer

        assertEquals(52, offer.versionCode)
        val api = github.requests.filter { it.url.encodedPath.startsWith("/repos/") }
        assertEquals(listOf("/repos/zimbrel/qorvel/releases"), api.map { it.url.encodedPath })
        assertEquals("10", api.single().url.queryParameter("per_page"))
    }

    @Test
    fun testChannelOffersAnRcNewerThanTheStable() = runBlocking<Unit> {
        github.releases += release("v0.0.5", apks = listOf(arm64(52)))
        github.releases += release("v0.0.6-rc1", prerelease = true, apks = listOf(arm64(62)))

        val offer = assertIs<UpdateCheck.Offer>(check(UpdateChannel.TEST, installed = 22)).offer

        assertEquals(62, offer.versionCode)
    }

    @Test
    fun testChannelIgnoresADraft() = runBlocking<Unit> {
        github.releases += release("v0.0.9", draft = true, apks = listOf(arm64(92)))
        github.releases += release("v0.0.3", apks = listOf(arm64(32)))

        val offer = assertIs<UpdateCheck.Offer>(check(UpdateChannel.TEST, installed = 22)).offer

        assertEquals(32, offer.versionCode)
    }

    // ABI choice

    @Test
    fun installedArmeabiStaysOnArmeabiOnA64BitDevice() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32), armv7(31)))

        val offer = assertIs<UpdateCheck.Offer>(check(UpdateChannel.STABLE, installed = 21)).offer

        assertEquals("armeabi-v7a", offer.abi)
        assertEquals(31, offer.versionCode)
    }

    @Test
    fun universalWithoutPublishedUniversalTakesTheFirstSupportedAbiPublished() = runBlocking<Unit> {
        // Listed armv7 first in the manifest: the device's order decides, not the manifest's.
        github.releases += release("v0.0.3", apks = listOf(armv7(31), arm64(32)))

        val arm64First = check(UpdateChannel.STABLE, installed = 20, supportedAbis = listOf("x86_64", "arm64-v8a", "armeabi-v7a"))
        val armv7First = check(UpdateChannel.STABLE, installed = 20, supportedAbis = listOf("armeabi-v7a", "arm64-v8a"))

        assertEquals("arm64-v8a", assertIs<UpdateCheck.Offer>(arm64First).offer.abi)
        assertEquals("armeabi-v7a", assertIs<UpdateCheck.Offer>(armv7First).offer.abi)
    }

    @Test
    fun universalStaysUniversalWhenOneIsPublished() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32), universal(30)))

        val offer = assertIs<UpdateCheck.Offer>(check(UpdateChannel.STABLE, installed = 20)).offer

        assertEquals("universal", offer.abi)
        assertEquals(30, offer.versionCode)
    }

    // No offer

    @Test
    fun theSameVersionIsNoOfferEvenUnderAHigherAbiCode() = runBlocking<Unit> {
        github.releases += release("v0.0.2", apks = listOf(arm64(22)))

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 20))
        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun anOlderVersionIsNeverOffered() = runBlocking<Unit> {
        github.releases += release("v0.0.1", apks = listOf(arm64(12)))

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun anAbiMissingFromTheManifestIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(armv7(31)))

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun aReleaseWithoutManifestIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)), manifest = null)

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun anIllegibleManifestIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)), manifest = "<html>oops</html>")

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun aManifestOfAnUnknownFormatIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)), manifest = manifestJson(listOf(arm64(32)), format = 2))

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun anEntryWhoseApkIsNotAttachedIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)), attachApks = false)

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun anEntryWhoseAbiContradictsItsVersionCodeIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32).copy(versionCode = 31)))

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    @Test
    fun anUnknownInstalledAbiDigitIsNoOffer() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32), universal(30)))

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 25))
    }

    // Manifest download

    @Test
    fun theManifestRedirectToAnotherHostIsFollowedWithoutTheApiHeaders() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)))

        assertIs<UpdateCheck.Offer>(check(UpdateChannel.STABLE, installed = 22))

        val storage = github.requests.single { it.url.encodedPath.startsWith("/storage/") }
        assertEquals(otherHostThan(server.hostName), storage.url.host)
        assertEquals("QorveL/0.0.2", storage.headers["User-Agent"])
        assertFalse(storage.headers["Accept"].orEmpty().contains("github"), "API header carried: ${storage.headers}")
    }

    // Failures: not checked, never thrown

    @Test
    fun rateLimitIsNotCheckedSilently() = runBlocking<Unit> {
        for (code in listOf(403, 429)) {
            github.apiAnswer = MockResponse.Builder().code(code).body("""{"message":"API rate limit exceeded"}""").build()

            val result = assertIs<UpdateCheck.NotChecked>(check(UpdateChannel.STABLE, installed = 22))

            assertEquals(NotCheckedReason.RATE_LIMITED, result.reason)
            assertEquals(code, result.httpStatus)
        }
    }

    @Test
    fun otherHttpStatusesAreNotChecked() = runBlocking<Unit> {
        for ((channel, code) in listOf(UpdateChannel.STABLE to 500, UpdateChannel.TEST to 404, UpdateChannel.TEST to 500)) {
            github.apiAnswer = MockResponse.Builder().code(code).build()

            val result = assertIs<UpdateCheck.NotChecked>(check(channel, installed = 22))

            assertEquals(NotCheckedReason.HTTP_STATUS, result.reason)
            assertEquals(code, result.httpStatus)
        }
    }

    // GitHub has no latest release while only pre-releases are published: nothing newer on the stable channel.
    @Test
    fun noStableReleaseYetIsUpToDate() = runBlocking<Unit> {
        github.apiAnswer = MockResponse.Builder().code(404).body("""{"message":"Not Found"}""").build()

        assertEquals(UpdateCheck.UpToDate, check(UpdateChannel.STABLE, installed = 22))
    }

    // A server answered: not the same as a missing network, which is tried again sooner.
    @Test
    fun aRedirectNotFollowedIsAnInvalidResponse() = runBlocking<Unit> {
        val elsewhere = "http://127.0.0.2:${server.port}/login"
        val itself = server.url("/repos/zimbrel/qorvel/releases?per_page=10").toString()
        for (location in listOf(elsewhere, itself)) {
            github.apiAnswer = MockResponse.Builder().code(302).addHeader("Location", location).build()

            val result = assertIs<UpdateCheck.NotChecked>(check(UpdateChannel.TEST, installed = 22))

            assertEquals(NotCheckedReason.INVALID_RESPONSE, result.reason, location)
        }
    }

    @Test
    fun aBodyCutShortIsANetworkFailure() = runBlocking<Unit> {
        github.apiAnswer = MockResponse.Builder()
            .body("[" + "{\"tag_name\":\"v\"},".repeat(2000))
            .onResponseBody(SocketEffect.ShutdownConnection)
            .build()

        val result = assertIs<UpdateCheck.NotChecked>(check(UpdateChannel.TEST, installed = 22))

        assertEquals(NotCheckedReason.NETWORK, result.reason)
    }

    @Test
    fun aTimeoutIsANetworkFailure() = runBlocking<Unit> {
        github.apiAnswer = MockResponse.Builder().onResponseStart(SocketEffect.Stall).build()
        val checker = UpdateChecker(
            net = NetClient(OkHttpClient(), NetConfig("0.0.2", readTimeout = 200.milliseconds), Dispatchers.IO),
            apiBaseUrl = server.url("/").toString().trimEnd('/'),
        )

        val result = assertIs<UpdateCheck.NotChecked>(checker.check(UpdateChannel.TEST, 22, listOf("arm64-v8a")))

        assertEquals(NotCheckedReason.NETWORK, result.reason)
    }

    @Test
    fun anIllegibleApiAnswerIsAnInvalidResponse() = runBlocking<Unit> {
        github.apiAnswer = MockResponse.Builder().body("""{"tag_name": "v0.0.3", "assets": [""").build()

        val result = assertIs<UpdateCheck.NotChecked>(check(UpdateChannel.STABLE, installed = 22))

        assertEquals(NotCheckedReason.INVALID_RESPONSE, result.reason)
    }

    @Test
    fun anOversizedApiAnswerIsAnInvalidResponse() = runBlocking<Unit> {
        github.apiAnswer = MockResponse.Builder().body("[" + " ".repeat(2 * 1024 * 1024) + "]").build()

        val result = assertIs<UpdateCheck.NotChecked>(check(UpdateChannel.TEST, installed = 22))

        assertEquals(NotCheckedReason.INVALID_RESPONSE, result.reason)
    }

    @Test
    fun aManifestThatFailsToDownloadOnTheTestChannelIsNotChecked() = runBlocking<Unit> {
        github.releases += release("v0.0.3", apks = listOf(arm64(32)))
        github.releases += release("v0.0.4-rc1", prerelease = true, apks = listOf(arm64(42)))
        github.storageAnswer["v0.0.4-rc1"] = MockResponse.Builder().code(500).build()

        val result = assertIs<UpdateCheck.NotChecked>(check(UpdateChannel.TEST, installed = 22))

        assertEquals(NotCheckedReason.HTTP_STATUS, result.reason)
    }

    @Test
    fun noResultQuotesTheServerAddress() = runBlocking<Unit> {
        github.apiAnswer = MockResponse.Builder().code(500).build()

        val result = check(UpdateChannel.STABLE, installed = 22)

        assertFalse(result.toString().contains(server.hostName), "result quotes the server: $result")
        assertFalse(result.toString().contains(server.port.toString()), "result quotes the server: $result")
    }

    @Test
    fun theCallerCancellationStaysACancellation() = runBlocking<Unit> {
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        github.onApi = {
            reached.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        var thrown: Throwable? = null
        val checking = async(Dispatchers.IO) {
            try {
                checker().check(UpdateChannel.STABLE, 22, listOf("arm64-v8a"))
            } catch (e: Throwable) {
                thrown = e
                throw e
            }
        }
        assertTrue(reached.await(5, TimeUnit.SECONDS))

        checking.cancel()
        release.countDown()
        checking.join()

        // Seen inside the coroutine: check itself threw the cancellation, it did not return a result.
        assertIs<CancellationException>(thrown)
    }

    // A test channel of static files (release.yml during the tests): a base with a path, only the fields it serves

    @Test
    fun aBaseWithAPathOffersTheStaticReleaseOnLatest() = runBlocking<Unit> {
        server.dispatcher = StaticChannel()

        val offer = assertIs<UpdateCheck.Offer>(staticCheck(UpdateChannel.STABLE)).offer

        assertStaticOffer(offer)
        assertEquals(
            listOf("/qorvel/api/repos/zimbrel/qorvel/releases/latest", "/qorvel/files/20/qorvel-update.json"),
            staticRequests.map { it.url.encodedPath },
        )
    }

    @Test
    fun aBaseWithAPathOffersTheStaticReleaseOnTheList() = runBlocking<Unit> {
        server.dispatcher = StaticChannel()

        val offer = assertIs<UpdateCheck.Offer>(staticCheck(UpdateChannel.TEST)).offer

        assertStaticOffer(offer)
        val api = staticRequests.first()
        assertEquals("/qorvel/api/repos/zimbrel/qorvel/releases", api.url.encodedPath)
        assertEquals("10", api.url.queryParameter("per_page"))
        assertEquals(2, staticRequests.size)
    }

    private val staticRequests = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()

    private suspend fun staticCheck(channel: UpdateChannel): UpdateCheck = UpdateChecker(
        net = NetClient(OkHttpClient(), NetConfig(appVersion = "0.0.1"), Dispatchers.IO),
        apiBaseUrl = server.url("/qorvel/api").toString(),
    ).check(channel, installedVersionCode = 10, supportedAbis = listOf("arm64-v8a"))

    private fun assertStaticOffer(offer: UpdateOffer) {
        assertEquals(20, offer.versionCode)
        assertEquals("0.0.2", offer.versionName)
        assertEquals("universal", offer.abi)
        assertEquals(server.url("/qorvel/files/20/qorvel-20.apk").toString(), offer.apkUrl)
        assertEquals(1020L, offer.size)
        assertEquals(sha(20), offer.sha256)
        assertEquals("sha256:${sha(20)}", offer.assetDigest)
    }

    /**
     * The files the test channel publishes, served as they are: one release, only the fields the
     * check reads, the same body on `latest` and on the list.
     */
    private inner class StaticChannel : Dispatcher() {
        private val apk = universal(20)

        private val release: String
            get() {
                val files = server.url("/qorvel/files/20/").toString()
                return """{"tag_name":"v0.0.2-20","name":"QorveL 0.0.2 (20)","draft":false,"prerelease":false,"assets":[""" +
                    """{"name":"qorvel-update.json","browser_download_url":"${files}qorvel-update.json","size":300,"digest":null},""" +
                    """{"name":"${apk.file}","browser_download_url":"$files${apk.file}","size":${apk.size},""" +
                    """"digest":"sha256:${apk.sha256}"}]}"""
            }

        override fun dispatch(request: RecordedRequest): MockResponse {
            staticRequests += request
            return when (request.url.encodedPath) {
                "/qorvel/api/repos/zimbrel/qorvel/releases/latest" -> MockResponse.Builder().body(release).build()
                "/qorvel/api/repos/zimbrel/qorvel/releases" -> MockResponse.Builder().body("[$release]").build()
                "/qorvel/files/20/qorvel-update.json" -> MockResponse.Builder().body(manifestJson(listOf(apk))).build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
    }

    // Helpers

    private suspend fun check(
        channel: UpdateChannel,
        installed: Int,
        supportedAbis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
    ): UpdateCheck = checker().check(channel, installed, supportedAbis)

    private fun checker() = UpdateChecker(
        net = NetClient(OkHttpClient(), NetConfig(appVersion = "0.0.2"), Dispatchers.IO),
        apiBaseUrl = server.url("/").toString().trimEnd('/'),
    )

    private fun downloadUrl(tag: String, name: String) = server.url("/zimbrel/qorvel/releases/download/$tag/$name").toString()

    private fun release(
        tag: String,
        prerelease: Boolean = false,
        draft: Boolean = false,
        apks: List<ManifestApk>,
        manifest: String? = manifestJson(apks),
        attachApks: Boolean = true,
    ) = FakeRelease(tag, prerelease, draft, apks, manifest, attachApks)

    private class FakeRelease(
        val tag: String,
        val prerelease: Boolean,
        val draft: Boolean,
        val apks: List<ManifestApk>,
        val manifest: String?,
        val attachApks: Boolean,
    )

    /** GitHub's routes as the update check meets them: the API, a download address, then the storage host it redirects to. */
    private inner class FakeGitHub : Dispatcher() {
        val releases = mutableListOf<FakeRelease>()
        val requests = java.util.concurrent.CopyOnWriteArrayList<RecordedRequest>()
        val storageAnswer = mutableMapOf<String, MockResponse>()
        var apiAnswer: MockResponse? = null
        var onApi: () -> Unit = {}

        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val path = request.url.encodedPath
            return when {
                path.startsWith("/repos/") -> {
                    onApi()
                    apiAnswer ?: api(path)
                }
                path.startsWith("/zimbrel/qorvel/releases/download/") -> {
                    val rest = path.removePrefix("/zimbrel/qorvel/releases/download/")
                    val storage = server.url("/storage/$rest").newBuilder().host(otherHostThan(server.hostName)).build()
                    MockResponse.Builder().code(302).addHeader("Location", storage.toString()).build()
                }
                path.startsWith("/storage/") -> {
                    val (tag, name) = path.removePrefix("/storage/").split('/', limit = 2)
                    storageAnswer[tag] ?: storage(tag, name)
                }
                else -> MockResponse.Builder().code(404).build()
            }
        }

        private fun api(path: String): MockResponse = when (path) {
            "/repos/zimbrel/qorvel/releases/latest" ->
                releases.lastOrNull { !it.prerelease && !it.draft }
                    ?.let { MockResponse.Builder().body(releaseJson(it)).build() }
                    ?: MockResponse.Builder().code(404).build()
            // Newest first, as GitHub lists them.
            "/repos/zimbrel/qorvel/releases" ->
                MockResponse.Builder().body(releases.reversed().joinToString(",", "[", "]") { releaseJson(it) }).build()
            else -> MockResponse.Builder().code(404).build()
        }

        private fun storage(tag: String, name: String): MockResponse {
            val manifest = releases.single { it.tag == tag }.manifest
            return if (name == UpdateManifest.FILE_NAME && manifest != null) {
                MockResponse.Builder().body(manifest).build()
            } else {
                MockResponse.Builder().code(404).build()
            }
        }

        fun releaseJson(release: FakeRelease): String {
            val assets = buildList {
                if (release.manifest != null) add(asset(release.tag, UpdateManifest.FILE_NAME, 300, null))
                if (release.attachApks) release.apks.forEach { add(asset(release.tag, it.file, it.size, "sha256:${it.sha256}")) }
            }
            return """{"tag_name":"${release.tag}","draft":${release.draft},"prerelease":${release.prerelease},""" +
                """"created_at":"2026-12-01T00:00:00Z","assets":[${assets.joinToString(",")}]}"""
        }

        private fun asset(tag: String, name: String, size: Long, digest: String?) =
            """{"id":1,"name":"$name","size":$size,"digest":${digest?.let { "\"$it\"" } ?: "null"},""" +
                """"content_type":"application/octet-stream","browser_download_url":"${downloadUrl(tag, name)}"}"""
    }

    private companion object {
        fun sha(code: Int) = code.toString().padStart(2, '0').repeat(32)

        fun apk(abi: String, code: Int) =
            ManifestApk(abi, code, "0.0.${code / 10}", "qorvel-$code.apk", 1000L + code, sha(code))

        fun arm64(code: Int) = apk("arm64-v8a", code)
        fun armv7(code: Int) = apk("armeabi-v7a", code)
        fun universal(code: Int) = apk("universal", code)

        fun manifestJson(apks: List<ManifestApk>, format: Int = 1) =
            """{"format":$format,"apks":[""" + apks.joinToString(",") {
                """{"abi":"${it.abi}","versionCode":${it.versionCode},"versionName":"${it.versionName}",""" +
                    """"file":"${it.file}","size":${it.size},"sha256":"${it.sha256}"}"""
            } + "]}"

        // "localhost" and its loopback address name the same server under two hosts.
        fun otherHostThan(host: String) = if (host == "localhost") "127.0.0.1" else "localhost"
    }
}
