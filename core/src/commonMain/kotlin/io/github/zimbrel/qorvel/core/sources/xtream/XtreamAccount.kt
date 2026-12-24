package io.github.zimbrel.qorvel.core.sources.xtream

import kotlin.time.Instant

/**
 * The account state read from `user_info`, and the zone from `server_info`, without the credentials the answer echoes.
 * [expiresAt] is null for an account without an end date.
 */
data class XtreamAccount(
    val status: String?,
    val expiresAt: Instant?,
    val maxConnections: Int?,
    val activeConnections: Int?,
    /** IANA name of the time zone of the server; null when it tells none. */
    val serverTimeZone: String? = null,
    /** The known formats of `allowed_output_formats`; empty when it lists none. */
    val outputFormats: Set<XtreamStreamFormat> = emptySet(),
)
