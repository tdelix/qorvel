package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.ChildCreation
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow

/** What became of a profile to add. */
enum class ProfileCreation {
    MADE,
    FAILED,

    /** A child's alone: what it may be shown would win or lose against what the other devices say for the wrong time of this one. Nothing was written. */
    WRONG_CLOCK;

    val isMade: Boolean get() = this == MADE
}

fun ChildCreation.end(): ProfileCreation = when (this) {
    is ChildCreation.Created -> ProfileCreation.MADE
    ChildCreation.Locked -> ProfileCreation.FAILED
    ChildCreation.WrongClock -> ProfileCreation.WRONG_CLOCK
}

/**
 * What the profiles take from the app. Each change goes on whatever becomes of the screen, and ends with whether it was made: from a
 * child's profile, none is without its pass.
 */
class ProfilesSource(
    val all: Flow<List<ViewerProfile>>,
    /** A child's profile when it is given a PIN. */
    val create: (name: String, childPin: Pin?, pass: PinPass?) -> Deferred<ProfileCreation>,
    val rename: (id: String, name: String, pass: PinPass?) -> Deferred<Boolean>,
    /** Not for the one in use, whose screens are to be left first. */
    val delete: (id: String, passes: List<PinPass>) -> Deferred<Boolean>,
    /** Asks for the PIN of a profile. */
    val pin: (profileId: String) -> PinSource,
    /** Gives the profile in use its first one, with the pass that [pinToAsk] has asked for. */
    val createPin: (pin: Pin, passes: List<PinPass>) -> Deferred<PinPass?>,
    /** Gives a profile a PIN, whatever it had, with the same. */
    val setPin: (id: String, pin: Pin, passes: List<PinPass>) -> Deferred<Boolean>,
    /** Takes the PIN of a profile away, with its pass. */
    val clearPin: (id: String, pass: PinPass?) -> Deferred<Boolean>,
    /** Sets the highest age of the programmes of a profile that has a PIN, or none. */
    val cap: (id: String, years: Int?, pass: PinPass?) -> Deferred<Boolean>,
)

/** What was asked of the profiles. */
sealed interface Wanted {
    data class Use(val id: String) : Wanted
    data class Rename(val profile: ViewerProfile) : Wanted
    data class Delete(val profile: ViewerProfile) : Wanted
    data class Add(val isChild: Boolean) : Wanted

    /** The adult channels, by the PIN of the profile in use, made first when it has none. */
    data object Adults : Wanted

    /** A PIN in place of any other; then [cap], which waits for it, or the same advice for the profiles of [advised]. */
    data class GivePin(val profile: ViewerProfile, val cap: Int? = null, val advised: List<ViewerProfile> = emptyList()) : Wanted
    data class ClearPin(val profile: ViewerProfile) : Wanted
    data class Cap(val profile: ViewerProfile) : Wanted

    /** A vault for this device, made here, joined or taken back. The page of the vault asks for it, and no other. */
    data object EnterVault : Wanted
}
