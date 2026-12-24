package io.github.zimbrel.qorvel.core.overlay

/**
 * One set of the overlay as a device knows it, an observed-remove set: every addition of its elements, tombstones included. The
 * rules are those the tables of the app follow, for whoever holds the set in memory. Unchanging: every change gives another one.
 *
 * Not for the sets of the deleted sources and profiles, which have rules of their own: nothing is ever removed from them, a removal received is
 * ignored, and what the other sets hold of a deleted source or profile is to be dropped. [OverlayState] does that.
 */
class OverlaySet private constructor(val recordId: String, private val additions: Map<Addition, OverlaySetEntry>) {
    private data class Addition(val element: String, val tag: Hlc)

    constructor(recordId: String) : this(recordId, emptyMap())

    /** Every addition, tombstones included: what another device is to receive. */
    val entries: Set<OverlaySetEntry> get() = additions.values.toSet()

    /** The elements that are present: those one addition of which stands. */
    val elements: Set<String> get() = additions.values.filter { it.removedAtMillis == null }.mapTo(LinkedHashSet()) { it.element }

    /** With [element] added at [tag], a new addition even when it is there: it must hold against a removal of the former one. */
    fun added(element: String, tag: Hlc): OverlaySet = mergedWith(listOf(OverlaySetEntry(recordId, element, tag, removedAtMillis = null)))

    /** With every addition of [element] known here removed at [atMillis]; a tombstone already there keeps its date. */
    fun removed(element: String, atMillis: Long): OverlaySet =
        mergedWith(additions.values.filter { it.element == element && it.removedAtMillis == null }.map { it.copy(removedAtMillis = atMillis) })

    /**
     * With what another device knows, in any order and however often; a removal may come before its addition.
     *
     * @throws IllegalArgumentException if one of [entries] is of another set.
     */
    fun mergedWith(entries: Collection<OverlaySetEntry>): OverlaySet {
        val merged = additions.toMutableMap()
        entries.forEach { entry ->
            require(entry.recordId == recordId) { "An addition to another set" }
            val addition = Addition(entry.element, entry.tag)
            merged[addition] = merged[addition]?.mergedWith(entry) ?: entry
        }
        return OverlaySet(recordId, merged)
    }

    /** Without the additions, tombstones included, of the elements [isKept] refuses: those of a source or a profile that is deleted for good. */
    internal fun keeping(isKept: (String) -> Boolean): OverlaySet = OverlaySet(recordId, additions.filterKeys { isKept(it.element) })

    override fun equals(other: Any?) = other is OverlaySet && other.recordId == recordId && other.additions == additions
    override fun hashCode() = 31 * recordId.hashCode() + additions.hashCode()

    /** Never the elements: they say what the user watches. */
    override fun toString() = "OverlaySet(${additions.size} additions)"
}
