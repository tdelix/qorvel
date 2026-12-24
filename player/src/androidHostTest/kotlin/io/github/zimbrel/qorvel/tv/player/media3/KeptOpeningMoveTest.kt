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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.concurrent.CopyOnWriteArrayList

/** Whether Media3 itself moves while it is waited for, in films it reads differently: a wait that runs to its end is time lost. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class KeptOpeningMoveTest {
    @get:Rule
    val temporary = TemporaryFolder()

    private val players = RealPacePlayers()
    private val asked = CopyOnWriteArrayList<Long>()

    /** Whether each wait was cut short, as it is when the player moves. */
    private val waits = CopyOnWriteArrayList<Boolean>()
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

    private fun pause(ms: Long) = try {
        Thread.sleep(ms)
        waits += false
    } catch (e: InterruptedException) {
        waits += true
        throw e
    }

    /** Until the film can play from [startMs]. */
    private fun play(film: ByteArray, startMs: Long) {
        asked.clear()
        waits.clear()
        val opening = OpeningInUse(store, NAME, { true }, { startMs > 0 })
        val player = players.create(ApplicationProvider.getApplicationContext())
        try {
            val sources = ProgressiveMediaSource.Factory({ KeepingDataSource(Server(film), opening, ::pause) }, KnowingExtractors(opening))
            player.setMediaSource(sources.createMediaSource(MediaItem.fromUri("http://film.invalid/a")), startMs)
            player.prepare()
            RobolectricUtil.runLooperUntil(Looper.getMainLooper(), { player.playbackState == Player.STATE_READY }, TIMEOUT_MS, Clock.DEFAULT)
            opening.shown()
        } finally {
            player.release()
        }
    }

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
            play(film, startMs)
            assertEquals("from $startMs", emptyList<Boolean>(), waits)
            // Needed: the player finds there what it lacks to move.
            assertEquals("from $startMs", store.read(NAME)!!.pieces.minBy { it.start }.end, asked.first())
        }
    }

    @Test
    fun aFilmMovesWhileItIsWaitedFor() {
        for ((film, starts) in listOf(file(TestStreams.movie.path) to listOf(3_000L, 9_000), file(TestStreams.longTs.path) to listOf(20_000L, 200_000))) {
            store.forget(NAME)
            keep(film)
            val end = store.read(NAME)!!.pieces.minBy { it.start }.end
            for (startMs in starts) {
                play(film, startMs)
                assertFalse("from $startMs: $waits", false in waits)
                assertFalse("from $startMs: $asked", end in asked)
            }
        }
    }

    @Test
    fun aFilmResumedCloseToItsBeginningLosesNoTime() {
        val film = file(TestStreams.movie.path)
        keep(film)
        repeat(5) {
            play(film, startMs = 300)
            assertFalse("$waits", false in waits)
            assertEquals(1, asked.size)
        }
    }

    private companion object {
        val NAME = KeptName("source", "movie 1")
        const val PACKET = 188
        const val SOUND_PID = 0x101
        const val TIMEOUT_MS = 10_000L
    }
}
