package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.db.Source
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.sources.m3u.ListFiles
import io.github.zimbrel.qorvel.core.sources.m3u.M3uReader
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerReader
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamReader
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import kotlinx.io.files.Path
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

/**
 * Makes the reader of a source from what the `source` table keeps of it.
 *
 * @param spoolDir where an M3U list is written while it is read, credentials in clear: private to the app
 *   (a folder of the internal cache), never external storage, and given to one instance only. The guides of
 *   [io.github.zimbrel.qorvel.core.sources.xmltv.XmltvReader] may be written there too.
 * @param listFiles the lists that came as files from another device; without it, those are never read.
 */
class SourceReaders(
    private val net: NetClient,
    private val spoolDir: Path,
    private val clock: Clock,
    private val ioContext: CoroutineContext,
    private val listFiles: ListFiles? = null,
) {
    /** The reader of [source], at its address and in its effective stream format. */
    fun of(source: Source): SourceReader =
        of(source.type, source.address(), XtreamStreamFormat.effective(source.stream_format_override, source.stream_format))

    /** The reader of a source of [type] at [address], which only an M3U source may lack; also for one not stored yet. */
    fun of(type: SourceType, address: SourceAddress?, streamFormat: XtreamStreamFormat = XtreamStreamFormat.TS): SourceReader =
        when (type) {
            SourceType.M3U -> M3uReader(net, spoolDir, ioContext, clock = clock, listFiles = listFiles)
            SourceType.XTREAM -> XtreamReader(address.requiredUrl(), net, clock, streamFormat)
            SourceType.STALKER -> StalkerReader(address.requiredUrl(), net)
        }

    /** Deletes the lists that killed processes left; only while no M3U reader runs ([M3uReader.deleteOrphans]). */
    fun deleteOrphans() = M3uReader.deleteOrphans(spoolDir)

    // Only an M3U source may lack an address (SourceRegistry).
    private fun SourceAddress?.requiredUrl(): String = requireNotNull(this) { "this source type needs an address" }.url
}
