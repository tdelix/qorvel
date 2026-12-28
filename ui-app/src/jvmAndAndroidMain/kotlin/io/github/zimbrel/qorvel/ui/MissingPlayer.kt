package io.github.zimbrel.qorvel.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_error_no_player
import io.github.zimbrel.qorvel.resources.live_error_old_player
import io.github.zimbrel.qorvel.resources.live_error_unusable_player
import org.jetbrains.compose.resources.stringResource

/** Why the app has nothing to play with, for the user to do something of it. */
sealed interface MissingPlayer {
    /** The library of the player is not there: it comes [inPackage]. */
    data class Absent(val inPackage: String) : MissingPlayer

    /** The system has one that is too old. */
    data object TooOld : MissingPlayer

    /** It has one, or may have, that does not start: no package is known to lack. */
    data object Unusable : MissingPlayer
}

/** Null where nothing is missing. */
val LocalMissingPlayer = staticCompositionLocalOf<MissingPlayer?> { null }

/** What stands in the place of why a channel or a movie fails, and of what may be done of it, while there is nothing to play it with; else null. */
@Composable
internal fun missingPlayerText(): String? = when (val missing = LocalMissingPlayer.current) {
    null -> null
    is MissingPlayer.Absent -> stringResource(Res.string.live_error_no_player, missing.inPackage)
    MissingPlayer.TooOld -> stringResource(Res.string.live_error_old_player)
    MissingPlayer.Unusable -> stringResource(Res.string.live_error_unusable_player)
}
