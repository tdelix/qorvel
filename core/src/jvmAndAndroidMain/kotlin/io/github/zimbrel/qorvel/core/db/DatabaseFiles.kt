package io.github.zimbrel.qorvel.core.db

import java.io.File
import java.io.IOException
import kotlin.time.Instant

/** The damaged database could not be set aside; nothing of it is lost. */
class SetAsideException : IOException("the database could not be set aside")

/** A newer version of the app made this database, or opened it since: it is whole, and stays as it is. This version may neither read nor write it. */
class NewerDatabaseException : IOException("the database is of a newer version of the app")

/** The copy kept of a damaged database: since when, and its size, its journals included. */
data class SetAsideCopy(val since: Instant, val bytes: Long)

/**
 * The files of one database, its journals included, and the copy kept of a damaged one: one only, in a folder
 * next to it, under the same file names. The database must be closed. [rename] tells whether it did.
 */
internal class DatabaseFiles(private val database: File, private val rename: (File, File) -> Boolean = File::renameTo) {
    private val note = File("${database.path}.damaged")
    private val aside = File("${database.path}.aside")

    /** The copy while it is made. The database goes there last: with it, the copy is whole. */
    private val unfinished = File("${aside.path}.part")
    private val staged = File(unfinished, database.name)

    /** Each file with its place in [unfinished], in the order they go. */
    private val moves = listOf("-wal", "-shm", "-journal", "").map { File(database.path + it) to File(staged.path + it) }

    /** Whether a damage was found since the database was last known to be whole. */
    val isDamageNoted: Boolean get() = note.exists()

    /** As best it can: a full storage may refuse. False when the damage is not noted, and so may go unseen at the next opening. */
    fun noteDamage(): Boolean {
        try {
            note.createNewFile()
        } catch (_: IOException) {
        }
        return isDamageNoted
    }

    fun clearDamage() {
        note.delete()
    }

    /**
     * Ends or undoes a [setAside] that a killed process left halfway; before each opening, as a database opened
     * without its log has lost its last writes. Fails with [SetAsideException] if it cannot.
     */
    fun recover() {
        if (staged.exists()) {
            replaceCopy()
            return
        }
        moves.forEach { (live, staged) -> if (staged.exists() && !rename(staged, live)) throw SetAsideException() }
        unfinished.delete()
    }

    /**
     * Moves the database to the copy, whose previous content is then deleted, or leaves all as it was and fails
     * with [SetAsideException]. Without a database, the copy stays as it is. It fails too where the new copy, whole, cannot take the place of
     * the previous one: it stays apart, for the next [recover] to end it.
     */
    fun setAside() {
        recover()
        if (!database.exists()) return
        if (staged.exists() || !(unfinished.isDirectory || unfinished.mkdirs())) throw SetAsideException()
        val moved = mutableListOf<Pair<File, File>>()
        for (move in moves.filter { it.first.exists() }) {
            if (!rename(move.first, move.second)) {
                moved.forEach { (live, staged) -> rename(staged, live) }
                unfinished.delete()
                throw SetAsideException()
            }
            moved += move
        }
        if (!replaceCopy()) throw SetAsideException()
        clearDamage()
    }

    /** The copy of a damaged database, null without one; never the one that is being made. The database may be open. */
    fun copy(): SetAsideCopy? {
        val files = aside.listFiles().orEmpty()
        if (files.isEmpty()) return null
        return SetAsideCopy(Instant.fromEpochMilliseconds(aside.lastModified()), files.sumOf { it.length() })
    }

    /** Deletes the [copy]; false when a part of it is still there. */
    fun deleteCopy(): Boolean {
        aside.deleteRecursively()
        return !aside.exists()
    }

    /** False where it fails, which leaves the new copy whole, to be ended by the next [recover]. */
    private fun replaceCopy(): Boolean {
        aside.deleteRecursively()
        return rename(unfinished, aside)
    }
}
