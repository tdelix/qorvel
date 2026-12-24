package io.github.zimbrel.qorvel.core.sources.xmltv

import io.github.zimbrel.qorvel.core.net.Fetched
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.Online
import io.github.zimbrel.qorvel.core.net.Validators
import io.github.zimbrel.qorvel.core.sources.SpoolFile
import io.github.zimbrel.qorvel.core.sources.SpoolFolder
import io.github.zimbrel.qorvel.core.sources.gunzipped
import io.github.zimbrel.qorvel.core.sources.isGzip
import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import io.github.zimbrel.qorvel.core.sources.m3u.usableSpace
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.Source
import kotlinx.io.files.Path
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Guide reader: downloads a guide through [net] to a file, compressed if it is sent so or if room is short, then reads that file as a stream with [XmltvParser], never whole in
 * memory. What is done with a guide takes far longer than its download: the connection to its provider is closed by then.
 *
 * A guide that would leave less than [M3uReader.SPACE_MARGIN] of free space is refused with [XmltvException.NoSpace], before it is downloaded when it
 * comes compressed and its server tells how long it is.
 *
 * @param spoolDir where the file is written, private to the app: a guide may name the account. The lists of [M3uReader] may be there too.
 * @param readContext where the guide is written, read and its elements handed out; the I/O context of [net] unless given.
 * @param freeSpace usable bytes of the folder it is given, measured before the guide is asked for.
 */
class XmltvReader(
    private val net: NetClient,
    spoolDir: Path,
    private val readContext: CoroutineContext = EmptyCoroutineContext,
    freeSpace: (Path) -> Long = ::usableSpace,
) {
    private val folder = SpoolFolder(spoolDir, SPOOL_PREFIX, freeSpace) { XmltvException.NoSpace() }

    /**
     * Downloads the guide at [url] within [online], which has ended when [use] is given it; its file is deleted once [use] returns or fails.
     * [url] may carry the provider's credentials: no failure quotes it, and no redirect keeps its query. Fails with a
     * [io.github.zimbrel.qorvel.core.net.NetException] for the transfer (a cut body included). Null, and [use] not run, when the server
     * answers that the guide did not change since [known].
     */
    suspend fun <T : Any> download(url: String, known: Validators = Validators.NONE, online: Online = STRAIGHT_AWAY, use: suspend (DownloadedGuide) -> T): T? {
        val file = withContext(readContext) { folder.newFile() }
        try {
            var answered: Fetched<Unit>? = null
            online {
                // No header of its own goes with it: a guide sent from another server is followed there, as a list without any.
                answered = net.getAsSentIfChanged(url, known, allowCrossHostRedirects = true) { body, length ->
                    withContext(readContext) { file.write(body, length, compressBelow = AMPLE_ROOM) }
                }
            }
            return use(DownloadedGuide(file, (answered ?: return null).validators))
        } finally {
            withContext(NonCancellable + readContext) { file.delete() }
        }
    }

    /** Deletes the guides that killed processes left. Only while none is downloaded or read. */
    suspend fun deleteOrphans() = withContext(readContext) { folder.deleteOrphans() }

    /** A guide on the device, as its server sent it; its [validators] are to be kept with its content. */
    inner class DownloadedGuide internal constructor(private val file: SpoolFile, val validators: Validators) {

        /**
         * Reads the guide, handing each element to [onChannel] or [onProgramme] as it comes; it may be read again. Fails with an
         * [XmltvException] when it is not a whole guide: elements handed out before a failure are a part of it only. Stops with a
         * [io.github.zimbrel.qorvel.core.net.NetException.Behind] when the app goes behind another, as its download does.
         */
        suspend fun read(onChannel: suspend (XmltvChannel) -> Unit, onProgramme: suspend (XmltvProgramme) -> Unit): XmltvReadSummary =
            net.stoppedBehind {
                withContext(readContext) {
                    try {
                        file.read { source -> parse(source, onChannel, onProgramme) }
                    } catch (_: IOException) {
                        // A damaged archive, or a file that is no more there, the device having emptied the cache: the transfer went to its end.
                        throw XmltvException.Truncated()
                    }
                }
            }
    }

    private suspend fun parse(source: Source, onChannel: suspend (XmltvChannel) -> Unit, onProgramme: suspend (XmltvProgramme) -> Unit): XmltvReadSummary =
        XmltvParser.read(ByteReadChannel(if (source.isGzip()) source.gunzipped() else source), onChannel, onProgramme)

    private companion object {
        const val SPOOL_PREFIX = "xmltv-"

        /** With as much, a guide sent as it is is kept so: compressing it would keep its connection open longer, on a box with a slow processor. */
        const val AMPLE_ROOM = 1L shl 30

        /** Named: the compiler (Kotlin 2.4.21) fails on this lambda as the default value of a generic suspend function. */
        val STRAIGHT_AWAY: Online = { ask -> ask() }
    }
}
