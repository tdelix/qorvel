package io.github.zimbrel.qorvel.core.net

import mockwebserver3.MockWebServer
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * Lets a test name any origin, ports 80 and 443 included: a request whose address [redirect] maps to
 * a location is answered here with a 302 to it; any other is sent to [server], path and query kept,
 * over plain HTTP. [seen] lists the addresses as the client asked for them.
 */
internal class RedirectingInterceptor(
    private val server: MockWebServer,
    private val redirect: (HttpUrl) -> String?,
) : Interceptor {
    val seen = mutableListOf<HttpUrl>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        seen += request.url
        redirect(request.url)?.let { location ->
            return Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(302)
                .message("Found")
                .header("Location", location)
                .body("".toResponseBody())
                .build()
        }
        val target = request.url.newBuilder().scheme("http").host(server.hostName).port(server.port).build()
        return chain.proceed(request.newBuilder().url(target).build())
    }

    companion object {
        /** Redirects every plain request on port 80 to the same address in https, port 443. */
        fun upgradingToHttps(server: MockWebServer) = RedirectingInterceptor(server) { url ->
            if (url.scheme == "http") url.newBuilder().scheme("https").port(443).build().toString() else null
        }
    }
}
