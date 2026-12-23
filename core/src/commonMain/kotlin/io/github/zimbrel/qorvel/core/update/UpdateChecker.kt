package io.github.zimbrel.qorvel.core.update

import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetException
import io.ktor.http.URLParserException
import io.ktor.http.Url
import io.ktor.http.isSecure
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer

/** Stable releases only, or pre-releases (`rc`) too; [code] is its stored value. */
enum class UpdateChannel(val code: String) { STABLE("stable"), TEST("test") }

/** Why no check could be made; never an address. [NETWORK]: no server answered, or not to the end. */
enum class NotCheckedReason { RATE_LIMITED, HTTP_STATUS, NETWORK, INVALID_RESPONSE }

/** An APK newer than the installed app, for its ABI; what the download needs. */
data class UpdateOffer(
    val versionCode: Int,
    val versionName: String,
    val abi: String,
    val apkUrl: String,
    val size: Long,
    val sha256: String,
    /** The asset's own `sha256:<hex>` digest from the API, a cross-check; null on an old asset. */
    val assetDigest: String?,
)

sealed interface UpdateCheck {
    data class Offer(val offer: UpdateOffer) : UpdateCheck

    /** Checked: nothing newer for this ABI, or nothing readable published. */
    data object UpToDate : UpdateCheck

    /** No check could be made (network, API refusal, illegible API answer): said nowhere, retried later. */
    data class NotChecked(val reason: NotCheckedReason, val httpStatus: Int? = null) : UpdateCheck
}

/**
 * Tells whether a release of [repository] on GitHub holds an APK newer than the installed one, for
 * the installed ABI. Reads the release through the API, then its `qorvel-update.json` manifest.
 *
 * Never throws but a cancellation: every failure is a [UpdateCheck.NotChecked].
 */
