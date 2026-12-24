package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import io.github.zimbrel.qorvel.tv.player.FileStamp
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.Opening
import io.github.zimbrel.qorvel.tv.player.OpeningInUse
import io.github.zimbrel.qorvel.tv.player.Piece
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.InterruptedIOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * What a film opened again asks for past the beginning kept of it, its index being kept too. What is not asked of the source beneath takes no
 * turn either: that source is the one that waits for it.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class KeepingDataSourceTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val film = ByteArray(1_000) { it.toByte() }
    private val asked = CopyOnWriteArrayList<Long>()
    private val pauses = CopyOnWriteArrayList<Long>()
    private val store by lazy { KeptOpenings(temporary.root, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, leastFree = 0) }

    private inner class Server : DataSource {
        private var position = 0

        override fun open(dataSpec: DataSpec): Long {
            asked += dataSpec.position
            position = dataSpec.position.toInt()
            return (film.size - position).toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (position == film.size) return C.RESULT_END_OF_INPUT
            val count = minOf(length, film.size - position)
            film.copyInto(buffer, offset, position, position + count)
            position += count
            return count
        }

        override fun getResponseHeaders() = mapOf("Content-Range" to listOf("bytes ${asked.last()}-${film.lastIndex}/${film.size}"))
        override fun addTransferListener(transferListener: TransferListener) = Unit
        override fun getUri(): Uri? = null
        override fun close() = Unit
    }

    @Before
    fun keep() {
        val pieces = listOf(Piece(0, film.copyOf(BEGINNING)), Piece(INDEX.toLong(), film.copyOfRange(INDEX, film.size)))
        store.write(NAME, Opening(FileStamp(film.size.toLong(), null, null), pieces))
    }

    private fun opening(isResumed: Boolean) = OpeningInUse(store, NAME, { true }, { isResumed })

    private fun DataSource.openAt(position: Int) = open(DataSpec.Builder().setUri("http://film.invalid/a.mp4").setPosition(position.toLong()).build())

    private fun DataSource.readToTheEnd(): ByteArray {
        var all = ByteArray(0)
        val buffer = ByteArray(64)
        while (true) {
            val count = read(buffer, 0, buffer.size)
            if (count == C.RESULT_END_OF_INPUT) return all
            all += buffer.copyOf(count)
        }
    }

    /** As the player does: the beginning, the index, then back to what follows the beginning. */
    private fun DataSource.know(opening: OpeningInUse, areTracksKnown: Boolean = true) {
        openAt(0)
        assertEquals(BEGINNING, read(ByteArray(BEGINNING), 0, BEGINNING))
        close()
        openAt(INDEX)
        readToTheEnd()
        close()
        opening.known()
        if (areTracksKnown) opening.readyToMove()
    }

    /** On a thread cancelled as Media3 cancels a load, once it waits: what it failed with. */
    private fun cancelled(load: () -> Unit): Throwable? {
        var failure: Throwable? = null
        val loader = thread { failure = runCatching(load).exceptionOrNull() }
        while (loader.isAlive && loader.state != Thread.State.TIMED_WAITING) Thread.onSpinWait()
        loader.interrupt()
        loader.join(MOST_MS)
        assertFalse("still held", loader.isAlive)
        return failure
    }

    @Test
    fun whatFollowsTheBeginningIsNotAskedForWhenTheFilmIsResumed() {
        val ways = listOf<DataSource.() -> Unit>(
            // The index at the end of the file, then at its beginning.
            {
                openAt(BEGINNING)
                readToTheEnd()
            },
            {
                openAt(0)
                readToTheEnd()
            },
        )
        for (way in ways) {
            asked.clear()
            val opening = opening(isResumed = true)
            // It would wait for longer than the test does: only the cancellation ends it.
            val source = KeepingDataSource(Server(), opening, pause = { Thread.sleep(10 * MOST_MS) })
            source.know(opening)
            val failure = cancelled { source.way() }
            assertTrue("$failure", failure is InterruptedIOException)
            source.close()
            assertEquals(emptyList<Long>(), asked)
            source.openAt(RESUMED)
            assertArrayEquals(film.copyOfRange(RESUMED, film.size), source.readToTheEnd())
            assertEquals(listOf(RESUMED.toLong()), asked)
        }
    }

    @Test
    fun aPlayerThatDoesNotMoveIsGivenWhatFollowsAfterOneWait() {
        val opening = opening(isResumed = true)
        val source = KeepingDataSource(Server(), opening, pause = pauses::add)
        source.know(opening)
        source.openAt(0)
        assertArrayEquals(film, source.readToTheEnd())
        source.close()
        assertEquals(listOf(300L), pauses)
        assertEquals(listOf(BEGINNING.toLong()), asked)
    }

    @Test
    fun nothingWaitsWhenTheFilmPlaysFromItsBeginning() {
        val opening = opening(isResumed = false)
        val source = KeepingDataSource(Server(), opening, pause = pauses::add)
        source.know(opening)
        source.openAt(BEGINNING)
        assertArrayEquals(film.copyOfRange(BEGINNING, film.size), source.readToTheEnd())
        assertEquals(emptyList<Long>(), pauses)
        assertEquals(listOf(BEGINNING.toLong()), asked)
    }

    /** The move came first: the part wanted is not held back. */
    @Test
    fun nothingWaitsWhereTheFilmIsResumed() {
        val opening = opening(isResumed = true)
        val source = KeepingDataSource(Server(), opening, pause = pauses::add)
        source.know(opening)
        source.openAt(RESUMED)
        assertEquals(emptyList<Long>(), pauses)
        assertEquals(listOf(RESUMED.toLong()), asked)
    }

    /** So close to the beginning that it is what follows it, the player having moved before anything waited. */
    @Test
    fun nothingWaitsWhereTheFilmIsResumedJustPastWhatIsKept() {
        val opening = opening(isResumed = true)
        val source = KeepingDataSource(Server(), opening, pause = pauses::add)
        source.know(opening)
        source.openAt(BEGINNING)
        opening.moved()
        assertArrayEquals(film.copyOfRange(BEGINNING, film.size), source.readToTheEnd())
        assertEquals(emptyList<Long>(), pauses)
        assertEquals(listOf(BEGINNING.toLong()), asked)
    }

    /** The player does not move before it knows the tracks, which may be told further than what is kept. */
    @Test
    fun nothingWaitsBeforeTheTracksAreKnown() {
        val opening = opening(isResumed = true)
        val source = KeepingDataSource(Server(), opening, pause = pauses::add)
        source.know(opening, areTracksKnown = false)
        source.openAt(0)
        assertArrayEquals(film, source.readToTheEnd())
        assertEquals(emptyList<Long>(), pauses)
    }

    private companion object {
        val NAME = KeptName("source", "movie 1")
        const val BEGINNING = 40
        const val INDEX = 900
        const val RESUMED = 500
        const val MOST_MS = 5_000L
    }
}
