package io.github.zimbrel.qorvel.ui.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.GuideWindow
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.list_no_guide
import io.github.zimbrel.qorvel.resources.list_no_title
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.search_channels
import io.github.zimbrel.qorvel.resources.search_coming
import io.github.zimbrel.qorvel.resources.search_found
import io.github.zimbrel.qorvel.resources.search_found_movies
import io.github.zimbrel.qorvel.resources.search_found_movies_series
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.search_movies_unread
import io.github.zimbrel.qorvel.resources.search_none
import io.github.zimbrel.qorvel.resources.search_on_air
import io.github.zimbrel.qorvel.resources.search_open_movies
import io.github.zimbrel.qorvel.resources.search_open_series
import io.github.zimbrel.qorvel.resources.search_placeholder
import io.github.zimbrel.qorvel.resources.search_placeholder_movies
import io.github.zimbrel.qorvel.resources.search_placeholder_movies_series
import io.github.zimbrel.qorvel.resources.search_replay
import io.github.zimbrel.qorvel.resources.search_series_unread
import io.github.zimbrel.qorvel.resources.search_too_short
import io.github.zimbrel.qorvel.resources.settings_clear_recent_confirm
import io.github.zimbrel.qorvel.tv.live.LiveReplay
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.ChannelLogo
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.LogoReads
import io.github.zimbrel.qorvel.ui.PreparingScreen
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.guide.Airing
import io.github.zimbrel.qorvel.ui.guide.GuideLines
import io.github.zimbrel.qorvel.ui.guide.ProgrammeKind
import io.github.zimbrel.qorvel.ui.guide.ProgrammePanel
import io.github.zimbrel.qorvel.ui.guide.halfHourOf
import io.github.zimbrel.qorvel.ui.guide.title
import io.github.zimbrel.qorvel.ui.guide.under
import io.github.zimbrel.qorvel.ui.keys.LocalKeyAim
import io.github.zimbrel.qorvel.ui.keys.MousePress
import io.github.zimbrel.qorvel.ui.live.MenuButton
import io.github.zimbrel.qorvel.ui.live.menuLabel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.touched
import io.github.zimbrel.qorvel.ui.movies.FoundMovies
import io.github.zimbrel.qorvel.ui.movies.LocalTitleWords
import io.github.zimbrel.qorvel.ui.movies.MovieTitle
import io.github.zimbrel.qorvel.ui.movies.TitleGestures
import io.github.zimbrel.qorvel.ui.movies.TitleWords
import io.github.zimbrel.qorvel.ui.movies.Told
import io.github.zimbrel.qorvel.ui.movies.rememberTitleGestures
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.rememberLogoReads
import io.github.zimbrel.qorvel.ui.reminders.rememberProgrammeReminders
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The search: the channels by their names and the programmes by their titles, as the text is typed, in the list of the profile and the
 * guides kept. A touch on a channel plays it, one on a programme opens its sheet. The text is under what it finds, next to the keyboard.
 *
 * @param onWatch a channel is to be watched, among those of its group.
 * @param movies those to look through too, null where the viewer is shown none, and then no [series] either.
 */
