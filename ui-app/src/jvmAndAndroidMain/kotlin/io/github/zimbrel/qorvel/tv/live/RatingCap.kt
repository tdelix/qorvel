package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.classify.RatedProgramme
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import kotlinx.coroutines.flow.Flow

/** The rating cap of a profile, and what the live screen needs to hold to it. */
class RatingCap(
    val profileId: String,
    /** The highest age allowed. */
    val age: Int,
    /** What a channel shows, or showed in a replay, then each time another programme starts there. */
    val rated: (channel: Channel, replay: LiveReplay?) -> Flow<RatedProgramme>,
    /** Asks for the PIN of the profile. */
    val pin: PinSource,
)
