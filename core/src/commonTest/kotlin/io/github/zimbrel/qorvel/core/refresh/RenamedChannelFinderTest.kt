package io.github.zimbrel.qorvel.core.refresh

import io.github.zimbrel.qorvel.core.refresh.SameChannelReason.LOGO
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason.NAME
import io.github.zimbrel.qorvel.core.refresh.SameChannelReason.STREAM
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Fictive values only. */
class RenamedChannelFinderTest {

    private val finder = RenamedChannelFinder()

    private fun channel(name: String, stream: String? = null, logo: String? = null, group: String? = null, tvgId: String? = null, key: String = name) =
        ComparedChannel(key, name, group, tvgId, logo, stream)

    /** The pairs as `gone > new`, with their reasons. */
    private suspend fun found(gone: List<ComparedChannel>, new: List<ComparedChannel>) =
        finder.find(gone, new).associate { "${it.goneKey} > ${it.newKey}" to it.reasons }

    private suspend fun scoreOf(gone: ComparedChannel, new: ComparedChannel): Int = finder.find(listOf(gone), listOf(new)).single().score

    @Test
    fun aChannelIsFoundAgainByItsStreamItsNameOrItsLogo() = runTest {
        assertEquals(
            mapOf(
                "Alpha > Omega" to setOf(STREAM),
                "FR| Bravo HD > Bravo (FR) 4K" to setOf(NAME),
                "Charlie > Delta Channel" to setOf(LOGO),
            ),
            found(
                listOf(channel("Alpha", stream = "s/1"), channel("FR| Bravo HD", stream = "s/2"), channel("Charlie", logo = "l/1"), channel("Nobody", stream = "s/3")),
                listOf(channel("Delta Channel", logo = "l/1"), channel("Bravo (FR) 4K", stream = "s/4"), channel("Omega", stream = "s/1"), channel("Stranger")),
            ),
        )
    }

    @Test
    fun falseFriendsAreNotProposed() = runTest {
        val pairs = listOf(
            "TF1" to "TF1 Séries Films", "TF1 Séries Films" to "TF1", "Canal+" to "Canal", "Canal+ Sport" to "Canal+ Décalé", "Eurosport 1" to "Eurosport 2",
            "ITV" to "ITV +1", "One Sport 1" to "Two Sport 2", "La Une" to "Fictive La Une", "FR| Alpha" to "UK| Alpha",
            "France 24" to "France 24 (Arabic)", "12" to "13",
        )
        pairs.forEach { (gone, new) ->
            assertEquals(emptyMap(), found(listOf(channel(gone)), listOf(channel(new))), "$gone, $new")
            assertEquals(emptyMap(), found(listOf(channel(gone, logo = "l/1")), listOf(channel(new, logo = "l/1"))), "$gone, $new, one logo for the family")
        }
        assertEquals(emptyMap(), found(listOf(channel("Alpha", tvgId = "alpha.fr")), listOf(channel("Alpha", tvgId = "alpha.be"))))
        assertEquals(emptyMap(), found(listOf(channel("Alpha", group = "FR| News")), listOf(channel("Alpha", group = "BE| News"))))
    }

    /** Of several that may be it, the surest; none when nothing tells which. */
    @Test
    fun aChannelBecomesOneChannelAtMost() = runTest {
        val qualities = found(listOf(channel("Alpha"), channel("Alpha HD")), listOf(channel("FR| Alpha HD"), channel("FR| Alpha")))
        assertEquals(setOf("Alpha > FR| Alpha", "Alpha HD > FR| Alpha HD"), qualities.keys)

        assertEquals(emptyMap(), found(listOf(channel("Alpha HD")), listOf(channel("Alpha 4K"), channel("Alpha FHD"))))
        assertEquals(emptyMap(), found(listOf(channel("Alpha 4K"), channel("Alpha FHD")), listOf(channel("Alpha HD"))))

        val streams = found(listOf(channel("Alpha HD", stream = "s/1")), listOf(channel("Alpha 4K", stream = "s/1"), channel("Alpha FHD", stream = "s/2")))
        assertEquals(mapOf("Alpha HD > Alpha 4K" to setOf(STREAM, NAME)), streams)
        // The one the surest pair leaves.
        val left = found(listOf(channel("Alpha", stream = "s/1"), channel("Alpha HD")), listOf(channel("Omega", stream = "s/1"), channel("Alpha 4K")))
        assertEquals(setOf("Alpha > Omega", "Alpha HD > Alpha 4K"), left.keys)
    }

    @Test
    fun theScoreTellsHowSureItIs() = runTest {
        val same = channel("Alpha", stream = "s/1", logo = "l/1", group = "News")
        val scores = listOf(
            scoreOf(same, same),
            scoreOf(channel("Alpha", stream = "s/1"), channel("Alpha HD", stream = "s/1")),
            scoreOf(channel("Alpha", stream = "s/1"), channel("Omega", stream = "s/1")),
            scoreOf(channel("Alpha", logo = "l/1"), channel("Alpha HD", logo = "l/1")),
            scoreOf(channel("Alpha"), channel("Alpha HD")),
            scoreOf(channel("Alpha Sports"), channel("Alpha Sport HD")),
            scoreOf(channel("Alpha", logo = "l/1"), channel("Omega", logo = "l/1")),
        )
        assertEquals(100, scores.first())
        assertEquals(scores.sortedDescending().distinct(), scores)
        assertTrue(scores.last() >= 50)
    }

    @Test
    fun theSurestComeFirst() = runTest {
        val found = finder.find(
            listOf(channel("Alpha", logo = "l/1"), channel("Bravo"), channel("Charlie", stream = "s/1")),
            listOf(channel("Omega", logo = "l/1"), channel("Bravo HD"), channel("Delta", stream = "s/1")),
        )
        assertEquals(listOf("Charlie", "Bravo", "Alpha"), found.map { it.goneName })
    }

    /** Placeholders: a channel that is off the air, separators, a logo for those that have none. */
    @Test
    fun whatManyChannelsHaveTellsNothing() = runTest {
        val gone = (1..9).map { channel("Gone $it x", stream = "s/off", key = "g$it") } + (1..9).map { channel(if (it == 1) "Event HD" else "Event", key = "e$it") }
        val new = listOf(channel("New", stream = "s/off"), channel("Event HD"))
        assertEquals(emptyMap(), found(gone, new))
    }

    @Test
    fun aValueThatTellsNothingMatchesNothing() = runTest {
        assertEquals(emptyMap(), found(listOf(channel("12"), channel("Alpha")), listOf(channel("FR| HD"), channel("Omega"))))
        assertEquals(emptyMap(), found(emptyList(), listOf(channel("Alpha"))))
        assertEquals(emptyMap(), found(listOf(channel("Alpha")), emptyList()))
    }

    /** They go to the screen, and maybe to a log. */
    @Test
    fun noAddressIsInWhatIsFound() = runTest {
        val secret = "fictive-pass"
        val gone = channel("Alpha", stream = "s/$secret/1", logo = "l/$secret")
        val new = channel("Omega", stream = "s/$secret/1", logo = "l/$secret")
        assertFalse(secret in finder.find(listOf(gone), listOf(new)).single().toString())
        assertFalse(secret in "$gone")
    }
}
