package io.github.zimbrel.qorvel.core.classify

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** The copy of the iptv-org database the app carries, made from its channels.csv. Fictive channels. */
class ChannelDatabaseReductionTest {

    private val countries = ClassifyDictionaries.bundled.countries

    private val source = """
        id,name,alt_names,network,owners,country,categories,is_nsfw,launched,closed,replaced_by,website
        Zeta.fr,Zeta,,Net,Owner,FR,general,FALSE,,,,https://example.invalid/
        Gone.fr,Gone,,,,FR,news,FALSE,2001-01-01,2020-01-01,,
        Night.de,Night,,,,DE,xxx,TRUE,,,,
        Plain.it,Plain,,,,IT,,FALSE,,,,
        Isles.uk,Isles,,,,UK,news;business,FALSE,,,,
        Kosova.xk,Kosova,,,,XK,general,FALSE,,,,
        Alpha.be,Alpha,"Alpha Un;Alpha, la une",,,BE,entertainment,FALSE,,,,
    """.trimIndent()

    @Test
    fun onlyTheChannelsOnAirAreKeptWithTheSixColumnsSortedById() {
        assertEquals(
            listOf(
                "id,name,alt_names,country,categories,is_nsfw",
                "Alpha.be,Alpha,\"Alpha Un;Alpha, la une\",BE,entertainment,",
                // UK is how iptv-org writes Great Britain; Kosovo is no country of countries.json.
                "Isles.uk,Isles,,GB,news;business,",
                "Kosova.xk,Kosova,,,general,",
                "Night.de,Night,,DE,xxx,1",
                "Plain.it,Plain,,IT,,",
                "Zeta.fr,Zeta,,FR,general,",
                "",
            ),
            ChannelDatabaseReduction.reduce(source, countries).split('\n'),
        )
    }

    @Test
    fun aNameThePublicationCheckRefusesIsLeftOut() {
        // Built here: the test file itself must pass the check.
        val refused = listOf("Vibe", "C" + "T", "1" + "05.1", "FM").joinToString(" ")
        val text = "id,name,alt_names,country,categories,is_nsfw,closed\nVibe.tt,$refused,,TT,,FALSE,\nOther.tt,Other,,TT,,FALSE,\n"
        assertEquals(listOf("Other.tt"), ChannelDatabaseReduction.reduce(text, countries).lines().drop(1).filter { it.isNotEmpty() }.map { it.substringBefore(',') })
    }

    @Test
    fun theColumnsAreFoundByTheirNames() {
        val reordered = "country,closed,is_nsfw,categories,alt_names,name,id\nFR,,FALSE,news,,One,One.fr\n"
        assertEquals("One.fr,One,,FR,news,", ChannelDatabaseReduction.reduce(reordered, countries).lines()[1])
    }

    @Test
    fun aFileWithoutAColumnIsRefused() {
        val error = assertFailsWith<DictionaryException> { ChannelDatabaseReduction.reduce("id,name\nOne.fr,One\n", countries) }
        assertEquals("channels.csv: no column 'alt_names'", error.message)
    }

    @Test
    fun theOwnListKeepsTheFiveColumnsItReads() {
        val list = """
            id,nom,noms_alternatifs,pays,pays_propose,categories,theme_iptv_org,theme_propose,adulte,change,raison,source,remarque,noms_ajoutes
            Zeta.fr,Zeta,,FR,FR,entertainment,entertainment,general,non,oui,"grille mixte, nationale",https://example.invalid/,,Zêta Un;Zeta One
            Alpha.be,Alpha,,FR,BE,xxx,,other,oui,oui,,,,
        """.trimIndent()
        assertEquals("id,country,theme,adult,names\nAlpha.be,BE,other,1,\nZeta.fr,FR,general,,Zêta Un;Zeta One\n", QorvelChannelList.reduce(list))
    }
}
