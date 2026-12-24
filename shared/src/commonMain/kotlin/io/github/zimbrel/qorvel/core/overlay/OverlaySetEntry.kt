package io.github.zimbrel.qorvel.core.overlay

/**
 * One addition of [element] to a set of the overlay, known by its [tag], and its tombstone if it was removed. An element is
 * in the set as long as one of its additions stands, so that a removal only takes back the additions its device had seen.
 *
 * @property tag the clock of the addition, unique across devices (the set of the deleted sources aside, where nothing is removed).
 * @property removedAtMillis the time of the clock at the removal, `null` while the addition stands. It says how long the
 *   tombstone is kept, never whether the element is present.
 */
data class OverlaySetEntry(val recordId: String, val element: String, val tag: Hlc, val removedAtMillis: Long?) {
    init {
        require(removedAtMillis == null || removedAtMillis in 0..Hlc.MAX_PHYSICAL_MILLIS) { "Removal time out of range" }
    }

    /**
     * What the two states of this addition make together: removed as soon as one is, whichever came first, at the later of
     * two dates, so that no device drops the tombstone before the last removal it knows of has aged. The result depends on
     * neither the order of the states nor their repetition.
     *
     * @throws IllegalArgumentException if [other] is of another addition.
     */
    fun mergedWith(other: OverlaySetEntry): OverlaySetEntry {
        require(recordId == other.recordId && element == other.element && tag == other.tag) { "States of two different additions" }
        return copy(removedAtMillis = listOfNotNull(removedAtMillis, other.removedAtMillis).maxOrNull())
    }

    /**
     * The clock value a device that receives this is to go on from. A removal keeps its time alone: the highest counter stands for the
     * unknown one, so that the next write is later.
     */
    fun latestClock(): Hlc = maxOf(tag, removedAtMillis?.let { Hlc(it, Int.MAX_VALUE, "") } ?: tag)
}
