package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.classify.AdultDetector
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fictive values only. */
class HiddenListTest {
    private var state = OverlayState()
    private var at = 1_000L
    private val adults = AdultDetector(words = listOf("adult"), stems = listOf("porn"), exceptions = listOf("adult swim"))
    private val sources = listOf(
        IndexedSource(
            "S", 1, listOf(IndexedGroup("news", "News", 0, isAdult = false), IndexedGroup("late", "Late", 1, isAdult = true)),
            listOf(
                channel("one-uhd", "news", 0, line = "one", rank = 0),
                channel("one-fhd", "news", 1, line = "one", rank = 2),
                channel("one-hd", "news", 2, line = "one", rank = 4),
                channel("b", "news", 3),
                channel("x", "late", 4),
                channel("y", "news", 5, isAdult = true),
                channel("mixed-hd", "news", 6, line = "mixed", rank = 4),
                channel("mixed-sd", "news", 7, line = "mixed", rank = 6, isAdult = true),
            ),
        ),
    )

    init {
        profile(isChild = 0)
    }

    private fun channel(key: String, group: String, order: Long, line: String? = null, rank: Int = 6, isAdult: Boolean = false) =
        IndexedChannel(DeliveredChannel(key, group, order, country = null, theme = null, variantKey = line, variantRank = rank), "Delivered $key", "Shown $key", null, isAdult, quality = null)

    private fun of(key: String, source: String = "S") = Channel(source, key)

    private fun write(record: OverlayRecord, vararg fields: Pair<String, OverlayValue>) {
        at++
        state = state.mergedWith(fields.map { (field, value) -> OverlayField(record.encode(), field, value, Hlc(at, 0, "a")) }, emptyList())
    }

    private fun profile(isChild: Long, ratingCap: Long? = null) = write(
        SharedRecord.Profile("P"), "name" to OverlayValue.Text("Home"), "is_child" to OverlayValue.Integer(isChild), "created_at" to OverlayValue.Integer(1),
        "rating_cap" to (ratingCap?.let(OverlayValue::Integer) ?: OverlayValue.Cleared),
    )

    /** One after the other. */
    private fun hide(vararg items: ListItem, profileId: String = "P") = items.forEach { item ->
        val record = if (item is TitleCategory) OverlayRecord.HiddenCategories(profileId) else OverlayRecord.Hidden(profileId)
        state = state.mergedWith(emptyList(), listOf(OverlaySetEntry(record.encode(), item.encode(), Hlc(++at, 0, "a"), null)))
    }

    private fun delivered(record: OverlayRecord, name: String) = write(record, DELIVERED_NAME to OverlayValue.Text(name))

    private fun listed(from: List<IndexedSource> = sources) = state.hiddenOf("P", from, adults)

    @Test
    fun eachKindComesAfterTheOtherInTheOrderItWasHidden() {
        val series = TitleCategory(TitleKind.SERIES, "S", "drama")
        val movies = TitleCategory(TitleKind.MOVIES, "S", "drama")
        val news = ProviderGroup("S", "news")
        hide(series, movies, Theme("sport"), Country("FR"), Country(null), CountryTheme("FR", "news"), news, of("b"), of("one-hd"))
        hide(Theme("kids"), profileId = "Q")
        assertEquals(listOf(of("b"), of("one-hd"), CountryTheme("FR", "news"), news, Country("FR"), Country(null), Theme("sport"), movies, series), listed().map { it.item })
        assertEquals(listOf("Shown b", "Shown one-hd", null, "News"), listed().take(4).map { it.name })
    }

    @Test
    fun theHiddenQualitiesOfAChannelAreOneLineByTheBest() {
        hide(of("one-hd"), of("b"), of("one-uhd"), of("one-fhd"))
        assertEquals(listOf(HiddenItem(of("b"), "Shown b"), HiddenItem(of("one-uhd"), "Shown one-uhd", qualities = 3)), listed())
        write(OverlayRecord.Layout("P"), GROUP_VARIANTS to OverlayValue.Integer(0))
        assertEquals(listOf("one-hd", "b", "one-uhd", "one-fhd"), listed().map { (it.item as Channel).key })
    }

    @Test
    fun aNameIsTheOneGivenOrTheOneTheListsShow() {
        hide(of("b"), of("one-hd"), ProviderGroup("S", "news"))
        write(OverlayRecord.ChannelMeta(of("b")), NAME to OverlayValue.Text("Mine"))
        write(OverlayRecord.GroupMeta(ProviderGroup("S", "news")), NAME to OverlayValue.Text("Our news"))
        write(OverlayRecord.Layout("P"), SIMPLE_NAMES to OverlayValue.Integer(0))
        assertEquals(listOf<String?>("Mine", "Delivered one-hd", "Our news"), listed().map { it.name })
    }

    @Test
    fun whatIsAdultIsLeftOut() {
        val gone = TitleCategory(TitleKind.MOVIES, "S", "9")
        hide(of("x"), of("y"), of("mixed-hd"), of("mixed-sd"), of("lost"), ProviderGroup("S", "late"), ProviderGroup("S", "lost"), gone)
        delivered(OverlayRecord.ChannelMeta(of("lost")), "Adult 1")
        delivered(OverlayRecord.GroupMeta(ProviderGroup("S", "lost")), "Porno")
        delivered(OverlayRecord.CategoryMeta(gone), "For adult")
        assertEquals(emptyList(), listed())
    }

