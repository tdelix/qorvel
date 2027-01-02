package io.github.zimbrel.qorvel.tv.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.FoundProgrammes
import io.github.zimbrel.qorvel.core.db.ListedProgramme
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.search_channels
import io.github.zimbrel.qorvel.resources.search_coming
import io.github.zimbrel.qorvel.resources.search_movies_unread
import io.github.zimbrel.qorvel.resources.search_none
import io.github.zimbrel.qorvel.resources.search_on_air
import io.github.zimbrel.qorvel.resources.search_open_movies
import io.github.zimbrel.qorvel.resources.search_open_series
import io.github.zimbrel.qorvel.resources.search_programmes
import io.github.zimbrel.qorvel.resources.search_programmes_movies
import io.github.zimbrel.qorvel.resources.search_programmes_movies_series
import io.github.zimbrel.qorvel.resources.search_programmes_series
import io.github.zimbrel.qorvel.resources.search_recent
import io.github.zimbrel.qorvel.resources.search_recent_clear
import io.github.zimbrel.qorvel.resources.search_replay
import io.github.zimbrel.qorvel.resources.search_series_unread
import io.github.zimbrel.qorvel.resources.search_short_coming
import io.github.zimbrel.qorvel.resources.search_short_movies
import io.github.zimbrel.qorvel.resources.search_short_on_air
import io.github.zimbrel.qorvel.resources.search_short_replay
import io.github.zimbrel.qorvel.resources.search_short_series
import io.github.zimbrel.qorvel.resources.search_tab
import io.github.zimbrel.qorvel.resources.search_tab_movies
import io.github.zimbrel.qorvel.resources.search_tab_no_movies
import io.github.zimbrel.qorvel.resources.search_tab_no_series
import io.github.zimbrel.qorvel.resources.search_tab_none
import io.github.zimbrel.qorvel.resources.search_tab_programmes
import io.github.zimbrel.qorvel.resources.search_tab_series
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.LIST_CURSOR_TAG
import io.github.zimbrel.qorvel.tv.channels.LineMark
import io.github.zimbrel.qorvel.tv.channels.ListLine
import io.github.zimbrel.qorvel.tv.channels.Message
import io.github.zimbrel.qorvel.tv.channels.ProgrammeKind
import io.github.zimbrel.qorvel.tv.channels.ProgrammeTag
import io.github.zimbrel.qorvel.tv.channels.shownNumber
import io.github.zimbrel.qorvel.tv.channels.shownTitle
import io.github.zimbrel.qorvel.tv.channels.windowOf
import io.github.zimbrel.qorvel.tv.guide.GuideContext
import io.github.zimbrel.qorvel.tv.guide.SEPARATOR
import io.github.zimbrel.qorvel.tv.guide.hours
import io.github.zimbrel.qorvel.tv.guide.kindOf
import io.github.zimbrel.qorvel.tv.logo.ChannelLogo
import io.github.zimbrel.qorvel.tv.movies.MoviesFound
import io.github.zimbrel.qorvel.tv.movies.ShelvedMovie
import io.github.zimbrel.qorvel.tv.reminders.ScreenReminders
import io.github.zimbrel.qorvel.tv.ui.ClockSign
import io.github.zimbrel.qorvel.tv.ui.WithWholeWords
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

@Immutable
internal data class FoundChannel(val channel: Channel, val details: EffectiveChannel)

/** A line of the tabs. */
internal sealed interface FoundItem

/** A programme that was found, on the first channel of the list that shows it. */
@Immutable
internal data class FoundLine(val channel: Channel, val details: EffectiveChannel, val programme: ListedProgramme) : FoundItem {
    fun kindAt(now: Instant): ProgrammeKind = kindOf(programme, details, now)
}

@Immutable
internal data class FoundMovie(val found: ShelvedMovie) : FoundItem

