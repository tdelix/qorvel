package io.github.zimbrel.qorvel.core.db

import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Refuses, for a time, a list that lost more than half of its channels since the one in place: a provider in trouble, or an
 * account that ended, answers now and then with next to nothing. It is believed once it has been so for [BELIEVED_AFTER], counted
 * from the first one, or at once when nothing tells that the two can be compared: a short list, or one read with another address,
 * other secrets or another key of the vault.
 *
 * To be called in the transaction that puts the list in place.
 */
internal class ShrunkLists(database: QorvelDatabase) {
    private val channels = database.channelQueries
    private val settings = database.deviceSettingQueries

    /** Whether to leave the list in place, the one of [sourceId] read [at] that time having [count] channels. */
    fun refuses(sourceId: String, count: Long, at: Instant): Boolean {
        val known = channels.countKnown(sourceId).executeAsOne()
        if (known < LONG_LIST || count * 2 >= known) return false
        val since = settings.selectByKey(key(sourceId)).executeAsOneOrNull()?.value_?.toLongOrNull()?.let(Instant::fromEpochMilliseconds)
        // Dated later than now: the clock was ahead.
        if (since != null && since <= at) return at - since < BELIEVED_AFTER
        settings.replace(key(sourceId), at.toEpochMilliseconds().toString(), at.toEpochMilliseconds())
        return true
    }

    /** The list in place is the one of the provider: the next one that shrinks is the first. */
    fun forget(sourceId: String) {
        settings.deleteByKey(key(sourceId))
    }

    private fun key(sourceId: String) = "list_shrunk:$sourceId"

    companion object {
        /** Long enough for a trouble of the provider to pass; until then the source stays due, and its list is asked for again. */
        val BELIEVED_AFTER = 2.days

        /** Under that many channels, a list is taken as it comes. */
        private const val LONG_LIST = 100L
    }
}