class UpdateChecker(
    private val net: NetClient,
    private val apiBaseUrl: String = GITHUB_API,
    private val repository: String = REPOSITORY,
) {
    /**
     * @param installedVersionCode the running APK's `versionCode`, whose last digit names its [Abi].
     * @param supportedAbis `Build.SUPPORTED_ABIS`, preferred first: the ABI a universal APK moves to.
     */
    suspend fun check(channel: UpdateChannel, installedVersionCode: Int, supportedAbis: List<String>): UpdateCheck {
        val installedAbi = Abi.ofVersionCode(installedVersionCode) ?: return UpdateCheck.UpToDate
        // Never published: nothing to ask, and the benchmark measures no request nor any dialog.
        if (installedAbi == Abi.X86) return UpdateCheck.UpToDate
        return try {
            val best = releases(channel)
                .mapNotNull { offerIn(it, installedAbi, supportedAbis) }
                .maxByOrNull { it.versionCode }
            // The version number decides: a universal app is not offered its own version for one ABI.
            if (best != null && best.versionCode / 10 > installedVersionCode / 10) {
                UpdateCheck.Offer(best)
            } else {
                UpdateCheck.UpToDate
            }
        } catch (e: NetException) {
            e.toNotChecked()
        } catch (_: InvalidResponse) {
            UpdateCheck.NotChecked(NotCheckedReason.INVALID_RESPONSE)
        }
    }

    // `/releases/latest` excludes pre-releases and drafts; the list holds both, drafts left out here.
    private suspend fun releases(channel: UpdateChannel): List<GitHubRelease> = when (channel) {
        UpdateChannel.STABLE -> latest()?.let(::listOf).orEmpty().filterNot { it.prerelease }
        UpdateChannel.TEST ->
            readApi("/repos/$repository/releases?per_page=$RELEASES_PAGE", ListSerializer(GitHubRelease.serializer()))
    }.filterNot { it.draft }

    // GitHub has no latest release while only pre-releases are published: nothing newer on the stable channel.
    private suspend fun latest(): GitHubRelease? = try {
        readApi("/repos/$repository/releases/latest", GitHubRelease.serializer())
    } catch (e: NetException.HttpStatus) {
        if (e.code == HTTP_NOT_FOUND) null else throw e
    }

    private suspend fun <T> readApi(path: String, strategy: DeserializationStrategy<T>): T {
        val text = net.get("$apiBaseUrl$path", headers = API_HEADERS) { readCapped(it, MAX_API_BYTES) }
            ?: throw InvalidResponse()
        return try {
            updateJson.decodeFromString(strategy, text)
        } catch (_: SerializationException) {
            throw InvalidResponse()
        } catch (_: IllegalArgumentException) {
            throw InvalidResponse()
        }
    }

    private suspend fun offerIn(release: GitHubRelease, installedAbi: Abi, supportedAbis: List<String>): UpdateOffer? {
        val manifestAsset = release.assets.firstOrNull { it.name == UpdateManifest.FILE_NAME } ?: return null
        val manifest = download(manifestAsset)?.let(UpdateManifest::parse) ?: return null
        val apk = when (installedAbi) {
            Abi.UNIVERSAL -> manifest.apkFor(Abi.UNIVERSAL.id) ?: supportedAbis.firstNotNullOfOrNull(manifest::apkFor)
            else -> manifest.apkFor(installedAbi.id)
        } ?: return null
        val apkAsset = release.assets.firstOrNull { it.name == apk.file && isTrusted(it.downloadUrl) } ?: return null
        return UpdateOffer(apk.versionCode, apk.versionName, apk.abi, apkAsset.downloadUrl, apk.size, apk.sha256, apkAsset.digest)
    }

    // Through `browser_download_url`, which GitHub redirects to its storage host: no header but the User-Agent.
    // An oversized manifest is an illegible one (null); a network or HTTP failure is not checked.
    private suspend fun download(asset: GitHubAsset): String? {
        if (!isTrusted(asset.downloadUrl)) return null
        return net.get(asset.downloadUrl, allowCrossHostRedirects = true) { readCapped(it, MAX_MANIFEST_BYTES) }
    }

    // A download is never less secure than the API it comes from (https in the app, http on MockWebServer).
    private fun isTrusted(url: String): Boolean = try {
        Url(url).protocol.isSecure() || !Url(apiBaseUrl).protocol.isSecure()
    } catch (_: URLParserException) {
        false
    }

    private fun NetException.toNotChecked(): UpdateCheck.NotChecked = when {
        this is NetException.HttpStatus && code in RATE_LIMIT_CODES -> UpdateCheck.NotChecked(NotCheckedReason.RATE_LIMITED, code)
        this is NetException.HttpStatus -> UpdateCheck.NotChecked(NotCheckedReason.HTTP_STATUS, code)
        // Redirects that are not followed: a server did answer.
        this is NetException.CrossHostRedirect || this is NetException.TooManyRedirects ->
            UpdateCheck.NotChecked(NotCheckedReason.INVALID_RESPONSE)
        else -> UpdateCheck.NotChecked(NotCheckedReason.NETWORK)
    }

    private class InvalidResponse : Exception()

    companion object {
        const val GITHUB_API = "https://api.github.com"
        private const val REPOSITORY = "zimbrel/qorvel"
        private const val RELEASES_PAGE = 10
        private const val MAX_API_BYTES = 1024L * 1024
        private const val MAX_MANIFEST_BYTES = 64L * 1024
        private val RATE_LIMIT_CODES = setOf(403, 429)
        private const val HTTP_NOT_FOUND = 404
        private val API_HEADERS = mapOf("Accept" to "application/vnd.github+json")

        // Small answers, read whole under a bound; null past it.
        private suspend fun readCapped(body: ByteReadChannel, max: Long): String? {
            val bytes = body.readRemaining(max + 1).readByteArray()
            return if (bytes.size > max) null else bytes.decodeToString()
        }
    }
}

/** The APK of this ABI, if one is published whose `versionCode` agrees with it. */
private fun UpdateManifest.apkFor(abi: String): ManifestApk? =
    apks.firstOrNull { it.abi == abi && Abi.ofVersionCode(it.versionCode)?.id == abi }
