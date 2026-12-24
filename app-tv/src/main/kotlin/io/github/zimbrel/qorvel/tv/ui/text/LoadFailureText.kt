package io.github.zimbrel.qorvel.tv.ui.text

import android.database.sqlite.SQLiteDatabaseCorruptException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.core.sources.EntryError
import io.github.zimbrel.qorvel.core.sources.InvalidEntry
import io.github.zimbrel.qorvel.core.sources.m3u.M3uException
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_error_in_use
import io.github.zimbrel.qorvel.resources.load_error_account_disabled
import io.github.zimbrel.qorvel.resources.load_error_account_expired
import io.github.zimbrel.qorvel.resources.load_error_account_refused
import io.github.zimbrel.qorvel.resources.load_error_answer
import io.github.zimbrel.qorvel.resources.load_error_empty
import io.github.zimbrel.qorvel.resources.load_error_http_status
import io.github.zimbrel.qorvel.resources.load_error_invalid_address
import io.github.zimbrel.qorvel.resources.load_error_network
import io.github.zimbrel.qorvel.resources.load_error_other
import io.github.zimbrel.qorvel.resources.load_error_portal_refused
import io.github.zimbrel.qorvel.resources.load_error_redirect
import io.github.zimbrel.qorvel.resources.load_error_space
import io.github.zimbrel.qorvel.resources.live_error_stuck_direct
import io.github.zimbrel.qorvel.resources.load_error_still_open
import io.github.zimbrel.qorvel.resources.load_error_timeout
import io.github.zimbrel.qorvel.resources.load_error_too_large
import io.github.zimbrel.qorvel.resources.load_error_unavailable
import io.github.zimbrel.qorvel.resources.refresh_address
import io.github.zimbrel.qorvel.resources.refresh_guide_empty
import io.github.zimbrel.qorvel.resources.refresh_guide_space
import io.github.zimbrel.qorvel.resources.refresh_guide_truncated
import io.github.zimbrel.qorvel.resources.refresh_not_a_guide
import io.github.zimbrel.qorvel.resources.refresh_other
import io.github.zimbrel.qorvel.resources.refresh_refused
import io.github.zimbrel.qorvel.resources.refresh_server
import io.github.zimbrel.qorvel.resources.refresh_unreachable
import io.github.zimbrel.qorvel.resources.source_error_credential
import io.github.zimbrel.qorvel.resources.source_error_mac
import io.github.zimbrel.qorvel.resources.source_error_missing
import io.github.zimbrel.qorvel.tv.player.StreamGate
import io.github.zimbrel.qorvel.tv.sources.ChannelUnavailable
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ResourceEnvironment
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.rememberResourceEnvironment

// Messages of a failed list load, built in a coroutine, outside the composition. A screen keeps the failure, never
// its message, and shows it by translatedMessage: the language follows the profile's.

/**
 * The text [message] gives for [about] in the language of the screen, read again when the language changes. It is there as soon
 * as what shows it, as that of `stringResource`, which waits for its text in the same way: otherwise a failure would be shown,
 * and read aloud, before its cause.
 */
@Composable
internal fun translatedMessage(about: Any, message: suspend (ResourceEnvironment) -> String): String {
    val environment = rememberResourceEnvironment()
    return remember(about, environment) { runBlocking { message(environment) } }
}

/** The list was read but held no channel. */
internal suspend fun emptyListMessage(environment: ResourceEnvironment): String =
    getString(environment, Res.string.load_error_empty)

/**
 * Translates [failure]. Only what is safe to show is quoted: a status code, the engine's exception class;
 * never an exception message, which may carry the address and its credentials.
 */
