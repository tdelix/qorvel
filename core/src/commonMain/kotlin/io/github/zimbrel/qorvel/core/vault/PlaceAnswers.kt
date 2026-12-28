package io.github.zimbrel.qorvel.core.vault

/**
 * What was said of the devices of a vault. [without] lose their place, proposed or said. [along] are those of them that nothing was said of: whoever let them in, even by way of others,
 * loses its own. [confirmed] keep their place by the answer to a question about them alone, whoever loses its own. Of those of [without] that are [unsaid], the user said nothing yet: they are only
 * proposed to lose it.
 */
data class PlaceAnswers(
    val without: Set<String> = emptySet(),
    val along: Set<String> = emptySet(),
    val confirmed: Confirmed = emptyMap(),
    val unsaid: Set<String> = emptySet(),
) {
    /** Those of [members] that were let in, even by way of others, by one that loses its place or lost it since the user said so ([outSince]), whether they keep theirs or not. */
    fun takenAlong(members: List<VaultMember>, outSince: Set<String>): Set<String> = members.owedTo(outSince + (without - along - unsaid))

    /** This, once the user said whether [device] keeps its place. [doubts] are what is doubted of it: with any, it was asked about alone before it is kept. */
    fun answered(members: List<VaultMember>, outSince: Set<String>, device: String, isKept: Boolean, doubts: Set<Doubt>): PlaceAnswers {
        val said = PlaceAnswers(
            without = if (isKept) without - device else without + device,
            along = along - device,
            confirmed = if (isKept && doubts.isNotEmpty()) confirmed + (device to doubts) else confirmed - device,
            unsaid = unsaid - device,
        )
        if (isKept) {
            // Those that went with it alone keep their place again.
            val back = said.along - said.takenAlong(members, outSince)
            return said.copy(without = said.without - back, along = said.along - back)
        }
        // One that was asked about for another reason is to be asked about again: it does not go unsaid.
        val theirs = members.owedTo(setOf(device)) - said.without - said.confirmed.keys
        return said.copy(without = said.without + theirs, along = said.along + theirs)
    }
}
