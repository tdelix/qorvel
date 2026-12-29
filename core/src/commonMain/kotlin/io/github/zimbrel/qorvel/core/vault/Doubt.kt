package io.github.zimbrel.qorvel.core.vault

/** Why the user is asked, by its name, whether a device keeps its place. */
enum class Doubt {
    /** It lost its place already, as this device knew. */
    RETURNING,

    /** It took this device out. */
    REMOVER,

    /** It was let in, even by way of others, by the one that took this device out. */
    SUSPECT,

    /** It was let in, even by way of others, by one that the user took out. */
    GUEST,

    /** It let in the one that took this device out. */
    LET_IN_BY,
}

/** Those that keep their place by the answer to a question about them alone, with all that the user was told is doubted of each then: the answer is worth nothing for another [Doubt]. */
typealias Confirmed = Map<String, Set<Doubt>>

/** Those of them that the user was asked about for this [doubt]. */
fun Confirmed.of(doubt: Doubt): Set<String> = filterValues { doubt in it }.keys
