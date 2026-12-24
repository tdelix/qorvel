package io.github.zimbrel.qorvel.core.secret

/**
 * Shape of a [SecretVault] key: `<sourceId>/<field>`, cut at the first `/`; neither part is empty.
 * The vault groups the fields of one source into one encrypted row of `source_secret`.
 * The keys of the device itself stand in the place of a source (`DevicePairStore`).
 * Messages never carry the key: a field name is harmless, but callers may misuse a key.
 */
object SecretKey {
    const val SEPARATOR = '/'

    /** The key of [field] of source [sourceId]. */
    fun of(sourceId: String, field: String): String {
        require(sourceId.isNotEmpty() && SEPARATOR !in sourceId) { "source id must be non-empty, without '$SEPARATOR'" }
        require(field.isNotEmpty()) { "field must be non-empty" }
        return "$sourceId$SEPARATOR$field"
    }

    /** The source part of [key]; fails when [key] is not of the `<sourceId>/<field>` shape. */
    fun sourceIdOf(key: String): String = split(key).first

    /** The field part of [key]; fails when [key] is not of the `<sourceId>/<field>` shape. */
    fun fieldOf(key: String): String = split(key).second

    private fun split(key: String): Pair<String, String> {
        val at = key.indexOf(SEPARATOR)
        require(at > 0 && at < key.length - 1) { "vault key must be <sourceId>$SEPARATOR<field>" }
        return key.substring(0, at) to key.substring(at + 1)
    }
}
