package io.github.zimbrel.qorvel.tv.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/** What the file of a film is, for the time it takes to open. */
enum class FilmKind { MKV, MP4, TS, OTHER }

/**
 * How long each step took from the choice of a film to its first picture, in milliseconds, one after the other: together, they make the whole
 * wait. Nothing in it tells which film it was, nor whose.
 *
 * @param beforeNetworkMs up to the first request to the server of the film, answered or not. What comes before is in it: a refresh that gives
 * way, and the address of the film where a portal is asked for it.
 * @param beginningMs up to the next request, or until the film was known; the time lost by a first request that had to be asked again included.
 * @param indexMs what was read elsewhere to know the film; null when its beginning was enough.
 * @param returnMs from there to the answer that holds the pictures; null when nothing more had to be asked for.
 * @param pictureMs what was left until the first picture.
 * @param requests those sent for the film, redirects included; not the one that asks a portal for its address.
 */
data class FilmOpening(
    val kind: FilmKind,
    val beforeNetworkMs: Long,
    val beginningMs: Long,
    val indexMs: Long?,
    val returnMs: Long?,
    val pictureMs: Long,
    val requests: Int,
)

/** How the last film chosen opened, in memory only. It listens to what the player asks for, and asks for nothing. */
class FilmOpenings(private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic) {
    private val mutableLast = MutableStateFlow<FilmOpening?>(null)

    /**
     * Null until the first picture of the last film chosen. It stays so for one that libVLC plays, and for one that failed or was left for another
     * app before its first picture, then was opened again.
     */
    val last: StateFlow<FilmOpening?> = mutableLast

    private var chosenAt: ComparableTimeMark? = null
    private var current: FilmOpeningWatch? = null

    /** A film was just chosen: what the engine opens next is that one. */
    @Synchronized
    fun chosen() {
        chosenAt = time.markNow()
        current = null
        mutableLast.value = null
    }

    /** Null when no film was chosen since the last call: one opened again was not waited for from its choice. */
    @Synchronized
    internal fun begin(): FilmOpeningWatch? {
        val from = chosenAt ?: return null
        chosenAt = null
        return FilmOpeningWatch(from, ::tell).also { current = it }
    }

    @Synchronized
    private fun tell(watch: FilmOpeningWatch, opening: FilmOpening) {
        if (watch === current) mutableLast.value = opening
    }
}

/** Follows the opening of one film, chosen at [from], on the threads of the player. */
internal class FilmOpeningWatch(private val from: ComparableTimeMark, private val tell: (FilmOpeningWatch, FilmOpening) -> Unit) {
    private class Part(val askedAt: Long) {
        var answeredAt: Long? = null
    }

    private val parts = mutableListOf<Part>()
    private var requests = 0
    private var kind = FilmKind.OTHER
    private var knownAt: Long? = null
    private var isOver = false

    private fun now() = from.elapsedNow().inWholeMilliseconds

    /** A request leaves, for a part or for the redirect that leads to it. */
    @Synchronized
    fun sent() {
        if (!isOver) requests++
    }

    /** A part of the file is asked for, its turn having come. */
    @Synchronized
    fun asked() {
        if (!isOver) parts += Part(now())
    }

    @Synchronized
    fun answered() {
        if (!isOver) parts.lastOrNull()?.answeredAt = now()
    }

    /** The player knows the film: its length, and where its pictures are. */
    @Synchronized
    fun known(kind: FilmKind) {
        if (isOver || knownAt != null) return
        this.kind = kind
        knownAt = now()
    }

    /** The first picture is there. */
    fun shown() {
        val opening = synchronized(this) {
            if (isOver) return
            isOver = true
            opening(shownAt = now())
        }
        if (opening != null) tell(this, opening)
    }

    /** Null for a picture that came of no request, or of a film the player never knew. */
    private fun opening(shownAt: Long): FilmOpening? {
        val known = knownAt ?: return null
        val answered = parts.filter { it.answeredAt != null }
        val first = answered.firstOrNull() ?: return null
        val askedAt = parts.first().askedAt
        val index = answered.drop(1).firstOrNull { it.askedAt < known }
        val pictures = answered.drop(1).lastOrNull { it.askedAt >= known }
        // One whose beginning was kept is known before anything is asked for.
        val readAt = maxOf(known, checkNotNull(first.answeredAt))
        val picturesAt = pictures?.answeredAt ?: readAt
        return FilmOpening(
            kind = kind,
            beforeNetworkMs = askedAt,
            beginningMs = (index?.askedAt ?: readAt) - askedAt,
            indexMs = index?.let { readAt - it.askedAt },
            returnMs = pictures?.let { picturesAt - readAt },
            pictureMs = shownAt - picturesAt,
            requests = requests,
        )
    }
}
