package io.github.zimbrel.qorvel.core.sources.stalker

import io.github.zimbrel.qorvel.core.model.SourceAddress

private const val INTERFACE = "/c"
private const val INDEX = "/index.html"
private const val MINISTRA = "/stalker_portal"
private const val SERVER_SCRIPT = "/server/load.php"
private const val PORTAL_SCRIPT = "/portal.php"

/**
 * The API addresses of the portal the user typed as [address], usually the one of its interface (`…/c/`).
 * One when the form settles it; otherwise both known ones, to be tried in order by a handshake. None when
 * it is not a plain `http` or `https` address: a query or a user may carry a credential.
 */
fun stalkerApiUrls(address: String): List<String> {
    val base = address.trimEnd('/').removeSuffix(INDEX)
    if (SourceAddress.parse(base) == null) return emptyList()
    return when {
        base.endsWith(SERVER_SCRIPT) || base.endsWith(PORTAL_SCRIPT) -> listOf(base)
        base.endsWith(MINISTRA + INTERFACE) -> listOf(base.removeSuffix(INTERFACE) + SERVER_SCRIPT)
        base.endsWith(MINISTRA) -> listOf(base + SERVER_SCRIPT)
        base.endsWith(INTERFACE) -> listOf(base.removeSuffix(INTERFACE) + PORTAL_SCRIPT)
        else -> listOf(base + MINISTRA + SERVER_SCRIPT, base + PORTAL_SCRIPT)
    }
}