@Composable
fun SearchScreen(
    source: SearchSource,
    held: HeldSearch,
    onWatch: (Channel, group: List<Channel>) -> Unit,
    onReplay: (Channel, LiveReplay, group: List<Channel>) -> Unit,
    modifier: Modifier = Modifier,
    movies: SearchMovies? = null,
    series: SearchMovies? = null,
) {
    val searched by produceState<SearchedList?>(null, source) { source.lists.collect { value = it } }
    val now by produceState(source.guide.clock.now(), source) { source.guide.now.collect { value = it } }
    val reminders = rememberProgrammeReminders(source.guide.reminders)
    val lists = searched ?: return PreparingScreen(modifier)
    LaunchedEffect(source, held, lists) {
        snapshotFlow { held.text.text.toString() }.collectLatest { held.finds = source.find(it, lists); held.findsOf = it }
    }
    LaunchedEffect(movies, held) {
        if (movies == null) held.movies = null else snapshotFlow { held.text.text.toString() }.collectLatest { held.movies = movies.find(it); held.moviesOf = it }
    }
    LaunchedEffect(series, held) {
        if (series == null) held.series = null else snapshotFlow { held.text.text.toString() }.collectLatest { held.series = series.find(it); held.seriesOf = it }
    }
    val list = lists.list
    val groupOf = { channel: Channel -> list.groups.firstOrNull { channel in it.channels }?.channels ?: listOf(channel) }
    val keyboard = LocalSoftwareKeyboardController.current
    // What was typed was of use: it is among the last searches from then on.
    val isOfUse = { source.history.add(held.text.text.toString()) }
    val watch = { channel: Channel -> isOfUse(); held.chosen = null; keyboard?.hide(); onWatch(channel, groupOf(channel)) }
    val press = remember { MousePress() }
    val ofMovies = rememberTitleGestures(movies?.lists, leaveBegun = null, held.told, press)
    val ofSeries = rememberTitleGestures(series?.lists, leaveBegun = null, held.told, press)
    ofMovies.Content()
    CompositionLocalProvider(LocalTitleWords provides TitleWords.SERIES) { ofSeries.Content() }
    val menus = { gestures: TitleGestures -> { title: MovieTitle -> gestures.menuOf(title)?.let { open -> { keyboard?.hide(); open() } } } }
    // Null until they are read: nothing is said before.
    val recent by produceState<List<String>?>(null, source) { source.history.recent.collect { value = it } }
    val isEmpty by remember(held) { derivedStateOf { held.text.text.isEmpty() } }
    val field = remember { FocusRequester() }
    val recentPlace = remember(field) { RecentPlace(field) }
    val aim = LocalKeyAim.current
    val shownRecent = recent.orEmpty().takeIf { isEmpty && it.isNotEmpty() }
    Box(press.noted(modifier.fillMaxSize())) {
        Column(Modifier.fillMaxSize().under(held.chosen != null)) {
            if (shownRecent != null) RecentSearches(
                shownRecent, source.history, recentPlace,
                onAgain = { text ->
                    // Its line goes: the keys would act on nothing.
                    if (aim.isOn) recentPlace.aimAt(null)
                    keyboard?.hide()
                    held.text.setTextAndPlaceCursorAtEnd(text)
                    isOfUse()
                },
                Modifier.weight(1f),
            ) else if (isEmpty && recent == null) Box(Modifier.weight(1f))
            else Results(source, held, lists, now, movies, series, watch, { isOfUse(); keyboard?.hide(); held.chosen = it }, { titles, title -> isOfUse(); titles.onOpen(title) }, menus(ofMovies), menus(ofSeries), Modifier.weight(1f))
            Told(held.told, ofMovies)
            SearchText(
                held.text, stringResource(if (movies == null) Res.string.search_placeholder else if (series == null) Res.string.search_placeholder_movies else Res.string.search_placeholder_movies_series),
                field, onEnd = { keyboard?.hide(); isOfUse() }, onUp = shownRecent?.let { lines -> { recentPlace.aimAt(lines.last()) } },
            )
        }
        AroundRecentSearches(source.history, recentPlace)
        held.chosen?.let { airing ->
            ProgrammePanel(
                airing, list.channels[airing.channel], source.guide.programme, reminders, now, watch,
                onReplay = { channel, replay -> held.chosen = null; onReplay(channel, replay, groupOf(channel)) },
                onClose = { held.chosen = null },
            )
        }
    }
}

