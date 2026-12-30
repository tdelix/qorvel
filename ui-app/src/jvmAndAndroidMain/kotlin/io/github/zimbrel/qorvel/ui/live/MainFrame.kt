package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_back_to_channel
import io.github.zimbrel.qorvel.resources.nav_later
import io.github.zimbrel.qorvel.resources.rail_movies
import io.github.zimbrel.qorvel.resources.rail_series
import io.github.zimbrel.qorvel.resources.rail_tv
import io.github.zimbrel.qorvel.resources.search_label
import io.github.zimbrel.qorvel.resources.settings_title
import io.github.zimbrel.qorvel.resources.short_menu_guide
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.ProfileBar
import io.github.zimbrel.qorvel.ui.ProfileHead
import io.github.zimbrel.qorvel.ui.ProfileSheet
import io.github.zimbrel.qorvel.ui.ProfileSwitch
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The places of the app, in the order of the menu: the movies and the series share an entry where [shareAnEntry]. */
enum class MainEntry(val label: StringResource) {
    TV(Res.string.rail_tv), GUIDE(Res.string.short_menu_guide), MOVIES(Res.string.rail_movies), SERIES(Res.string.rail_series), SEARCH(Res.string.search_label), SETTINGS(Res.string.settings_title),
}

/** The places of a profile that is shown neither movies nor series. */
val WITHOUT_TITLES: List<MainEntry> = MainEntry.entries - setOf(MainEntry.MOVIES, MainEntry.SERIES)

/** Whether this is a catalogue, of movies or of series. */
val MainEntry.isCatalogue: Boolean get() = this == MainEntry.MOVIES || this == MainEntry.SERIES

/** Whether the movies and the series are one entry of the menu, each a tab in it: a phone has no room for six, however it is held. */
fun shareAnEntry(size: WindowSizeClass): Boolean = size.width == WidthClass.COMPACT || size.height == HeightClass.SHORT

/** Those of [entries] the menu of such a window shows. */
fun menuOf(entries: List<MainEntry>, size: WindowSizeClass): List<MainEntry> = if (shareAnEntry(size) && MainEntry.MOVIES in entries) entries - MainEntry.SERIES else entries

/** Whether the menu is a bar under the screen (a narrow window held upright) or a rail beside it. */
fun menuAtBottom(width: WidthClass, height: HeightClass): Boolean = width == WidthClass.COMPACT && height == HeightClass.REGULAR

/**
 * The frame of the app: the menu, the screen of the entry chosen in [content], and, while another entry than the TV is
 * shown and a channel plays, [reduced] over the menu: the channel stays open, without a new request, and one touch brings the picture back. [entries] lists the places that work in this app: the others are not offered.
 * While [isFullscreen], the content has the whole window and the menu is away. The content stays the same one then, and as the device is
 * turned: a channel plays on.
 */
@Composable
fun MainFrame(
    selected: MainEntry,
    onSelect: (MainEntry) -> Unit,
    modifier: Modifier = Modifier,
    reduced: @Composable (() -> Unit)? = null,
    entries: List<MainEntry> = MainEntry.entries,
    isFullscreen: Boolean = false,
    sizeClass: WindowSizeClass = rememberWindowSizeClass(),
    profiles: ProfileSwitch? = null,
    content: @Composable () -> Unit,
) {
    val bottom = menuAtBottom(sizeClass.width, sizeClass.height)
    // Held here: a turn of the phone moves the pill and leaves the list open, and so does the keyboard its PIN brings.
    var choosesProfile by remember { mutableStateOf(false) }
    val name = profiles?.let { profileDisplayName(it.current.name) }
    val menu = menuOf(entries, sizeClass)
    val shown = if (selected == MainEntry.SERIES && selected !in menu) MainEntry.MOVIES else selected
    val rooms = roomsOf(menu)
    // The content keeps its place between the two menus, whichever is there: the picture keeps its surface. Not a movable content: the screens
    // move their picture in one of their own, and Compose fails when both move at once, as the small window of the system opens from the guide.
    Row(modifier.fillMaxSize()) {
        if (!bottom && !isFullscreen) Column(Modifier.fillMaxHeight().width(rooms.values.max().coerceIn(96.dp, 160.dp)).background(CadranColors.Surface).verticalScroll(rememberScrollState())) {
            name?.let { ProfileHead(it) { choosesProfile = true } }
            menu.forEach { Entry(it, it == shown, { onSelect(it) }, Modifier.fillMaxWidth()) }
        }
        Column(Modifier.weight(1f).fillMaxHeight()) {
            if (bottom && !isFullscreen && name != null) ProfileBar(name) { choosesProfile = true }
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
            if (selected != MainEntry.TV) reduced?.invoke()
            if (bottom && !isFullscreen) BoxWithConstraints(Modifier.fillMaxWidth().background(CadranColors.Surface)) {
                // The same width each, unless a name asks for more: it then takes the room a short one leaves.
                val isEven = rooms.values.max() * menu.size <= maxWidth
                Row { menu.forEach { Entry(it, it == shown, { onSelect(it) }, Modifier.weight(if (isEven) 1f else rooms.getValue(it).value)) } }
            }
        }
    }
    if (choosesProfile && profiles != null) ProfileSheet(profiles, onClose = { choosesProfile = false }, below = if (bottom && !isFullscreen) 40.dp else 0.dp)
}

/** The width each of [entries] asks for, its name whole in the size of the texts of the device, chosen or not. */
@Composable
private fun roomsOf(entries: List<MainEntry>): Map<MainEntry, Dp> {
    val measurer = rememberTextMeasurer(cacheSize = MainEntry.entries.size)
    val density = LocalDensity.current
    return entries.associateWith { entry ->
        val width = measurer.measure(stringResource(entry.label), entryText(isSelected = true), maxLines = 1, softWrap = false).size.width
        with(density) { width.toDp() + ENTRY_PADDING * 2 }.coerceAtLeast(48.dp)
    }
}

@Composable
private fun entryText(isSelected: Boolean) =
    text(12, if (isSelected) LocalUiAppColors.current.accent else CadranColors.TextSecondary, if (isSelected) FontWeight.Bold else FontWeight.Normal, TextAlign.Center)

private val ENTRY_PADDING = 4.dp

@Composable
private fun Entry(entry: MainEntry, isSelected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    Box(modifier.heightIn(min = 56.dp).selectable(isSelected, role = Role.Tab, onClick = onClick).padding(ENTRY_PADDING), contentAlignment = Alignment.Center) {
        BasicText(
            stringResource(entry.label),
            style = entryText(isSelected),
            maxLines = 1,
            // Where the names ask for more than the window has, in the largest texts, they are smaller rather than cut.
            autoSize = TextAutoSize.StepBased(minFontSize = 7.sp, maxFontSize = 12.sp, stepSize = 0.5.sp),
        )
    }
}

/** The reduced picture's line: the channel that plays and the way back to it. */
@Composable
fun ReducedBar(channelName: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).background(CadranColors.Banner).clickable(role = Role.Button, onClick = onBack).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicText(channelName, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 1, modifier = Modifier.weight(1f))
        BasicText(stringResource(Res.string.live_back_to_channel), style = text(13, LocalUiAppColors.current.accent, FontWeight.Bold))
    }
}

/** What an entry that is not built yet shows. */
@Composable
fun LaterScreen(entry: MainEntry, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(32.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(stringResource(entry.label), style = text(22, CadranColors.Text, FontWeight.ExtraBold, TextAlign.Center))
        BasicText(stringResource(Res.string.nav_later), style = text(15, CadranColors.TextSecondary, align = TextAlign.Center))
    }
}
