package io.github.zimbrel.qorvel.core.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.fail

/** The identifiers of the overlay, a format kept on the devices and in the journal they will exchange. */
class OverlayIdTest {

    @Test
    fun theItemsAreWrittenInTheFormatOfTheJournal() {
        val written = mapOf(
            Channel("S", "t:one") to "channel/S/t:one",
            Channel("S", "t:a/b%") to "channel/S/t:a%2Fb%25",
            ProviderGroup("S", "FR| SPORTS") to "group/S/FR| SPORTS",
            Country("BE") to "country/BE",
            Country(null) to "country/",
            Theme("sport") to "theme/sport",
            CountryTheme("BE", "sport") to "country_theme/BE/sport",
            CountryTheme(null, "sport") to "country_theme//sport",
            TitleCategory(TitleKind.MOVIES, "S", "2/1") to "movie_category/S/2%2F1",
            TitleCategory(TitleKind.SERIES, "S", "21") to "series_category/S/21",
            Title(TitleKind.MOVIES, "S", "2/1") to "movie/S/2%2F1",
            Title(TitleKind.SERIES, "S", "21") to "series/S/21",
        )

        written.forEach { (item, text) ->
            assertEquals(text, item.encode())
            assertEquals(item, ListItem.decode(text))
        }
    }

    @Test
    fun theRecordsAreWrittenInTheFormatOfTheJournalWithTheirScope() {
        val group = ProviderGroup("S", "a/b")
        val household = mapOf(
            OverlayRecord.ChannelMeta(Channel("S", "K")) to "channel_meta/S/K",
            OverlayRecord.GroupMeta(group) to "group_meta/S/a%2Fb",
            OverlayRecord.CategoryMeta(TitleCategory(TitleKind.MOVIES, "S", "a/b")) to "movie_category_meta/S/a%2Fb",
            OverlayRecord.CategoryMeta(TitleCategory(TitleKind.SERIES, "S", "21")) to "series_category_meta/S/21",
            OverlayRecord.TitleMeta(Title(TitleKind.MOVIES, "S", "a/b")) to "movie_meta/S/a%2Fb",
            OverlayRecord.TitleMeta(Title(TitleKind.SERIES, "S", "21")) to "series_meta/S/21",
            SharedRecord.Variant("V/1") to "variant/V%2F1",
            OverlayRecord.DeletedSources to "deleted_sources",
            OverlayRecord.DeletedProfiles to "deleted_profiles",
        )
        val profile = mapOf(
            OverlayRecord.Layout("P") to "layout/P",
            OverlayRecord.Hidden("P") to "hidden/P",
            OverlayRecord.HiddenCategories("P") to "hidden_categories/P",
            OverlayRecord.Order("P", OrderContainer.TitleCategories(TitleKind.MOVIES)) to "order/P/movie_categories",
            OverlayRecord.Order("P", OrderContainer.TitleCategories(TitleKind.SERIES)) to "order/P/series_categories",
            OverlayRecord.Favourites("P") to "favorites/P",
            OverlayRecord.PersonalGroupMeta("P", PersonalGroup("G")) to "personal_group/P/G",
            SharedRecord.Playlist("P", "a/b") to "playlist/P/a%2Fb",
            OverlayRecord.TitleFavourites("P") to "title_favorites/P",
            OverlayRecord.TitlePlaylist("P", "a/b") to "title_playlist/P/a%2Fb",
            OverlayRecord.Order("P", OrderContainer.Favourites) to "order/P/favorites",
            OverlayRecord.Order("P", OrderContainer.Groups) to "order/P/groups",
            OverlayRecord.Order("P", OrderContainer.PreferredCountries) to "order/P/preferred_countries",
            OverlayRecord.Order("P", PersonalGroup("G")) to "order/P/personal_group/G",
            OverlayRecord.Order("P", group) to "order/P/group/S/a%2Fb",
            OverlayRecord.Order("P", Country("BE")) to "order/P/country/BE",
            OverlayRecord.Order("P", Theme(null)) to "order/P/theme/",
            OverlayRecord.Order("P", CountryTheme("BE", "sport")) to "order/P/country_theme/BE/sport",
        )

        (household + profile).forEach { (record, text) ->
            assertEquals(text, record.encode())
            assertEquals(record, OverlayRecord.decode(text))
        }
        assertEquals(setOf<String?>(null), household.keys.map { it.profileId }.toSet())
        assertEquals(setOf<String?>("P"), profile.keys.map { it.profileId }.toSet())
    }

