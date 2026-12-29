package io.github.zimbrel.qorvel.core.crypto

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.io.encoding.Base64

/** The highest integer that a browser reads exactly. */
internal const val MAX_INTEGER = (1L shl 53) - 1
private val integerText = Regex("0|[1-9][0-9]{0,15}")
private val bareToken = Regex("true|false|null|-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)

/** What [body], some bytes that are signed, says. Null for anything but a JSON object in UTF-8. */
internal fun signedJson(body: ByteArray): JsonObject? = signedElement(body) as? JsonObject

/** As [signedJson], of any JSON. */
internal fun signedElement(body: ByteArray): JsonElement? = try {
    val text = body.decodeToString(throwOnInvalidSequence = true)
    if (hasJsonTokensOnly(text)) Json.parseToJsonElement(text) else null
} catch (_: CharacterCodingException) {
    null
} catch (_: SerializationException) {
    null
}

/**
 * The parser takes any word without quotes for a value, and line breaks inside strings. A browser refuses both, and one entry has to be
 * read by all or by none.
 */
private fun hasJsonTokensOnly(text: String): Boolean {
    var index = 0
    while (index < text.length) {
        val start = index
        when (text[index++]) {
            ' ', '\t', '\n', '\r', '{', '}', '[', ']', ',', ':' -> Unit
            '"' -> {
                while (index < text.length && text[index] != '"') {
                    if (text[index] < ' ') return false
                    index += if (text[index] == '\\') 2 else 1
                }
                index++
            }
            else -> {
                while (index < text.length && text[index] !in " \t\n\r{}[],:\"") index++
                if (!bareToken.matches(text.substring(start, index))) return false
            }
        }
    }
    return true
}

/** An identifier in its one text, null for anything else. */
internal fun JsonElement?.asIdentifier(): Identifier? = asText()?.let(Identifier::parse)

internal fun JsonElement?.asText(): String? = (this as? JsonPrimitive)?.takeIf { it.isString }?.content

/** An integer from 0 on that every reader takes for the same, written in digits alone; null for anything else. */
internal fun JsonElement?.asInteger(): Long? = (this as? JsonPrimitive)
    ?.takeIf { !it.isString && integerText.matches(it.content) }
    ?.content?.toLong()?.takeIf { it <= MAX_INTEGER }

/** Whether every number in it is one that [asInteger] takes: a browser copies any other one as something else. */
internal fun JsonElement.hasIntegersOnly(): Boolean = when (this) {
    is JsonObject -> values.all { it.hasIntegersOnly() }
    is JsonArray -> all { it.hasIntegersOnly() }
    is JsonPrimitive -> isString || this is JsonNull || content == "true" || content == "false" || asInteger() != null
}

/** [size] bytes in base64url without padding, null for anything else: some bytes have one text. */
internal fun JsonElement?.asBytes(size: Int): ByteArray? = asBytes()?.takeIf { it.size == size }

/** As the other one, of any size. */
internal fun JsonElement?.asBytes(): ByteArray? = asText()?.let { text ->
    val bytes = try {
        base64.decode(text)
    } catch (_: IllegalArgumentException) {
        return null
    }
    bytes.takeIf { base64.encode(it) == text }
}

internal fun ByteArray.toJson() = JsonPrimitive(base64.encode(this))
