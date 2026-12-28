package io.github.zimbrel.qorvel.core.net

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Settings shared by every request of a [NetClient].
 *
 * [readTimeout] bounds the silence between two packets; [requestTimeout] bounds a whole request,
 * body included, so that a server trickling bytes cannot hold a refresh forever.
 */
data class NetConfig(
    val appVersion: String,
    val connectTimeout: Duration = DEFAULT_TIMEOUT,
    val readTimeout: Duration = DEFAULT_TIMEOUT,
    val requestTimeout: Duration = DEFAULT_REQUEST_TIMEOUT,
) {
    /** User-Agent sent when a request does not set its own. */
    val userAgent: String get() = "QorveL/$appVersion"

    private companion object {
        val DEFAULT_TIMEOUT = 20.seconds

        // Room for a 100 MB guide on a slow box line; a refresh is retried later anyway.
        val DEFAULT_REQUEST_TIMEOUT = 10.minutes
    }
}