/** A series, which [found] tells as a movie. */
@Immutable
internal data class FoundSeries(val found: ShelvedMovie) : FoundItem

/** In place of the movies while their list was never read: it leads to the screen that reads it. */
internal data object UnreadMovies : FoundItem

/** The same for the series. */
internal data object UnreadSeries : FoundItem

/** What was found for a text, or why nothing was looked for. The programmes go to their tabs as they are shown; without [movies] or [series], there is no tab for them. */
internal class Found(val programmes: List<FoundLine>, val channels: List<FoundChannel>, val movies: MoviesFound? = null, val series: MoviesFound? = null, val isTooShort: Boolean = false)

/**
 * The [programmes] and the [channels] that were found, as [lists] has them: those that left it meanwhile are passed, as the programmes of [gone]
 * alone are. A channel that a playlist alone shows has its number there; a programme goes to another one that shows it, if there is.
 */
internal fun findsIn(lists: ChannelLists, programmes: FoundProgrammes, channels: List<Channel>, movies: MoviesFound? = null, series: MoviesFound? = null, gone: Set<Channel> = emptySet()) = Found(
    (programmes.onAir + programmes.coming + programmes.past).mapNotNull { found ->
        val shown = found.channels.filter { it in lists.search && it !in gone }.mapNotNull(lists::found)
            .minWithOrNull(compareBy({ lists.onlyPlaylistOf(it.channel) != null }, { it.details.number }))
        shown?.let { FoundLine(it.channel, it.details, ListedProgramme(found.start, found.stop, found.title)) }
    }.distinct(),
    channels.mapNotNull(lists::found),
    movies,
    series,
)

private fun ChannelLists.found(channel: Channel): FoundChannel? = channels[channel]?.let { details ->
    FoundChannel(channel, onlyPlaylistOf(channel)?.numberOf(channel)?.let { details.copy(number = it) } ?: details)
}

/** The parts what was found is shown in, in this order: [title] is what is said of one, [short] what is on its tab. */
internal enum class SearchPart(val title: StringResource, val short: StringResource) {
    ON_AIR(Res.string.search_on_air, Res.string.search_short_on_air),
    REPLAY(Res.string.search_replay, Res.string.search_short_replay),
    TO_COME(Res.string.search_coming, Res.string.search_short_coming),
    MOVIES(Res.string.rail_movies, Res.string.search_short_movies),
    SERIES(Res.string.rail_series, Res.string.search_short_series),
    ;

    /** Its lines are programmes, which change part with the time. */
    val isOfProgrammes: Boolean get() = this != MOVIES && this != SERIES
}

@Immutable
internal data class FoundPart(val part: SearchPart, val lines: List<FoundItem>) {
    /** Its line offers to read the movies, or the series: none was looked for. */
    val isUnread: Boolean get() = lines.singleOrNull().let { it == UnreadMovies || it == UnreadSeries }
}

/** Where [this] is shown at [now]; null once it is over with nothing to see again. */
internal fun FoundLine.partAt(now: Instant): SearchPart? = when (kindAt(now)) {
    ProgrammeKind.ON_AIR -> SearchPart.ON_AIR
    ProgrammeKind.REPLAYABLE -> SearchPart.REPLAY
    ProgrammeKind.TO_COME -> SearchPart.TO_COME
    ProgrammeKind.OVER -> null
}

/**
 * [lines] in each part at [now], an empty part included: the first to start first, but what there is to see again, the last one first.
 * Worked out as they are shown, not when they were found: the tab of a line never says otherwise than its tag. The [movies] come after
 * them, then the [series], as they were found; null, they have no part.
 */
