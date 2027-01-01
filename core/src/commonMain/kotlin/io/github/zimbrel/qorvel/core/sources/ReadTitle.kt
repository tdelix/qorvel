package io.github.zimbrel.qorvel.core.sources

/** A title of a catalogue as its provider lists it, a movie or a series: in memory only, for its poster address may carry the account. */
interface ReadTitle {
    val key: String
    val name: String

    /** Key of its [ReadCategory], null for a title without one. */
    val categoryKey: String?
    val posterUrl: String?
    val facts: TitleFacts
}
