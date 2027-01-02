package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.catchup.WallTime
import io.github.zimbrel.qorvel.core.catchup.wallTimeAt
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.net.RequestKind
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.MovieDetails
import io.github.zimbrel.qorvel.core.sources.MovieSource
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.ReadEpisodes
import io.github.zimbrel.qorvel.core.sources.ReadMovie
import io.github.zimbrel.qorvel.core.sources.ReadSeries
import io.github.zimbrel.qorvel.core.sources.ReadTitle
import io.github.zimbrel.qorvel.core.sources.SeriesSource
import io.github.zimbrel.qorvel.core.sources.ShortProgramme
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.flag
import io.github.zimbrel.qorvel.core.sources.isMovieExtension
import io.github.zimbrel.qorvel.core.sources.int
import io.github.zimbrel.qorvel.core.sources.long
import io.github.zimbrel.qorvel.core.sources.text
import io.github.zimbrel.qorvel.core.sources.webLogo
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.appendPathSegments
import io.ktor.http.parseUrl
import io.ktor.utils.io.ByteReadChannel
import kotlin.concurrent.Volatile
import kotlin.io.encoding.Base64
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads the live part of an Xtream source through `player_api.php`: account, categories, streams.
 *
 * Like every source reader, it gets the vault's secrets on each call and keeps none; the requests
 * carry them in the query string, so no request address nor answer text reaches a failure.
 * The answers are read leniently: numbers sent as strings, unknown fields and empty values pass.
 * The playback address is composed on each call from the secrets given, and kept nowhere.
 *
 * @param baseUrl the provider's address (scheme, host, port, path prefix), without credentials.
 * @param streamFormat the container live addresses ask for.
 */
