package io.github.zimbrel.qorvel.tv.player.media3

import android.net.Uri
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.test.utils.robolectric.RobolectricUtil
import androidx.test.core.app.ApplicationProvider
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.KeptName
import io.github.zimbrel.qorvel.tv.player.KeptOpenings
import io.github.zimbrel.qorvel.tv.player.OpeningInUse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.InterruptedIOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * Whether Media3 itself moves while it is waited for, in films it reads differently. No wait ends by itself here: one
 * that the player does not cut short keeps the film from playing, however slow the machine is.
 */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class KeptOpeningMoveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val players = RealPacePlayers()
    private val asked = CopyOnWriteArrayList<Long>()

    private val waits = AtomicInteger()
    private val store by lazy { KeptOpenings(temporary.root, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined, leastFree = 0) }

    @After
    fun tearDown() = players.close()

    private inner class Server(private val film: ByteArray) : DataSource {
        private var position = 0
        private var uri: Uri? = null

        override fun open(dataSpec: DataSpec): Long {
            asked += dataSpec.position
            uri = dataSpec.uri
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
        override fun getUri() = uri
        override fun close() = Unit
    }

    private fun file(path: String) = TestStreams.inParts(path, null).body!!.let { body -> Buffer().also(body::writeTo).readByteArray() }

    /** On the loader's thread, which Media3 interrupts as the player moves. */
    private fun untilCut() {
        Thread.sleep(2 * TIMEOUT_MS)
        error("never cut short")
    }

    /** [source], on a loader so slow that the player moves before anything is asked for past what is kept of [opening]. */
    private inner class Late(private val source: DataSource, private val opening: OpeningInUse) : DataSource by source {
        private var position = 0L
        private var isLate = true

        override fun open(dataSpec: DataSpec): Long {
            position = dataSpec.position
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (isLate && opening.isMoveDue(position)) {
                isLate = false
                try {
                    untilCut()
                } catch (e: InterruptedException) {
                    throw InterruptedIOException(e.message)
                }
            }
            return source.read(buffer, offset, length).also { if (it > 0) position += it }
        }

        override fun getResponseHeaders(): Map<String, List<String>> = source.responseHeaders
    }

    /** Until the film can play from [startMs]. */
    private fun play(film: ByteArray, startMs: Long, pause: () -> Unit = ::untilCut, isLate: Boolean = false) {
        asked.clear()
        waits.set(0)
        val opening = OpeningInUse(store, NAME, { true }, { startMs > 0 })
        val player = players.create(ApplicationProvider.getApplicationContext())
        try {
            val source = DataSource.Factory {
                val kept = KeepingDataSource(Server(film), opening) {
                    waits.incrementAndGet()
                    pause()
                }
                if (isLate) Late(kept, opening) else kept
            }
            player.setMediaSource(ProgressiveMediaSource.Factory(source, KnowingExtractors(opening)).createMediaSource(MediaItem.fromUri("http://film.invalid/a")), startMs)
            player.prepare()
            RobolectricUtil.runLooperUntil(Looper.getMainLooper(), { player.playbackState == Player.STATE_READY }, TIMEOUT_MS, Clock.DEFAULT)
            opening.shown()
        } catch (e: TimeoutException) {
            throw AssertionError("from $startMs: no picture, $waits waits, asked for $asked", e)
        } finally {
            player.release()
        }
    }

    private fun endOfTheBeginning() = store.read(NAME)!!.pieces.minBy { it.start }.end

    private fun keep(film: ByteArray) {
        play(film, startMs = 0)
        assertNotNull(store.read(NAME))
    }

    /** [film], whose sound starts further than what is kept of it, as where the picture weighs much: only then are its tracks known. */
    private fun withLateSound(film: ByteArray): ByteArray {
        val sound = (film.indices step PACKET).first { at -> (film[at + 1].toInt() and 0x1F shl 8 or (film[at + 2].toInt() and 0xFF)) == SOUND_PID }
        val nothing = byteArrayOf(0x47, 0x1F, -1, 0x10) + ByteArray(PACKET - 4) { -1 }
        return film.copyOf(sound) + ByteArray(PACKET * 1_000) { nothing[it % PACKET] } + film.copyOfRange(sound, film.size)
    }

    @Test
    fun aFilmWhoseTracksAreToldPastWhatIsKeptWaitsForNothing() {
        val film = withLateSound(file(TestStreams.longTs.path))
        keep(film)
        for (startMs in listOf(300L, 3_000, 200_000)) {
            play(film, startMs, pause = {})
            assertEquals("from $startMs", 0, waits.get())
            // Needed: the player finds there what it lacks to move.
            assertEquals("from $startMs", endOfTheBeginning(), asked.first())
        }
    }

    /** In its middle, then a few seconds from its beginning; it lasts twelve. */
    @Test
    fun aMatroskaFilmIsAskedOnceForWhereItIsResumed() {
        val film = file(TestStreams.movie.path)
        keep(film)
        val end = endOfTheBeginning()
        for (startMs in listOf(6_000L, 2_000)) {
            for (isLate in listOf(false, true)) {
                play(film, startMs, isLate = isLate)
                assertEquals("from $startMs: $asked", 1, asked.size)
                assertTrue("from $startMs: $asked past $end", asked.single() > end)
            }
        }
    }

    @Test
    fun aTransportStreamMovesWhileItIsWaitedFor() {
        val film = file(TestStreams.longTs.path)
        keep(film)
        for (startMs in listOf(20_000L, 200_000)) {
            play(film, startMs)
            assertFalse("from $startMs: $asked", endOfTheBeginning() in asked)
        }
    }

    /** What is wanted there is what follows the beginning. */
    @Test
    fun aFilmResumedAtItsVeryBeginningIsNotWaitedForOnceItMoved() {
        val film = file(TestStreams.movie.path)
        keep(film)
        val end = endOfTheBeginning()
        play(film, startMs = 300)
        assertEquals(listOf(end), asked)
        play(film, startMs = 300, isLate = true)
        assertEquals(listOf(end), asked)
        assertEquals(0, waits.get())
    }

    private companion object {
        val NAME = KeptName("source", "movie 1")
        const val PACKET = 188
        const val SOUND_PID = 0x101
        const val TIMEOUT_MS = 30_000L
    }
}
