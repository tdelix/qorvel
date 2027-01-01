package io.github.zimbrel.qorvel.core.vault

/**
 * What the user said of the devices [shown] of [vault] by a try that came to nothing: those of [leaving] were to lose their place, and the storage may refuse them already. Some of
 * these may be out since by the hand of somebody else, and are not in [shown] then. [confirmed] are those that were kept by the answer to a question about them alone, and
 * [along] those of [leaving] that nothing was said of: they were only proposed to leave, or were to go with whoever let them in and stay when that one does.
 */
data class PlacesChosen(val vault: String, val shown: Set<String>, val leaving: Set<String>, val confirmed: Confirmed = emptyMap(), val along: Set<String> = emptySet()) {
    /** Those of [devices] of [vault] that are to lose their place by the next try as well, unless the user says otherwise. Another vault may have the same devices. */
    fun leavingAmong(vault: String, devices: Set<String>): Set<String> = if (vault == this.vault) devices.filterTo(LinkedHashSet()) { it in leaving } else emptySet()

    /** Those of them that need no other answer where nothing is proposed: none once a device came or went, as the user looked at other ones. */
    fun answeredAmong(vault: String, devices: Set<String>): Set<String> = if (devices == shown) leavingAmong(vault, devices) else emptySet()

    /** Those of [leaving] that somebody else took out since, as [members] of [vault] tells: they are as the ones that leave for whoever they let in. */
    fun outSince(vault: String, members: List<VaultMember>): Set<String> = if (vault == this.vault) members.filter { !it.isActive && it.id in leaving }.mapTo(LinkedHashSet()) { it.id } else emptySet()

    /** Those of [devices] of [vault] that owe their place, even by way of others, to one that the user took out, and that were not said to keep it: [members] tells who let them in. */
    fun cameByAmong(vault: String, devices: Set<String>, members: List<VaultMember>): Set<String> = if (vault == this.vault) (members.owedTo(leaving - along) intersect devices) - confirmed.of(Doubt.GUEST) else emptySet()

    /** This once the user keeps [devices], whatever was said of them; null when none of them was to leave. */
    fun keeping(devices: Set<String>): PlacesChosen? = if (leaving.none { it in devices }) null else copy(leaving = leaving - devices, along = along - devices)

    /** This once the user takes [devices] out, whatever was said of them; null when nothing was. A yes about a guest was about those that were to leave then: it says nothing of another one. */
    internal fun without(devices: Set<String>): PlacesChosen? {
        val out = devices intersect shown
        return if (out.isEmpty()) null else copy(
            leaving = leaving + out,
            confirmed = (confirmed - out).let { kept -> if (leaving.containsAll(out)) kept else kept.mapValues { (_, doubts) -> doubts - Doubt.GUEST }.filterValues { it.isNotEmpty() } },
            along = along - out,
        )
    }
}

/**
 * What the user says of the devices [shown] of [vault] by one more try, for the next one to begin from: this is what was said by the last one, whichever vault it was of. One that was to
 * leave and is out since is not forgotten, for whoever it let in may come yet.
 */
internal fun PlacesChosen?.then(vault: String, shown: Set<String>, without: Set<String>, confirmed: Confirmed, along: Set<String>): PlacesChosen {
    val gone = this?.takeIf { it.vault == vault }?.leaving.orEmpty() - shown
    return PlacesChosen(vault, shown, without + gone, (confirmed - without).filterKeys(shown::contains), along intersect without)
}

/** Those of these that the user took out, [leaving] still or known to be out: whoever they let in is to be looked at, wherever they are. */
internal fun List<VaultMember>.wantedOut(leaving: Set<String>, takenOut: Set<String>): Set<String> = filter { it.id in leaving || !it.isActive && it.id in takenOut }.mapTo(LinkedHashSet()) { it.id }

/**
 * This, with what was said since of those that a device let in: by which ones the user keeps them is told by [takenOut], and a yes for one is none for another. One that was kept for each that the user
 * took out is confirmed, and one that was not is to be asked about again; one that the user took out as well is neither. [members] are those of [vault], and those [leaving] are to lose their place already.
 */
internal fun PlacesChosen?.answeredFor(vault: String, members: List<VaultMember>, leaving: Set<String>, takenOut: Map<String, Set<String>>): PlacesChosen? {
    val former = this?.takeIf { it.vault == vault }
    val before = former?.confirmed.orEmpty()
    val out = former?.let { it.leaving - it.along }.orEmpty() + members.wantedOut(leaving, takenOut.keys)
    val hosts = HashMap<String, MutableSet<String>>()
    for (host in out) for (guest in members.owedTo(setOf(host)) - out) hosts.getOrPut(guest, ::HashSet) += host
    val confirmed = before.toMutableMap()
    for ((guest, theirs) in hosts) {
        val doubts = before[guest].orEmpty()
        val isKept = theirs.all { host -> takenOut[host]?.contains(guest) ?: (Doubt.GUEST in doubts) }
        if (isKept) confirmed[guest] = doubts + Doubt.GUEST else if (Doubt.GUEST in doubts) confirmed[guest] = doubts - Doubt.GUEST
    }
    return if (confirmed == before) this else former?.copy(confirmed = confirmed) ?: PlacesChosen(vault, emptySet(), emptySet(), confirmed)
}
