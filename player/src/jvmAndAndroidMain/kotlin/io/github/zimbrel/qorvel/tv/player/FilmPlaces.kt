package io.github.zimbrel.qorvel.tv.player

/**
 * Where the pictures of a film that plays are in its file: those that were loaded, from its beginning on without a gap, then all of them once
 * its index is read. What is loaded is told on one thread, and asked for on others.
 */
internal class FilmPlaces {
    /** Pictures to start from, in microseconds, and where they are; together they lead anywhere up to [untilUs]. */
    class Known(val timesUs: LongArray, val places: LongArray, val untilUs: Long) {
        init {
            require(timesUs.size == places.size)
        }

        /** Of the whole film, nothing being left to be learnt. */
        val isWhole: Boolean get() = untilUs == Long.MAX_VALUE
    }

    private var timesUs = LongArray(ROOM)
    private var places = LongArray(ROOM)
    private var count = 0

    /** Negative until anything is known. */
    private var untilUs = -1L

    /** Whether something was learnt since [restore], or since the beginning. */
    private var isNews = false

    /** Its index is of no use: nobody is to be sent further than what was loaded. */
    @get:Synchronized
    var isIndexBad = false
        private set

    @get:Synchronized
    val isWhole: Boolean get() = untilUs == Long.MAX_VALUE

    @Synchronized
    fun leadsTo(timeUs: Long): Boolean = count > 0 && timeUs <= untilUs

    /** The last place to start from up to [timeUs], or the first one; null when nothing is known. */
    @Synchronized
    fun before(timeUs: Long): Long? {
        if (count == 0) return null
        val found = timesUs.binarySearch(timeUs, 0, count)
        return places[if (found >= 0) found else (-found - 2).coerceAtLeast(0)]
    }

    /** A picture of [timeUs] was loaded, which is at [place]; null for one that is not to be started from. */
    @Synchronized
    fun loaded(timeUs: Long, place: Long?) {
        if (isWhole) return
        // Several to start from may be in one place, and what is loaded again after a move back is known.
        if (place != null && (count == 0 || timeUs > timesUs[count - 1] && place > places[count - 1]) && count < MOST) {
            if (count == timesUs.size) {
                timesUs = timesUs.copyOf(count * 2)
                places = places.copyOf(count * 2)
            }
            timesUs[count] = timeUs
            places[count] = place
            count++
            isNews = true
        }
        if (count in 1 until MOST && timeUs > untilUs) untilUs = timeUs
    }

    /** The index is read: these are all of them, in any order. False when there is nothing in it. */
    @Synchronized
    fun indexed(entries: List<Pair<Long, Long>>): Boolean {
        if (entries.isEmpty()) return false
        val sorted = entries.sortedBy { it.first }
        timesUs = LongArray(sorted.size) { sorted[it].first }
        places = LongArray(sorted.size) { sorted[it].second }
        count = sorted.size
        untilUs = Long.MAX_VALUE
        isNews = true
        return true
    }

    @Synchronized
    fun indexIsBad() {
        isIndexBad = true
    }

    /** What was kept of an earlier play of the same file. */
    @Synchronized
    fun restore(known: Known) {
        count = known.timesUs.size
        timesUs = known.timesUs.copyOf(maxOf(count, ROOM))
        places = known.places.copyOf(maxOf(count, ROOM))
        untilUs = known.untilUs
        isNews = false
    }

    /** The file is another one. */
    @Synchronized
    fun forget() {
        count = 0
        untilUs = -1
        isNews = false
        isIndexBad = false
    }

    /** What is to be kept, null when nothing was learnt since the last time. */
    @Synchronized
    fun news(): Known? {
        if (!isNews || count == 0 || count > MOST) return null
        isNews = false
        return Known(timesUs.copyOf(count), places.copyOf(count), untilUs)
    }

    companion object {
        private const val ROOM = 64

        /** One every tenth of a second for two hours: past it, a film is started from what is known, and the rest asked of its index. */
        const val MOST = 1 shl 16
    }
}
