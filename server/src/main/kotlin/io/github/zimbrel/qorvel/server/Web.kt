package io.github.zimbrel.qorvel.server

import io.ktor.http.CacheControl
import io.ktor.http.HttpHeaders
import io.ktor.http.content.LastModifiedVersion
import io.ktor.http.content.OutgoingContent
import io.ktor.http.content.versions
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.http.content.CompressedFileType
import io.ktor.server.http.content.ETagProvider
import io.ktor.server.http.content.staticResources
import io.ktor.server.plugins.conditionalheaders.ConditionalHeaders
import io.ktor.server.response.header
import io.ktor.server.routing.Route

/**
 * The `web` module: the files of the `web` resource directory, `index.html` at the root: the site, when the server was built with it.
 * Nothing else.
 *
 * A file goes out as the compressed copy that the build of the site left beside it, to a browser that takes it: nothing is compressed
 * here. Every copy has a tag of its own, and a browser that holds the right one is told so without the body. It asks each time, but for a file that is named
 * after its content: the page, and what installs the site for when there is no network, are so those of the server that runs.
 */
fun Route.webRoutes() {
    val files = staticResources("/", "web") {
        enableAutoHeadResponse()
        preCompressed(CompressedFileType.BROTLI, CompressedFileType.GZIP)
        etag(ETagProvider.StrongSha256)
        // Ktor says it of a compressed copy alone, and of none in a 304. A copy then has it twice, which means the same.
        modify { _, call -> call.response.header(HttpHeaders.Vary, HttpHeaders.AcceptEncoding) }
        cacheControl { file -> listOf(if (NAMED_AFTER_CONTENT.containsMatchIn(file.path)) KeptForGood else CacheControl.NoCache(null)) }
    }
    // On the files alone: what the other modules answer is neither compared nor compressed.
    files.install(Undated)
    files.install(ConditionalHeaders)
}

/** As the build of the site names what it makes, with or without the end of a compressed copy. */
private val NAMED_AFTER_CONTENT = Regex("/web/assets/[^/]+-[\\w-]{8}\\.\\w+(\\.(br|gz))?$")

/** In a jar that is made to be always the same every file has the same date, that of no version of it: its tag is what tells. */
private val Undated = createRouteScopedPlugin("Undated") {
    onCallRespond { _ ->
        transformBody { body -> body.also { if (it is OutgoingContent) it.versions = it.versions.filterNot { version -> version is LastModifiedVersion } } }
    }
}

private object KeptForGood : CacheControl(null) {
    override fun toString() = "public, max-age=31536000, immutable"
}
