package io.github.zimbrel.qorvel.core.sources

/**
 * What tells the stream of [address] from the others, without the scheme, the user nor the parameters that carry an account or a
 * token, which may change from one list to the next. Null when nothing is left that names a stream.
 *
 * A path may still hold credentials: it is to stay in memory, and out of any log.
 */
internal fun comparableStream(address: String): String? {
    val located = address.trim().substringAfter("://", "").substringBefore('#')
    if (located.isEmpty()) return null
    val place = located.substringBefore('?')
    val host = place.substringBefore('/').substringAfterLast('@').lowercase()
    val path = place.substringAfter('/', "")
    val given = located.substringAfter('?', "").split('&').filter { it.isNotEmpty() }
    val parameters = given.filter { it.substringBefore('=').lowercase() !in ACCOUNT_PARAMETERS }
    // The one that was left out may be all that told the stream.
    if (parameters.size < given.size && parameters.isEmpty() && !namesAStream(path)) return null
    return "$host/$path?${parameters.sorted().joinToString("&")}"
}

/** `live/12` or `one.m3u8`, not `play.php`. */
private fun namesAStream(path: String): Boolean {
    val file = path.substringAfterLast('/')
    return !file.endsWith(".php", ignoreCase = true) && file.any { it == '.' || it.isDigit() }
}

private val ACCOUNT_PARAMETERS = setOf(
    "username", "user", "login", "password", "pass", "pwd", "token", "access_token", "auth", "sig", "signature", "hash", "expires", "exp", "session",
)
