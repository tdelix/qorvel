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
}

/**
 * What the user says of the devices [shown] of [vault] by one more try, for the next one to begin from: this is what was said by the last one, whichever vault it was of. One that was to
 * leave and is out since is not forgotten, for whoever it let in may come yet.
 */
internal fun PlacesChosen?.then(vault: String, shown: Set<String>, without: Set<String>, confirmed: Confirmed, along: Set<String>): PlacesChosen {
    val gone = this?.takeIf { it.vault == vault }?.leaving.orEmpty() - shown
    return PlacesChosen(vault, shown, without + gone, (confirmed - without).filterKeys(shown::contains), along intersect without)
}
