package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.model.ListGrouping
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Country
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.core.overlay.Theme
import io.github.zimbrel.qorvel.core.overlay.Variant
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_logo_original
import io.github.zimbrel.qorvel.resources.ask_name_original
import io.github.zimbrel.qorvel.tv.live.OfferedQualities
import io.github.zimbrel.qorvel.tv.live.qualityNames
import io.github.zimbrel.qorvel.ui.LiveChannel
import io.github.zimbrel.qorvel.ui.LiveGroup
import io.github.zimbrel.qorvel.ui.guide.dayStart
import io.github.zimbrel.qorvel.ui.capture
import io.github.zimbrel.qorvel.tv.organize.GestureEnd
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking

/** The list of the channels at the widths of a phone, a tablet and a desktop window, from a source that is told: fictive values only. */
class ChannelListCaptureTest {
    private val now = Instant.fromEpochMilliseconds(1_797_069_600_000)
    private val clock = object : Clock { override fun now() = now }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @AfterTest
    fun stop() = scope.cancel()

    private fun channel(key: String) = Channel("s", key)

    private val groups = listOf(
        LiveGroup("g1", "France", listOf(LiveChannel(channel("1"), "Un", 1, hasReplay = true), LiveChannel(channel("2"), "Deux", 2), LiveChannel(channel("3"), "Trois", 3, hasReplay = true))),
        LiveGroup("g2", "Belgique", listOf(LiveChannel(channel("4"), "Quatre", 4))),
    )

    private fun source(all: List<LiveGroup>? = groups) = ChannelListSource(
        groups = { flowOf(all) },
        now = { if (it.key == "2") flowOf(null) else flowOf("Le journal") },
        programmes = programmesAmong(
            listOf(
                ListedProgramme(now - 90.minutes, now - 30.minutes, "Un film"),
                ListedProgramme(now - 30.minutes, now + 30.minutes, "Le journal"),
                ListedProgramme(now + 30.minutes, now + 90.minutes, null),
                ListedProgramme(now - 25.hours, now - 24.hours, "La chaîne dont le programme a un nom bien plus long que la ligne qui le porte"),
                ListedProgramme(now - 24.hours, now - 22.hours, "Un film d’hier"),
            ),
        ),
        clock = clock,
    )

    private fun shown(
        name: String, width: Int, height: Int = 640, state: ChannelListState<Channel> = ChannelListState(open = "g1"),
        fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, all: List<LiveGroup>? = groups, current: Channel? = channel("1"),
        editing: ListEditing? = null, showsHidden: Boolean = false, hiddenTicks: Set<ListItem>? = null, day: Int? = null,
    ) = capture(name, width, height, fontScale, direction) {
        ChannelListScreen(source(all), current, {}, { _, _ -> }, editing, Modifier, HeldChannelList(state).also { it.showsHidden = showsHidden; it.hiddenTicks.value = hiddenTicks; it.programmes.day = day?.let { away -> dayStart(now, away) } })
    }

    private fun editing(vararg hidden: HiddenItem) = ListEditing(flowOf(hidden.toList()), ListEdits(scope) { CompletableDeferred(GestureEnd.Done) })

    /** What was hidden is told under the list, with the way back. */
    @Test fun told360() {
        val editing = editing().also { it.edits.make(OrganizeGesture.HideChannel(channel("9")), Named("La chaîne dont le nom est bien plus long que la ligne")) }
        runBlocking { editing.edits.told.first { it != null } }
        shown("list-told-360", 360, fontScale = 1.3f, editing = editing)
    }

    @Test fun newGroup360() = asked("ask-group-360", NameQuestion("New group with this channel", "Un", "Name of the group", "My group 1", isToReplace = true))

    @Test fun rename360() = asked("ask-name-360-text130", NameQuestion("Rename", "Name given by the provider: Un", "Name of the channel", "Mon nom", original = Res.string.ask_name_original), 1.3f)

