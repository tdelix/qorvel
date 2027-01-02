package io.github.zimbrel.qorvel.core.sources.m3u

import io.github.zimbrel.qorvel.core.catchup.ReplayAddress
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import io.github.zimbrel.qorvel.core.catchup.ReplayStarts
import io.github.zimbrel.qorvel.core.catchup.deviceTimeZone
import io.github.zimbrel.qorvel.core.db.traced
import io.github.zimbrel.qorvel.core.model.Channel
import io.github.zimbrel.qorvel.core.net.Fetched
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.CatchupMode
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceReader
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.SpoolFile
import io.github.zimbrel.qorvel.core.sources.SpoolFolder
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sources.gunzipped
import io.github.zimbrel.qorvel.core.sources.isGzip
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSource
import kotlinx.io.Source
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/** What the server answered when a list was asked for. */
sealed interface M3uAnswer {
    /** The list is the one already known: it gives no channel. */
    data object Unchanged : M3uAnswer

    /** A whole list. The [guideUrls] of its header may carry credentials; [validators] are to be kept with its channels. */
    class Whole(val guideUrls: List<String>, val validators: Validators) : M3uAnswer
}

/**
 * M3U source reader: downloads the list through [net], then reads it as a stream.
 *
 * Keys need the multiplicity of every `tvg-id` before the first one is given: the body is
 * written once to a file of [spoolDir], compressed if it is sent so, read a first time to count the `tvg-id`s, a second time to
 * emit the channels, and deleted whatever happens. The file holds the list as served, credentials
 * included: [spoolDir] must be private to the app (internal cache), never external storage.
 * A list longer than [maxSpoolBytes] is abandoned with [M3uException.ListTooLarge], one that would leave
 * less than [SPACE_MARGIN] of free space with [M3uException.NoSpace].
 * The list request follows a redirect to another host, except when the source sets headers of its
 * own ([listUserAgent], [listHeaders]): those never leave the list's host.
 *
 * A list that came as a file ([SourceSecrets.ListFile]) is read in the same way, from [listFiles] in the place of [net]. The file stands for its validator: the
 * one that the list in place was read from is not read again.
 *
 * @param ioContext context the file is read on (the I/O dispatcher in the app).
 * @param maxSpoolBytes bytes written to the file, and of the list in it, at most ([MAX_SPOOL_BYTES]; lower in tests only).
 * @param freeSpace usable bytes of the folder it is given, measured before the list is asked.
 * @param listUserAgent User-Agent of the list request set by the source, or null for the client's.
 * @param listHeaders headers of the list request set by the source (a Referer).
 * @param clock the time a replay is asked at.
 * @param deviceZone the zone the dates of a replay address are written in, read on each call: it may change.
 * @param listFiles where the lists that came as files are; without it, none can be read.
 */
