package io.github.zimbrel.qorvel.core.sources

import kotlin.time.Duration

/**
 * What a provider tells of one movie beyond its catalogue, each null when it does not. [summary] is its text as it is: plain text, whatever
 * it looks like.
 */
data class MovieDetails(val summary: String?, val duration: Duration?, val year: Int?) {
    companion object {
        val NONE = MovieDetails(summary = null, duration = null, year = null)
    }
}
