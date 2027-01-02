package io.github.zimbrel.qorvel.core.sources.stalker

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.RequestKind
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.flag
import io.github.zimbrel.qorvel.core.sources.int
import io.github.zimbrel.qorvel.core.sources.long
import io.github.zimbrel.qorvel.core.sources.text
import io.github.zimbrel.qorvel.core.sources.webLogo
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import io.ktor.http.parseUrl
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Reads the live part of a Stalker (Ministra) portal: handshake and profile, genres, the channel
 * list page by page, and `create_link` at playback, live or from the archive.
 *
 * Like every source reader, it gets the vault's secrets on each call and keeps none. The portal's
 * token is session state: it stays in memory, tied to a fingerprint of the secrets that opened it,
 * and is never written nor logged. A refused token opens a new session once, then the same request
 * is sent again. Requests carry the MAC address in a cookie and the token in a header; no request
 * address, header nor answer text reaches a failure.
 *
 * @param apiUrl the portal's API address (`…/portal.php` or `…/server/load.php`), without secrets.
 * @param maxPages pages read at most from one channel list ([MAX_PAGES]; lower in tests only).
 */
class StalkerReader(
    apiUrl: String,
    private val net: NetClient,
    private val maxPages: Int = MAX_PAGES,
) : SourceReader {

    // parseUrl, never Url(): Url()'s failure message quotes the address.
    private val endpoint: Url = requireNotNull(parseUrl(apiUrl)) { "invalid portal address" }
    private val sessionLock = Mutex()
    private var session: Session? = null

    /** The replay asked for last, sought in up to forty pages: one cut short is asked for again. */
    @Volatile
    private var found: FoundReplay? = null

    /** Opens the session, unless it is open: the connection test of a portal. Fails as any other call. */
    suspend fun connect(secrets: SourceSecrets) {
        token(secrets.stalker(), stale = null)
    }

    /** The portal's genres, in delivery order, without the "all channels" pseudo-genre. */
    override suspend fun categories(secrets: SourceSecrets): List<ReadCategory> {
        val device = secrets.stalker()
        val genres = call(device, TYPE_ITV, "get_genres") as? JsonArray ?: throw StalkerException.InvalidResponse()
        val categories = mutableListOf<ReadCategory>()
        genres.forEach { entry ->
            val genre = entry as? JsonObject ?: return@forEach
            val key = genre.text("id")?.takeIf { it != ALL_GENRES } ?: return@forEach
            categories += ReadCategory(key, genre.text("title").orEmpty(), categories.size, adult = genre.flag("censored"))
        }
        return categories
    }

    /**
     * The live channels, one page at a time; the page count comes from the first page, and an empty
     * page, or one holding exactly the entries of the page before (a portal ignoring `p`), ends the
     * list early. A list running past [maxPages] pages fails with
     * [StalkerException.TooManyPages] once the channels of those pages are emitted. Entries without
     * an identifier or whose command is not a portal link are skipped.
     */
    override fun channels(secrets: SourceSecrets): Flow<ReadChannel> {
        val device = secrets.stalker()
        // Each page is read whole inside the request, then emitted here: never from the network context.
        return flow {
            var page = 1
            var lastPage = 1
            var previous: JsonArray? = null
            while (page <= lastPage) {
                // The count a portal gives is no bound: [maxPages] is.
                if (page > maxPages) throw StalkerException.TooManyPages()
                val list = call(device, TYPE_ITV, "get_ordered_list", listParameters(page)) as? JsonObject
                    ?: throw StalkerException.InvalidResponse()
                if (page == 1) lastPage = list.pageCount()
                val entries = list["data"] as? JsonArray ?: throw StalkerException.InvalidResponse()
                // A page count the portal overstates would otherwise mean thousands of empty requests,
                // and a portal ignoring `p` would repeat the same page up to the cap.
                if (entries.isEmpty() || entries == previous) break
                entries.forEach { entry -> (entry as? JsonObject)?.toChannel()?.let { emit(it) } }
                previous = entries
                page++
            }
        }
    }

    /** A fresh playback address from `create_link`, on each call; never kept. */
    override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets): String {
        val device = secrets.stalker()
        val link = requireNotNull(stream as? StreamRef.ProviderId) { "Stalker channel link expected" }.id
        return createLink(device, TYPE_ITV, "$DEFAULT_SOLUTION ${LINK_PREFIX}${link}_")
    }

    /** The archive holds whole programmes. */
    override fun replayStarts(channel: ReadChannel): ReplayStarts = ReplayStarts.AT_THE_BEGINNING

    /**
     * A fresh replay address from `create_link`, on each call; never kept. A portal plays its archive by programme,
     * not by time: the one on air in the middle of [slot] is sought in the portal's own guide first. Null when that
     * guide does not have it, or says it left the archive. The one asked for again is not sought again, unless the portal gave no address for it.
     */
    override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets): ReplayAddress? {
        val device = secrets.stalker()
        if (channel.catchup == null) return null
        found?.takeIf { it.owner == device.fingerprint() && it.channel == channel.key && it.slot == slot }?.let { return archiveLink(device, it) }
        // The portal does not tell the zone its days are in: near midnight, the programme may be under the day beside.
        val beside = if (slot.start.epochSeconds.mod(DAY_SECONDS) < DAY_SECONDS / 2) -1 else 1
        val programme = programmeOf(device, channel.key, slot, slot.start)
            ?: programmeOf(device, channel.key, slot, slot.start + beside.days)
            ?: return null
        if (programme.text("mark_archive") == NOT_ARCHIVED) return null
        return archiveLink(device, FoundReplay(device.fingerprint(), channel.key, slot, programme.text("id").orEmpty()))
    }

    private suspend fun archiveLink(device: SourceSecrets.Stalker, replay: FoundReplay): ReplayAddress {
        found = replay
        return try {
            ReplayAddress(createLink(device, TYPE_ARCHIVE, "auto /media/${replay.programme}.mpg"), replay.slot.start)
        } catch (e: StalkerException) {
            found = null
            throw e
        }
    }

    private class FoundReplay(val owner: Int, val channel: String, val slot: ReplaySlot, val programme: String)

    /** The programme on air in the middle of [slot] on [channelId], among those the portal has for the UTC date of [day]. */
    private suspend fun programmeOf(device: SourceSecrets.Stalker, channelId: String, slot: ReplaySlot, day: Instant): JsonObject? {
        // The middle: the portal's guide may be some minutes off the one the user sees.
        val middle = (slot.start + (slot.end - slot.start) / 2).epochSeconds
        val date = day.toString().substringBefore('T')
        var page = 1
        var lastPage = 1
        var previous: JsonArray? = null
        while (page <= lastPage) {
            val parameters = mapOf("ch_id" to channelId, "date" to date, "p" to page.toString())
            // Anything but an object is a day without programmes: the day beside may still have it.
            val table = call(device, TYPE_EPG, "get_simple_data_table", parameters) as? JsonObject ?: return null
            if (page == 1) lastPage = table.pageCount().coerceAtMost(MAX_GUIDE_PAGES)
            val entries = table["data"] as? JsonArray
            if (entries.isNullOrEmpty() || entries == previous) return null
            entries.forEach { entry ->
                val programme = entry as? JsonObject ?: return@forEach
                val start = programme.long("start_timestamp") ?: return@forEach
                val stop = programme.long("stop_timestamp") ?: return@forEach
                // The identifier goes into a command: digits only.
                if (middle in start..<stop && programme.text("id").orEmpty().matches(DIGITS)) return programme
            }
            previous = entries
            page++
        }
        return null
    }

    /** Goes through the session that playing a channel opened, and opens none: that would end the one another device has on the account. */
    override suspend fun shortGuide(channelKey: String, secrets: SourceSecrets): List<ShortProgramme>? {
        val device = secrets.stalker()
        val parameters = mapOf("ch_id" to channelKey, "size" to ShortProgramme.ASKED.toString())
        var refused: String? = null
        while (true) {
            val token = tokenAtOnce(device, refused) ?: return null
            try {
                // Anything but a list is a channel without programmes.
                val entries = request(device, token, TYPE_ITV, "get_short_epg", parameters, kind = RequestKind.OPTIONAL) as? JsonArray ?: return emptyList()
                return entries.mapNotNull { entry -> (entry as? JsonObject)?.toProgramme() }
            } catch (_: TokenRefused) {
                refused = token
            }
        }
    }

    private fun JsonObject.toProgramme() = ShortProgramme.of(long("start_timestamp"), long("stop_timestamp"), text("name"), text("descr"))

    private suspend fun createLink(device: SourceSecrets.Stalker, type: String, command: String): String {
        val answer = call(device, type, "create_link", mapOf("cmd" to command)) as? JsonObject ?: throw StalkerException.InvalidResponse()
        // `js.cmd` is "<solution> <address>": the address is its last word.
        val address = answer.text("cmd")?.substringAfterLast(' ')
        if (address == null || "://" !in address) throw StalkerException.InvalidResponse()
        return address
    }

    override fun toString(): String = "StalkerReader(host=${endpoint.host})"

    /** [isRefused] once the portal refused its token: what asks for the short guide does not send it again, what plays opens another one. */
    private class Session(val owner: Int, val token: String) {
        var isRefused = false
    }

    /** Raised by a request whose token the portal refused; handled by [call] and [shortGuide] only. */
    private class TokenRefused : Exception()

    private fun SourceSecrets.stalker(): SourceSecrets.Stalker =
        requireNotNull(this as? SourceSecrets.Stalker) { "Stalker secrets expected" }

    // In-memory fingerprint only: a collision costs a refused token and a new handshake, nothing more.
    private fun SourceSecrets.Stalker.fingerprint(): Int = "$mac\u0000$serialNumber".hashCode()

    private suspend fun call(
        device: SourceSecrets.Stalker,
        type: String,
        action: String,
        parameters: Map<String, String> = emptyMap(),
    ): JsonElement {
        val token = token(device, stale = null)
        return try {
            request(device, token, type, action, parameters)
        } catch (_: TokenRefused) {
            try {
                request(device, token(device, stale = token), type, action, parameters)
            } catch (_: TokenRefused) {
                throw StalkerException.AuthRefused()
            }
        }
    }

    /** The token of the open session, or of a new one when there is none or its token is [stale]. */
    // The lock covers the session only, never a request made for a caller nor an emission.
    private suspend fun token(device: SourceSecrets.Stalker, stale: String?): String = sessionLock.withLock {
        tokenUnderLock(device, stale) ?: run {
            session = null
            openSession(device).also { session = Session(device.fingerprint(), it) }
        }
    }

    /** The token of the open session; null without one, while one opens, or once the portal refused it ([stale]). */
    private fun tokenAtOnce(device: SourceSecrets.Stalker, stale: String?): String? {
        if (!sessionLock.tryLock()) return null
        return try {
            tokenUnderLock(device, stale)
        } finally {
            sessionLock.unlock()
        }
    }

    private fun tokenUnderLock(device: SourceSecrets.Stalker, stale: String?): String? {
        val current = session?.takeIf { it.owner == device.fingerprint() } ?: return null
        if (current.token == stale) current.isRefused = true
        return current.token.takeUnless { current.isRefused }
    }

    private suspend fun openSession(device: SourceSecrets.Stalker): String = try {
        val handshake = request(device, token = null, TYPE_STB, "handshake", mapOf("token" to ""))
        val token = (handshake as? JsonObject)?.text("token") ?: throw StalkerException.AuthRefused()
        val profile = mapOf("sn" to device.serialNumber, "stb_type" to STB_TYPE, "hd" to "1")
        request(device, token, TYPE_STB, "get_profile", profile) as? JsonObject ?: throw StalkerException.InvalidResponse()
        token
    } catch (_: TokenRefused) {
        throw StalkerException.AuthRefused()
    }

    private suspend fun request(
        device: SourceSecrets.Stalker,
        token: String?,
        type: String,
        action: String,
        parameters: Map<String, String>,
        kind: RequestKind = RequestKind.NEEDED,
    ): JsonElement {
        val url = URLBuilder(endpoint).apply {
            this.parameters.append("type", type)
            this.parameters.append("action", action)
            parameters.forEach { (name, value) -> this.parameters.append(name, value) }
            this.parameters.append("JsHttpRequest", "1-xml")
        }.buildString()
        val headers = buildMap {
            put("Cookie", "mac=${device.mac.encodeURLParameter()}; stb_lang=en; timezone=UTC")
            put("X-User-Agent", X_USER_AGENT)
            if (token != null) put("Authorization", "Bearer $token")
        }
        val text = try {
            net.get(url, MAG_USER_AGENT, headers, kind = kind) { body -> readCapped(body) }
        } catch (e: NetException.HttpStatus) {
            if (e.code == HTTP_UNAUTHORIZED) throw TokenRefused()
            throw e
        }
        if (text.trimStart().startsWith(AUTHORIZATION_FAILED)) throw TokenRefused()
        val root = decode(text) as? JsonObject ?: throw StalkerException.InvalidResponse()
        return root["js"] ?: throw StalkerException.InvalidResponse()
    }

    private fun listParameters(page: Int) = mapOf("genre" to ALL_GENRES, "fav" to "0", "sortby" to "number", "p" to page.toString())

    private fun JsonObject.toChannel(): ReadChannel? {
        val id = text("id") ?: return null
        val link = text("cmd")?.let { LINK_COMMAND.find(it)?.groupValues?.get(1) } ?: return null
        val stream = try {
            StreamRef.ProviderId(link)
        } catch (_: IllegalArgumentException) {
            return null
        }
        return ReadChannel(
            key = id,
            name = text("name").orEmpty(),
            number = int("number"),
            groupKey = text("tv_genre_id"),
            // A relative logo lives under a portal path this reader does not know yet.
            logoUrl = webLogo("logo"),
            tvgId = text("xmltv_id"),
            catchup = if (flag("tv_archive") || flag("archive")) Catchup(days = archiveDays()) else null,
            stream = stream,
            adult = flag("censored") || flag("is_adult"),
            isRadio = flag("radio"),
        )
    }

    /** `tv_archive_duration`, in hours on these portals, a day begun counted whole; null when it tells nothing. */
    private fun JsonObject.archiveDays(): Int? = int("tv_archive_duration")?.takeIf { it > 0 }?.let { (it - 1) / HOURS_A_DAY + 1 }

    companion object {
        /** Pages read at most from one channel list, for a portal that would never end. */
        const val MAX_PAGES = 2_000

        private const val TYPE_STB = "stb"
        private const val TYPE_ITV = "itv"
        private const val TYPE_EPG = "epg"
        private const val TYPE_ARCHIVE = "tv_archive"
        private const val NOT_ARCHIVED = "0"
        private const val HOURS_A_DAY = 24
        private const val DAY_SECONDS = 86_400L

        /** Pages read at most for one day of the guide: 200 programmes, ten a page. */
        private const val MAX_GUIDE_PAGES = 20
        private val DIGITS = Regex("[0-9]+")
        private const val ALL_GENRES = "*"
        private const val STB_TYPE = "MAG250"
        private const val DEFAULT_SOLUTION = "ffmpeg"
        private const val LINK_PREFIX = "http://localhost/ch/"
        private const val AUTHORIZATION_FAILED = "Authorization failed"
        private const val HTTP_UNAUTHORIZED = 401
        private const val MAX_ANSWER_BYTES = 4L * 1024 * 1024
        private const val MAG_USER_AGENT =
            "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3"
        private const val X_USER_AGENT = "Model: MAG250; Link: Ethernet"

        /** `<solution> http://localhost/ch/<link>_`: the link id is what `create_link` needs back. */
        private val LINK_COMMAND = Regex("""^\s*(?:\S+\s+)?https?://localhost/ch/([^/\s]+)_\s*$""")

        // Pages and genres are small: read whole, under a bound against a portal that never stops.
        private suspend fun readCapped(body: ByteReadChannel): String {
            val bytes = body.readRemaining(MAX_ANSWER_BYTES + 1).readByteArray()
            if (bytes.size > MAX_ANSWER_BYTES) throw StalkerException.InvalidResponse()
            return bytes.decodeToString()
        }

        // The decoder's messages quote the input, which echoes the MAC, the serial and the token.
        private fun decode(text: String): JsonElement = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            throw StalkerException.InvalidResponse()
        }

        private fun JsonObject.pageCount(): Int {
            val total = int("total_items") ?: return 1
            val size = int("max_page_items")?.takeIf { it > 0 } ?: return 1
            return ((total + size - 1) / size).coerceAtLeast(1)
        }
    }
}
