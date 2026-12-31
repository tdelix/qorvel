package io.github.zimbrel.qorvel.tv.live

import androidx.compose.runtime.Composable
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.ConnectionLimit
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_error_decoder
import io.github.zimbrel.qorvel.resources.live_error_ended
import io.github.zimbrel.qorvel.resources.live_error_format
import io.github.zimbrel.qorvel.resources.live_error_limit
import io.github.zimbrel.qorvel.resources.live_error_network
import io.github.zimbrel.qorvel.resources.live_error_refused
import io.github.zimbrel.qorvel.resources.live_error_replay
import io.github.zimbrel.qorvel.resources.live_error_stuck
import io.github.zimbrel.qorvel.resources.live_error_stuck_direct
import io.github.zimbrel.qorvel.tv.player.PlaybackError
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.ui.text.loadFailureMessage
import io.github.zimbrel.qorvel.tv.ui.text.translatedMessage
import org.jetbrains.compose.resources.stringResource

/** The text that says why a live channel does not play, or a programme of the past where [isReplay]. Neither the address nor the account is ever in it. */
@Composable
fun failureText(cause: LiveFailure, isReplay: Boolean): String = when (cause) {
    LiveFailure.Ended -> stringResource(if (isReplay) Res.string.live_error_replay else Res.string.live_error_ended)
    LiveFailure.Stalled -> stringResource(noAnswer(isReplay))
    LiveFailure.NoReplay -> stringResource(Res.string.live_error_replay)
    is LiveFailure.Stream -> stringResource(
        when (cause.error) {
            PlaybackError.FORMAT -> Res.string.live_error_format
            // It answered: a refusal, not a silence.
            PlaybackError.NETWORK -> if (cause.httpStatus != null && !isReplay) Res.string.live_error_refused else noAnswer(isReplay)
            PlaybackError.LIMIT_REACHED -> Res.string.live_error_limit
            PlaybackError.DECODER -> Res.string.live_error_decoder
            PlaybackError.STUCK -> Res.string.live_error_stuck
            PlaybackError.STUCK_FOR_GOOD -> Res.string.live_error_stuck_direct
        },
    )
    // The texts of the network failures speak of the list.
    is LiveFailure.Address -> when (val failure = cause.failure) {
        is NetException -> stringResource(
            when {
                failure.isLimitReached() -> Res.string.live_error_limit
                failure is NetException.HttpStatus && !isReplay -> Res.string.live_error_refused
                else -> noAnswer(isReplay)
            },
        )
        is StreamGate.StillOpenForGoodException -> stringResource(Res.string.live_error_stuck_direct)
        is StreamGate.StillOpenException -> stringResource(noAnswer(isReplay))
        else -> translatedMessage(failure) { environment -> loadFailureMessage(failure, environment) }
    }
}

/** The status the server answered the stream, or the address of a portal, with. */
fun LiveFailure.httpStatus(): Int? = when (this) {
    is LiveFailure.Stream -> httpStatus
    is LiveFailure.Address -> (failure as? NetException.HttpStatus)?.code
    LiveFailure.Ended, LiveFailure.Stalled, LiveFailure.NoReplay -> null
}

/** Whether the provider refuses a connection beside the one in use: nothing the viewer does at once helps, only trying again later. */
fun LiveFailure.isLimitReached(): Boolean = this is LiveFailure.Stream && error == PlaybackError.LIMIT_REACHED || httpStatus()?.let(ConnectionLimit::isReached) == true

/** The address of a replay leads nowhere once it left the archive. */
private fun noAnswer(isReplay: Boolean) = if (isReplay) Res.string.live_error_replay else Res.string.live_error_network

/** A portal refuses one connection too many as it is asked for the address. */
private fun NetException.isLimitReached() = this is NetException.HttpStatus && ConnectionLimit.isReached(code)
