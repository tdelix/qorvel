package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.net.NetException
import io.github.zimbrel.qorvel.core.sources.m3u.M3uException
import io.github.zimbrel.qorvel.core.sources.stalker.StalkerException
import io.github.zimbrel.qorvel.core.sources.xmltv.XmltvException
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamException

/** Why a refresh of a source or of a guide gave nothing: what is kept of it until the next one, hence stored by its name. Nothing of the address, nor of the answer. */
enum class RefreshFailure {
    /** The server was not reached, or did not answer in time. */
    UNREACHABLE,
    ADDRESS,

    /** The server answered that it would not give it. */
    REFUSED,

    /** The server answered that it is in trouble, or that there is nothing there. */
    SERVER,
    ACCOUNT_REFUSED,
    ACCOUNT_EXPIRED,
    ACCOUNT_DISABLED,
    PORTAL_REFUSED,

    /** The answer is not what was asked for. */
    ANSWER,

    /** The file ended before its end. */
    TRUNCATED,

    /** It held no channel, or a guide no programme. */
    EMPTY,
    TOO_LARGE,
    NO_SPACE,
    OTHER;

    companion object {
        fun of(failure: Exception): RefreshFailure = when (failure) {
            is NetException.ConnectTimeout, is NetException.ReadTimeout, is NetException.RequestTimeout, is NetException.Transport, is M3uException.FileUnavailable -> UNREACHABLE
            is NetException.InvalidAddress, is NetException.TooManyRedirects, is NetException.CrossHostRedirect -> ADDRESS
            is NetException.HttpStatus -> if (failure.code in REFUSALS) REFUSED else SERVER
            is NetException.Unexpected, is NetException.Resting, is NetException.Behind, is NetException.Withheld -> OTHER
            is XtreamException.AuthRefused -> ACCOUNT_REFUSED
            is XtreamException.AccountExpired -> ACCOUNT_EXPIRED
            is XtreamException.AccountDisabled -> ACCOUNT_DISABLED
            is StalkerException.AuthRefused -> PORTAL_REFUSED
            is XtreamException.InvalidResponse, is StalkerException.InvalidResponse, is XmltvException.NotXmltv,
            is M3uException.Unreadable, is M3uException.FileDamaged -> ANSWER
            is XmltvException.Truncated -> TRUNCATED
            is M3uException.ListTooLarge, is StalkerException.TooManyPages -> TOO_LARGE
            is M3uException.NoSpace, is XmltvException.NoSpace -> NO_SPACE
            else -> OTHER
        }

        private val REFUSALS = listOf(401, 402, 403)
    }
}
