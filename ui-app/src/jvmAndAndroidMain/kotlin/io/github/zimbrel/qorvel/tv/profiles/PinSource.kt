package io.github.zimbrel.qorvel.tv.profiles

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.core.profile.WordsPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.pin_failed
import io.github.zimbrel.qorvel.resources.pin_forgotten_erase
import io.github.zimbrel.qorvel.resources.pin_forgotten_here
import io.github.zimbrel.qorvel.resources.pin_forgotten_leave
import io.github.zimbrel.qorvel.resources.pin_forgotten_other
import io.github.zimbrel.qorvel.resources.pin_forgotten_other_pin
import io.github.zimbrel.qorvel.resources.pin_forgotten_words
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_keys
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_part
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_removed
import io.github.zimbrel.qorvel.resources.pin_forgotten_words_unreadable
import kotlin.time.Duration
import org.jetbrains.compose.resources.StringResource

/** How the PIN of a profile is tried. */
class PinSource(
    /** Null when it could not be looked at. */
    val attempt: suspend (Pin) -> PinAttempt?,
    /** How long none is taken, zero when one is. */
    val waitLeft: suspend () -> Duration,
    /** What to do once it is forgotten; null to say nothing of it. */
    val forgotten: ForgottenPin? = null,
)

/** The PIN of [profile], to be asked for by [source]. */
class AskedPin(val profile: ViewerProfile, val source: PinSource)

/** The way past a PIN that nobody remembers. */
class ForgottenPin(
    /** As the profiles are when it is asked for; null when they could not be read. */
    val way: suspend () -> PinWay?,
    /** Whether the 24 words of the vault give a new one, whoever the [way] leads to; null when that could not be read. */
    val words: suspend () -> PinWords? = { PinWords.NoVault },
    /** Leaves the child's profile in use for the adult's profile [PinWay.Leaving] told of, whose PIN was given. */
    val onLeave: (id: String, pass: PinPass) -> Unit,
)

/** Who gives a new PIN in place of a forgotten one. */
sealed interface PinWay {
    /** The profile in use, an adult's. */
    data object FromHere : PinWay

    /** Another adult's profile, to be used first. */
    data object FromAnother : PinWay

    /** The same, but one that has a PIN alone: that of an adult's is replaced with it. */
    data object FromAnotherWithPin : PinWay

    /** One of [profiles], adults' ones: the child's profile in use is left for it with the PIN it has, [pin] asking for it. */
    class Leaving(val profiles: List<ViewerProfile>, val pin: (profileId: String) -> PinSource) : PinWay

    /** Nobody. */
    data object None : PinWay
}

/** The way past the forgotten PIN of [profileId], [current] being the one of [all] that is in use. */
fun wayPast(profileId: String, current: ViewerProfile?, all: List<ViewerProfile>, pin: (profileId: String) -> PinSource): PinWay {
    val others = all.filter { it.id != profileId && !it.isChild }
    val givers = others.filter { it.isWayOut }
    return when {
        (current == null || current.isChild) && givers.isNotEmpty() -> PinWay.Leaving(givers, pin)
        // Its own PIN leaves it for an adult's that has none, unless it is the one forgotten.
        current != null && current.isChild && current.id == profileId -> PinWay.None
        // As `whoGivesPin` says: an adult's without a PIN gives a child's another one, and no adult's.
        all.any { it.id == profileId && !it.isChild } -> when {
            givers.isEmpty() -> PinWay.None
            givers.any { it.id == current?.id } -> PinWay.FromHere
            else -> PinWay.FromAnotherWithPin
        }
        current != null && current.id != profileId && !current.isChild -> PinWay.FromHere
        others.isNotEmpty() -> PinWay.FromAnother
        else -> PinWay.None
    }
}

/** What the 24 words of the vault do for a forgotten PIN. */
sealed interface PinWords {
    /** There is no vault, and nothing to say of one. */
    data object NoVault : PinWords

    /** This device does not open its vault. */
    data object Unreadable : PinWords

    /** It does not keep keys at all as it is now, whatever becomes of the vault. */
    data object KeysNotKept : PinWords

    /** It lost its place there: the words may have changed since. */
    data object Removed : PinWords

    /** It has not read all that the others wrote. */
    data object InPart : PinWords

    /**
     * They give a new PIN to the one profile that they are asked for. [screen] asks for them, with whatever hides them, and gives what [setPin] takes, which says whether the PIN is kept: it opens
     * nothing else. Nothing of what was typed leaves it.
     */
    class Asked(val screen: @Composable (onRight: (WordsPass) -> Unit, onClose: () -> Unit) -> Unit, val setPin: suspend (Pin, WordsPass) -> Boolean) : PinWords
}

/** What comes once the words were chosen in place of a forgotten PIN. */
sealed interface WordsStep {
    /** They are asked for. */
    data object Words : WordsStep

    /** They were the right ones: the new PIN is asked for. */
    class NewPin(val pass: WordsPass) : WordsStep

    /** The PIN is kept: it is to be given as any other. */
    data object Saved : WordsStep
}

/** What is said of a forgotten PIN: that the data of the app are to be erased only where neither a profile nor the words of a vault may ever give another one. */
fun saidOfForgotten(way: PinWay?, words: PinWords?): List<StringResource> {
    val ofTheWay = when (way) {
        PinWay.FromHere -> Res.string.pin_forgotten_here
        PinWay.FromAnother -> Res.string.pin_forgotten_other
        PinWay.FromAnotherWithPin -> Res.string.pin_forgotten_other_pin
        is PinWay.Leaving -> Res.string.pin_forgotten_leave
        PinWay.None -> when (words) {
            PinWords.NoVault -> Res.string.pin_forgotten_erase
            null -> Res.string.pin_failed
            else -> null
        }
        null -> Res.string.pin_failed
    }
    val ofTheWords = when (words) {
        is PinWords.Asked -> Res.string.pin_forgotten_words
        PinWords.Unreadable -> Res.string.pin_forgotten_words_unreadable
        PinWords.KeysNotKept -> Res.string.pin_forgotten_words_keys
        PinWords.Removed -> Res.string.pin_forgotten_words_removed
        PinWords.InPart -> Res.string.pin_forgotten_words_part
        PinWords.NoVault, null -> null
    }
    return listOfNotNull(ofTheWay, ofTheWords)
}
