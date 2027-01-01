package io.github.zimbrel.qorvel.desktop

import io.github.zimbrel.qorvel.tv.player.EndsLater
import io.github.zimbrel.qorvel.tv.player.EngineLack
import io.github.zimbrel.qorvel.tv.player.EngineMissing
import io.github.zimbrel.qorvel.tv.player.LocalStreams
import io.github.zimbrel.qorvel.tv.player.PictureOutput
import io.github.zimbrel.qorvel.tv.player.PlaybackEngine
import io.github.zimbrel.qorvel.tv.player.RelayStreams
import io.github.zimbrel.qorvel.tv.player.mpv.MpvLibrary
import io.github.zimbrel.qorvel.tv.player.mpv.MpvPlaybackEngine
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.MissingPlayer
import java.awt.EventQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import kotlin.concurrent.thread
import kotlin.time.Duration
import kotlin.time.TimeSource

/**
 * Makes the engines of the window, one after the other: the one place of the app that says which engine the PC has. On the thread of the
 * windows, but for [awaitEnd].
 *
 * @param warn what is told of an engine that cannot be had.
 * @param main runs what it is given on the thread of the windows, in order.
 */
class DesktopEngines(
    private val warn: (String) -> Unit = {},
    private val main: Executor = Executor(EventQueue::invokeLater),
    private val create: (LocalStreams, Executor) -> PlaybackEngine<PictureOutput> = { streams, thread -> MpvPlaybackEngine(streams, thread) },
) {
    /** Those made that may not be gone yet. */
    private val made = CopyOnWriteArrayList<EndsLater>()

    /** An engine for the streams of [data]. */
    fun make(data: AppData): PlaybackEngine<PictureOutput> = make(RelayStreams(data.streamHttp, data.net.defaultUserAgent, data.streamGate))

    /** An engine over [streams], which it closes; [NoEngine] where this PC has no library it can use: the app goes on without playing, and says it. */
    internal fun make(streams: LocalStreams): PlaybackEngine<PictureOutput> {
        made.removeAll { it.awaitEnd(Duration.ZERO) }
        val engine = try {
            create(streams, main)
        } catch (e: Throwable) {
            streams.close()
            if (e !is EngineMissing) throw e
            warn("no engine: ${e::class.simpleName}")
            return NoEngine(e.lack.told)
        }
        if (engine is EndsLater) made += engine
        return engine
    }

    /** Waits for those released to be gone, with their threads, for [atMost] in all. Whether they are. */
    fun awaitEnd(atMost: Duration): Boolean {
        val end = TimeSource.Monotonic.markNow() + atMost
        return made.all { it.awaitEnd((-end.elapsedNow()).coerceAtLeast(Duration.ZERO)) }
    }

    companion object {
        /** The package the library of the engine comes in, as Debian and Ubuntu name it. */
        val PACKAGE: String get() = BuildDate.enginePackage

        /** The package is told of only where it is what lacks. */
        private val EngineLack.told: MissingPlayer
            get() = when (this) {
                EngineLack.ABSENT -> MissingPlayer.Absent(PACKAGE)
                EngineLack.TOO_OLD -> MissingPlayer.TooOld
                EngineLack.UNUSABLE -> MissingPlayer.Unusable
            }

        /** Loads the library of the engine ahead of the first channel: it takes a moment, not to be spent on the thread of the windows. */
        fun load() {
            thread(name = "engine-loading", isDaemon = true) {
                // Its absence is told as an engine is made.
                runCatching(MpvLibrary::find)
            }
        }
    }
}