@Composable
private fun Results(
    source: SearchSource, held: HeldSearch, lists: SearchedList, now: Instant, movies: SearchMovies?, series: SearchMovies?, onWatch: (Channel) -> Unit, onOpen: (Airing) -> Unit,
    onOpenTitle: (SearchMovies, MovieTitle) -> Unit, menuOfMovie: TitleMenu, menuOfSeries: TitleMenu, modifier: Modifier,
) {
    val finds = held.finds
    val found = held.movies
    val foundSeries = held.series
    if (finds == null || finds.isEmpty && !found.isSaid() && !foundSeries.isSaid()) {
        // Nothing is said between a text long enough and its answers, those of the movies and of the series included.
        val isAwaited by remember(held, movies == null, series == null) {
            derivedStateOf {
                if (held.finds == null) queryOf(held.text.text.toString()) != null
                else movies != null && held.moviesOf != held.findsOf || series != null && held.seriesOf != held.findsOf
            }
        }
        val message = stringResource(if (finds == null) Res.string.search_too_short else Res.string.search_none)
        return Box(modifier.fillMaxWidth().padding(24.dp), Alignment.Center) {
            if (!isAwaited) BasicText(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = text(15, CadranColors.TextSecondary, align = TextAlign.Center))
        }
    }
    // What the channels found show now, all read at once.
    val lines = remember(source) { GuideLines(source.guide.windows) }
    val half = halfHourOf(now)
    LaunchedEffect(lines) { lines.run() }
    LaunchedEffect(lines, finds, half) { lines.want(GuideWindow(finds.channels, half, half + 1.hours)) }
    LaunchedEffect(finds) {
        // Back from another screen, what is found is the same: it stays where it was.
        if (held.scrolled != finds) held.scroll.scrollToItem(0)
        held.scrolled = finds
    }
    val logos = rememberLogoReads(held.scroll, lists)
    val parts = remember(finds, lists, now) { finds.partsAt(lists.list, now) }
    LazyColumn(modifier.fillMaxWidth(), held.scroll) {
        item("found") {
            BasicText(
                if (found == null) stringResource(Res.string.search_found, parts.values.sumOf { it.size }, finds.channels.size)
                else if (foundSeries == null) stringResource(Res.string.search_found_movies, parts.values.sumOf { it.size }, found.movies.size, finds.channels.size)
                else stringResource(Res.string.search_found_movies_series, parts.values.sumOf { it.size }, found.movies.size, foundSeries.movies.size, finds.channels.size),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = text(13, CadranColors.TextSecondary),
            )
        }
        if (finds.channels.isNotEmpty()) part(Res.string.search_channels)
        items(finds.channels, key = { "c/${it.sourceId}/${it.key}" }) { channel ->
            val name = lists.list.channels[channel].title()
            Found(channel, name, logos, if (lists.list.showsNumbers) name.numbered(lists.list.channels[channel]?.number ?: 0, isShown = true) else providerName(name), lines.onAir(channel, now)?.let { it.title ?: stringResource(Res.string.list_no_title) } ?: stringResource(Res.string.list_no_guide).takeIf { lines.of(channel) != null }) { onWatch(channel) }
        }
        // What is on now goes before them, what is to come after.
        val (first, then) = parts.entries.partition { it.key == ProgrammeKind.ON_AIR }
        first.forEach { (kind, airings) -> programmes(kind, airings, lists, logos, onOpen) }
        if (movies != null && found != null && found.isSaid()) foundTitles("m", Res.string.rail_movies, found, movies, Res.string.search_open_movies, Res.string.search_movies_unread, menuOfMovie, onOpenTitle)
        if (series != null && foundSeries != null && foundSeries.isSaid()) foundTitles("s", Res.string.rail_series, foundSeries, series, Res.string.search_open_series, Res.string.search_series_unread, menuOfSeries, onOpenTitle)
        then.forEach { (kind, airings) -> programmes(kind, airings, lists, logos, onOpen) }
    }
}

private fun LazyListScope.programmes(kind: ProgrammeKind, found: List<Airing>, lists: SearchedList, logos: LogoReads?, onOpen: (Airing) -> Unit) {
    part(kind.partTitle())
    items(found, key = { "p/${it.channel.sourceId}/${it.channel.key}/${it.programme.start.toEpochMilliseconds()}" }) { airing ->
        val formats = LocalUiFormats.current
        val hours = "${formats.shortDay(airing.programme.start)}, ${formats.time(airing.programme.start)} – ${formats.time(airing.programme.stop)}"
        val name = lists.list.channels[airing.channel].title()
        Found(airing.channel, name, logos, providerName(airing.programme.title.orEmpty()), "$hours · ${providerName(name)}") { onOpen(airing) }
    }
}

/** Whether there is anything to say of these: some, or that they were never read. */
private fun FoundMovies?.isSaid(): Boolean = this != null && (movies.isNotEmpty() || !isRead)