internal suspend fun loadFailureMessage(failure: Exception, environment: ResourceEnvironment): String = when (failure) {
    is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout ->
        getString(environment, Res.string.load_error_timeout)
    is NetException.HttpStatus -> getString(environment, Res.string.load_error_http_status, failure.code)
    is NetException.InvalidAddress -> getString(environment, Res.string.load_error_invalid_address)
    is NetException.TooManyRedirects, is NetException.CrossHostRedirect -> getString(environment, Res.string.load_error_redirect)
    is NetException.Transport -> getString(environment, Res.string.load_error_network, failure.kind)
    is XtreamException.AuthRefused -> getString(environment, Res.string.load_error_account_refused)
    is XtreamException.AccountExpired -> getString(environment, Res.string.load_error_account_expired)
    is XtreamException.AccountDisabled -> getString(environment, Res.string.load_error_account_disabled)
    is StalkerException.AuthRefused -> getString(environment, Res.string.load_error_portal_refused)
    is XtreamException.InvalidResponse, is StalkerException.InvalidResponse, is M3uException.Unreadable ->
        getString(environment, Res.string.load_error_answer)
    is M3uException.ListTooLarge, is StalkerException.TooManyPages -> getString(environment, Res.string.load_error_too_large)
    is M3uException.NoSpace -> getString(environment, Res.string.load_error_space)
    is XmltvException -> getString(environment, RefreshFailure.of(failure).guideText)
    is ChannelUnavailable -> getString(environment, Res.string.load_error_unavailable)
    is SQLiteDatabaseCorruptException -> getString(environment, Res.string.data_error_in_use)
    is InvalidEntry -> getString(environment, entryErrorText(failure.error))
    is StreamGate.StillOpenForGoodException -> getString(environment, Res.string.live_error_stuck_direct)
    is StreamGate.StillOpenException -> getString(environment, Res.string.load_error_still_open)
    is NetException.Unexpected -> getString(environment, Res.string.load_error_other, failure.kind)
    else -> getString(environment, Res.string.load_error_other, failure::class.simpleName.orEmpty())
}

/** Why a list could not be refreshed, as it was kept: what it was told then is not. */
internal val RefreshFailure.listText: StringResource
    get() = when (this) {
        RefreshFailure.UNREACHABLE -> Res.string.refresh_unreachable
        RefreshFailure.ADDRESS -> Res.string.refresh_address
        RefreshFailure.REFUSED -> Res.string.refresh_refused
        RefreshFailure.SERVER -> Res.string.refresh_server
        RefreshFailure.ACCOUNT_REFUSED -> Res.string.load_error_account_refused
        RefreshFailure.ACCOUNT_EXPIRED -> Res.string.load_error_account_expired
        RefreshFailure.ACCOUNT_DISABLED -> Res.string.load_error_account_disabled
        RefreshFailure.PORTAL_REFUSED -> Res.string.load_error_portal_refused
        RefreshFailure.ANSWER -> Res.string.load_error_answer
        RefreshFailure.EMPTY -> Res.string.load_error_empty
        RefreshFailure.TOO_LARGE -> Res.string.load_error_too_large
        RefreshFailure.NO_SPACE -> Res.string.load_error_space
        RefreshFailure.TRUNCATED, RefreshFailure.OTHER -> Res.string.refresh_other
    }

/** The same of a guide. */
internal val RefreshFailure.guideText: StringResource
    get() = when (this) {
        RefreshFailure.ANSWER -> Res.string.refresh_not_a_guide
        RefreshFailure.TRUNCATED -> Res.string.refresh_guide_truncated
        RefreshFailure.EMPTY -> Res.string.refresh_guide_empty
        RefreshFailure.NO_SPACE -> Res.string.refresh_guide_space
        else -> listText
    }

private fun entryErrorText(error: EntryError): StringResource = when (error) {
    EntryError.MISSING -> Res.string.source_error_missing
    EntryError.ADDRESS -> Res.string.load_error_invalid_address
    EntryError.MAC -> Res.string.source_error_mac
    EntryError.CREDENTIAL_IN_ADDRESS -> Res.string.source_error_credential
}
