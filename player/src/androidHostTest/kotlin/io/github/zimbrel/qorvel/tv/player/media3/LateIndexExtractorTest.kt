package io.github.zimbrel.qorvel.tv.player.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.Extractor
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.media3.extractor.text.DefaultSubtitleParserFactory
import androidx.media3.test.utils.FakeExtractorInput
import androidx.media3.test.utils.FakeExtractorOutput
import io.github.zimbrel.qorvel.teststreams.MkvIndex
import io.github.zimbrel.qorvel.teststreams.TestStreams
import io.github.zimbrel.qorvel.tv.player.FilmPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.EOFException

/** What the late index changes to how a film is read, and what it leaves alone. */
@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class LateIndexExtractorTest {
    @Test
    fun onlyAMatroskaFilmIsReadAnotherWay() {
        val usual = DefaultExtractorsFactory().createExtractors().map { it.javaClass }
        val late = LateIndexExtractors(FilmPlaces()) { false }.createExtractors().map { it.javaClass }
        assertEquals(usual.map { if (it == MatroskaExtractor::class.java) LateIndexExtractor::class.java else it }, late)
    }

    /** The head of the next cluster was read, not its pictures, when the viewer went back into the one before, which has two to start from. */
    @Test
    fun aPictureReadAfterAMoveBackIsInTheClusterItIsReadFrom() {
        val film = TestStreams.film(MkvIndex.AT_THE_END)
        val clusters = film.placesOf(byteArrayOf(0x1F, 0x43, 0xB6.toByte(), 0x75)).map { it + CLUSTER_HEAD }
        val second = film.placesOf(byteArrayOf(0x81.toByte(), (SECOND_MS shr 8).toByte(), SECOND_MS.toByte(), 0)).first { it > clusters[5] }
        check(second < clusters[6])
        film[second + 3] = 0x80.toByte()

        val places = FilmPlaces()
        val extractor = LateIndexExtractor(places, DefaultSubtitleParserFactory(), MatroskaExtractor.FLAG_DISABLE_SEEK_FOR_CUES)
        extractor.init(FakeExtractorOutput())
        fun read(input: FakeExtractorInput) {
            while (input.position < clusters[6]) check(extractor.read(input, PositionHolder()) == Extractor.RESULT_CONTINUE)
        }
        assertThrows(EOFException::class.java) { read(FakeExtractorInput.Builder().setData(film.copyOf(clusters[6] + IN_FIRST_PICTURE)).build()) }
        extractor.seek(clusters[5].toLong(), 5 * C.MICROS_PER_SECOND)
        read(FakeExtractorInput.Builder().setData(film).build().apply { setPosition(clusters[5]) })
        assertEquals(clusters[5].toLong(), places.before(5 * C.MICROS_PER_SECOND + SECOND_MS * 1_000L))
    }

    private fun ByteArray.placesOf(id: ByteArray) = (0..size - id.size).filter { at -> id.indices.all { this[at + it] == id[it] } }

    private companion object {
        const val CLUSTER_HEAD = 12

        /** Past the time a cluster starts with, in what tells of its first picture. */
        const val IN_FIRST_PICTURE = 20

        /** A picture in the middle of its cluster. */
        const val SECOND_MS = 480
    }
}
