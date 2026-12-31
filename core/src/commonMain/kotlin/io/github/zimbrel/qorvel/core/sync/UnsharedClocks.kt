package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.QorvelDatabase
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.HlcResult
import io.github.zimbrel.qorvel.core.overlay.HlcStep

/**
 * The clock values that no other device knows: those above the highest one that was received or given to somebody. What was written here while the clock
 * of the device was ahead has such values, and would win over the whole household for as long as it was ahead: once the time is right again, and before
 * anything of it is told, they are brought back to it. Every call is to run in a transaction of its caller.
 */
internal class UnsharedClocks(private val database: QorvelDatabase) {
    private val settings = database.deviceSettingQueries
    private val fields = database.overlayFieldQueries
    private val sets = database.overlaySetQueries

    /** The highest clock value that somebody else may know, null when there is none. */
    fun shared(): Hlc? = settings.selectByKey(KEY).executeAsOneOrNull()?.let { checkNotNull(Hlc.decode(it.value_)) { "Unreadable shared HLC in device_setting" } }

    /** Notes that somebody else knows [hlc]. */
    fun noteShared(hlc: Hlc) {
        if (shared()?.let { it >= hlc } != true) settings.replace(KEY, hlc.encode(), hlc.physicalMillis)
    }

    /** The same of all that this device holds, a backup being made of it. */
    fun noteAllShared() {
        val last = listOfNotNull(fields.selectLatestTime().executeAsOne().latest, sets.selectLatestRemoval().executeAsOne().latest).maxOrNull()?.let { Hlc(it, Int.MAX_VALUE, "") }
        listOfNotNull(last, sets.selectLatestTag().executeAsOne().latest?.let(Hlc::decode)).maxOrNull()?.let(::noteShared)
    }

    /** Whether [hlc] is unknown to the others and later than [latestMillis]. */
    fun isAhead(hlc: Hlc, latestMillis: Long): Boolean = hlc.physicalMillis > latestMillis && shared().let { it == null || hlc > it }

    /**
     * Gives what [isAhead] values of [nowMillis] and after, issued by [deviceId], in the order they had: two writes that had one value still have. They
     * come after all that the others know. Returns the last value given, for the clock to go on from.
     */
    fun bringBack(nowMillis: Long, latestMillis: Long, deviceId: String): Hlc {
        val limit = Hlc(latestMillis, Int.MAX_VALUE, "")
        val shared = shared()
        val aheadFields = fields.selectAfter(latestMillis).executeAsList().map { it to Hlc(it.hlc_time, it.hlc_counter.toInt(), it.device_id) }.filter { (_, hlc) -> isAhead(hlc, latestMillis) }
        val aheadTags = sets.selectAfter(limit.encode()).executeAsList().mapNotNull { row -> Hlc.decode(row.tag)?.takeIf { isAhead(it, latestMillis) }?.let { row to it } }
        val before = listOfNotNull(
            shared,
            fields.selectLatestUntil(latestMillis) { time, counter, device -> Hlc(time, counter.toInt(), device) }.executeAsOneOrNull(),
            sets.selectLatestTagUntil(limit.encode()).executeAsOne().latest?.let(Hlc::decode),
        )
        var last = next(nowMillis, before, deviceId)
        val given = (aheadFields.map { it.second } + aheadTags.map { it.second }).distinct().sorted().associateWith {
            last.also { last = next(nowMillis, listOf(it), deviceId) }
        }
        aheadFields.forEach { (row, hlc) -> given.getValue(hlc).let { fields.updateClock(it.physicalMillis, it.counter.toLong(), it.deviceId, row.record_id, row.field_) } }
        aheadTags.forEach { (row, hlc) -> sets.updateTag(given.getValue(hlc).encode(), row.record_id, row.element, row.tag) }
        sets.bringRemovalsBack(last.physicalMillis, maxOf(latestMillis, shared?.physicalMillis ?: 0))
        return last
    }

    private fun next(nowMillis: Long, seen: List<Hlc>, deviceId: String) = (HlcStep.next(nowMillis, seen, deviceId) as? HlcResult.Issued)?.hlc ?: error("No clock value is left")

    internal companion object {
        const val KEY = "hlc_shared"
    }
}