internal fun partsAt(lines: List<FoundLine>, now: Instant, movies: MoviesFound? = null, series: MoviesFound? = null): List<FoundPart> {
    val byPart = lines.groupBy { it.partAt(now) }
    val ofProgrammes = SearchPart.entries.filter { it.isOfProgrammes }.map { part ->
        val of = byPart[part].orEmpty()
        FoundPart(part, if (part == SearchPart.REPLAY) of.sortedByDescending { it.programme.start } else of.sortedBy { it.programme.start })
    }
    return ofProgrammes + listOfNotNull(
        movies?.let { found -> FoundPart(SearchPart.MOVIES, if (found.isRead) found.movies.map(::FoundMovie) else listOf(UnreadMovies)) },
        series?.let { found -> FoundPart(SearchPart.SERIES, if (found.isRead) found.movies.map(::FoundSeries) else listOf(UnreadSeries)) },
    )
}

/** What the remote goes through in [parts] and beside them. */
internal fun findsOf(parts: List<FoundPart>, channels: List<FoundChannel>) = SearchFinds(
    parts.map(FoundPart::lines), channels, FoundChannel::channel, OPENS_ALONE,
    offers = parts.indices.filter { parts[it].isUnread }.toSet(),
)

/** One instance: what was found is equal as long as it is the same. */
private val OPENS_ALONE = { item: FoundItem -> item !is FoundLine }

