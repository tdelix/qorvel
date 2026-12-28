package io.github.zimbrel.qorvel.tv.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class KeptOpeningsTest {
    @get:Rule
    val temporary = TemporaryFolder()
    private val folder by lazy { File(temporary.root, "openings") }

    /** What is kept is kept before the call returns. */
    private fun store(most: Long = 1_000_000, mostOfOne: Int = 100_000) =
        KeptOpenings(folder, CoroutineScope(Job()), Dispatchers.Unconfined, most, mostOfOne, leastFree = 1_000_000, freeSpace = { free })

    private var free = 10_000_000L

    private fun name(title: String, part: String? = null, source: String = "source") = KeptName(source, title, part)

    private fun bytes(size: Int, seed: Int = 1) = ByteArray(size) { (it * seed).toByte() }

    private fun opening(size: Int = 1_000, length: Long = 1_000_000, tag: String? = "\"a\"", date: String? = null) =
        Opening(FileStamp(length, tag, date), listOf(Piece(0, bytes(size / 2)), Piece(length - size / 2, bytes(size / 2, seed = 3))))

    private fun files() = folder.walk().filter { it.isFile }.toList()

    @Test
    fun whatIsKeptIsReadBackByAnotherRun() {
        store().write(name("a"), opening())
        val read = checkNotNull(store().read(name("a")))
        assertEquals(1_000_000L, read.stamp.length)
        assertEquals("\"a\"", read.stamp.tag)
        assertNull(read.stamp.date)
        assertArrayEquals(bytes(500), read.pieceAt(0)?.bytes)
        assertArrayEquals(bytes(500, seed = 3), read.pieceAt(999_999)?.bytes)
        assertNull(read.pieceAt(500))
        assertNull(store().read(name("b")))
    }

    @Test
    fun aFileDamagedOrCutIsDeletedAndCountsForNothing() {
        val store = store()
        val file = store.fileOf(name("a"))
        val damages = mapOf<String, (ByteArray) -> ByteArray>(
            "a byte changed" to { it.also { bytes -> bytes[300] = (bytes[300] + 1).toByte() } },
            "the length changed" to { it.also { bytes -> bytes[9] = 7 } },
            "cut" to { it.copyOf(it.size - 200) },
            "cut at its start" to { it.copyOf(5) },
            "empty" to { ByteArray(0) },
            "something else" to { ByteArray(5_000) { 1 } },
            "far too long" to { ByteArray(200_000) },
        )
        damages.forEach { (what, damaged) ->
            store.write(name("a"), opening())
            file.writeBytes(damaged(file.readBytes()))
            assertNull(what, store.read(name("a")))
            assertFalse(what, file.exists())
        }
    }

    @Test
    fun theFilmsOpenedTheLongestAgoLeaveFirst() {
        val store = store(most = 60_000)
        listOf("a", "b", "c").forEachIndexed { index, title ->
            store.write(name(title), opening(size = 15_000))
            store.fileOf(name(title)).setLastModified(1_000_000L * (index + 1))
        }
        // Opened again: it is now the last one.
        assertNotNull(store.read(name("a")))
        store.write(name("d", source = "another"), opening(size = 15_000))
        assertNull(store.read(name("b")))
        listOf(name("a"), name("c"), name("d", source = "another")).forEach { assertNotNull(store.read(it)) }
        assertTrue(files().sumOf { it.length() } <= 60_000)
    }

    @Test
    fun aFilmWhoseOpeningIsTooLongIsNotKept() {
        store(mostOfOne = 999).write(name("a"), opening(size = 1_000))
        assertEquals(emptyList<File>(), files())
    }

    @Test
    fun nothingIsWrittenWhereLittleRoomIsLeft() {
        val store = store()
        free = 1_000_500
        store.write(name("a"), opening(size = 1_000))
        assertEquals(emptyList<File>(), files())
        free = 1_010_000
        store.write(name("a"), opening(size = 1_000))
        assertNotNull(store.read(name("a")))
        // Nor is a film of before given up for one that will not be written.
        free = 0
        store(most = 6_000).write(name("b"), opening(size = 1_000))
        assertNotNull(store.read(name("a")))
    }

    @Test
    fun aFilmRefusedIsNotKeptAgainForThirtyDays() {
        val store = store()
        store.write(name("a"), opening())
        store.refuse(name("a"))
        assertTrue(store.isRefused(name("a")))
        assertFalse(store.isRefused(name("a", "1")))
        assertNull(store.read(name("a")))
        inUse(store).run { read(); known(); shown() }
        assertNull("nothing is kept", store.read(name("a")))
        store.forget("source", "a")
        assertTrue("seen or taken out, it is the same file", store.isRefused(name("a")))
        val day = 24 * 3_600_000L
        val refusal = files().single()
        refusal.setLastModified(System.currentTimeMillis() - 29 * day)
        assertTrue(store.isRefused(name("a")))
        refusal.setLastModified(System.currentTimeMillis() - 31 * day)
        assertFalse(store.isRefused(name("a")))
        store.write(name("b"), opening())
        assertFalse("and leaves no trace", refusal.exists())
        store.refuse(name("a"))
        store.forget("source")
        assertFalse("nor once its source is deleted", store.isRefused(name("a")))
    }

    @Test
    fun aStorageThatTakesNothingIsNoFailure() {
        folder.writeText("a file where the folder should be")
        val store = store()
        store.write(name("a"), opening())
        assertNull(store.read(name("a")))
        store.forget("source", "a")
        store.forget("source")
    }

    @Test
    fun aTitleIsForgottenWithItsPartsAndASourceWithItsTitles() {
        val store = store()
        val all = listOf(name("a"), name("a", "1"), name("a", "2"), name("b"), name("a", source = "another"))
        fun kept() = all.filter { store.fileOf(it).exists() }
        all.forEach { store.write(it, opening()) }
        assertEquals(all, kept())
        store.forget(name("a", "1"))
        assertEquals(all - name("a", "1"), kept())
        store.forget("source", "a")
        assertEquals(listOf(name("b"), name("a", source = "another")), kept())
        store.forget("source")
        assertEquals(listOf(name("a", source = "another")), kept())
    }

    @Test
    fun theNamesOfTheFilesTellNothing() {
        store().write(KeptName("source-7", "movie 2001", "4001"), opening())
        val path = files().single().relativeTo(folder).path
        listOf("source", "movie", "2001", "4001").forEach { assertFalse(path, it in path) }
        assertEquals("KeptName", KeptName("source-7", "movie 2001").toString())
    }

    private fun inUse(store: KeptOpenings, name: KeptName = name("a"), isOneStream: Boolean = true, isElsewhereWanted: Boolean = true) =
        OpeningInUse(store, name, { isOneStream }, { isElsewhereWanted })

    private val stamp = FileStamp(1_000_000, null, null)

    /** The beginning, the index, then the beginning again. */
    private fun OpeningInUse.read() {
        assertTrue(load())
        for ((from, size) in listOf(0L to 300, 999_000L to 1_000, 0L to 400)) {
            answered(stamp)
            received(from, bytes(1_000, seed = 5), 0, size)
        }
    }

    @Test
    fun whatWasReadBeforeTheFilmIsKnownIsKeptOnceItsPictureIsThere() {
        val store = store()
        val opening = inUse(store)
        opening.read()
        opening.known()
        opening.received(400, bytes(1_000), 0, 1_000)
        assertEquals("before the picture", emptyList<File>(), files())
        opening.shown()
        val kept = checkNotNull(store.read(name("a")))
        assertArrayEquals("what is read twice is kept once", bytes(400, seed = 5), kept.pieceAt(0)?.bytes)
        assertEquals(listOf(400, 1_000), kept.pieces.map { it.bytes.size })
    }

    @Test
    fun nothingIsKeptOfAFilmLeftNorOfOneThatMayNotBeKnownAgain() {
        val store = store()
        inUse(store).run { read(); known(); leave(); shown() }
        inUse(store).run { load(); answered(null); received(0, bytes(100), 0, 100); known(); shown() }
        inUse(store).run { read(); answered(FileStamp(1_000_001, null, null)); known(); shown() }
        inUse(store).run { read(); shown() }
        assertFalse(inUse(store, isOneStream = false).load())
        // Nearly all of it: nothing would be asked for, and nothing would tell the file changed.
        inUse(store).run { load(); answered(FileStamp(1_000, null, null)); received(0, bytes(600), 0, 600); known(); shown() }
        val narrow = store(mostOfOne = 1_300)
        inUse(narrow).run { read(); known(); shown() }
        assertEquals(emptyList<File>(), files())
    }

    @Test
    fun aFileThatIsNotTheOneKeptIsRefusedAndTheCopyDeleted() {
        val kept = opening(tag = "\"a\"", date = "Mon")
        val others = listOf(null, FileStamp(999_999, "\"a\"", "Mon"), FileStamp(1_000_000, "\"b\"", "Mon"), FileStamp(1_000_000, "\"a\"", "Tue"))
        val store = store()
        others.forEachIndexed { index, other ->
            val name = name("a$index")
            store.write(name, kept)
            val opening = inUse(store, name)
            opening.load()
            assertNotNull(opening.pieceAt(0))
            assertThrows(StaleOpeningException::class.java) { opening.answered(other) }
            assertTrue(opening.refuse())
            assertFalse("once", opening.refuse())
            opening.load()
            assertNull(opening.pieceAt(0))
            assertFalse(store.fileOf(name).exists())
            opening.answered(other)
            assertTrue(store.isRefused(name))
        }
        store.write(name("a"), kept)
        inUse(store).run { load(); answered(FileStamp(1_000_000, null, null)); assertNotNull(pieceAt(0)) }
    }

    /** What would be shown of it is asked for, until the server says the film is still that one. */
    @Test
    fun nothingKeptIsShownBeforeTheServerAnswered() {
        val store = store()
        store.write(name("a"), opening())
        val opening = inUse(store, isElsewhereWanted = false)
        opening.load()
        assertNotNull("what tells where the pictures are", opening.pieceAt(0))
        opening.known()
        assertNull(opening.pieceAt(0))
        opening.answered(FileStamp(1_000_000, "\"a\"", null))
        opening.shown()
        assertFalse("not to blame any more", opening.refuse())
    }

    /** Resumed in what was kept, it shows a picture before any answer. */
    @Test
    fun anOpeningThatShowedAPictureIsStillRefusedWhenTheFileIsAnother() {
        val store = store()
        listOf(1_000_000L, 999_999L).forEach { length ->
            store.write(name("a"), opening())
            val opening = inUse(store)
            opening.load()
            opening.known()
            assertNotNull(opening.pieceAt(100))
            opening.shown()
            if (length == 1_000_000L) {
                opening.answered(stamp)
                assertFalse(opening.refuse())
            } else {
                assertThrows(StaleOpeningException::class.java) { opening.answered(FileStamp(length, null, null)) }
                assertTrue(opening.refuse())
            }
        }
    }

    /** The film read from its beginning without its index, then left once [seen] was told of its places. */
    private fun OpeningInUse.playedWithoutIndex(places: FilmPlaces, seen: FilmPlaces.() -> Unit) {
        load()
        answered(stamp)
        received(0, bytes(300), 0, 300)
        known()
        shown()
        places.seen()
        leave()
    }

    @Test
    fun whereTheFilmWasSeenIsKeptAsItIsLeftAndGrowsFromOnePlayToTheNext() {
        val store = store()
        fun played(seen: FilmPlaces.() -> Unit) = FilmPlaces().also { OpeningInUse(store, name("a"), { true }, { false }, it).playedWithoutIndex(it, seen) }
        fun kept() = checkNotNull(store.read(name("a")))
        played { loaded(0, 100); loaded(40, 500); loaded(70, null) }
        assertEquals(listOf(100L, 500L), kept().places?.places?.toList())
        assertEquals(listOf(0L, 40L), kept().places?.timesUs?.toList())
        assertEquals(70L, kept().places?.untilUs)
        assertArrayEquals("with its beginning", bytes(300), kept().pieceAt(0)?.bytes)
        played { assertTrue(leadsTo(70)); assertFalse(leadsTo(71)); loaded(80, 900) }
        assertEquals(listOf(100L, 500L, 900L), kept().places?.places?.toList())
        played { indexed(listOf(0L to 100L, 90L to 2_000L)) }
        assertEquals(true, kept().places?.isWhole)
        val modified = store.fileOf(name("a")).readBytes()
        played { assertTrue(isWhole) }
        assertArrayEquals(modified, store.fileOf(name("a")).readBytes())
    }

    @Test
    fun placesAreKeptOnlyBesideTheOpeningOfTheSameFile() {
        val store = store()
        val known = FilmPlaces.Known(longArrayOf(0), longArrayOf(100), 50)
        store.keepPlaces(name("none"), known) { stamp }
        assertEquals(emptyList<File>(), files())
        fun beginning() = Opening(stamp, listOf(Piece(0, bytes(300))))
        store.write(name("a"), beginning())
        store.keepPlaces(name("a"), known) { FileStamp(999_999, null, null) }
        store.keepPlaces(name("a"), known) { null }
        assertNull(store.read(name("a"))?.places)
        store.keepPlaces(name("a"), known) { stamp }
        assertEquals(50L, store.read(name("a"))?.places?.untilUs)
        store.write(name("b"), opening(tag = null))
        store.keepPlaces(name("b"), known) { stamp }
        assertNull("its index is held already", store.read(name("b"))?.places)
    }

    @Test
    fun theOpeningOfAnotherFileTakesItsPlacesWithIt() {
        val store = store()
        store.write(name("a"), Opening(stamp, listOf(Piece(0, bytes(300))), FilmPlaces.Known(longArrayOf(0), longArrayOf(100), 50)))
        val places = FilmPlaces()
        val opening = OpeningInUse(store, name("a"), { true }, { true }, places)
        opening.load()
        assertTrue(places.leadsTo(50))
        assertThrows(StaleOpeningException::class.java) { opening.answered(FileStamp(999_999, null, null)) }
        assertTrue(opening.refuse())
        assertFalse(places.leadsTo(0))
        opening.load()
        places.loaded(0, 100)
        opening.leave()
        assertFalse(store.fileOf(name("a")).exists())
    }
}
