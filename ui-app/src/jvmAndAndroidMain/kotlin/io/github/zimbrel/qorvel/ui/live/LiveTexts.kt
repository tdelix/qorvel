package io.github.zimbrel.qorvel.ui.live

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_error_decoder
import io.github.zimbrel.qorvel.resources.live_error_ended
import io.github.zimbrel.qorvel.resources.live_error_format
import io.github.zimbrel.qorvel.resources.live_error_limit
import io.github.zimbrel.qorvel.resources.live_error_network
import io.github.zimbrel.qorvel.resources.live_error_refused
import io.github.zimbrel.qorvel.tv.live.LiveFailure
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import org.jetbrains.compose.resources.StringResource

/** Whether the provider refuses a connection beside the one in use: nothing the viewer does at once helps, only trying again later. */
fun LiveFailure.isLimitReached(): Boolean = when (this) {
    is LiveFailure.Stream -> error == PlaybackError.LIMIT_REACHED || httpStatus?.let(io.github.zimbrel.qorvel.core.sources.ConnectionLimit::isReached) == true
    is LiveFailure.Address -> (failure as? NetException.HttpStatus)?.let { io.github.zimbrel.qorvel.core.sources.ConnectionLimit.isReached(it.code) } == true
    else -> false
}

/** The text that says why a live channel does not play; the replays have theirs with the screens of the past. */
fun LiveFailure.text(): StringResource = when (this) {
    LiveFailure.Ended -> Res.string.live_error_ended
    LiveFailure.Stalled, LiveFailure.NoReplay -> Res.string.live_error_network
    is LiveFailure.Stream -> when (error) {
        PlaybackError.FORMAT -> Res.string.live_error_format
        PlaybackError.NETWORK -> if (httpStatus != null) Res.string.live_error_refused else Res.string.live_error_network
        PlaybackError.LIMIT_REACHED -> Res.string.live_error_limit
        PlaybackError.DECODER -> Res.string.live_error_decoder
    }
    is LiveFailure.Address -> when {
        isLimitReached() -> Res.string.live_error_limit
        failure is NetException.HttpStatus -> Res.string.live_error_refused
        else -> Res.string.live_error_network
    }
}

/** What a failed channel offers: to try again, to go to the next channel, or only to try again where another connection is refused. */
data class FailureChoices(val retry: Boolean, val next: Boolean)

fun LiveFailure.choices(): FailureChoices = FailureChoices(retry = true, next = !isLimitReached())