/** What opens the menu of a title, null where there is nothing to do with it. */
private typealias TitleMenu = (MovieTitle) -> (() -> Unit)?

/** The movies found, or the series, by their titles alone: a poster would be asked for beside what plays. */
private fun LazyListScope.foundTitles(key: String, title: StringResource, found: FoundMovies, titles: SearchMovies, openAll: StringResource, unread: StringResource, menuOf: TitleMenu, onOpen: (SearchMovies, MovieTitle) -> Unit) {
    part(title)
    items(found.movies, key = { "$key/${it.sourceId}/${it.entry.key}" }) { one -> Line(one.title, onMenu = menuOf(one)) { onOpen(titles, one) } }
    if (!found.isRead) item("$key/unread") { Line(stringResource(openAll), stringResource(unread), onClick = titles.onOpenAll) }
}

@Composable
private fun Line(title: String, details: String? = null, onMenu: (() -> Unit)? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).touched(onMenu, onMenu?.let { menuLabel(title) }, onClick = onClick).padding(start = 16.dp, end = if (onMenu == null) 16.dp else 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
        BasicText(title, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        details?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
    }
    onMenu?.let { MenuButton(menuLabel(title), it) }
}

private fun ProgrammeKind.partTitle(): StringResource = when (this) {
    ProgrammeKind.ON_AIR -> Res.string.search_on_air
    ProgrammeKind.TO_COME -> Res.string.search_coming
    ProgrammeKind.REPLAYABLE, ProgrammeKind.OVER -> Res.string.search_replay
}

private fun LazyListScope.part(title: StringResource) = item("t/${title.key}") {
    BasicText(stringResource(title), Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp).semantics { heading() }, style = text(14, LocalUiAppColors.current.accent, FontWeight.ExtraBold))
}

@Composable
private fun Found(channel: Channel, name: String, logos: LogoReads?, title: String, details: String?, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
) {
    logos?.let { ChannelLogo(channel, name, number = 0, it) }
    Column(Modifier.weight(1f)) {
        BasicText(title, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
        details?.let { BasicText(it, style = text(13, CadranColors.TextSecondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

/** The text to look for. The keyboard comes with the screen as long as nothing was typed. [onEnd]: it is whole. [onUp] is what the arrow up does, null for nothing. */
@Composable
private fun SearchText(text: TextFieldState, placeholder: String, focus: FocusRequester, onEnd: () -> Unit, onUp: (() -> Unit)?) {
    val label = stringResource(Res.string.search_label)
    val aim = LocalKeyAim.current
    val shape = RoundedCornerShape(12.dp)
    LaunchedEffect(text) { if (text.text.isEmpty()) focus.requestFocus() }
    Row(Modifier.fillMaxWidth().background(CadranColors.Banner).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            state = text,
            modifier = Modifier.weight(1f).focusRequester(focus).onPreviewKeyEvent { event ->
                if (onUp == null || event.key != Key.DirectionUp) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) {
                    aim.isOn = true
                    onUp()
                }
                true
            }.semantics { contentDescription = label },
            lineLimits = TextFieldLineLimits.SingleLine,
            textStyle = text(16, CadranColors.Text),
            cursorBrush = SolidColor(LocalUiAppColors.current.accent),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            onKeyboardAction = { onEnd() },
            decorator = { field ->
                Box(Modifier.heightIn(min = 48.dp).background(CadranColors.Surface, shape).border(1.dp, CadranColors.HairlineStrong, shape).padding(horizontal = 14.dp), Alignment.CenterStart) {
                    if (text.text.isEmpty()) BasicText(placeholder, Modifier.clearAndSetSemantics {}, style = text(16, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    field()
                }
            },
        )
        if (text.text.isNotEmpty()) {
            val clear = stringResource(Res.string.settings_clear_recent_confirm)
            Box(Modifier.size(48.dp).clickable(role = Role.Button) { text.clearText(); focus.requestFocus() }.semantics { contentDescription = clear }, Alignment.Center) {
                SignImage(Sign.CLEAR, CadranColors.TextSecondary, 20.sp)
            }
        }
    }
}
