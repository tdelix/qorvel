package io.github.zimbrel.qorvel.tv.movies

import io.github.zimbrel.qorvel.core.db.TitleListStore
import io.github.zimbrel.qorvel.core.overlay.ProfileTitles
import io.github.zimbrel.qorvel.core.overlay.Title
import io.github.zimbrel.qorvel.core.overlay.TitleKind
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.ui.TestAppData
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** The favourites and the playlists of the titles, written on the data of the apps. */
class TitleListWriterTest {
    private val support = TestAppData()
    private val data get() = support.data

    @AfterTest
    fun stop() = support.close()

    private suspend fun titles(profileId: String): ProfileTitles = data.overlayEditor.await().profile(profileId).titles

    private suspend fun writer(profileId: String? = null, kind: TitleKind = TitleKind.MOVIES) = titles(profileId ?: data.viewers.id()).let { of -> TitleListWriter(kind) { write -> of.write() } }

    private fun listed(key: String, kind: TitleKind = TitleKind.MOVIES) = ListedTitle(Title(kind, "panel", key), "Film $key")

    private suspend fun told(profileId: String? = null): String = titles(profileId ?: data.viewers.id()).playlists().joinToString { list -> "${list.name}[${list.titles.joinToString(" ") { it.key }}]" }

    @Test
    fun aPlaylistIsMadeOfATitleFilledRenamedAndDeleted() = runBlocking {
        val writer = writer()
        val made = writer.make("Soirée", listed("1"))
        assertEquals(GestureEnd.Done, made.end)
        assertEquals(GestureEnd.Done, writer.add(made.line, listed("2")))
        assertEquals("Soirée[1 2]", told())
        assertEquals(GestureEnd.Done, writer.remove(made.line, listed("1").title))
        assertEquals("Soirée[2]", told())
        assertEquals(GestureEnd.Done, writer.putBack(made.line, listed("1").title))
        assertEquals("Soirée[1 2]", told(), "back where it was")
        assertEquals(GestureEnd.Done, writer.rename(made.line, "Hiver"))
        assertEquals("Hiver[1 2]", told())
        assertEquals(GestureEnd.Done, writer.delete(made.line))
        assertEquals("", told())
        assertEquals(GestureEnd.Done, writer.rename(made.line, "Hiver"))
        assertEquals("Hiver[1 2]", told(), "there again")
    }

    /** One that is gone meanwhile, or that is of the other kind. */
    @Test
    fun whatCannotBeAddedSaysSo() = runBlocking {
        val writer = writer()
        val made = writer.make("Soirée", null)
        writer.delete(made.line)
        assertEquals(GestureEnd.Failed, writer.add(made.line, listed("1")))
        val ofMovies = writer.make("Hiver", null)
        assertEquals(GestureEnd.Failed, writer(kind = TitleKind.SERIES).add(ofMovies.line, listed("1", TitleKind.SERIES)))
        assertEquals("Hiver[]", told())
    }

    /** As those of its channels: the favourites are free, the playlists wait for the PIN. */
    @Test
    fun aChildKeepsFavouritesAloneWithoutItsPin() = runBlocking {
        val own = data.viewers.id()
        data.database.await().profileQueries.insertChild("child", "child", ByteArray(32), ByteArray(16), 1L, 1L)
        val writer = writer("child")
        assertEquals(GestureEnd.Done, writer.setFavourite(listed("1"), isFavourite = true))
        assertEquals(GestureEnd.Locked, writer.make("Soirée", listed("1")).end)
        assertEquals(GestureEnd.Locked, writer.add(OwnLine.Playlist("any"), listed("1")))
        assertEquals("", told("child"))
        assertEquals(GestureEnd.Done, writer(own).make("Soirée", null).end)
    }

    @Test
    fun aFavouriteComesAndGoes() = runBlocking {
        val writer = writer()
        val store = TitleListStore(data.database.await(), Dispatchers.IO)
        assertEquals(GestureEnd.Done, writer.setFavourite(listed("1"), isFavourite = true))
        // Of no catalogue yet: kept all the same.
        assertEquals(true, store.isAway())
        assertEquals(GestureEnd.Done, writer.setFavourite(listed("1"), isFavourite = false))
        assertEquals(false, store.isAway())
    }

    private suspend fun TitleListStore.isAway(): Boolean = movies(data.viewers.id(), "panel").first().favourites.isAway
}
