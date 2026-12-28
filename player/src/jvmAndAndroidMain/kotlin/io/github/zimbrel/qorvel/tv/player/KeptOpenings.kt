package io.github.zimbrel.qorvel.tv.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.days

/** What a server says of a file, for a copy of some of it to be known as that of another one. */
internal class FileStamp(val length: Long, val tag: String?, val date: String?) {
    /** Whether nothing tells the two apart: a server may not say everything each time. */
    fun agreesWith(other: FileStamp) = length == other.length && agree(tag, other.tag) && agree(date, other.date)

    private fun agree(one: String?, other: String?) = one == null || other == null || one == other
}

/** Bytes of a file, from [start]. */
internal class Piece(val start: Long, val bytes: ByteArray) {
    val end: Long get() = start + bytes.size
}

/**
 * What a player read of a film before it knew it: its beginning, and its index where the player went for it, wherever that one is. Where it did
 * not, [places] are those the film was seen to have, null when none were told.
 */
internal class Opening(val stamp: FileStamp, val pieces: List<Piece>, val places: FilmPlaces.Known? = null) {
    val size: Long = pieces.sumOf { it.bytes.size.toLong() }

    /** Whether more than its beginning was read. */
    val isIndexHeld: Boolean get() = pieces.size > 1

    /** The one that goes the furthest from [position], null when it is in none. */
    fun pieceAt(position: Long): Piece? = pieces.filter { position >= it.start && position < it.end }.maxByOrNull { it.end }
}

/**
 * The openings of the films played, so that one that is opened again asks its server for neither its beginning nor its index. In [folder], a
 * cache: whatever is wrong with a file, there is none. One folder for a source, one file for a film, under names that tell nothing.
 *
 * At most [most] bytes in all, the films opened the longest ago leaving first, and [mostOfOne] for one: past it, nothing is kept of a film.
 * Nor is anything where less than [leastFree] would be left free.
 *
 * A film whose opening was refused once is not kept again for [REFUSED_FOR]: a server may tell its files apart by what changes each time, and
 * would be asked once more than needed at each play.
 */
