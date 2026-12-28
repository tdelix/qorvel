package io.github.zimbrel.qorvel.server

import io.ktor.server.application.createApplicationPlugin

/** The content security policy of every response. Scripts come from the site itself; WebAssembly may compile. */
const val CONTENT_SECURITY_POLICY =
    "default-src 'none'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self'; img-src 'self' data:; " +
        "font-src 'self'; connect-src 'self'; manifest-src 'self'; worker-src 'self'; " +
        "base-uri 'none'; form-action 'self'; frame-ancestors 'none'"

/** Adds the content security policy and the headers that go with it to every response. */
val SecurityHeaders = createApplicationPlugin("SecurityHeaders") {
    onCall { call ->
        call.response.headers.append("Content-Security-Policy", CONTENT_SECURITY_POLICY)
        call.response.headers.append("X-Content-Type-Options", "nosniff")
        call.response.headers.append("Referrer-Policy", "no-referrer")
        call.response.headers.append("X-Frame-Options", "DENY")
    }
}
