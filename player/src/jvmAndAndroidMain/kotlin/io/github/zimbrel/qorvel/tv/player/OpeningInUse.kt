package io.github.zimbrel.qorvel.tv.player

import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * The opening of the film that plays: the one [store] has of it under [name], or the one to be kept, made of what the player reads before it
 * knows the film. One it has is used on trust until the server first answers: should the answer be of another file, [answered] fails, and the
 * film is to be opened again, without it.
 *
 * @param isOneStream false for a playlist, of which nothing is kept.
 * @param isElsewhereWanted whether the film is to play from elsewhere than its beginning.
 * @param places told what was kept of them, and asked for what is to be kept.
 */
internal class OpeningInUse(
    private val store: KeptOpenings,
    private val name: KeptName,
    private val isOneStream: () -> Boolean,
    private val isElsewhereWanted: () -> Boolean,
    private val places: FilmPlaces = FilmPlaces(),
) {
    private var kept: Opening? = null
    private var draft: Draft? = null
    private var isLoaded = false
    private var isChecked = false
    private var isKnown = false
    private var isRefused = false
    private var isMoveNext = false

    /** Of the film whose opening is kept, null when there is none. */
    private var stamp: FileStamp? = null

    /** Whether what was kept served, and may be to blame: until the server says it is good, and the picture is there. */
    private var isTrusted = false
    private var isShown = false

    @Volatile
    private var isLeft = false

    /** Whether the index was kept with the beginning: it costs nothing to read. */
    @get:Synchronized
    var isIndexHeld = false
        private set

    /** To be called before the others, where a file may be read. False when nothing of it is to be kept nor used. */
    @Synchronized
    fun load(): Boolean {
        if (!isOneStream()) return false
        if (!isLoaded) {
            isLoaded = true
            if (isRefused) store.refuse(name)
            if (isRefused || store.isRefused(name)) return true
            kept = store.read(name)
            isTrusted = kept != null
            kept?.places?.let(places::restore)
            stamp = kept?.stamp
            isIndexHeld = kept?.isIndexHeld == true
            draft = if (kept == null) Draft(store.mostOfOne) else null
        }
        return true
    }

    /** The bytes held from [position] on, null when they are to be asked for. */
    @Synchronized
    fun pieceAt(position: Long): Piece? {
        // What follows the index is the picture: not that of a file which may be another one.
        if (isKnown && !isElsewhereWanted()) return null
        return kept?.pieceAt(position)
    }

    /**
     * Whether what is wanted at [position] only follows what is held, the film being about to be asked for from elsewhere: a player that is
     * [readyToMove] is on its way, until it [moved].
     */
    @Synchronized
    fun isMoveDue(position: Long): Boolean = isMoveNext && isElsewhereWanted() && kept?.pieces?.any { it.end == position } == true

    /** The player has all it needs to move: it knows the film, and all of its tracks. */
    @Synchronized
    fun readyToMove() {
        isMoveNext = true
    }

    /** The player moved, or was waited for long enough: what it reads from now on is what it wants. */
    @Synchronized
    fun moved() {
        isMoveNext = false
    }

    @Synchronized
    fun length(): Long? = kept?.stamp?.length

    /** The server answered with the file [stamp] tells of, null for one it does not tell enough of. */
    @Synchronized
    fun answered(stamp: FileStamp?) {
        val known = kept
        if (known != null && !isChecked) {
            if (stamp == null || !known.stamp.agreesWith(stamp)) throw StaleOpeningException()
            isChecked = true
            if (isShown) isTrusted = false
            if (isKnown) kept = null
        }
        draft?.let { if (!it.isOf(stamp)) draft = null }
    }

    /** The server sent [bytes], those at [position]. */
    @Synchronized
    fun received(position: Long, bytes: ByteArray, offset: Int, length: Int) {
        val into = draft ?: return
        if (!isKnown && !into.add(position, bytes, offset, length)) draft = null
    }

    /** The player knows the film: its length, and where its pictures are. */
    @Synchronized
    fun known() {
        isKnown = true
        // It served, and is megabytes long.
        if (isChecked) kept = null
    }

    /** The first picture is there: what was read before it is kept, nothing being waited for any more. */
    @Synchronized
    fun shown() {
        isShown = true
        // Close to its beginning, the picture may come of what was kept, before any answer.
        if (isChecked) isTrusted = false
        if (!isKnown) return
        draft?.opening()?.let {
            stamp = it.stamp
            store.keep(name, it) { isLeft }
        }
        draft = null
    }

    /** Opens the film without what was kept of it, which is to be deleted, nothing being kept in its place; false when there was nothing of the kind, or it proved to be good. */
    @Synchronized
    fun refuse(): Boolean {
        if (!isTrusted) return false
        isTrusted = false
        kept = null
        isChecked = false
        isRefused = true
        isLoaded = false
        isKnown = false
        stamp = null
        isIndexHeld = false
        places.forget()
        return true
    }

    /** The film is left: what was learnt of its places is kept with its opening. */
    fun leave() {
        isLeft = true
        places.news()?.let { store.keepPlaces(name, it, ::stampOfKept) }
    }

    @Synchronized
    private fun stampOfKept(): FileStamp? = stamp

    /** The pieces read so far, of at most [most] bytes. */
    private class Draft(private val most: Int) {
        private class Part(val start: Long) {
            val bytes = ByteArrayOutputStream()
            val end get() = start + bytes.size()
        }

        private val parts = mutableListOf<Part>()
        private var stamp: FileStamp? = null

        fun isOf(answered: FileStamp?): Boolean {
            val first = stamp ?: answered.also { stamp = it }
            return answered != null && first != null && first.agreesWith(answered)
        }

        /** False when that is too much. The player may read the same bytes twice: they are held once. */
        fun add(position: Long, from: ByteArray, offset: Int, length: Int): Boolean {
            val part = parts.filter { position >= it.start && position <= it.end }.maxByOrNull { it.end } ?: Part(position).also { parts += it }
            val held = (part.end - position).toInt().coerceAtMost(length)
            part.bytes.write(from, offset + held, length - held)
            return parts.sumOf { it.bytes.size() } <= most
        }

        /** Null for a film of which little is left to ask for: nothing would tell its opening is still the right one. */
        fun opening(): Opening? {
            val of = stamp ?: return null
            return Opening(of, parts.filter { it.end > it.start }.map { Piece(it.start, it.bytes.toByteArray()) }).takeIf { it.size > 0 && it.size <= of.length / 2 }
        }
    }
}

/** What was kept of the film is not of the file the server has: nothing of it is good. */
internal class StaleOpeningException : IOException("another file")
