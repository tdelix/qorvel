package io.github.zimbrel.qorvel.core.overlay

/**
 * What the list of source [sourceId] is made with, among what a profile says for every source and for this one: what is not said for it is as in all of them, item by item.
 *
 * @param isAlone whether the household has no other source: the later of the two values then holds, a former version writing the common one alone.
 * @param endedAt when the source or the profile of a child was last merged: what was shown until then in spite of all is no more. Null for an adult's.
 */
class SourceParts(val sourceId: String, val isAlone: Boolean, private val endedAt: Hlc? = null) {
    /** The [fields] of the layout of a profile, or of one of its groups, as this source has them. */
    fun fieldsOf(fields: Map<String, OverlayField>): Map<String, OverlayField> = fields + NAMES.mapNotNull { name ->
        latest(fields[SourceField(name, sourceId).encode()], fields[name])?.let { name to it }
    }

    /** The positions of the groups, those of the source taking the place of the common ones: both are of one order. */
    fun positionsOf(fields: Map<String, OverlayField>): Map<ListItem, OrderPosition> = buildMap {
        putAll(io.github.zimbrel.qorvel.core.overlay.positionsOf(fields))
        fields.forEach { (field, own) ->
            val item = (ListItem.decode(field) as? InSource)?.takeIf { it.sourceId == sourceId && !it.isShown }?.item ?: return@forEach
            latest(own.takeIf { it.position() != null }, fields[item.encode()])?.position()?.let { put(item, it) }
        }
    }

    /** What holds in this list of the two [fields] called [name], for every source, and [own], for this one; cleared when neither says anything. */
    fun valueOf(name: String, own: String?, fields: Map<String, OverlayField>): OverlayValue = latest(own?.let(fields::get), fields[name])?.value ?: OverlayValue.Cleared

    /** What [own] says, or [common] when it says nothing. */
    private fun latest(own: OverlayField?, common: OverlayField?): OverlayField? = when {
        own == null || own.value == OverlayValue.Cleared -> common
        isAlone && common != null && common.hlc > own.hlc -> common
        else -> own
    }

    /** What is hidden in the list, of all that [standing] tells, each with the latest of its additions. */
    fun hiddenOf(standing: Map<ListItem, Hlc>): Set<ListItem> {
        val here = standing.keys.filterIsInstance<InSource>().filter { it.sourceId == sourceId }
        val hidden = here.filterNot { it.isShown }.mapTo(HashSet<ListItem>()) { it.item }
        val shownAt = here.filter { it.isShown }.groupBy { it.item.asOther() }.mapValues { (_, items) -> items.maxOf(standing::getValue) }
            .filterValues { endedAt == null || it > endedAt }
        // Of one clock value, it is the same gesture.
        standing.filterKeys { it !is InSource }.entries.groupBy { it.key.asOther() }.forEach { (item, its) ->
            val at = shownAt[item]
            if (at == null || its.any { it.value > at }) its.mapTo(hidden) { it.key }
        }
        return hidden
    }

    /**
     * Whether a group of the user is in the list, by its [fields] and its [channels] of any source. One without a channel is in those lists that something says it is in, and in all of them
     * when nothing does: it is there as long as it has a name, for nobody to look in vain for a group that they did not delete.
     */
    fun hasGroup(fields: Map<String, OverlayField>, channels: Collection<Channel>): Boolean {
        if (channels.any { it.sourceId == sourceId } || fields[SourceField(SHOWN_IN, sourceId).encode()]?.value == SAID) return true
        return channels.isEmpty() && sourcesShowing(fields).isEmpty()
    }

    companion object {
        /** What a source may have of its own, of a layout and of a group. */
        private val NAMES = listOf(RANKING, GROUP_MODE, NAME, POSITION)

        /**
         * The clock value under which the name of a group is to be cleared, when devices that did not know of one another each took it out of the list of a source; null as long as it may be
         * that nobody meant to delete it. [entries] is all that its set holds, what was removed included: a source whose channel was removed later than the group was taken out of its
         * list, or that it was never taken out of, still has it. A former version says nothing of a list whose last channel it removes.
         *
         * It comes from what they wrote: all those that find such a group write the same.
         */
        fun leftNowhereAt(fields: Map<String, OverlayField>, entries: Collection<OverlaySetEntry>): Hlc? {
            val shownIn = fields.values.mapNotNull { field -> sourceShownIn(field)?.takeIf { field.value != OverlayValue.Cleared }?.let { it to field } }.toMap()
            if (shownIn.size < 2 || shownIn.values.any { it.value != OverlayValue.Integer(0) }) return null
            val isInOne = entries.any { entry ->
                val channel = ListItem.decode(entry.element) as? Channel ?: return@any false
                val outAt = shownIn[channel.sourceId]?.hlc?.physicalMillis
                entry.removedAtMillis == null || outAt == null || entry.removedAtMillis > outAt
            }
            val last = shownIn.values.maxOf { it.hlc }
            return if (isInOne || last.counter == Int.MAX_VALUE) null else last.copy(counter = last.counter + 1)
        }

        /** The last place that any list gives a group of the user, by its [fields]; null without any that reads. */
        fun lastPlaceOf(fields: Map<String, OverlayField>): String? =
            fields.values.filter { it.field == POSITION || SourceField.of(ANY_GROUP, it.field)?.name == POSITION }.mapNotNull { it.position()?.key }.maxOrNull()

        private val ANY_GROUP = OverlayRecord.PersonalGroupMeta("", PersonalGroup(""))

        /** The sources whose list a group is said to be in by its [fields], whatever its channels. */
        fun sourcesShowing(fields: Map<String, OverlayField>): Set<String> = fields.values.filter { it.value == SAID }.mapNotNullTo(HashSet(), ::sourceShownIn)

        /** The source that [field] says something of the list of, null for any other field. */
        private fun sourceShownIn(field: OverlayField): String? = OverlayPath.decode(field.field).takeIf { it.size == 2 && it[0] == SHOWN_IN }?.get(1)
    }
}
