@file:OptIn(ExperimentalJsExport::class)
@file:JsExport

package io.github.zimbrel.qorvel.core.web

import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.SourceAccess

// Where a source is and what opens it: the field `access` of its record, one value that merges whole. No message of an error tells a part of it.

/** One of the values that open a source: `list_url`, `username`, `password`, `mac` or `serial_number`. */
class SourceSecret(val name: String, val value: String)

/**
 * Making one throws when a part is missing, or when a secret is not one of its [type].
 *
 * @property type `M3U`, `XTREAM` or `STALKER`.
 * @property host its address without credentials, with [scheme] and [basePath]; null when it has none, as a list may.
 */
class Access(val type: String, val scheme: String, val host: String?, val basePath: String, val secrets: Array<SourceSecret>) {
    /** The value of the field, written whole whichever part changed. */
    val text: String = requireNotNull(typeOf(type)) { "Unknown type of source" }
        .let { SourceAccess.of(it, host, scheme, basePath, secrets.associate { secret -> secret.name to secret.value }) }
        .let { requireNotNull(it) { "A part is missing" } }
        .encode()
}

/** What [text] says, or null when a part is missing, when it is written otherwise, or when this version does not know its type. */
fun readAccess(text: String): Access? = SourceAccess.decode(text)?.let { access ->
    Access(access.type.name, access.scheme, access.host, access.basePath, access.secrets.map { SourceSecret(it.key, it.value) }.toTypedArray())
}

/**
 * What opens a source from now on, whose field `access` is [written], null when it has none: [held], what opened it so far, stays as long as [written]
 * is no whole value of the same type. It is null for a new source that has to wait. The two are never mixed.
 */
fun accessAfter(held: Access?, written: String?): Access? = written?.let(::readAccess)?.takeIf { held == null || it.type == held.type } ?: held

private fun typeOf(name: String): SourceType? = SourceType.entries.firstOrNull { it.name == name }