    @Test fun logo360() = asked("ask-logo-360", NameQuestion("Change the logo", "Un", "Address of the picture", "https://pictures.example.invalid/un.png", original = Res.string.ask_logo_original, typed = Typed.LOGO))

    @Test fun logo360Text200() = asked("ask-logo-360-text200", NameQuestion("Change the logo", "La chaîne dont le nom est bien plus long que la ligne", "Address of the picture", "https://pictures.example.invalid/un.png", original = Res.string.ask_logo_original, typed = Typed.LOGO), 2f)

    private fun asked(name: String, question: NameQuestion, fontScale: Float = 1f) = capture(name, 360, 400, fontScale) { NamePanel(question, {}, {}) }

    /** Each line has the button of its menu, in place of the one of its programmes. */
    @Test fun menus360() = shown("list-menus-360", 360, editing = editing())

    @Test fun hiddenItems360() = hidden("hidden-items-360", fontScale = 1.3f)

    @Test fun hiddenItemsInTextsTwiceAsLarge() = hidden("hidden-items-360-text200", fontScale = 2f)

    @Test fun hiddenItemsTicked360() = hidden("hidden-items-ticked-360", ticks = setOf(channel("9"), Theme("sport")))

    @Test fun hiddenItemsTickedInTextsTwiceAsLarge() = hidden("hidden-items-ticked-360-text200", fontScale = 2f, ticks = setOf(channel("1")))

    @Test fun hiddenItemsTickedFromRightToLeft() = hidden("hidden-items-ticked-360-rtl", direction = LayoutDirection.Rtl, ticks = setOf(channel("1")))

    @Test fun hiddenItemsTickedOnAComputer() = hidden("hidden-items-ticked-1024", width = 1024, ticks = emptySet())

    private fun hidden(name: String, width: Int = 360, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, ticks: Set<ListItem>? = null) =
        shown(name, width, fontScale = fontScale, direction = direction, showsHidden = true, hiddenTicks = ticks, editing = editing(
            HiddenItem(channel("1"), "La chaîne dont le nom est bien plus long que la ligne", qualities = 3), HiddenItem(channel("9"), "Neuf", isGone = true),
            HiddenItem(ProviderGroup("s", "g"), "Cinéma"), HiddenItem(Country("BE")), HiddenItem(Theme("sport")),
        ))

    @Test fun menuOfAChannel360() = menu("item-menu-channel-360", ItemMenu(groups[0], LiveChannel(channel("1"), "Un", place = CountryTheme("FR", "sport"))))

    @Test fun menuOfACountry360() = menu("item-menu-country-360", ItemMenu(LiveGroup(Country("FR").encode(), null, emptyList())))

    private fun menu(name: String, menu: ItemMenu) = capture(name, 360, 480, 1.3f) { ItemMenuPanel(menu, menu.actions(groups, ListGrouping.COUNTRY_THEME, emptySet()), {}) }

    @Test fun engines360() = capture("engines-360", 360, 300, 1.3f) { EnginePanel("La chaîne dont le nom est bien plus long que la ligne", EngineChoice.LIBVLC) {} }

    private val qualities = listOf("4K", null, null).mapIndexed { at, mark -> Variant(channel("1-$at"), "Un", at, isProviderNumber = false, mark, deliveredName = "FR| Un ${mark ?: "Backup $at"}") }

    @Test fun qualities360() = capture("qualities-360", 360, 340, 1.3f) {
        val offered = OfferedQualities(qualities + Variant(Channel("t", "1"), "Un", 0, isProviderNumber = false, null), mapOf("s" to "Maison", "t" to "Voyage"))
        val names = qualityNames(offered.qualities, "Standard")
        QualitiesPanel(offered.qualities.mapIndexed { at, it -> LiveQuality(it.channel, names[at], offered.sourceOf(it)) }, channel("1-0")) {}
    }

