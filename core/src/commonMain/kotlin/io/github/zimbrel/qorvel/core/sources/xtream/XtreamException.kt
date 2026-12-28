package io.github.zimbrel.qorvel.core.sources.xtream

import kotlin.time.Instant

/**
 * Typed failures of an Xtream account or answer. Messages are fixed: the provider's answers echo the
 * credentials, so none of their text is quoted and no cause is chained.
 */
sealed class XtreamException(message: String) : Exception(message) {

    /** The provider refused the credentials: `auth: 0`, or a 401 or 403 status from `player_api.php`. */
    class AuthRefused : XtreamException("account refused by the provider")

    /** The account expired: status `Expired`, or [expiresAt] already past. */
    class AccountExpired(val expiresAt: Instant?) : XtreamException("account expired")

    /** The account is neither active nor expired (`Banned`, `Disabled`). */
    class AccountDisabled : XtreamException("account disabled by the provider")

    /** The answer is not the JSON the API describes. */
    class InvalidResponse : XtreamException("invalid answer from the provider")

    /** The episodes of a series take more room than a small device has for them. */
    class SeriesTooLarge : XtreamException("series exceeds the size limit")
}
