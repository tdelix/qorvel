package io.github.zimbrel.qorvel.server

import io.ktor.server.http.content.staticResources
import io.ktor.server.routing.Route

/** The `web` module: the files of the `web` resource directory, `index.html` at the root: the site, when the server was built with it. Nothing else. */
fun Route.webRoutes() {
    staticResources("/", "web") { enableAutoHeadResponse() }
}
