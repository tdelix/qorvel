package io.github.zimbrel.qorvel.tv.player

import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.ConnectException
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Where the server of a movie sends its stream to, for the other parts of one play to be asked for there at once: a movie may be opened in
 * three parts, its index being at its end, and each would go through the redirect. In memory only, for one play, and never told: such an
 * address may carry a token.
 *
 * It is left after [KEPT_FOR], as it may have expired. One that fails, however it does, is left for the rest of the play, the address of the
 * item being asked in its place, once: a server that gives each address for one use would be asked twice for each part.
 *
 * @param isOneStream false for a playlist, whose files each have their own address.
 */
internal class ReachedAddress(private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic, private val isOneStream: () -> Boolean) {
    /** @param dropped the headers the redirect did not take there: the credentials, when it is another server. */
    private class Reached(val from: HttpUrl, val address: HttpUrl, val dropped: Set<String>, val at: ComparableTimeMark)

    @Volatile
    private var reached: Reached? = null

    @Volatile
    private var isGivenUp = false

    /** The play is over: the next one asks for the address of its item. */
    fun forget() = giveUp()

    private fun giveUp() {
        isGivenUp = true
        reached = null
    }

    /** The client that asks for the movie: [okHttp], which goes straight to the address reached before. */
    fun askedThrough(okHttp: OkHttpClient): OkHttpClient = okHttp.newBuilder().addInterceptor { chain ->
        val address = chain.request().url
        reached?.takeIf { it.from == address && it.at.elapsedNow() < KEPT_FOR }?.let { answerOf(it, chain) }
            ?: chain.proceed(chain.request()).also { learn(chain.request(), it) }
    }.build()

    /** Null when the address of the item is to be asked instead, nothing being left open. */
    private fun answerOf(known: Reached, chain: Interceptor.Chain): Response? {
        val direct = chain.request().newBuilder().url(known.address).apply { known.dropped.forEach(::removeHeader) }.build()
        val response = try {
            chain.proceed(direct)
        } catch (e: IOException) {
            // The player left this part: that tells nothing of the address.
            if (chain.call().isCanceled()) throw e
            giveUp()
            if (e is ConnectException) return null
            throw e
        }
        if (response.isSuccessful || response.code in ANSWERED_ANYWAY) return response
        giveUp()
        response.close()
        return null
    }

    private fun learn(asked: Request, response: Response) {
        val answered = response.request
        if (isGivenUp || !isOneStream() || !response.isSuccessful || answered.url == asked.url) return
        reached = Reached(asked.url, answered.url, asked.headers.names() - answered.headers.names(), time.markNow())
    }

    companion object {
        /** Long enough for a movie to open and for the first moves in it. */
        val KEPT_FOR = 5.minutes

        /** Too many requests, and a part the file does not have: the address of the item would be answered the same. */
        private val ANSWERED_ANYWAY = setOf(429, 416)
    }
}
