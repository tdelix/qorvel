package io.github.zimbrel.qorvel.tv.live

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import io.github.zimbrel.qorvel.core.epg.OpenedBannerClosing
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Takes the banner of [wanted] away once its channel has played for [SHOWN_FOR] under it. While the channel is paused,
 * loads, waits for the sound, fails or is blocked, the banner stays: it alone tells which channel that is. The time starts again when the
 * channel plays, when another one is asked for and when the banner is called back. A failure brings the banner back, once, as a programme that is blocked does;
 * that one folds the banner opened in full, which says no more of it. Opened in full, the banner is not timed here: [OpenedBannerTimeout] folds it.
 *
 * Over a replay, it is the bar of what plays: each key gives it its time again ([touch]), and it stays while it [isHeld].
 */
class BannerTimeout<C : Any>(private val wanted: MutableStateFlow<LiveState<C>>, private val playback: StateFlow<LivePlayback>) {
    private val keys = MutableStateFlow(0)

    /** Whether the viewer is at something that the banner shows, and that would go with it. */
    val isHeld = MutableStateFlow(false)

    /** A key that keeps the banner: its time starts again. */
    fun touch() = keys.update { it + 1 }

    /** Runs until cancelled. */
    suspend fun run() = coroutineScope {
        launch {
            playback.map { it is LivePlayback.Failed || it is LivePlayback.Blocked }.distinctUntilChanged().filter { it }
                .collect { wanted.update { it.copy(bannerVisible = true, bannerOpen = false) } }
        }
        combine(wanted, playback.map { it == LivePlayback.Playing }.distinctUntilChanged(), isHeld, keys) { shown, plays, held, _ -> shown to (plays && !held) }.collectLatest { (shown, plays) ->
            if (!shown.bannerVisible || shown.bannerOpen || shown.paused || !plays) return@collectLatest
            delay(SHOWN_FOR)
            // A key pressed at that very moment has the last word.
            wanted.compareAndSet(shown, shown.copy(bannerVisible = false))
        }
    }

    private companion object {
        val SHOWN_FOR = 5.seconds
    }
}

/**
 * Folds the banner of [wanted] opened in full once it took no key for a while, as [OpenedBannerClosing] says: the closed banner then goes as
 * [BannerTimeout] says. Under a pause too, the closed banner staying for it.
 */
class OpenedBannerTimeout<C : Any>(private val wanted: MutableStateFlow<LiveState<C>>, private val closing: OpenedBannerClosing = OpenedBannerClosing()) {
    private val keys = MutableStateFlow(0)

    /** A key the opened banner took: its time starts again. */
    fun touch() = keys.update { it + 1 }

    /** Runs until cancelled. */
    suspend fun run() {
        combine(wanted.map { it.bannerOpen }.distinctUntilChanged(), keys, ::Pair).collectLatest { (open, _) ->
            if (!open) return@collectLatest
            delay(closing.left(Duration.ZERO))
            wanted.update { if (it.bannerOpen) it.copy(bannerOpen = false) else it }
        }
    }
}
