package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Sha256
import io.github.zimbrel.qorvel.core.crypto.toJson
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import kotlinx.io.Buffer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The channels of a source as other devices read them (`spec/sync/index-v1.md`): JSON, of which [digest] tells one list from another. */
internal class SourceIndex private constructor(val content: Buffer, val digest: String) {
    /** [order] is the position in the delivery of the provider, gaps included. */
    @Serializable
    private class Group(val key: String, val name: String, val order: Long, val adult: Boolean = false)

    /**
     * @property shown the name the lists show, absent when it is [name].
     * @property line what the qualities of one channel share, [rank] telling the best one, the lowest, and [quality] the mark shown.
     * @property guide the guide found for it, and [guideChannel] its channel there.
     */
    @Serializable
    private class Channel(
        val key: String,
        val order: Long,
        val name: String,
        val shown: String? = null,
        val group: String? = null,
        val number: Long? = null,
        val country: String? = null,
        val theme: String? = null,
        val adult: Boolean = false,
        val tvgId: String? = null,
        val line: String? = null,
        val rank: Long,
        val quality: String? = null,
        val guide: String? = null,
        val guideChannel: String? = null,
    )

    private class Writer {
        val content = Buffer()
        private val hash = Sha256()

        fun write(text: String) = text.encodeToByteArray().let {
            hash.update(it)
            content.write(it)
        }

        fun finish() = SourceIndex(content, hash.finish().toJson().content)
    }

    private class Rows(val groups: List<Group>, val channels: List<Channel>)

    companion object {
        private const val VERSION = 1

        /**
         * The list of [sourceId], as it is at one time; null when it was never imported, or while its channels are to be classified again. The same list gives
         * the same bytes on every device: when it was read, and by which one, is told elsewhere.
         */
        fun read(database: QorvelDatabase, sourceId: String): SourceIndex? {
            // Written once the database is let go of: a list may have tens of thousands of channels.
            val rows = database.transactionWithResult<Rows?> { rows(database, sourceId) } ?: return null
            val writer = Writer()
            writer.write("""{"version":$VERSION,"groups":${Json.encodeToString(rows.groups)},"channels":[""")
            rows.channels.forEachIndexed { index, channel -> writer.write((if (index == 0) "" else ",") + Json.encodeToString(channel)) }
            writer.write("]}")
            return writer.finish()
        }

        private fun rows(database: QorvelDatabase, sourceId: String): Rows? {
            val isImported = database.sourceQueries.selectById(sourceId).executeAsOneOrNull()?.last_refreshed_at != null
            if (!isImported || database.classificationDueQueries.selectBySource(sourceId).executeAsOneOrNull() != null) return null
            return Rows(
                database.providerGroupQueries.selectIndexed(sourceId) { key, name, order, adult -> Group(key, name, order, adult != 0L) }.executeAsList(),
                database.channelQueries.selectIndexed(sourceId) { key, order, name, shown, group, number, country, theme, adult, tvgId, line, rank, quality, guide, guideChannel ->
                    Channel(key, order, name, shown, group, number, country, theme, adult != 0L, tvgId, line, rank, quality, guide, guideChannel)
                }.executeAsList(),
            )
        }
    }
}