/** The programmes, the movies and the series that were found, under the tabs of their [parts]: only those of the chosen one are shown. [onHeldOf] is what OK held down does on one, null for nothing. */
@Composable
internal fun FoundProgrammesColumn(
    parts: List<FoundPart>,
    finds: SearchFinds<FoundItem, FoundChannel>,
    state: SearchState<FoundItem, FoundChannel>,
    context: GuideContext,
    reminders: ScreenReminders,
    onOpen: (FoundItem) -> Unit,
    onHeldOf: (FoundItem) -> (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val focus = state.focusIn(finds)
    val tab = state.tabIn(finds)
    FoundColumn(
        titleOf(parts), tab?.let { parts[it].lines }.orEmpty(), state.programmeIn(finds), focus == SearchFocus.PROGRAMMES, PROGRAMME_HEIGHT, context, modifier,
        above = { PartTabs(parts, tab, focus == SearchFocus.TABS, context) },
    ) { item, mark, height ->
        when (item) {
            is FoundLine -> ProgrammeLine(item, mark, height, context, reminders, onOpen)
            is FoundMovie -> MovieLine(item.found.title, item.found.category, mark, height, context, onHeldOf(item)) { onOpen(item) }
            is FoundSeries -> MovieLine(item.found.title, item.found.category, mark, height, context, onHeldOf(item)) { onOpen(item) }
            UnreadSeries -> MovieLine(stringResource(Res.string.search_open_series), stringResource(Res.string.search_series_unread), mark, height, context) { onOpen(item) }
            UnreadMovies -> MovieLine(stringResource(Res.string.search_open_movies), stringResource(Res.string.search_movies_unread), mark, height, context) { onOpen(item) }
        }
    }
}

private fun titleOf(parts: List<FoundPart>): StringResource {
    val hasMovies = parts.any { it.part == SearchPart.MOVIES }
    val hasSeries = parts.any { it.part == SearchPart.SERIES }
    return when {
        hasMovies && hasSeries -> Res.string.search_programmes_movies_series
        hasMovies -> Res.string.search_programmes_movies
        hasSeries -> Res.string.search_programmes_series
        else -> Res.string.search_programmes
    }
}

/** Without its poster: it would have to be asked for. */
@Composable
private fun MovieLine(title: String, details: String?, mark: LineMark, height: Dp, context: GuideContext, onHeld: (() -> Unit)? = null, onOpen: () -> Unit) {
    ListLine(mark, context.level, height, Modifier.semantics { onClick { onOpen(); true }; onHeld?.let { held -> onLongClick { held(); true } } }) {
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
            Text(title, color = CadranColors.Text, style = cadranText(12.5.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (details != null) Text(details, color = CadranColors.TextSecondary, style = cadranText(10.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A tab for each part, an empty one dimmed in its place: the remote passes over it. The chosen one says how much it holds, once it was looked for. */
@Composable
private fun PartTabs(parts: List<FoundPart>, chosen: Int?, isUnderRemote: Boolean, context: GuideContext) {
    val names = parts.map { stringResource(it.part.short) }
    val counted = parts.mapIndexed { index, found -> if (found.isUnread) names[index] else stringResource(Res.string.search_tab, names[index], found.lines.size) }
    // Of one size whichever is chosen: in large texts, that which leaves them all whole.
    val rows = counted.mapIndexed { index, label -> names.toMutableList().also { it[index] = label }.joinToString("") }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 8.dp)) {
        WithWholeWords(rows, tabStyle(), maxWidth - (TAB_PADDING * 2 + TABS_GAP) * parts.size) {
            Tabs(parts, chosen, isUnderRemote, context) { index -> if (index == chosen) counted[index] else names[index] }
        }
    }
}

@Composable
private fun Tabs(parts: List<FoundPart>, chosen: Int?, isUnderRemote: Boolean, context: GuideContext, labelOf: (Int) -> String) = Layout(
    {
        parts.forEachIndexed { index, found ->
            PartTab(found, labelOf(index), isChosen = index == chosen, isUnderRemote = isUnderRemote && index == chosen, context.level)
        }
    },
    Modifier.fillMaxWidth().height(TABS_HEIGHT * context.heightScale).padding(bottom = 6.dp),
) { tabs, constraints ->
    val gap = TABS_GAP.roundToPx()
    val widths = widthsWithin(constraints.maxWidth - gap * (tabs.size - 1), tabs.map { it.maxIntrinsicWidth(constraints.maxHeight) })
    val placed = tabs.mapIndexed { index, tab -> tab.measure(Constraints(maxWidth = widths[index], maxHeight = constraints.maxHeight)) }
    layout(constraints.maxWidth, constraints.maxHeight) {
        var x = 0
        placed.forEach {
            it.placeRelative(x, Alignment.CenterVertically.align(it.height, constraints.maxHeight))
            x += it.width + gap
        }
    }
}

/** What each of those that want [wanted] gets of [room]: all of it where they fit; the widest are otherwise brought down to one same width. */
internal fun widthsWithin(room: Int, wanted: List<Int>): List<Int> {
    var left = room.coerceAtLeast(0)
    var most = Int.MAX_VALUE
    wanted.sorted().forEachIndexed { index, width ->
        val share = left / (wanted.size - index)
        if (width > share && most == Int.MAX_VALUE) most = share
        left -= minOf(width, most)
    }
    return wanted.map { minOf(it, most) }
}

/** How much it holds, as it is read aloud after its name. */
@Composable
internal fun FoundPart.told(): String = when {
    isUnread -> stringResource(if (part == SearchPart.SERIES) Res.string.search_series_unread else Res.string.search_movies_unread)
    part == SearchPart.MOVIES -> if (lines.isEmpty()) stringResource(Res.string.search_tab_no_movies) else pluralStringResource(Res.plurals.search_tab_movies, lines.size, lines.size)
    part == SearchPart.SERIES -> if (lines.isEmpty()) stringResource(Res.string.search_tab_no_series) else pluralStringResource(Res.plurals.search_tab_series, lines.size, lines.size)
    lines.isEmpty() -> stringResource(Res.string.search_tab_none)
    else -> pluralStringResource(Res.plurals.search_tab_programmes, lines.size, lines.size)
}

@Composable
private fun PartTab(found: FoundPart, label: String, isChosen: Boolean, isUnderRemote: Boolean, level: RenderLevel) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.RowMin)
    val name = stringResource(found.part.title)
    val count = found.lines.size
    val told = found.told()
    Box(
        Modifier
            .then(if (isUnderRemote) Modifier.testTag(LIST_CURSOR_TAG) else Modifier)
            .semantics(mergeDescendants = true) {
                role = Role.Tab
                selected = isChosen
                contentDescription = "$name, $told"
                if (count == 0) disabled()
            }
            .background(if (isUnderRemote) accent else Color.Transparent, shape)
            .border(1.dp, if (isChosen) accent else CadranColors.Hairline, shape)
            .padding(horizontal = TAB_PADDING, vertical = 3.dp),
        Alignment.Center,
    ) {
        Text(
            label,
            color = when {
                isUnderRemote -> CadranColors.OnAccent
                isChosen -> accent
                count == 0 -> CadranColors.TextSecondary.copy(alpha = DIMMED)
                else -> CadranColors.Text
            },
            style = tabStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun tabStyle() = cadranTitle(11.sp)

@Composable
private fun ProgrammeLine(line: FoundLine, mark: LineMark, height: Dp, context: GuideContext, reminders: ScreenReminders, onOpen: (FoundLine) -> Unit) {
    ListLine(mark, context.level, height, Modifier.semantics { onClick { onOpen(line); true } }) {
        Logo(line.channel, line.details, context, 28.dp)
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(line.title(), color = CadranColors.Text, style = cadranText(12.5.sp).copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            // The name apart: right to left, its own digits would mix with the number.
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val style = cadranText(10.5.sp)
                val number = line.details.shownNumber(context.showsNumbers)?.toString().orEmpty()
                Text((LocalFormats.current.hours(line.programme, context.now) + SEPARATOR + number).trimEnd(), color = CadranColors.TextSecondary, style = style, maxLines = 1, softWrap = false)
                Text(line.details.name, color = CadranColors.TextSecondary, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        val kind by remember(line, context.now) { derivedStateOf { line.kindAt(context.now.value) } }
        ProgrammeTag(kind, reminders.stateOf(line.channel, line.programme.start), Modifier.padding(end = 10.dp))
    }
}

@Composable
internal fun FoundChannelsColumn(
    finds: SearchFinds<FoundItem, FoundChannel>,
    state: SearchState<FoundItem, FoundChannel>,
    context: GuideContext,
    onPlay: (FoundChannel) -> Unit,
    modifier: Modifier = Modifier,
) = FoundColumn(Res.string.search_channels, finds.channels, state.channelIn(finds), state.focusIn(finds) == SearchFocus.CHANNELS, CHANNEL_HEIGHT, context, modifier) { found, mark, height ->
    ListLine(mark, context.level, height, Modifier.semantics { onClick { onPlay(found); true } }) {
        Logo(found.channel, found.details, context, 22.dp)
        found.details.shownNumber(context.showsNumbers)?.let { number ->
            Text(
                "$number",
                Modifier.padding(start = 8.dp),
                color = if (mark.isUnderRemote) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary,
                style = cadranTitle(11.sp),
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            found.details.name,
            Modifier.weight(1f).padding(horizontal = 8.dp),
            color = CadranColors.Text,
            style = cadranText(12.sp).copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The last searches, the latest first, and under them what forgets them all. */
@Composable
internal fun RecentColumn(
    finds: SearchFinds<FoundItem, FoundChannel>,
    state: SearchState<FoundItem, FoundChannel>,
    context: GuideContext,
    onAgain: (String) -> Unit,
    onHeld: (String) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focus = state.focusIn(finds)
    val selected: Any? = when (focus) {
        SearchFocus.RECENT -> state.recentIn(finds)
        SearchFocus.CLEAR -> ClearAll
        else -> null
    }
    FoundColumn(Res.string.search_recent, remember<List<Any>>(finds.recent) { finds.recent + ClearAll }, selected, selected != null, RECENT_HEIGHT, context, modifier) { item, mark, height ->
        val style = cadranText(14.sp).copy(fontWeight = FontWeight.Bold)
        if (item is String) {
            ListLine(mark, context.level, height, Modifier.semantics { onClick { onAgain(item); true }; onLongClick { onHeld(item); true } }) {
                Box(Modifier.padding(start = 15.dp, end = 10.dp)) { ClockSign(CadranColors.TextSecondary) }
                Text(item, Modifier.weight(1f).padding(end = 14.dp), color = CadranColors.Text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            ListLine(mark, context.level, height, Modifier.semantics { onClick { onClearAll(); true } }) {
                Text(stringResource(Res.string.search_recent_clear), Modifier.weight(1f).padding(horizontal = 15.dp), color = MaterialTheme.colorScheme.primary, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The line that forgets all the last searches: it is none of them, whatever they are. */
private data object ClearAll

@Composable
private fun Logo(channel: Channel, details: EffectiveChannel, context: GuideContext, size: Dp) {
    val logo by context.reads.logoUrl(channel, context.logos)
    // Its name is told by the line.
    ChannelLogo(logo, details.name, details.shownNumber(context.showsNumbers), context.loader, size, Modifier.padding(start = 8.dp).clearAndSetSemantics {}, beforeAsking = context.reads::awaitRest)
}

/** A [title], what comes [above] the [items], then the items around the [selected] one when they do not all fit. */
@Composable
private fun <T : Any> FoundColumn(
    title: StringResource,
    items: List<T>,
    selected: T?,
    isUnderRemote: Boolean,
    lineHeight: Dp,
    context: GuideContext,
    modifier: Modifier,
    above: @Composable () -> Unit = {},
    line: @Composable (item: T, LineMark, height: Dp) -> Unit,
) = Column(modifier) {
    Box(Modifier.height(TITLE_HEIGHT * context.heightScale).padding(start = 8.dp), Alignment.CenterStart) {
        Text(stringResource(title), color = MaterialTheme.colorScheme.primary, style = cadranTitle(13.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (items.isEmpty()) {
        Message(stringResource(Res.string.search_none), Modifier.padding(start = 8.dp, top = 4.dp))
        return@Column
    }
    above()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = lineHeight * context.heightScale
        val size = ((maxHeight + GAP) / (height + GAP)).toInt().coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(GAP)) {
            val window = windowOf(items.size, items.indexOf(selected).coerceAtLeast(0), size)
            for (index in window) {
                val item = items[index]
                val mark = if (item == selected && isUnderRemote) LineMark.FOCUSED else LineMark.NONE
                key(item) { line(item, mark, height) }
            }
        }
    }
}

@Composable
internal fun FoundLine.title(): String = programme.title ?: stringResource(Res.string.list_no_title)

/** What is read aloud of it. */
@Composable
internal fun FoundLine.spoken(now: State<Instant>, showsNumbers: Boolean): String = "${title()}, ${LocalFormats.current.hours(programme, now)}, ${details.shownTitle(showsNumbers, " ")}"

/** The same of any line of the tabs. */
@Composable
internal fun FoundItem.spokenItem(now: State<Instant>, showsNumbers: Boolean): String = when (this) {
    is FoundLine -> spoken(now, showsNumbers)
    is FoundMovie -> found.spoken()
    is FoundSeries -> found.spoken()
    UnreadMovies -> "${stringResource(Res.string.search_open_movies)}, ${stringResource(Res.string.search_movies_unread)}"
    UnreadSeries -> "${stringResource(Res.string.search_open_series)}, ${stringResource(Res.string.search_series_unread)}"
}

private fun ShelvedMovie.spoken(): String = listOfNotNull(title, category).joinToString(", ")

private val TITLE_HEIGHT = 26.dp
private val PROGRAMME_HEIGHT = 42.dp
private val CHANNEL_HEIGHT = 32.dp
private val RECENT_HEIGHT = 35.dp
private val TABS_HEIGHT = 30.dp
private val TABS_GAP = 6.dp
private val TAB_PADDING = 10.dp

/** An empty tab. */
private const val DIMMED = 0.5f
private val GAP = 2.dp
