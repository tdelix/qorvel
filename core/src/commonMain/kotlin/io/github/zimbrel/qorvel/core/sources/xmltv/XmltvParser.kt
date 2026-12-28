package io.github.zimbrel.qorvel.core.sources.xmltv

import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Reads an XMLTV guide as a stream: `<channel>` and `<programme>` elements are handed out in the
 * order of the file while the body arrives, never more than one element held ([XmltvSplitter]).
 *
 * Tolerant like the M3U reader: a malformed element, or one over [MAX_ELEMENT_BYTES], is skipped
 * and counted; the reading goes on. The body must still be a whole guide: one that ends inside an
 * element or before `</tv>` fails with [XmltvException.Truncated] once the complete elements before
 * the cut were handed out; one without a `<tv>` root with [XmltvException.NotXmltv].
 */
object XmltvParser {

    /** Largest element kept, in bytes: a programme is a few KiB, past the bound it is not one. */
    const val MAX_ELEMENT_BYTES = 1024 * 1024

    private const val READ_SIZE = 8192

    /**
     * Reads [body] to its end, passing each element to [onChannel] or [onProgramme]. A failure of
     * the body read (a [io.github.zimbrel.qorvel.core.net.NetException] from a cut transfer)
     * reaches the caller unchanged.
     *
     * @param maxElementBytes [MAX_ELEMENT_BYTES]; lower in tests only.
     */
    suspend fun read(
        body: ByteReadChannel,
        onChannel: suspend (XmltvChannel) -> Unit,
        onProgramme: suspend (XmltvProgramme) -> Unit,
        maxElementBytes: Int = MAX_ELEMENT_BYTES,
    ): XmltvReadSummary {
        val splitter = XmltvSplitter(maxElementBytes)
        var channels = 0
        var programmes = 0
        var unreadable = 0
        val buffer = ByteArray(READ_SIZE)
        while (true) {
            val count = body.readAvailable(buffer)
            if (count < 0) break
            // A body that is there already never suspends.
            currentCoroutineContext().ensureActive()
            for (index in 0 until count) {
                if (!splitter.accept(buffer[index])) continue
                when (val element = XmltvElementReader.read(splitter.takeElement())) {
                    is XmltvChannel -> {
                        channels++
                        onChannel(element)
                    }
                    is XmltvProgramme -> {
                        programmes++
                        onProgramme(element)
                    }
                    null -> unreadable++
                }
            }
        }
        splitter.finish()
        return XmltvReadSummary(channels, programmes, skipped = splitter.skipped + unreadable)
    }
}
