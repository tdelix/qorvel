package io.github.zimbrel.qorvel.tv

import android.database.sqlite.SQLiteDatabase
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.tv.live.passOf
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Unlocked
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What reads a channel, as the app keeps it: a setting of the device, whatever the profile, and no change of the list. */
@RunWith(RobolectricTestRunner::class)
class EngineChoiceGraphTest {

    @get:Rule
    val app = SourceTestApp()

    private val line = listOf(Channel("s", "1"), Channel("s", "1-HD"))
    private val toLibVlc = OrganizeGesture.ChooseEngine(line, EngineChoice.LIBVLC)

    @Test
    fun theChoiceOfTheMenuHoldsAtTheNextLaunchAndLeavesTheListAsItWas(): Unit = runBlocking {
        val graph = app.start()
        graph.database.await()
        assertTrue(MenuAction.CHOOSE_ENGINE in graph.organizer.actions)
        assertEquals(EngineChoice.AUTOMATIC, graph.organizer.engineOf(line))

        assertEquals(GestureEnd.Done, graph.organizer.write(toLibVlc).await())
        assertEquals(EngineChoice.LIBVLC, graph.organizer.engineOf(line))
        assertEquals(0, changesOfTheList())

        val next = app.start()
        next.database.await()
        assertEquals(line.associateWith { EngineChoice.LIBVLC }, next.engines.value)
        assertEquals(GestureEnd.Done, next.organizer.write(OrganizeGesture.ChooseEngine(line, EngineChoice.AUTOMATIC)).await())
        assertEquals(emptyMap<Channel, EngineChoice>(), next.engines.value)
    }

    /** As every setting of the device; but to have the channel it watches play, a child needs nobody. */
    @Test
    fun aChildGivesThePinInTheMenuAndNotOverTheChannel(): Unit = runBlocking {
        val graph = app.start()
        graph.database.await()
        assertTrue(graph.createProfile("Léa", Pin.of("4711")).await().isMade)
        val child = graph.profiles().first { all -> all.any { it.isChild } }.first { it.isChild }.id
        assertTrue(graph.useProfile(child).await())

        assertEquals(GestureEnd.Locked, graph.organizer.write(toLibVlc).await())
        assertEquals(emptyMap<Channel, EngineChoice>(), graph.engines.value)
        assertEquals(GestureEnd.Done, graph.organizer.write(Unlocked(toLibVlc, passOf(child))).await())
        assertEquals(EngineChoice.LIBVLC, graph.organizer.engineOf(line))

        val other = listOf(Channel("s", "2"))
        graph.useLibVlc(other).join()
        assertEquals(EngineChoice.LIBVLC, graph.organizer.engineOf(other))
    }

    private fun changesOfTheList(): Int = SQLiteDatabase.openDatabase(app.database.path, null, SQLiteDatabase.OPEN_READONLY).use { database ->
        listOf("overlay_field", "overlay_set").sumOf { table -> database.rawQuery("SELECT count(*) FROM $table", null).use { it.moveToFirst(); it.getInt(0) } }
    }
}
