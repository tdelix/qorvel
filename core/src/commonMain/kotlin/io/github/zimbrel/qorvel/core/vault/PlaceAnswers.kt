package io.github.zimbrel.qorvel.core.vault

/**
 * What was said of the devices of a vault. [without] lose their place, proposed or said. [along] are those of them that nothing was said of: whoever let them in, even by way of others,
 * loses its own. [confirmed] keep their place by the answer to a question about them alone, whoever loses its own. Of those of [without] that are [unsaid], the user said nothing yet.
 */
data class PlaceAnswers(
    val without: Set<String> = emptySet(),
    val along: Set<String> = emptySet(),
    val confirmed: Set<String> = emptySet(),
    val unsaid: Set<String> = emptySet(),
) {
    /** Those of [members] that were let in, even by way of others, by one that loses its place or lost it since the user said so ([outSince]), whether they keep theirs or not. */
    fun takenAlong(members: List<VaultMember>, outSince: Set<String>): Set<String> = members.owedTo(outSince + (without - along - unsaid))

    /** This, once the user said whether [device] keeps its place, [isConfirmed] when that was asked about it alone. */
    fun answered(members: List<VaultMember>, outSince: Set<String>, device: String, isKept: Boolean, isConfirmed: Boolean): PlaceAnswers {
        val said = PlaceAnswers(
            without = if (isKept) without - device else without + device,
            along = along - device,
            confirmed = if (isConfirmed) confirmed + device else confirmed - device,
            unsaid = unsaid - device,
        )
        if (isKept) {
            // Those that went with it alone keep their place again.
            val back = said.along - said.takenAlong(members, outSince)
            return said.copy(without = said.without - back, along = said.along - back)
        }
        val theirs = members.owedTo(setOf(device)) - said.without - said.confirmed
        return said.copy(without = said.without + theirs, along = said.along + theirs)
    }
}
