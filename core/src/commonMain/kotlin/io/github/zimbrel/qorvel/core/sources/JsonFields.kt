package io.github.zimbrel.qorvel.core.sources

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Tolerant field readers shared by the Xtream and Stalker readers: providers send numbers as
// strings, flags as 1, "1" or true, and empty values as "" or null.

/** A non-empty scalar as text: strings and numbers alike, `null` and `""` give null. */
internal fun JsonObject.text(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeUnless { it.content == "null" && !it.isString }?.content?.trim()
        ?.takeIf { it.isNotEmpty() }

internal fun JsonObject.int(key: String): Int? = text(key)?.toIntOrNull()

internal fun JsonObject.long(key: String): Long? = text(key)?.toLongOrNull()

/** `1`, `"1"` and `true` are set; anything else is not. */
internal fun JsonObject.flag(key: String): Boolean = text(key)?.let { it == "1" || it.equals("true", ignoreCase = true) } ?: false

/** A logo address in [key], http or https only: any other scheme (file, content, javascript) is no logo. */
internal fun JsonObject.webLogo(key: String): String? = text(key)?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
