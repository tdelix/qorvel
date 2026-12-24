package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.device.RecentRemovals
import io.github.zimbrel.qorvel.core.overlay.Channel

/**
 * The channels that each profile took out of those it watched last, which this device alone knows, when sources and profiles are merged. To be made before
 * anything of the merge is written: afterwards the history no longer tells one side from another.
 */
internal class RecentOnes(private val database: QorvelDatabase, settings: DeviceSettingStore) {
    private val removals = RecentRemovals(settings)
    private val out = removals.all()

    /** When each profile last watched each channel. Nothing as long as nobody took any out: nothing else asks. */
    private val watched: Map<Pair<String, Channel>, Long> = if (out.isEmpty()) emptyMap() else database.profileQueries.selectAll().executeAsList()
        .flatMap { database.historyQueries.selectLatest(it.id, Long.MAX_VALUE).executeAsList() }.associate { (it.profile_id to Channel(it.source_id, it.channel_key)) to it.watched_at }

    /**
     * Once what was watched is where it goes, by [sourcesAfter] and [profilesAfter]: a channel is out where it is from now on, unless one of the sides that are
     * there together showed it. In doubt it is seen: to take it out again is one gesture.
     */
    fun follow(sourcesAfter: Map<String, String>, profilesAfter: Map<String, String>) {
        fun rows() = database.profileQueries.selectAll().executeAsList().flatMap { database.historyQueries.selectLatest(it.id, Long.MAX_VALUE).executeAsList() }.filter { it.channel_key == "b" }.map { "${it.profile_id} ${it.source_id} ${it.watched_at}" }
        trace += "FOLLOW sources=$sourcesAfter profiles=$profilesAfter\n   out=${out.filter { it.second.key == "b" }}\n   watched=${watched.filterKeys { it.second.key == "b" }}\n   now=${rows()}"
        if (out.isEmpty()) return
        val staying = sourcesAfter.values.toSet() to profilesAfter.values.toSet()
        (out + watched.keys).groupBy { (profile, channel) ->
            (profilesAfter[profile] ?: profile) to (sourcesAfter[channel.sourceId]?.let { Channel(it, channel.key) } ?: channel)
        }.filter { (place, sides) -> (place.second.sourceId in staying.first || place.first in staying.second) && sides.any { it in out } }.forEach { (place, sides) ->
            val (profileId, channel) = place
            val gone = sides - place
            gone.filter { it in out }.forEach { (profile, former) -> removals.remove(profile, listOf(former)) }
            if (isShown(place, gone)) removals.remove(profileId, listOf(channel)) else if (place !in out) removals.add(profileId, listOf(channel))
        }
    }

    private fun isShown(place: Pair<String, Channel>, gone: List<Pair<String, Channel>>): Boolean {
        if (gone.any { it !in out }) return true
        // With the date of one that goes, its line is a copy of that one: another device merged them, and told it before.
        if (place in watched && place !in out && gone.none { watched[it] == watched[place] }) return true
        val at = database.historyQueries.selectRow(place.first, place.second.sourceId, place.second.key).executeAsOneOrNull()?.watched_at ?: return false
        // Watched since, elsewhere.
        return at > (gone + place).maxOf { watched[it] ?: 0 }
    }
}

val trace = mutableListOf<String>()
