package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.util.Log
import androidx.media3.common.util.UnstableApi

/**
 * Media3's log without the messages of its exceptions: its HLS parser quotes the playlist line it cannot
 * read, OkHttp the header value it refuses, and either may carry the account. The classes of
 * the cause chain and where each was thrown stay, enough to tell failures apart.
 */
@OptIn(UnstableApi::class)
internal object MessageFreeLogger : Log.Logger {
    private const val MAX_CAUSES = 8

    override fun d(tag: String, message: String, throwable: Throwable?) = Log.Logger.DEFAULT.d(tag, message + describe(throwable), null)

    override fun i(tag: String, message: String, throwable: Throwable?) = Log.Logger.DEFAULT.i(tag, message + describe(throwable), null)

    override fun w(tag: String, message: String, throwable: Throwable?) = Log.Logger.DEFAULT.w(tag, message + describe(throwable), null)

    override fun e(tag: String, message: String, throwable: Throwable?) = Log.Logger.DEFAULT.e(tag, message + describe(throwable), null)

    private fun describe(throwable: Throwable?): String =
        generateSequence(throwable) { it.cause }.take(MAX_CAUSES).joinToString("") { cause ->
            "\n  ${cause.javaClass.name} at ${cause.stackTrace.firstOrNull()}"
        }
}