    @Test fun separate360() = capture("separate-quality-360", 360, 340, 1.3f) {
        SeparatePanel(LiveChannel(channel("1"), "Un", line = EffectiveChannel("Un", 1, CountryTheme("FR", null), hasReplay = false, replayDays = null, variants = qualities))) {}
    }

    /** One line stands for several qualities, the best of which it names; another has the same name and none to choose. */
    @Test fun severalQualities360() {
        fun line(key: String, name: String, all: List<Variant>) =
            LiveChannel(channel(key), name, line = EffectiveChannel(name, 1, CountryTheme("FR", null), hasReplay = false, replayDays = null, variants = all))
        val lines = listOf(line("1", "Un", qualities), line("2", "La chaîne dont le nom est bien plus long que la ligne", qualities), line("3", "Trois", emptyList()), line("4", "Quatre", qualities.drop(1)))
        shown("list-qualities-360", 360, all = listOf(LiveGroup("g1", "France", lines)), editing = editing())
    }

    /** Where there are two engines, the menu of a channel asks for one. */
    @Test fun menuWithEngines360() = capture("item-menu-engines-360", 360, 560, 1.3f) {
        val menu = ItemMenu(groups[0], LiveChannel(channel("1"), "Un", place = CountryTheme("FR", "sport")))
        ItemMenuPanel(menu, menu.actions(groups, ListGrouping.COUNTRY_THEME, emptySet(), hasEngines = true), {})
    }

    /** No channel plays: the group of the one that does opens by itself. */
    @Test fun groupsClosed360() = shown("list-closed-360", 360, state = ChannelListState(), current = null)

    @Test fun groupOpen360() = shown("list-open-360", 360)

    @Test fun groupOpen600() = shown("list-open-600", 600, editing = editing())

    @Test fun groupOpen840() = shown("list-open-840", 840, 520, editing = editing())

    /** Another quality of its line, which leads it no more, plays: the same as when it does. */
    @Test fun anotherQualityPlays360() {
        val lead = LiveChannel(channel("1"), "Un", 1, hasReplay = true, qualities = setOf(channel("1"), channel("1-4K")))
        val all = listOf(groups[0].copy(channels = listOf(lead) + groups[0].channels.drop(1)), groups[1])
        shown("list-open-360", 360, all = all, state = ChannelListState(), current = channel("1-4K"))
        shown("list-programmes-360", 360, all = all, state = ChannelListState(open = "g1", programmesOf = channel("1-4K")))
    }

    @Test fun programmes360() = shown("list-programmes-360", 360, state = ChannelListState(open = "g1", programmesOf = channel("1")))

    private val programmes = ChannelListState(open = "g1", programmesOf = channel("1"))

    @Test fun programmesOfYesterday400() = shown("list-day-before-400", 400, state = programmes, day = -1)

    @Test fun programmesOfYesterdayInLargeTexts() = shown("list-day-before-400-text130", 400, fontScale = 1.3f, state = programmes, day = -1)

    @Test fun programmesOfYesterdayInTextsTwiceAsLarge() = shown("list-day-before-360-text200", 360, fontScale = 2f, state = programmes, day = -1)

    @Test fun programmesOfYesterdayFromRightToLeft() = shown("list-day-before-360-rtl", 360, direction = LayoutDirection.Rtl, state = programmes, day = -1)

    @Test fun programmesOfYesterdayBesideTheList() = shown("list-day-before-1024", 1024, state = programmes, day = -1)

    /** In the drawer of a phone held sideways. */
    @Test fun programmesOfYesterdayWithLittleHeight() = shown("list-day-before-360x300", 360, 300, state = programmes, day = -1)

    @Test fun aDayOfTheReplayWithoutProgramme400() = shown("list-day-empty-400", 400, state = programmes, day = -3)

    @Test fun aDayOfTheReplayWithoutProgrammeInTextsTwiceAsLarge() = shown("list-day-empty-360-text200", 360, fontScale = 2f, state = programmes, day = -3)

