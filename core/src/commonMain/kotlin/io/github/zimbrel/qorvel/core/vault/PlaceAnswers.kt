package io.github.zimbrel.qorvel.core.vault

/**
 * What was said of the devices of a vault. [without] lose their place, proposed or said. [along] are those of them that nothing was said of: whoever let them in, even by way of others,
 * loses its own. [confirmed] keep their place by the answer to a question about them alone, whoever loses its own. Of those of [without] that are [unsaid], the user said nothing yet: they are only
 * proposed to lose it. [keptFor] tells by which ones that lose theirs each of [confirmed] came as it was kept: the yes is none for another one.
 */
data class PlaceAnswers(
    val without: Set<String> = emptySet(),
    val along: Set<String> = emptySet(),
    val confirmed: Confirmed = emptyMap(),
    val unsaid: Set<String> = emptySet(),
    val keptFor: Map<String, Set<String>> = emptyMap(),
) {
    /** Those of [members] that were let in, even by way of others, by one that loses its place or lost it since the user said so ([outSince]), whether they keep theirs or not. */
    fun takenAlong(members: List<VaultMember>, outSince: Set<String>): Set<String> = members.owedTo(takenOut(outSince))

    private fun takenOut(outSince: Set<String>) = outSince + (without - along - unsaid)

    /** This, once the user said whether [device] keeps its place. [doubts] are what is doubted of it: with any, it was asked about alone before it is kept. */
    fun answered(members: List<VaultMember>, outSince: Set<String>, device: String, isKept: Boolean, doubts: Set<Doubt>): PlaceAnswers {
        val said = PlaceAnswers(
            without = if (isKept) without - device else without + device,
            along = along - device,
            confirmed = if (isKept && doubts.isNotEmpty()) confirmed + (device to doubts) else confirmed - device,
            unsaid = unsaid - device,
        )
        if (isKept) {
            val hosts = said.takenOut(outSince).filterTo(LinkedHashSet()) { device in members.owedTo(setOf(it)) }
            // Those that went with it alone keep their place again.
            val back = said.along - said.takenAlong(members, outSince)
            return said.copy(without = said.without - back, along = said.along - back, keptFor = if (Doubt.GUEST !in doubts) keptFor else keptFor + (device to keptFor[device].orEmpty() + hosts))
        }
        // One that was asked about, for another reason or for another one that let it in, is to be asked about again: it does not go unsaid.
        val (asked, theirs) = (members.owedTo(setOf(device)) - said.without).partition { it in said.confirmed }
        val again = asked.filter { device !in keptFor[it].orEmpty() }
        return said.copy(
            without = said.without + theirs,
            along = said.along + theirs,
            confirmed = said.confirmed.mapValues { (one, doubts) -> if (one in again) doubts - Doubt.GUEST else doubts },
            keptFor = keptFor - device,
        )
    }
}
