package io.github.zimbrel.qorvel.tv.player

import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.io.IOException

/**
 * Whether the server of a stream read from end to end gives parts of it, as its own answers say: nobody can move in it otherwise. It is asked
 * for the whole as a part, as any player of files does, which costs no request more.
 */
internal class Parts {
    /** False for a playlist, whose files are read whole. */
    @Volatile
    var isOneStream = true

    /** Null until it answered. */
    @Volatile
    var areGiven: Boolean? = null
        private set

    /** Whether the stream is wanted elsewhere than at its beginning: a server that gives it whole is then left at once, rather than read up to there. */
    @Volatile
    var isElsewhereWanted = false

    private fun answered(response: Response, isPart: Boolean) {
        areGiven = when {
            response.code == PARTIAL -> true
            response.code != OK -> return
            // A server may give the whole as a whole and still give parts, if it says so.
            isPart -> false
            else -> response.offersParts
        }
    }

    /** The client that asks for it: [okHttp], which hears what the server gives. */
    fun askedThrough(okHttp: OkHttpClient): OkHttpClient = okHttp.newBuilder().apply {
        // Around those that follow the redirects: what counts is what the last server answers.
        interceptors().add(0, Interceptor { chain ->
            val request = chain.request()
            if (!isOneStream) return@Interceptor chain.proceed(request)
            val range = request.header(RANGE) ?: WHOLE
            val isPart = range != WHOLE
            // Known already: not asked again to hear it.
            if (isPart && areGiven == false && isElsewhereWanted) throw PartsRefusedException()
            val response = chain.proceed(request.newBuilder().header(RANGE, range).build())
            answered(response, isPart)
            if (isPart && response.code == OK && isElsewhereWanted) {
                response.close()
                throw PartsRefusedException()
            }
            response
        })
    }.build()

    companion object {
        const val RANGE = "Range"

        /** From the beginning to the end. */
        const val WHOLE = "bytes=0-"
        private const val OK = 200
        private const val PARTIAL = 206

        /** Whether the answer says that parts may be asked for; some panels write there the bytes they have, not their unit. */
        val Response.offersParts: Boolean get() = header("Accept-Ranges")?.let { !it.trim().equals("none", ignoreCase = true) } == true
    }
}

/** The server gives the stream from its beginning, whatever part of it was asked for. */
internal class PartsRefusedException : IOException("no part given")