    @Test fun programmesBeside840() = shown("list-programmes-840", 840, 520, ChannelListState(open = "g1", programmesOf = channel("1")))

    /** Beside the picture of a wide window: the programmes have the whole of the narrow column. */
    @Test fun programmesBesideThePicture1280() = capture("list-programmes-beside-picture-1280", 1280, 800) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(2f).fillMaxHeight().background(Color(0xFF1B2F4B)))
            ChannelListScreen(source(), channel("1"), {}, { _, _ -> }, null, Modifier.weight(1f), HeldChannelList(ChannelListState(open = "g1", programmesOf = channel("1"))))
        }
    }

    @Test fun programmes600() = shown("list-programmes-600", 600, state = ChannelListState(open = "g1", programmesOf = channel("3")))

    @Test fun allHidden360() = shown("list-hidden-360", 360, all = emptyList(), editing = editing(HiddenItem(channel("1"), "Un")))

    @Test fun allHiddenInTextsTwiceAsLarge() = shown("list-hidden-360-text200", 360, fontScale = 2f, all = emptyList(), editing = editing(HiddenItem(channel("1"), "Un")))

    /** The word that says what the line does leaves its place to the longest of the rankings. */
    @Test fun theLongestRankingInTextsTwiceAsLarge() = shown("list-ranking-320-text200", 320, state = ChannelListState(ranking = ListGrouping.COUNTRY_THEME), current = null, fontScale = 2f)

    @Test fun rankings360() = capture("rankings-360", 360, 320) { RankingPanel(ListGrouping.COUNTRY) {} }

    @Test fun rankingsInLargeTexts() = capture("rankings-360-text130", 360, 360, 1.3f) { RankingPanel(ListGrouping.THEME) {} }

    @Test fun rankingsInTextsTwiceAsLarge() = capture("rankings-360-text200", 360, 420, 2f) { RankingPanel(ListGrouping.COUNTRY_THEME) {} }

    @Test fun rankingsFromRightToLeft() = capture("rankings-360-rtl", 360, 320, direction = LayoutDirection.Rtl) { RankingPanel(ListGrouping.PROVIDER) {} }

    @Test fun largeText360() = shown("list-open-360-text130", 360, fontScale = 1.3f)

    /** Many countries, themes and qualities, in French: every group has its name, a long one is cut with an ellipsis. */
    @Test fun countries360() = french("list-countries-360-fr", ListGrouping.COUNTRY, NAMES.map { Country(it.first) }.distinct(), open = Country("BE"))

    @Test fun themes360() = french("list-themes-360-fr", ListGrouping.THEME, NAMES.map { Theme(it.second) }.distinct(), open = Theme("news"))

    @Test fun countriesAndThemes360() = french("list-countries-themes-360-fr", ListGrouping.COUNTRY_THEME, NAMES.map { CountryTheme(it.first, it.second) }, open = CountryTheme("FR", "vod_entertainment"))

    private fun french(name: String, ranking: ListGrouping, containers: List<OrderContainer>, open: OrderContainer) {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.FRANCE)
        try {
            val all = (listOf(OrderContainer.Favourites) + containers).mapIndexed { index, container ->
                LiveGroup(container.encode(), null, LONG_NAMES.mapIndexed { at, long -> LiveChannel(channel("$index-$at"), long, at) })
            }
            shown(name, 360, height = 900, state = ChannelListState(open = open.encode(), ranking = ranking), all = all, current = null)
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun rightToLeft360() = shown("list-open-360-rtl", 360, direction = LayoutDirection.Rtl)

    private companion object {
        val NAMES = listOf("FR" to "general", "FR" to "vod_entertainment", "BE" to "news", "CH" to "documentary", "GB" to "sport", "CD" to "music", "LATAM" to "movies", null to "other")
        val LONG_NAMES = listOf("Un", "La chaîne dont le nom est bien plus long que la ligne UHD 4K HDR", "17")
    }
}