    @Test
    fun noTwoThingsShareAnIdentifierWhateverTheirPartsHold() {
        val pairs = TRICKY.flatMap { a -> TRICKY.map { b -> a to b } }
        val items = pairs.flatMap { (a, b) -> listOf(Channel(a, b), ProviderGroup(a, b), CountryTheme(a.code(), b.code())) + TitleKind.entries.flatMap { listOf(TitleCategory(it, a, b), Title(it, a, b)) } } +
            TRICKY.flatMap { listOf(Country(it.code()), Theme(it.code())) }
        assertAllDistinct(items.distinct(), ListItem::encode, ListItem::decode)

        val containers = items.filterIsInstance<OrderContainer>() + TRICKY.map(::PersonalGroup) +
            listOf(OrderContainer.Favourites, OrderContainer.Groups, OrderContainer.PreferredCountries) + TitleKind.entries.map(OrderContainer::TitleCategories)
        val records = pairs.flatMap { (a, b) ->
            listOf(
                OverlayRecord.ChannelMeta(Channel(a, b)),
                OverlayRecord.GroupMeta(ProviderGroup(a, b)),
                OverlayRecord.PersonalGroupMeta(a, PersonalGroup(b)),
                SharedRecord.History(a, Channel(b, a)),
                SharedRecord.Resume(a, ResumeTarget.Movie(b, a)),
                SharedRecord.Resume(a, ResumeTarget.Replay(Channel(b, a), 1)),
                SharedRecord.Resume(a, ResumeTarget.Episode(b, a, b)),
                SharedRecord.SeriesWatched(a, b, a),
                SharedRecord.EpisodesSeen(a, b, a),
                SharedRecord.MoviesSeen(a, b),
                SharedRecord.Resume(a, ResumeTarget.Recording(b)),
                SharedRecord.Reminder(a, b, "0f".repeat(32)),
                SharedRecord.Setting(a, b),
                SharedRecord.Playlist(a, b),
                OverlayRecord.CategoryMeta(TitleCategory(TitleKind.MOVIES, a, b)),
                OverlayRecord.CategoryMeta(TitleCategory(TitleKind.SERIES, a, b)),
                OverlayRecord.TitleMeta(Title(TitleKind.MOVIES, a, b)),
                OverlayRecord.TitleMeta(Title(TitleKind.SERIES, a, b)),
                OverlayRecord.TitlePlaylist(a, b),
            )
        } + TRICKY.flatMap { profile ->
            listOf(OverlayRecord.Layout(profile), OverlayRecord.Hidden(profile), OverlayRecord.HiddenCategories(profile), OverlayRecord.Favourites(profile), OverlayRecord.TitleFavourites(profile)) +
                listOf(SharedRecord.Variant(profile), SharedRecord.Source(profile), SharedRecord.Profile(profile), SharedRecord.Setting(null, profile), SharedRecord.HistoryErasure(profile)) +
                containers.map { OverlayRecord.Order(profile, it) }
        } + OverlayRecord.DeletedSources + OverlayRecord.DeletedProfiles
        assertAllDistinct(records.distinct(), OverlayRecord::encode, OverlayRecord::decode)

        assertAllDistinct(TRICKY, OverlayRecord.DeletedSources::elementOf, OverlayRecord.DeletedSources::idOf)
    }

    @Test
    fun aTextThisVersionDidNotWriteIsNoIdentifier() {
        val items = listOf("", "/", "channel", "channel/S", "channel/S/K/more", "favorites", "unknown/S/K", "country", "country/BE/more", "personal_group/G") +
            // Not what the encoding writes: read as it is, it would name a thing under a second identifier.
            listOf("channel/S/50%", "channel/S/%41", "channel/S/%2f", "channel/S/%", "theme/%2")
        items.forEach { assertNull(ListItem.decode(it), it) }

        val records = listOf("", "/", "record", "layout", "layout/P/more", "channel_meta/S", "channel_meta/S/K/more", "channel_meta/S/%") +
            listOf("order/P", "order/P/", "order/P/channel/S/K", "order/P/group/S", "order/P/group%2FS%2FK", "order/P/groups/more", "history/P/S", "playlist/P", "playlist/P/L/more", "variant", "variant/V/more", "deleted_sources/S", "deleted_profiles/P")
        records.forEach { assertNull(OverlayRecord.decode(it), it) }
        assertNull(OverlayRecord.DeletedSources.idOf("a/b"))
    }

