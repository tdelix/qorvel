package io.github.zimbrel.qorvel.core.db

/**
 * When each guide ends: half of the channels it had programmes for have none left from then on. Kept as the guide is imported, for what is over is
 * deleted since, and nothing else tells then a channel that ended from one that never had any. Within the context of the database.
 */
internal class GuideEnds(database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries
    private val guides = database.epgSourceQueries
    private val programmes = database.programmeQueries

    fun of(guideId: String): Long? = all()[guideId]

    /** Reads it for guide [guideId], just imported at [now]; a channel that is over already counts neither way. In a transaction. */
    fun keep(guideId: String, now: Long) {
        val ends = programmes.selectEnds(longest = ChannelGuide.OPEN_ENDED.inWholeMilliseconds, guide_id = guideId).executeAsList().filter { it > now }.sorted()
        val known = guides.selectAll().executeAsList().map { it.id }.toSet()
        val kept = all().filterKeys { it in known && it != guideId } + if (ends.isEmpty()) emptyMap() else mapOf(guideId to ends[(ends.size - 1) / 2])
        settings.replace(KEY, kept.entries.joinToString(" ") { "${it.key}=${it.value}" }, now)
    }

    private fun all(): Map<String, Long> = settings.selectByKey(KEY).executeAsOneOrNull()?.value_.orEmpty().split(' ').mapNotNull { one ->
        one.substringAfterLast('=', "").toLongOrNull()?.let { one.substringBeforeLast('=') to it }
    }.toMap()

    private companion object {
        const val KEY = "guide_ends"
    }
}
