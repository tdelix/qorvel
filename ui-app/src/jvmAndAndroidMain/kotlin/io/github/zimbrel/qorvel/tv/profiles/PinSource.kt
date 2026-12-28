package io.github.zimbrel.qorvel.tv.profiles

import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import kotlin.time.Duration

/** How the PIN of a profile is tried. */
class PinSource(
    /** Null when it could not be looked at. */
    val attempt: suspend (Pin) -> PinAttempt?,
    /** How long none is taken, zero when one is. */
    val waitLeft: suspend () -> Duration,
    /** What to do once it is forgotten; null to say nothing of it. */
    val forgotten: ForgottenPin? = null,
)

/** The way past a PIN that nobody remembers. */
class ForgottenPin(
    /** As the profiles are when it is asked for; null when they could not be read. */
    val way: suspend () -> PinWay?,
    /** Leaves the child's profile in use for the adult's profile [PinWay.Leaving] told of, whose PIN was given. */
    val onLeave: (id: String, pass: PinPass) -> Unit,
)

/** Who gives a new PIN in place of a forgotten one. */
sealed interface PinWay {
    /** The profile in use, an adult's. */
    data object FromHere : PinWay

    /** Another adult's profile, to be used first. */
    data object FromAnother : PinWay

    /** One of [profiles], adults' ones: the child's profile in use is left for it with the PIN it has, [pin] asking for it. */
    class Leaving(val profiles: List<ViewerProfile>, val pin: (profileId: String) -> PinSource) : PinWay

    /** Nobody. */
    data object None : PinWay
}

/** The way past the forgotten PIN of [profileId], [current] being the one of [all] that is in use. */
fun wayPast(profileId: String, current: ViewerProfile?, all: List<ViewerProfile>, pin: (profileId: String) -> PinSource): PinWay {
    val others = all.filter { it.id != profileId && !it.isChild }
    return when {
        (current == null || current.isChild) && others.any { it.isWayOut } -> PinWay.Leaving(others.filter { it.isWayOut }, pin)
        // Its own PIN leaves it for an adult's that has none, unless it is the one forgotten.
        current != null && current.isChild && current.id == profileId -> PinWay.None
        current != null && current.id != profileId && !current.isChild -> PinWay.FromHere
        others.isNotEmpty() -> PinWay.FromAnother
        else -> PinWay.None
    }
}
