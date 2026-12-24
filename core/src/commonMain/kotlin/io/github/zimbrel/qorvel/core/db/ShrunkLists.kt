package io.github.zimbrel.qorvel.core.db

import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Refuses, for a time, a list that lost more than half of its channels, or titles, since the one in place: a provider in trouble, or an
 * account that ended, answers now and then with next to nothing. It is believed once it has been so for [BELIEVED_AFTER], counted
 * from the first one, or at once when nothing tells that the two can be compared: a short list, or one read with another address,
 * other secrets or another key of the vault.
 *
 * To be called in the transaction that puts the list in place.
 *
 * @param key that in `device_setting` of when the list of a source was first seen so: never to change.
 */
internal class ShrunkLists(database: QorvelDatabase, private val key: (sourceId: String) -> String = { "list_shrunk:$it" }) {
    private val settings = database.deviceSettingQueries

    /** Whether to leave the list in place, of [known] channels or titles, that of [sourceId] read [at] that time having [count]. */
    fun refuses(sourceId: String, known: Long, count: Long, at: Instant): Boolean {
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

    companion object {
        /** Long enough for a trouble of the provider to pass; until then the source stays due, and its list is asked for again. */
        val BELIEVED_AFTER = 2.days

        /** Under that many, a list is taken as it comes. */
        private const val LONG_LIST = 100L
    }
}
