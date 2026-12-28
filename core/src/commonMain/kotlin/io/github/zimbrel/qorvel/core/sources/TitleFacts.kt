package io.github.zimbrel.qorvel.core.sources

import kotlin.time.Instant

/**
 * What a title can be sorted by, each null when its provider tells none that can be believed.
 *
 * @param addedAt when it came in the catalogue, or, for a series, when its provider last changed it.
 * @param rating out of ten, never zero: a title nobody rated has none.
 */
data class TitleFacts(val addedAt: Instant? = null, val year: Int? = null, val rating: Double? = null) {
    companion object {
        val NONE = TitleFacts()
    }
}
