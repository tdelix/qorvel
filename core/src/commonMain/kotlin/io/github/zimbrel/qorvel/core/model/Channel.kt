package io.github.zimbrel.qorvel.core.model

/**
 * A playable live channel, as read from a source.
 *
 * [attributes] keeps every raw `key="value"` pair of the source line, so that
 * what comes later (country detection, catch-up) can read fields not modelled yet.
 *
 * [toString] leaves out [streamUrl], [logoUrl] and the attribute values: no stream or list
 * address may reach a log, and `catchup-source` is one.
 */
data class Channel(
    val name: String,
    val streamUrl: String,
    val group: String? = null,
    val tvgId: String? = null,
    val tvgName: String? = null,
    val logoUrl: String? = null,
    val country: String? = null,
    val language: String? = null,
    val attributes: Map<String, String> = emptyMap(),
) {
    override fun toString(): String =
        "Channel(name=$name, group=$group, tvgId=$tvgId, tvgName=$tvgName, country=$country, " +
            "language=$language, attributes=${attributes.keys})"
}