class KeptOpenings(
    private val folder: File,
    private val scope: CoroutineScope,
    private val ioContext: CoroutineContext,
    private val most: Long = MOST,
    internal val mostOfOne: Int = MOST_OF_ONE,
    private val leastFree: Long = LEAST_FREE,
    private val freeSpace: () -> Long = folder::getUsableSpace,
) {
    /** Forgets the title, all its parts with it. That it was refused stays. */
    fun forget(source: String, title: String) = forgetting { of ->
        File(of, hashed(source)).listFiles { file -> file.name.startsWith(hashed(title)) && !file.isRefusal }?.forEach(File::delete)
    }

    /** Forgets everything of the source. */
    fun forget(source: String) = forgetting { File(it, hashed(source)).deleteRecursively() }

    @Synchronized
    private fun forgetting(delete: (File) -> Unit) = delete(folder)

    @Synchronized
    fun forget(name: KeptName) {
        fileOf(name).delete()
    }

    /** Forgets the opening, which is not that of the film the server has, and keeps none for a while. */
    @Synchronized
    internal fun refuse(name: KeptName) {
        fileOf(name).delete()
        try {
            refusalOf(name).writeBytes(ByteArray(0))
        } catch (_: IOException) {
            // It is only asked for once more than needed, the next time.
        }
    }

    @Synchronized
    internal fun isRefused(name: KeptName): Boolean = refusalOf(name).let { it.isFile && !it.isOver() }

    /** Null when there is none, or none that can be trusted, which is then deleted. */
    @Synchronized
    internal fun read(name: KeptName): Opening? {
        val file = fileOf(name)
        if (!file.isFile) return null
        val opening = try {
            if (file.length() > mostOfOne + MOST_BESIDE + FilmPlaces.MOST * PLACE_SIZE) null else parse(file.readBytes())
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (opening == null) file.delete() else file.setLastModified(System.currentTimeMillis())
        return opening
    }

    /** Writes [opening] in the background, unless [isLeft] by then. */
    internal fun keep(name: KeptName, opening: Opening, isLeft: () -> Boolean) {
        scope.launch(ioContext) { if (!isLeft()) write(name, opening) }
    }

    /** Writes [places] in the background beside the opening of the file [of] tells of, if one is kept, and if it does not hold the index itself. */
    internal fun keepPlaces(name: KeptName, places: FilmPlaces.Known, of: () -> FileStamp?) {
        scope.launch(ioContext) { of()?.let { addPlaces(name, it, places) } }
    }

    @Synchronized
    private fun addPlaces(name: KeptName, stamp: FileStamp, places: FilmPlaces.Known) {
        val held = read(name) ?: return
        if (held.stamp.agreesWith(stamp) && !held.isIndexHeld) write(name, Opening(held.stamp, held.pieces, places))
    }

    @Synchronized
    internal fun write(name: KeptName, opening: Opening) {
        if (opening.size > mostOfOne) return
        val file = fileOf(name)
        val draft = File(folder, DRAFT)
        try {
            file.parentFile?.mkdirs()
            val wanted = opening.size + MOST_BESIDE + (opening.places?.places?.size ?: 0) * PLACE_SIZE
            if (freeSpace() - wanted < leastFree) return
            makeRoom(wanted)
            val sum = CRC32()
            draft.outputStream().buffered().use { out ->
                val summed = DataOutputStream(CheckedOutputStream(out, sum))
                summed.writeInt(FORMAT)
                summed.writeLong(opening.stamp.length)
                summed.writeUTF(opening.stamp.tag.orEmpty())
                summed.writeUTF(opening.stamp.date.orEmpty())
                summed.writeInt(opening.pieces.size)
                opening.pieces.forEach {
                    summed.writeLong(it.start)
                    summed.writeInt(it.bytes.size)
                    summed.write(it.bytes)
                }
                summed.writePlaces(opening.places)
                summed.flush()
                DataOutputStream(out).writeLong(sum.value)
            }
            if (!draft.renameTo(file)) draft.delete()
        } catch (_: IOException) {
            // The storage is full, or there is none: the film opens as any other.
            draft.delete()
        }
    }

    private fun makeRoom(wanted: Long) {
        val (refusals, files) = folder.listFiles().orEmpty().flatMap { it.listFiles().orEmpty().toList() }.partition { it.isRefusal }
        refusals.filter { it.isOver() }.forEach(File::delete)
        val films = files.sortedBy { it.lastModified() }
        var held = films.sumOf { it.length() }
        for (film in films) {
            if (held + wanted <= most) return
            held -= film.length()
            film.delete()
        }
    }

    /** Where the opening of [name] is, if there is one. */
    fun fileOf(name: KeptName) = File(File(folder, hashed(name.source)), hashed(name.title) + name.part?.let { "-" + hashed(it) }.orEmpty())

    private fun refusalOf(name: KeptName) = fileOf(name).let { File(it.parentFile, it.name + REFUSAL) }

    private companion object {
        const val MOST = 64L shl 20
        const val MOST_OF_ONE = 8 shl 20
        const val FORMAT = 2
        const val DRAFT = "draft"

        /** Ends the name of an empty file beside that of the opening, whose date is that of the refusal. */
        const val REFUSAL = ".no"
        val REFUSED_FOR = 30.days

        /** What the pause of a channel, the lists and the app itself need comes first. */
        const val LEAST_FREE = 512L shl 20
        val File.isRefusal: Boolean get() = name.endsWith(REFUSAL)

        fun File.isOver(): Boolean = System.currentTimeMillis() - lastModified() !in 0..REFUSED_FOR.inWholeMilliseconds

        /** More than the file holds beside the bytes of the film. */
        const val MOST_BESIDE = 4L * 1024
        const val SUM_SIZE = 8

        /** A place and its time. */
        const val PLACE_SIZE = 16L
        const val MOST_PIECES = 64

        fun hashed(text: String): String = MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).take(NAME_BYTES).joinToString("") { "%02x".format(it) }

        const val NAME_BYTES = 16

        /** Fails with an [IOException] or an [IllegalArgumentException] for bytes that are not those written. */
        fun parse(bytes: ByteArray): Opening {
            require(bytes.size > SUM_SIZE)
            val held = bytes.size - SUM_SIZE
            val sum = CRC32().apply { update(bytes, 0, held) }.value
            require(DataInputStream(ByteArrayInputStream(bytes, held, SUM_SIZE)).readLong() == sum)
            val data = DataInputStream(ByteArrayInputStream(bytes, 0, held))
            require(data.readInt() == FORMAT)
            val stamp = FileStamp(data.readLong(), data.readUTF().ifEmpty { null }, data.readUTF().ifEmpty { null })
            val count = data.readInt()
            require(count in 1..MOST_PIECES)
            val pieces = List(count) {
                val start = data.readLong()
                val size = data.readInt()
                require(size in 0..data.available())
                Piece(start, ByteArray(size).also(data::readFully))
            }
            return Opening(stamp, pieces, data.readPlaces())
        }

        fun DataOutputStream.writePlaces(known: FilmPlaces.Known?) {
            writeInt(known?.places?.size ?: 0)
            if (known == null) return
            writeLong(known.untilUs)
            known.timesUs.forEach(::writeLong)
            known.places.forEach(::writeLong)
        }

        fun DataInputStream.readPlaces(): FilmPlaces.Known? {
            val count = readInt()
            require(count in 0..FilmPlaces.MOST)
            if (count == 0) return null
            val untilUs = readLong()
            return FilmPlaces.Known(LongArray(count) { readLong() }, LongArray(count) { readLong() }, untilUs)
        }
    }
}
