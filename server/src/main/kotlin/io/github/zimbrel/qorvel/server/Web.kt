package io.github.zimbrel.qorvel.server

import io.ktor.http.HttpHeaders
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
 * here. Every copy has a tag of its own, and a browser that holds the right one is told so without the body.
 */
fun Route.webRoutes() {
    val files = staticResources("/", "web") {
        enableAutoHeadResponse()
        preCompressed(CompressedFileType.BROTLI, CompressedFileType.GZIP)
        etag(ETagProvider.StrongSha256)
        // Ktor says it of a compressed copy alone, and of none in a 304. A copy then has it twice, which means the same.
        modify { _, call -> call.response.header(HttpHeaders.Vary, HttpHeaders.AcceptEncoding) }
    }
    // On the files alone: what the other modules answer is neither compared nor compressed.
    files.install(ConditionalHeaders)
}