    @Test
    fun aChannelThatIsGoneIsToldWithoutItsName() {
        hide(of("lost"), of("far", "T"))
        delivered(OverlayRecord.ChannelMeta(of("lost")), "Lost channel")
        delivered(OverlayRecord.ChannelMeta(of("far", "T")), "Far channel")
        // Nothing can be read of the other source: it may well have its channel still.
        assertEquals(listOf(HiddenItem(of("lost"), isGone = true), HiddenItem(of("far", "T"))), listed())
        val empty = IndexedSource("T", 2, emptyList(), emptyList())
        assertEquals(false, listed(sources + empty).last().isGone)
    }

    @Test
    fun aGroupOrACategoryIsCalledAsItWasLast() {
        val group = ProviderGroup("T", "news")
        val drama = TitleCategory(TitleKind.MOVIES, "T", "drama")
        val unknown = TitleCategory(TitleKind.SERIES, "T", "7")
        hide(group, drama, unknown)
        delivered(OverlayRecord.GroupMeta(group), "Old news")
        delivered(OverlayRecord.CategoryMeta(drama), "Drama")
        assertEquals(listOf(HiddenItem(group, "Old news"), HiddenItem(drama, "Drama"), HiddenItem(unknown)), listed())
    }

    @Test
    fun aProfileWithoutMoviesHasNoneOfTheirCategories() {
        hide(TitleCategory(TitleKind.MOVIES, "S", "drama"), of("b"))
        assertEquals(2, listed().size)
        profile(isChild = 1)
        assertEquals(listOf<ListItem>(of("b")), listed().map { it.item })
        profile(isChild = 0, ratingCap = 12)
        assertEquals(listOf<ListItem>(of("b")), listed().map { it.item })
        profile(isChild = 0)
        assertEquals(2, listed().size)
    }

    @Test
    fun whatIsShownAgainLeavesTheList() {
        hide(of("one-hd"), of("one-fhd"), Country("FR"))
        val shown = ListGestures(state, "P", sources).show(listOf(listed().first().item))
        shown.changes.filterIsInstance<RecordChange.Element>().forEach { change ->
            val its = state.entries.first { it.recordId == change.recordId && it.element == change.element }
            state = state.mergedWith(emptyList(), listOf(its.copy(removedAtMillis = ++at)))
        }
        assertEquals(listOf<ListItem>(Country("FR")), listed().map { it.item })
    }

    private fun covered(from: List<IndexedSource> = sources) = state.coveredOf("P", from).map { it.name to it.by }

    @Test
    fun aChannelThatItsGroupItsCountryOrItsThemeHidesTellsWhich() {
        val news = ProviderGroup("S", "news")
        assertEquals(emptyList(), covered())
        hide(news)
        assertEquals(listOf("Shown one-uhd" to listOf<ListItem>(news), "Shown b" to listOf(news)), covered())
        // Of no country and of no theme: all that it is in is to be shown again.
        hide(Country(null), Theme(DefaultPosition.OTHER))
        assertEquals(listOf(news, Country(null), Theme(DefaultPosition.OTHER)), covered().last().second)
        // Hidden itself, it is among the hidden ones.
        hide(of("b"))
        assertEquals(listOf("Shown one-uhd"), covered().map { it.first })
    }

    @Test
    fun aChannelThatShowsInAFavouriteIsNotCovered() {
        hide(ProviderGroup("S", "news"))
        state = state.mergedWith(emptyList(), listOf(OverlaySetEntry(OverlayRecord.Favourites("P").encode(), of("b").encode(), Hlc(++at, 0, "a"), null)))
        assertEquals(listOf("Shown one-uhd"), covered().map { it.first })
    }

    @Test
    fun aChannelThatShowsInAPlaylistIsNotCovered() {
        hide(ProviderGroup("S", "news"))
        val made = PlaylistGestures(state, "P", sources).create("L", "Evening", listOf(of("one-hd")))!!.changes
        state = state.mergedWith(
            made.filterIsInstance<RecordChange.Field>().map { OverlayField(it.recordId, it.field, it.value, Hlc(++at, 0, "a")) },
            made.filterIsInstance<RecordChange.Element>().map { OverlaySetEntry(it.recordId, it.element, Hlc(++at, 0, "a"), null) },
        )
        assertEquals(listOf("Shown b"), covered().map { it.first })
    }

    @Test
    fun theThemeOfACountryHidesTooAndNoAdultChannelIsTold() {
        val theme = CountryTheme(null, DefaultPosition.OTHER)
        hide(ProviderGroup("S", "late"))
        assertEquals(emptyList(), covered())
        hide(theme, ProviderGroup("S", "news"))
        assertEquals(listOf("Shown one-uhd", "Shown b"), covered().map { it.first })
        assertEquals(setOf(theme, ProviderGroup("S", "news")), covered().first().second.toSet())
    }

    /** Hidden before the channels of no theme had one of their own. */
    @Test
    fun whatHidesItIsToldAsItWasWritten() {
        hide(Theme(null))
        assertEquals(listOf<List<ListItem>>(listOf(Theme(null)), listOf(Theme(null))), covered().map { it.second })
    }
}