    @Test
    fun aRowIsAboutTheSourcesOfItsRecordAndOfItsKeyAlone() {
        fun sources(record: OverlayRecord, key: String) = sourcesOf(record.encode(), key)

        assertEquals(listOf("S/1"), sources(OverlayRecord.ChannelMeta(Channel("S/1", "K")), "name"))
        assertEquals(listOf("S/1"), sources(OverlayRecord.GroupMeta(ProviderGroup("S/1", "K")), "name"))
        assertEquals(listOf("S"), sources(OverlayRecord.Hidden("P"), ProviderGroup("S", "T").encode()))
        assertEquals(listOf("S"), sources(OverlayRecord.Order("P", OrderContainer.Favourites), Channel("S", "T").encode()))
        assertEquals(listOf("S"), sources(SharedRecord.Playlist("P", "L"), Channel("S", "T").encode()))
        assertEquals(emptyList(), sources(SharedRecord.Playlist("S", "S"), "name"))
        assertEquals(listOf("S"), sources(SharedRecord.Variant("V"), Channel("S", "T").encode()))
        assertEquals(emptyList(), sources(SharedRecord.Variant("S"), "main"))
        assertEquals(listOf("S", "T"), sources(OverlayRecord.ChannelMeta(Channel("S", "K")), "apart/" + Channel("T", "K").encode()))
        val category = TitleCategory(TitleKind.SERIES, "S/1", "K")
        assertEquals(listOf("S/1"), sources(OverlayRecord.CategoryMeta(category), "delivered_name"))
        assertEquals(listOf("S/1"), sources(OverlayRecord.HiddenCategories("P"), category.encode()))
        assertEquals(listOf("S/1"), sources(OverlayRecord.Order("P", OrderContainer.TitleCategories(TitleKind.SERIES)), category.encode()))
        val title = Title(TitleKind.MOVIES, "S/1", "K")
        assertEquals(listOf("S/1"), sources(OverlayRecord.TitleMeta(title), "delivered_name"))
        assertEquals(listOf("S/1"), sources(OverlayRecord.TitlePlaylist("P", "L"), title.encode()))
        assertEquals(emptyList(), sources(OverlayRecord.TitlePlaylist("S", "S"), "name"))
        assertEquals(listOf("S", "T"), sources(OverlayRecord.Order("P", ProviderGroup("S", "K")), Channel("T", "K").encode()))

        assertEquals(emptyList(), sources(OverlayRecord.Hidden("S"), Country("S").encode()))
        assertEquals(emptyList(), sources(OverlayRecord.PersonalGroupMeta("S", PersonalGroup("S")), "name"))
        assertEquals(emptyList(), sources(OverlayRecord.DeletedSources, OverlayRecord.DeletedSources.elementOf("S")))
        assertEquals(emptyList(), sources(OverlayRecord.DeletedSources, OverlayRecord.DeletedSources.elementOf("channel/S/K")))
        assertEquals(emptyList(), sourcesOf("record", "name"))
    }

    @Test
    fun aRowGoesWithTheProfileItIsOfOrDescribes() {
        listOf("layout/P", "order/P/favorites", "history/S/x/y", "setting/P/K").forEach { assertEquals(OverlayRecord.decode(it)?.profileId, profileOf(it), it) }
        assertEquals("P", profileOf("profile/P"))
        listOf("channel_meta/P/K", "setting/P", "deleted_profiles", "record").forEach { assertNull(profileOf(it), it) }
    }

    private fun String.code() = ifEmpty { null }

    private fun <T : Any> assertAllDistinct(things: List<T>, encode: (T) -> String, decode: (String) -> T?) {
        val named = HashMap<String, T>()
        things.forEach { thing ->
            val text = encode(thing)
            named.put(text, thing)?.let { fail("$it and $thing are both $text") }
            assertEquals(thing, decode(text), text)
        }
    }

    private companion object {
        /** Separators, encodings, the words of the format and other scripts. */
        val TRICKY = listOf("", "a", "a/", "/a", "a/a", "/", "%", "%2F", "%252F", "a%2Fa", "%25", "channel", "group", "groups", "favorites", "Ç日/|#:")
    }
}
