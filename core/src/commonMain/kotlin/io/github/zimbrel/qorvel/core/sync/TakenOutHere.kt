package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.db.changes
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow

/**
 * The devices that the user took out of a vault from here, each with the ones it had let in that the user keeps. They are kept past the end of the app, and past the removal itself: whoever had one
 * of them may have let another one in, which may come to be known of later. All of it is to be called on the thread of the database, and what writes in a transaction.
 */
internal class TakenOutHere(database: QorvelDatabase, private val wall: Clock) {
    private val settings = database.deviceSettingQueries

    /** Now, then each time they may have changed. */
    val changes: Flow<Unit> = settings.selectByKey(KEY).changes()

    /** Those of [vault], named as in the list of its devices. */
    fun of(vault: String): Map<String, Set<String>> {
        val held = settings.selectByKey(KEY).executeAsOneOrNull()?.value_?.split(' ') ?: return emptyMap()
        if (held.first() != vault) return emptyMap()
        return held.drop(1).associate { one -> one.substringBefore(MARK) to one.substringAfter(MARK).split(BY).filterTo(LinkedHashSet()) { it.isNotEmpty() } }
    }

    /** Has the user be asked about those that [devices] had let in, but for those that are [kept]: that holds for [devices], and for those that the user was asked [about] besides. Whoever takes one out again is asked again. */
    fun note(vault: String, devices: Set<String>, kept: Set<String> = emptySet(), about: Set<String> = emptySet()) {
        val all = of(vault) + devices.associateWith { emptySet() }
        if (all.isNotEmpty()) keep(vault, all.mapValues { (device, former) -> if (device in devices || device in about) former + kept else former })
    }

    /** The same for those of [devices] that were not taken out from here yet: what was said of the others stays. */
    fun add(vault: String, devices: Set<String>, kept: Set<String>) {
        val former = of(vault)
        val all = (devices - former.keys).associateWith { kept } + former
        if (all != former) keep(vault, all)
    }

    /** Those of [devices] have their place, and the user does not want them out any more. */
    fun forget(vault: String, devices: Set<String>) {
        val former = of(vault)
        val all = former - devices
        if (all != former) keep(vault, all)
    }

    /** The user keeps [guests], those that each of these devices had let in. */
    fun answer(vault: String, guests: Map<String, Set<String>>) = keep(vault, of(vault).mapValues { (device, former) -> former + guests[device].orEmpty() })

    private fun keep(vault: String, all: Map<String, Set<String>>) =
        settings.replace(KEY, (listOf(vault) + all.map { (device, kept) -> "$device$MARK${kept.joinToString(BY)}" }).joinToString(" "), wall.now().toEpochMilliseconds())

    private companion object {
        /** With the ones that are to leave: what a device keeps beside its settings is told by what is before the colon. */
        const val KEY = "${PendingRemovals.KEY}:guests"
        const val MARK = ':'
        const val BY = ","
    }
}
