package io.github.zimbrel.qorvel.core.sources.xmltv

import io.github.zimbrel.qorvel.core.net.Fetched
import io.github.zimbrel.qorvel.core.net.NetClient
import io.github.zimbrel.qorvel.core.net.Validators
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/**
 * Guide reader: downloads a guide through [net], `.xml` or `.xml.gz` (decoded once by [NetClient]),
 * and reads it as a stream with [XmltvParser], never whole in memory nor on disk.
 *
 * @param readContext where the guide is read and its elements handed out; the I/O context of [net] unless given.
 */
class XmltvReader(private val net: NetClient, private val readContext: CoroutineContext = EmptyCoroutineContext) {

    /**
     * Reads the guide at [url], handing each element to [onChannel] or [onProgramme] as it
     * comes. [url] may carry the provider's credentials: no failure quotes it, and no redirect keeps
     * its query. Fails with a [io.github.zimbrel.qorvel.core.net.NetException] for the transfer (a cut body included),
     * with an [XmltvException] for the guide itself; elements handed out before a failure are a part
     * of the guide only. Null, and nothing handed out, when the server answers that it did not change since [known].
     */
    suspend fun read(
        url: String,
        onChannel: suspend (XmltvChannel) -> Unit,
        onProgramme: suspend (XmltvProgramme) -> Unit,
        known: Validators = Validators.NONE,
    ): Fetched<XmltvReadSummary>? =
        // No header of its own goes with it: a guide sent from another server is followed there, as a list without any.
        net.getIfChanged(url, known, allowCrossHostRedirects = true) { body -> withContext(readContext) { XmltvParser.read(body, onChannel, onProgramme) } }
}
