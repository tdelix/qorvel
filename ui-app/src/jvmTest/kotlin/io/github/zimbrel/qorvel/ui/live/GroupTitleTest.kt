package io.github.zimbrel.qorvel.ui.live

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.model.grouping
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.PersonalGroup
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.TestAppData
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer

/** What the groups of the list are called, read in French: never a code, nor "unknown country" for a country that is known. */
class GroupTitleTest {
    private val before = Locale.getDefault()

    @BeforeTest
    fun french() = Locale.setDefault(Locale.FRANCE)

    @AfterTest
    fun restore() = Locale.setDefault(before)

    @Test fun aCountry() = assertEquals("France", titleOf(Country("FR")))

    @Test fun aRegionKeepsItsOwnName() = assertEquals("LATAM", titleOf(Country("LATAM")))

    @Test fun noCountry() = assertEquals("Pays inconnu", titleOf(Country(null)))

    @Test fun aTheme() = assertEquals("Jeunesse", titleOf(Theme("kids")))

    @Test fun noThemeOrOneOfALaterVersion() = assertEquals(listOf("Autres", "Autres"), titlesOf(Theme(null).group(), Theme("invented").group()))

    @Test fun aThemeUnderItsCountry() = assertEquals("Belgique · Sport", titleOf(CountryTheme("BE", "sport")))

    @Test fun aThemeUnderNoCountry() = assertEquals("Pays inconnu · Autres", titleOf(CountryTheme(null, "other")))

    @Test fun theFavourites() = assertEquals("Favoris", titleOf(OrderContainer.Favourites))

    @Test fun theNameGivenByTheProviderOrTheViewer() =
        assertEquals(listOf("FR| Cinéma", "Mes chaînes"), titlesOf(ProviderGroup("s", "12").group("FR| Cinéma"), PersonalGroup("p1").group("Mes chaînes")))

    @Test fun aProvidersGroupWithoutAName() =
        assertEquals(listOf("Sans groupe", "Sans groupe"), titlesOf(ProviderGroup("s", "12").group(), ProviderGroup("s", "").group("")))

    @Test
    fun aListOfAProviderInItsThreeRankings() {
        val server = MockWebServer().apply { enqueue(MockResponse.Builder().body(LIST).build()); start() }
        TestAppData().use { support ->
            val groups = runBlocking {
                withTimeout(60_000) {
                    val data = support.data
                    data.importer.await().import(data.sources.await().add("List", null, SourceSecrets.M3u(server.url("/a.m3u").toString())))
                    // The list shows before its channels are classified: "unknown country" alone, until they are.
                    ChannelRanking.entries.associateWith { ranking -> data.liveGroups(ranking.grouping).first { it != null && it.size > 1 }!! }
                }
            }
            val titles = groups.mapValues { (_, shown) -> titlesOf(*shown.toTypedArray()).toSet() }
            assertEquals(setOf("France", "Belgique", "Allemagne", "LATAM", "Pays inconnu"), titles[ChannelRanking.COUNTRY])
            assertEquals(setOf("Sport", "Infos", "Jeunesse", "Cinéma", "Autres"), titles[ChannelRanking.THEME])
            assertEquals(
                setOf("France · Sport", "France · Infos", "Belgique · Jeunesse", "Allemagne · Sport", "LATAM · Cinéma", "Pays inconnu · Autres"),
                titles[ChannelRanking.COUNTRY_THEME],
            )
            assertTrue(groups.values.flatten().flatMap { it.channels }.all { it.name.isNotBlank() }, "a channel without a name shows its number")
        }
        server.close()
    }

    private fun OrderContainer.group(name: String? = null) = LiveGroup(encode(), name, emptyList())

    private fun titleOf(container: OrderContainer): String = titlesOf(container.group()).single()

    /** What the screen writes for [groups], once the texts have loaded. */
    @OptIn(ExperimentalComposeUiApi::class)
    private fun titlesOf(vararg groups: LiveGroup): List<String> {
        var read = emptyList<String>()
        val scene = ImageComposeScene(100, 100, density = Density(1f)) { read = groups.map { it.title() } }
        try {
            var nanos = 0L
            repeat(40) { if (read.isEmpty() || read.any(String::isEmpty)) { Thread.sleep(50); nanos += 16_000_000; scene.render(nanos) } }
        } finally {
            scene.close()
        }
        return read
    }

    private companion object {
        val LIST = """
            #EXTM3U
            #EXTINF:-1 group-title="FR| Sport",FR: Stade Un HD
            http://stream.invalid/1
            #EXTINF:-1 group-title="FR| Information",FR: Journal Deux
            http://stream.invalid/2
            #EXTINF:-1 group-title="BE| Jeunesse",BE: Petits Trois
            http://stream.invalid/3
            #EXTINF:-1 group-title="DE| Sport",DE: Stadion Vier
            http://stream.invalid/4
            #EXTINF:-1 group-title="LATAM| Cinéma",LATAM: Pantalla Cinco
            http://stream.invalid/5
            #EXTINF:-1,Sans rien
            http://stream.invalid/6
            #EXTINF:-1 group-title="",
            http://stream.invalid/7
        """.trimIndent()
    }
}
