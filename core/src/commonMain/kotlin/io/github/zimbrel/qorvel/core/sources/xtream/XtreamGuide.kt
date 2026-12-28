package io.github.zimbrel.qorvel.core.sources.xtream

import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.parseUrl

private const val GUIDE_PATH = "xmltv.php"

/**
 * The guide of an Xtream account, `<base>/xmltv.php?username=…&password=…`: it carries the credentials, so it
 * is composed when needed and never stored in clear nor logged.
 */
internal fun xtreamGuideUrl(address: SourceAddress, secrets: SourceSecrets.Xtream): String =
    // parseUrl, never Url(): Url()'s failure message quotes the address.
    URLBuilder(requireNotNull(parseUrl(address.url)) { "invalid provider address" }).apply {
        appendPathSegments(GUIDE_PATH)
        parameters.append("username", secrets.username)
        parameters.append("password", secrets.password)
    }.buildString()
