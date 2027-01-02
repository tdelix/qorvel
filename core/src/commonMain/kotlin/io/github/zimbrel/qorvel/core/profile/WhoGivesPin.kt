package io.github.zimbrel.qorvel.core.profile

import kotlin.concurrent.Volatile

/**
 * The profiles of which one PIN is to be given before [target] gets one, its first or another in place of the one it has: none when it is given freely, null when [current], the
 * one in use, gives it none. [target] is one of [all].
 *
 * An adult's asks for its own, or for that of any other adult's: the former may be forgotten. Its first one does as well, as soon as another adult's has one: whoever made it freely would then
 * give that one a new PIN with it, and open it. A child's PIN gives an adult's none. A child's is given another one from any adult's profile, with the PIN of that one if it has one, or from
 * itself with its own.
 */
fun whoGivesPin(target: ViewerProfile, current: ViewerProfile?, all: List<ViewerProfile>): List<ViewerProfile>? = when {
    current == null || (current.isChild && current.id != target.id) -> null
    target.isChild -> listOf(current).filter { it.hasPin }
    else -> listOf(target).filter { it.hasPin } + all.filter { it.id != target.id && it.isWayOut }
}

/** Whether [passes] are enough for [target] to be given a PIN, as [whoGivesPin] says. */
internal fun isPinGivenBy(passes: List<PinPass>, target: ViewerProfile, current: ViewerProfile?, all: List<ViewerProfile>): Boolean {
    val givers = whoGivesPin(target, current, all) ?: return false
    return givers.isEmpty() || givers.any { giver -> passes.any { it.profileId == giver.id } }
}

/**
 * The profiles of which one PIN is to be given before a vault comes to this device, made here, joined or taken back, and before its words change: every adult's that has one. The 24 words stand for
 * a forgotten PIN ([WordsPass]): whoever brings in a vault whose words they know could give those adults another one. None when it is free, as on a new device.
 */
fun whoGivesVault(all: List<ViewerProfile>): List<ViewerProfile> = all.filter { it.isWayOut }

/** Whether [passes] are enough for that, as [whoGivesVault] says. */
internal fun isVaultGivenBy(passes: List<PinPass>, all: List<ViewerProfile>): Boolean =
    whoGivesVault(all).let { givers -> givers.isEmpty() || givers.any { giver -> passes.any { it.profileId == giver.id } } }

/**
 * That the 24 words of the vault were given for the forgotten PIN of [profileId], and for nothing else: it opens no profile, and leaves none. It gives one new PIN, once. Nothing makes one but the
 * check of the words, and it is no data class: a copy would be for another profile, or good again.
 *
 * [vault], [sealingKey] and [signingKey] are what the words were found to be those of: public, all three.
 */
class WordsPass internal constructor(internal val profileId: String, private val vault: ByteArray, private val sealingKey: ByteArray, private val signingKey: ByteArray) {
    /** It gave its PIN. In the transaction that writes it. */
    @Volatile
    internal var isUsed = false

    /** Whether the vault is still that one, and its words the same. */
    internal fun isOf(vault: ByteArray, sealingKey: ByteArray, signingKey: ByteArray) =
        this.vault.contentEquals(vault) && this.sealingKey.contentEquals(sealingKey) && this.signingKey.contentEquals(signingKey)

    override fun toString(): String = "WordsPass(hidden)"
}

/**
 * Whether the words of the vault, by [words], are enough for [target] to be given another PIN in place of the one it has, whoever is there: a child too, who knows none of them. [areInForce] tells
 * that they are those of the vault of this device still.
 */
internal fun isPinGivenBy(words: WordsPass, target: ViewerProfile, areInForce: Boolean): Boolean = areInForce && !words.isUsed && target.hasPin && words.profileId == target.id