class XtreamReader(
    baseUrl: String,
    private val net: NetClient,
    private val clock: Clock,
    private val streamFormat: XtreamStreamFormat = XtreamStreamFormat.TS,
) : SourceReader, MovieSource, SeriesSource {

    // parseUrl, never Url(): Url()'s failure message quotes the address.
    private val base: Url = requireNotNull(parseUrl(baseUrl)) { "invalid provider address" }
    private val endpoint: Url = URLBuilder(base).apply { appendPathSegments(API_PATH) }.build()

    /** The time zone of the server, once a replay has asked it: the same for every account, and no secret. */
    @Volatile
    private var serverZone: String? = null

    /**
     * The account state from `user_info`, and the time zone of the server from `server_info`. Fails with
     * [XtreamException.AuthRefused] when the provider refuses the credentials, [XtreamException.AccountExpired]
     * or [XtreamException.AccountDisabled] when the account cannot be used.
     */
    suspend fun accountInfo(secrets: SourceSecrets): XtreamAccount {
        val credentials = secrets.xtream()
        val root = api(credentials, action = null) { body -> parseObject(body) }
        val user = root["user_info"] as? JsonObject ?: throw XtreamException.InvalidResponse()
        if (!user.flag("auth")) throw XtreamException.AuthRefused()
        val status = user.text("status")
        val expiresAt = user.expiresAt()
        expiry(user)?.let { throw it }
        if (status != null && !status.equals(STATUS_ACTIVE, ignoreCase = true)) throw XtreamException.AccountDisabled()
        val zone = (root["server_info"] as? JsonObject)?.text("timezone")
        val formats = (user["allowed_output_formats"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.content?.let(XtreamStreamFormat::named) }.toSet()
        return XtreamAccount(status, expiresAt, user.int("max_connections"), user.int("active_cons"), zone, formats)
    }

    /**
     * The live categories, in delivery order; entries without an identifier are skipped, and those
     * past [MAX_CATEGORIES] ignored.
     */
    override suspend fun categories(secrets: SourceSecrets): List<ReadCategory> =
        categories(secrets.xtream(), "get_live_categories", kind = RequestKind.NEEDED)

    /** The movie categories, as [categories] reads them; the request is optional, the movies being no part of what makes a source work. */
    override suspend fun movieCategories(secrets: SourceSecrets): List<ReadCategory> =
        categories(secrets.xtream(), "get_vod_categories", kind = RequestKind.OPTIONAL)

    /** The series categories, as [movieCategories] reads those of the movies. */
    override suspend fun seriesCategories(secrets: SourceSecrets): List<ReadCategory> =
        categories(secrets.xtream(), "get_series_categories", kind = RequestKind.OPTIONAL)

    private suspend fun categories(credentials: SourceSecrets.Xtream, action: String, kind: RequestKind): List<ReadCategory> =
        api(credentials, action, kind = kind) { body ->
            val categories = mutableListOf<ReadCategory>()
            readList(body) { entry ->
                if (categories.size >= MAX_CATEGORIES) return@readList
                val key = entry.text("category_id") ?: return@readList
                categories += ReadCategory(key, entry.text("category_name").orEmpty(), categories.size)
            }
            categories
        }

    /**
     * The live streams, emitted as the answer arrives: a list may hold 100 000 entries. Entries
     * without a valid `stream_id` are skipped.
     */
    override fun channels(secrets: SourceSecrets): Flow<ReadChannel> {
        val credentials = secrets.xtream()
        // channelFlow: the body is consumed on the network context, not the collector's.
        return channelFlow {
            api(credentials, "get_live_streams") { body ->
                readList(body) { entry -> entry.toChannel()?.let { send(it) } }
            }
        }
    }

    /**
     * The movies, emitted as the answer arrives, from one request for the whole catalogue (`get_vod_streams` without a category). An
     * entry without a valid `stream_id` or a usable `container_extension` is skipped and counted. `direct_source`, an address that may
     * carry the account, is read nowhere.
     */
    override fun movies(secrets: SourceSecrets, onSkipped: (Int) -> Unit): Flow<ReadMovie> = titles(secrets.xtream(), "get_vod_streams", onSkipped) { entry, facts -> entry.toMovie(facts) }

    /** The series, from one request (`get_series` without a category); an entry without a valid `series_id` is skipped and counted. */
    override fun series(secrets: SourceSecrets, onSkipped: (Int) -> Unit): Flow<ReadSeries> = titles(secrets.xtream(), "get_series", onSkipped) { entry, facts -> entry.toSeries(facts) }

    private fun <T : ReadTitle> titles(credentials: SourceSecrets.Xtream, action: String, onSkipped: (Int) -> Unit, read: (JsonObject, XtreamTitleFacts) -> T?): Flow<T> = channelFlow {
        var skipped = 0
        val facts = XtreamTitleFacts(clock.now())
        api(credentials, action, kind = RequestKind.OPTIONAL) { body ->
            readList(body) { entry -> read(entry, facts)?.let { send(it) } ?: run { skipped++ } }
        }
        onSkipped(skipped)
    }

    /**
     * From `get_series_info`, which refused posters do not hold back: the viewer asked for it. A list in place of its object is a series the
     * provider tells nothing of. See [xtreamEpisodes]. The account told beside the episodes is no refusal, only in their place.
     */
    override suspend fun episodes(seriesId: StreamRef.ProviderId, secrets: SourceSecrets, isInsisted: Boolean): ReadEpisodes {
        val credentials = secrets.xtream()
        if (isInsisted) net.allowAgain(endpoint.toString(), RequestKind.DETAILS)
        return api(credentials, "get_series_info", mapOf("series_id" to seriesId.id), kind = RequestKind.DETAILS, limit = LONGEST_EPISODES) { body ->
            var root: JsonObject? = null
            JsonArrayStream.read(
                body,
                onObject = { text -> root = decode(text) as? JsonObject },
                onElement = { throw XtreamException.InvalidResponse() },
                MAX_SERIES_SIZE, SeriesMembers(), { XtreamException.SeriesTooLarge() },
            )
            val answer = root ?: return@api ReadEpisodes(emptyList())
            val episodes = ReadEpisodes(xtreamEpisodes(answer["episodes"]), (answer["info"] as? JsonObject)?.summary(MAX_SUMMARY_LENGTH))
            if (episodes.isNotEmpty()) return@api episodes
            val refusal = refusal(answer["user_info"] as? JsonObject)
            if (refusal !is XtreamException.InvalidResponse || SERIES_FIELDS.none { it in answer }) throw refusal
            episodes
        }
    }

    /**
     * The live address of [stream], `<base>/live/<username>/<password>/<stream_id>.<format>`: it
     * carries the credentials, so it is composed on each call and must never be stored nor logged.
     */
    override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets): String {
        val credentials = secrets.xtream()
        return address(LIVE_PATH, credentials, stream.providerId(), streamFormat.extension)
    }

    /**
     * The address of a movie, `<base>/movie/<username>/<password>/<stream_id>.<extension>`, with the container of the movie and not the
     * format of the live streams of the account. It carries the credentials: composed on each call, never stored nor logged. Fails
     * with [IllegalArgumentException], which tells neither the credentials nor the extension, for secrets of another kind or an
     * [extension] that is none (see [isMovieExtension]).
     */
    override suspend fun movieUrl(streamId: StreamRef.ProviderId, extension: String, secrets: SourceSecrets): String {
        val credentials = secrets.xtream()
        require(isMovieExtension(extension)) { "not a movie container" }
        return address(MOVIE_PATH, credentials, streamId, extension)
    }

    /** The address of an episode, `<base>/series/<username>/<password>/<episode_id>.<extension>`; the rest as [movieUrl]. */
    override suspend fun episodeUrl(episodeId: StreamRef.ProviderId, extension: String, secrets: SourceSecrets): String {
        val credentials = secrets.xtream()
        require(isMovieExtension(extension)) { "not an episode container" }
        return address(SERIES_PATH, credentials, episodeId, extension)
    }

    /** `get_vod_info`, whose refusal says nothing of the rest. A list in place of the object, or of its `info`, is a movie of which nothing is told. */
    override suspend fun movieDetails(streamId: StreamRef.ProviderId, secrets: SourceSecrets, isBrowsed: Boolean): MovieDetails {
        val credentials = secrets.xtream()
        return api(credentials, "get_vod_info", mapOf("vod_id" to streamId.id), kind = if (isBrowsed) RequestKind.BROWSED else RequestKind.DETAILS, limit = LONGEST_DETAILS) { body ->
            var root: JsonObject? = null
            JsonArrayStream.read(
                body,
                onObject = { text -> root = decode(text) as? JsonObject },
                onElement = { throw XtreamException.InvalidResponse() },
            )
            val answer = root ?: return@api MovieDetails.NONE
            if ("info" !in answer) failIfRefused(answer)
            (answer["info"] as? JsonObject)?.toMovieDetails() ?: MovieDetails.NONE
        }
    }

    /**
     * The replay of [channel] over [slot], `<base>/timeshift/<username>/<password>/<minutes>/<start>/<stream_id>.<format>`,
     * its start as `YYYY-MM-DD:HH-MM` in the time zone of the server, which is asked on the first replay. Fails as
     * [accountInfo] does, and with [XtreamException.InvalidResponse] when the server tells no zone known here.
     */
    override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets): ReplayAddress? {
        val credentials = secrets.xtream()
        val stream = channel.stream.providerId()
        if (channel.catchup == null) return null
        val zone = serverZone ?: accountInfo(secrets).serverTimeZone ?: throw XtreamException.InvalidResponse()
        val start = wallTimeAt(slot.start, zone) ?: throw XtreamException.InvalidResponse()
        serverZone = zone
        // The address has no seconds: the length runs from the minute it names, and a last minute begun is asked whole.
        val from = slot.start.epochSeconds.floorDiv(60) * 60
        val minutes = (slot.end.epochSeconds - from + 59) / 60
        val url = address(TIMESHIFT_PATH, credentials, stream, streamFormat.extension, minutes.toString(), start.asStart())
        return ReplayAddress(url, Instant.fromEpochSeconds(from))
    }

    override fun replayStarts(channel: ReadChannel): ReplayStarts = ReplayStarts.ON_THE_MINUTE

    override suspend fun shortGuide(channelKey: String, secrets: SourceSecrets): List<ShortProgramme>? {
        val credentials = secrets.xtream()
        val parameters = mapOf("stream_id" to channelKey, "limit" to ShortProgramme.ASKED.toString())
        return api(credentials, "get_short_epg", parameters, kind = RequestKind.OPTIONAL) { body ->
            var listings: JsonArray? = null
            // An empty list in place of the object is a channel without programmes.
            JsonArrayStream.read(
                body,
                onObject = { text -> listings = (decode(text) as? JsonObject)?.get("epg_listings") as? JsonArray },
                onElement = { throw XtreamException.InvalidResponse() },
            )
            val entries = listings.orEmpty().mapNotNull { it as? JsonObject }
            // Most panels encode the texts, some do not: a plain title may look encoded, hardly all those of an answer.
            val titles = entries.mapNotNull { it.text("title") }.map { it.decoded() }
            val areEncoded = null !in titles && titles.any { it.orEmpty().isReadable() }
            entries.mapNotNull { it.toProgramme(areEncoded) }
        }
    }

    /** Its times are read from the timestamps alone: `start` and `end` are in the time zone of the server. */
    private fun JsonObject.toProgramme(isEncoded: Boolean): ShortProgramme? {
        fun read(name: String) = text(name)?.let { if (isEncoded) it.decoded() ?: it else it }
        return ShortProgramme.of(long("start_timestamp"), long("stop_timestamp"), read("title"), read("description"))
    }

    override fun toString(): String = "XtreamReader(host=${endpoint.host})"

    private fun address(
        kind: String,
        credentials: SourceSecrets.Xtream,
        stream: StreamRef.ProviderId,
        extension: String,
        vararg parts: String,
    ): String {
        val file = "${stream.id}.$extension"
        // encodeSlash: a credential holding `/` must stay one path segment.
        return URLBuilder(base)
            .appendPathSegments(listOf(kind, credentials.username, credentials.password, *parts, file), encodeSlash = true)
            .buildString()
    }

    private fun WallTime.asStart(): String {
        fun Int.twoDigits() = toString().padStart(2, '0')
        return "$year-${month.twoDigits()}-${day.twoDigits()}:${hour.twoDigits()}-${minute.twoDigits()}"
    }

    private fun StreamRef.providerId(): StreamRef.ProviderId =
        requireNotNull(this as? StreamRef.ProviderId) { "an Xtream channel is played from its stream_id" }

    private fun SourceSecrets.xtream(): SourceSecrets.Xtream =
        requireNotNull(this as? SourceSecrets.Xtream) { "Xtream secrets expected" }

    /**
     * GETs `player_api.php` for [action]. A 401 or 403 status is the panel refusing the credentials,
     * like `auth: 0`: [XtreamException.AuthRefused], not a network failure. It is raised before the
     * body is handed to [consume], hence translated around the call.
     */
    private suspend fun <T> api(
        credentials: SourceSecrets.Xtream,
        action: String?,
        parameters: Map<String, String> = emptyMap(),
        kind: RequestKind = RequestKind.NEEDED,
        limit: Duration? = null,
        consume: suspend (ByteReadChannel) -> T,
    ): T {
        val url = URLBuilder(endpoint).apply {
            this.parameters.append("username", credentials.username)
            this.parameters.append("password", credentials.password)
            if (action != null) this.parameters.append("action", action)
            parameters.forEach { (name, value) -> this.parameters.append(name, value) }
        }.buildString()
        return try {
            net.get(url, kind = kind, limit = limit, consume = consume)
        } catch (e: NetException.HttpStatus) {
            throw if (e.code in REFUSED_STATUSES) XtreamException.AuthRefused() else e
        }
    }

    // An object where a list is expected: some panels answer a refusal with `user_info` only.
    private suspend fun readList(body: ByteReadChannel, onEntry: suspend (JsonObject) -> Unit) {
        JsonArrayStream.read(
            body,
            onObject = { text ->
                (decode(text) as? JsonObject)?.let(::failIfRefused)
                throw XtreamException.InvalidResponse()
            },
            onElement = { text -> (decode(text) as? JsonObject)?.let { onEntry(it) } },
        )
    }

    /** Fails when [root] tells the account in place of what was asked: that is how some panels refuse. */
    private fun failIfRefused(root: JsonObject) {
        throw refusal(root["user_info"] as? JsonObject ?: return)
    }

    /** The failure of an answer that gives [user] in place of what was asked. */
    private fun refusal(user: JsonObject?): XtreamException = when {
        user == null -> XtreamException.InvalidResponse()
        !user.flag("auth") -> XtreamException.AuthRefused()
        else -> expiry(user) ?: XtreamException.InvalidResponse()
    }

    /** The end of the subscription [this] `user_info` gives, null for none. */
    private fun JsonObject.expiresAt(): Instant? = long("exp_date")?.takeIf { it > 0 }?.let(Instant::fromEpochSeconds)

    /** The failure of an account that [user] says expired, by its status or its end already reached; null for one that did not. */
    private fun expiry(user: JsonObject): XtreamException.AccountExpired? {
        val expiresAt = user.expiresAt()
        val isExpired = user.text("status").equals(STATUS_EXPIRED, ignoreCase = true) || (expiresAt != null && expiresAt <= clock.now())
        return if (isExpired) XtreamException.AccountExpired(expiresAt) else null
    }

    private suspend fun parseObject(body: ByteReadChannel): JsonObject {
        var root: JsonObject? = null
        JsonArrayStream.read(
            body,
            onObject = { text -> root = decode(text) as? JsonObject },
            onElement = { throw XtreamException.InvalidResponse() },
        )
        return root ?: throw XtreamException.InvalidResponse()
    }

    private fun JsonObject.toSeries(facts: XtreamTitleFacts): ReadSeries? {
        val id = providerIdOf("series_id")?.id ?: return null
        return ReadSeries(
            key = id,
            name = text("name").orEmpty(),
            categoryKey = text("category_id"),
            posterUrl = webLogo("cover"),
            summary = summary(MAX_LISTED_SUMMARY_LENGTH),
            facts = facts.ofSeries(this),
        )
    }

    private fun JsonObject.toMovie(facts: XtreamTitleFacts): ReadMovie? {
        val id = providerIdOf("stream_id")?.id ?: return null
        val extension = text("container_extension")?.lowercase()?.takeIf(::isMovieExtension) ?: return null
        return ReadMovie(
            key = id,
            name = text("name").orEmpty(),
            categoryKey = text("category_id"),
            posterUrl = webLogo("stream_icon"),
            extension = extension,
            facts = facts.ofMovie(this),
        )
    }

    private fun JsonObject.toChannel(): ReadChannel? {
        val stream = providerIdOf("stream_id") ?: return null
        val id = stream.id
        return ReadChannel(
            key = id,
            name = text("name").orEmpty(),
            number = int("num"),
            groupKey = text("category_id"),
            logoUrl = webLogo("stream_icon"),
            tvgId = text("epg_channel_id"),
            // Xtream replay needs no M3U template: the source type is enough to build its address.
            catchup = if (flag("tv_archive")) Catchup(days = int("tv_archive_duration")) else null,
            stream = stream,
            adult = flag("is_adult"),
            isRadio = text("stream_type") == RADIO_STREAMS,
        )
    }

    companion object {
        /** The `stream_type` of a radio among the live streams. */
        private const val RADIO_STREAMS = "radio_streams"

        /** Categories kept at most from one list; later ones are ignored. */
        const val MAX_CATEGORIES = 10_000

        /** The viewer reads a sheet: past that, what comes would come too late. */
        private val LONGEST_DETAILS = 10.seconds

        private const val API_PATH = "player_api.php"
        private const val LIVE_PATH = "live"
        private const val MOVIE_PATH = "movie"
        private const val SERIES_PATH = "series"

        /** What the answer of a series has, one of them at least. */
        private val SERIES_FIELDS = listOf("episodes", "info", "seasons")

        /**
         * What is read of the answer of a series at most, in bytes: its episodes come in one object, some 200 bytes each, a daily series having
         * thousands of them. Read, it takes some eight times that, of the hundred megabytes or so that an app has on a small device.
         */
        private const val MAX_SERIES_SIZE = 3 * 1024 * 1024

        /** The viewer looks at the page: past that, what comes would come too late. */
        private val LONGEST_EPISODES = 10.seconds
        private const val TIMESHIFT_PATH = "timeshift"
        private val REFUSED_STATUSES = setOf(401, 403)
        private const val STATUS_ACTIVE = "Active"
        private const val STATUS_EXPIRED = "Expired"

        private val BASE64 = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

        private fun String.isReadable() = isNotBlank() && none { it == UNREADABLE || (it.isISOControl() && !it.isWhitespace()) }

        /** What stands for the bytes that are no UTF-8. */
        private const val UNREADABLE = '\uFFFD'

        /** The text a panel sent in base64; null when it is none. */
        private fun String.decoded(): String? = try {
            BASE64.decode(this).decodeToString()
        } catch (_: IllegalArgumentException) {
            null
        }

        // The decoder's messages quote the input, which echoes the credentials: none is kept.
        private fun decode(text: String): JsonElement = try {
            Json.parseToJsonElement(text)
        } catch (_: SerializationException) {
            throw XtreamException.InvalidResponse()
        }
    }
}

/** The identifier in [key] of an entry; null when it has none, or one that holds an address or a credential. */
internal fun JsonObject.providerIdOf(key: String): StreamRef.ProviderId? {
    val id = text(key) ?: return null
    return try {
        StreamRef.ProviderId(id)
    } catch (_: IllegalArgumentException) {
        null
    }
}
