package io.github.zimbrel.qorvel.tv.player.media3

import io.github.zimbrel.qorvel.tv.player.PlaybackItem
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

internal const val USER_AGENT = "User-Agent"

/** The headers that follow a stream everywhere: those the VLC options of a list name. */
private val STREAM_HEADERS = setOf(USER_AGENT, "Referer")

/**
 * This client for the stream of [item]: redirects are followed, https to http included (panels send their
 * streams to a plain http server). The `User-Agent` and the `Referer` go with every request, as in VLC: the
 * hosts of the segments check them. Any other header of the channel (`Authorization`, `Cookie`) goes to its
 * origin only. Checked on each request sent, so that segments are covered as redirects are. Same pool
 * and dispatcher.
 */
internal fun OkHttpClient.forChannel(item: PlaybackItem): OkHttpClient {
    val originOnly = item.headers.keys.filterNot { name -> STREAM_HEADERS.any { it.equals(name, ignoreCase = true) } }
    if (originOnly.isEmpty()) return this
    val channel = item.url.toHttpUrlOrNull() ?: return this
    return newBuilder().addNetworkInterceptor { chain ->
        val request = chain.request()
        chain.proceed(
            if (request.url.isInOriginOf(channel)) request
            else request.newBuilder().apply { originOnly.forEach(::removeHeader) }.build(),
        )
    }.build()
}

/**
 * Same scheme, host and port as [channel], or its https form, from port 80 to 443: the rule of the
 * list's own redirects, on OkHttp's addresses (core's is on Ktor's and internal).
 */
internal fun HttpUrl.isInOriginOf(channel: HttpUrl): Boolean = host == channel.host && (
    (scheme == channel.scheme && port == channel.port) ||
        (channel.scheme == "http" && channel.port == HTTP_PORT && scheme == "https" && port == HTTPS_PORT)
    )

private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