class M3uReader(
    private val net: NetClient,
    spoolDir: Path,
    private val ioContext: CoroutineContext,
    private val maxSpoolBytes: Long = MAX_SPOOL_BYTES,
    freeSpace: (Path) -> Long = ::usableSpace,
    private val listUserAgent: String? = null,
    private val listHeaders: Map<String, String> = emptyMap(),
    private val clock: Clock = Clock.System,
    private val deviceZone: () -> String = ::deviceTimeZone,
    private val listFiles: ListFiles? = null,
) : SourceReader {
    private val spool = spoolOf(spoolDir, freeSpace)

    /** The groups in order of first appearance; downloads and reads the whole list. */
    override suspend fun categories(secrets: SourceSecrets): List<ReadCategory> {
        val groups = LinkedHashSet<String>()
        channels(secrets).collect { channel -> channel.groupKey?.let(groups::add) }
        return groups.mapIndexed { order, group -> ReadCategory(key = group, name = group, order = order) }
    }

    override fun channels(secrets: SourceSecrets): Flow<ReadChannel> = channels(secrets, Validators.NONE) {}

    /**
     * [channels] of the list, unless it did not change since [known]: no channel then. The answer goes to [onAnswer]
     * once, before the first channel, on the reading context. The list is downloaded within [online], and read once that ended.
     */
    fun channels(secrets: SourceSecrets, known: Validators, online: Online = { it() }, onAnswer: (M3uAnswer) -> Unit): Flow<ReadChannel> = flow {
        secrets.requireList()
        val file = spool.newFile()
        try {
            val fetched = if (secrets is SourceSecrets.ListFile) opened(secrets, known, file) else downloaded(secrets.m3u().listUrl, known, online, file)
            if (fetched == null) {
                onAnswer(M3uAnswer.Unchanged)
                return@flow
            }
            val job = currentCoroutineContext()[Job]
            val shared = traced(COUNT_SECTION) {
                file.readList { reading ->
                    M3uKey.sharedTvgIds(reading.channels.map { job?.ensureActive(); it.tvgId }.asIterable())
                        .also { onAnswer(M3uAnswer.Whole(reading.guideUrls, fetched.validators)) }
                }
            }
            val keys = M3uKeyAssigner(shared)
            file.readList { reading ->
                for (channel in reading.channels) {
                    emit(channel.toReadChannel(keys.keyFor(channel.tvgId, channel.name, channel.group)))
                }
            }
        } finally {
            file.delete()
        }
    }.flowOn(ioContext)

    /** Writes to [file] the list at [listUrl]; null when it did not change since [known]. */
    private suspend fun downloaded(listUrl: String, known: Validators, online: Online, file: SpoolFile): Fetched<Unit>? {
        // A list without headers of its own may move to another host: panels redirect `get.php` to a CDN.
        val ownHeaders = listUserAgent != null || listHeaders.isNotEmpty()
        var answered: Fetched<Unit>? = null
        online {
            answered = net.getAsSentIfChanged(listUrl, known, listUserAgent, listHeaders, allowCrossHostRedirects = !ownHeaders) { body, length ->
                file.write(body, length, onRead = { if (it > maxSpoolBytes) throw M3uException.ListTooLarge() })
            }
        }
        return answered
    }

    /** Writes to [file] the list that came as [source], null when [known] is of that very file. Nothing of it is asked of a provider. */
    private suspend fun opened(source: SourceSecrets.ListFile, known: Validators, file: SpoolFile): Fetched<Unit>? {
        if (known.etag == source.attachment) return null
        val files = listFiles ?: throw M3uException.FileUnavailable()
        val sealed = spool.newFile()
        try {
            files.write(source.sourceId, source.attachment, sealed.path, file.path, sealed.room)
        } finally {
            sealed.delete()
        }
        return Fetched(Unit, Validators(etag = source.attachment, lastModified = null))
    }

    override suspend fun playbackUrl(stream: StreamRef, secrets: SourceSecrets): String {
        secrets.requireList()
        return stream.address()
    }

    /** Written from the live address and the `catchup` attributes of the list, without a request. */
    override suspend fun replayUrl(channel: ReadChannel, slot: ReplaySlot, secrets: SourceSecrets): ReplayAddress? {
        secrets.requireList()
        val liveUrl = channel.stream.address()
        return channel.catchup?.let { m3uReplayUrl(liveUrl, it, slot, clock.now(), deviceZone()) }
    }

    override fun replayStarts(channel: ReadChannel): ReplayStarts = channel.catchup?.let(::m3uReplayStarts) ?: ReplayStarts.AT_THE_BEGINNING

    private fun StreamRef.address(): String =
        requireNotNull(this as? StreamRef.Address) { "an M3U channel is played from its address" }.url

    private inline fun <T> SpoolFile.readList(block: (M3uReading) -> T): T {
        val opened = try {
            source()
        } catch (_: IOException) {
            throw M3uException.Unreadable()
        }
        return opened.use { file -> block(M3uParser.read(if (file.isGzip()) Unpacked(file).buffered() else file)) }
    }

    /** What the archive [file] holds, which is as much as [maxSpoolBytes] at most: a small archive may hold any length. */
    private inner class Unpacked(private val file: Source) : RawSource {
        // Its beginning is read as it is made.
        private val content by lazy(LazyThreadSafetyMode.NONE) { file.gunzipped() }
        private var read = 0L

        override fun readAtMostTo(sink: Buffer, byteCount: Long): Long {
            val count = try {
                content.readAtMostTo(sink, byteCount)
            } catch (_: IOException) {
                throw M3uException.Unreadable()
            }
            read += count
            if (read > maxSpoolBytes) throw M3uException.ListTooLarge()
            return count
        }

        override fun close() = file.close()
    }

    private fun SourceSecrets.requireList() {
        if (this !is SourceSecrets.ListFile) m3u()
    }

    private fun SourceSecrets.m3u(): SourceSecrets.M3u {
        require(this is SourceSecrets.M3u) { "an M3U reader needs M3U secrets" }
        return this
    }

    companion object {
        /** Bytes written to [spoolDir] at most for one list. */
        const val MAX_SPOOL_BYTES = 512L * 1024 * 1024

        /** Free space a list never takes from the device (as for the update download). */
        const val SPACE_MARGIN = 16L * 1024 * 1024

        private const val SPOOL_PREFIX = "m3u-"

        /**
         * Deletes the lists that killed processes left in [spoolDir], credentials included. Only while no
         * reader works on that folder: the file of a running one would go too.
         */
        fun deleteOrphans(spoolDir: Path) = spoolOf(spoolDir, ::usableSpace).deleteOrphans()

        private fun spoolOf(dir: Path, freeSpace: (Path) -> Long) = SpoolFolder(dir, SPOOL_PREFIX, freeSpace) { M3uException.NoSpace() }

        /** The section of the system trace of the first reading of the file. */
        private const val COUNT_SECTION = "M3uReader.count"
    }
}

/** Bytes the app may still write in [dir], which must exist. */
internal expect fun usableSpace(dir: Path): Long

/**
 * The read form of a parsed channel under [key]. Its `tvg-chno` is its number when a remote can type it: a whole number of one to six
 * digits; otherwise the channel keeps its rank. A `catchup` mode unknown or absent, or one whose address cannot be
 * written, gives no replay: a guessed format would build a wrong address. Only `#EXTVLCOPT:http-*` options
 * become headers, under their option name.
 */
internal fun Channel.toReadChannel(key: String): ReadChannel = ReadChannel(
    key = key,
    name = name,
    number = attributes["tvg-chno"]?.trim()?.toIntOrNull()?.takeIf { it in 1..MAX_NUMBER },
    groupKey = group,
    logoUrl = logoUrl,
    tvgId = tvgId,
    tvgCountry = country,
    tvgLanguage = language,
    catchup = CatchupMode.parse(attributes["catchup"])?.let { mode ->
        Catchup(
            mode = mode,
            days = attributes["catchup-days"]?.trim()?.toIntOrNull(),
            source = attributes["catchup-source"]?.takeIf { it.isNotBlank() },
        )
    }?.takeIf { canReplay(streamUrl, it) },
    headers = attributes.entries
        .filter { it.key.startsWith(VLC_HTTP_PREFIX, ignoreCase = true) }
        .associate { it.key.substringAfter(':').lowercase() to it.value },
    stream = StreamRef.Address(streamUrl),
    isRadio = attributes["radio"]?.trim().equals("true", ignoreCase = true),
)

private const val VLC_HTTP_PREFIX = "vlc:http-"

/** The highest number a remote can type, in six digits. */
private const val MAX_NUMBER = 999_999
