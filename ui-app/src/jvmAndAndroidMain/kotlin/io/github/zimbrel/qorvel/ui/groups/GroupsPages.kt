package io.github.zimbrel.qorvel.ui.groups

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
import io.github.zimbrel.qorvel.core.model.GroupMode
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.GroupCorrection
import io.github.zimbrel.qorvel.core.overlay.GroupCorrections
import io.github.zimbrel.qorvel.core.overlay.ListItem
import io.github.zimbrel.qorvel.core.overlay.OrderContainer
import io.github.zimbrel.qorvel.core.overlay.ProviderGroup
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_group_name
import io.github.zimbrel.qorvel.resources.ask_name_delivered
import io.github.zimbrel.qorvel.resources.ask_name_original
import io.github.zimbrel.qorvel.resources.groups_any
import io.github.zimbrel.qorvel.resources.groups_country_of
import io.github.zimbrel.qorvel.resources.groups_for_all
import io.github.zimbrel.qorvel.resources.groups_theme_of
import io.github.zimbrel.qorvel.resources.guide_choice_original
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.list_empty
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.resources.settings_group_fixes
import io.github.zimbrel.qorvel.tv.groups.GroupsContent
import io.github.zimbrel.qorvel.tv.groups.GroupsSource
import io.github.zimbrel.qorvel.tv.groups.ShownGroup
import io.github.zimbrel.qorvel.tv.groups.about
import io.github.zimbrel.qorvel.tv.groups.offeredCountries
import io.github.zimbrel.qorvel.tv.groups.originsText
import io.github.zimbrel.qorvel.tv.groups.placeText
import io.github.zimbrel.qorvel.tv.groups.title
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.ui.text.LocalReader
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.text.themeName
import io.github.zimbrel.qorvel.tv.ui.text.themeTitle
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.BackLabel
import io.github.zimbrel.qorvel.ui.BackStep
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiFormats
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.live.EditTold
import io.github.zimbrel.qorvel.ui.live.ListEditing
import io.github.zimbrel.qorvel.ui.live.MenuButton
import io.github.zimbrel.qorvel.ui.live.NameQuestion
import io.github.zimbrel.qorvel.ui.live.NameSheet
import io.github.zimbrel.qorvel.ui.live.Named
import io.github.zimbrel.qorvel.ui.live.PinAsked
import io.github.zimbrel.qorvel.ui.live.menuLabel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.live.touched
import io.github.zimbrel.qorvel.ui.providerName
import io.github.zimbrel.qorvel.ui.settings.Choice
import io.github.zimbrel.qorvel.ui.settings.ROUND
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** What is open over the groups. The names are those of when it was opened: what it is about may leave the list meanwhile. */
internal sealed interface GroupsPage {
    /** What the group [key] holds. */
    data class InGroup(val key: String) : GroupsPage

    /** The channels of [entry], a theme or a country of the group [key]. */
    data class InEntry(val key: String, val entry: ListItem) : GroupsPage

    /** What to correct: the country or the theme of a channel, or of all those of a group of a provider, and the name of that one. */
    sealed interface Subject : GroupsPage {
        val name: String
    }

    data class OfChannel(val channel: Channel, override val name: String) : Subject
    data class OfGroup(val group: ProviderGroup, override val name: String) : Subject
    data class PlacingCountry(val of: Subject) : GroupsPage
    data class PlacingTheme(val of: Subject) : GroupsPage
}

/**
 * The groups of the list as [GroupMode] looks at them, then what each holds, down to the country and the theme of a channel, or of all those of a
 * group of a provider, to be corrected for every profile. From a child's profile, the PIN is asked for each time.
 */
@Composable
internal fun GroupsPages(lists: GroupLists?, source: GroupsSource, editing: ListEditing, onClose: () -> Unit, modifier: Modifier = Modifier) = Column(modifier.fillMaxSize()) {
    var mode by remember { mutableStateOf<GroupMode?>(null) }
    LaunchedEffect(source) { mode = source.mode() }
    val origins by produceState(emptyMap<Channel, ChannelOrigins>(), source, lists) { if (lists != null) value = source.origins() }
    PinAsked(editing)
    Box(Modifier.weight(1f)) {
        GroupsPagesAt(lists, mode, origins, source.corrections, editing, onMode = { if (it != mode) { mode = it; source.chooseMode(it, editing.source) } }, onClose)
    }
    EditTold(editing.edits)
}

/** [GroupsPages] over what was read, opened on the pages [first] for the tests of what comes after a touch. */
@Composable
internal fun GroupsPagesAt(
    lists: GroupLists?, mode: GroupMode?, origins: Map<Channel, ChannelOrigins>, corrections: suspend (ProviderGroup) -> GroupCorrections?, editing: ListEditing, onMode: (GroupMode) -> Unit,
    onClose: () -> Unit, first: List<GroupsPage> = emptyList(),
) {
    val pages = remember { mutableStateListOf<GroupsPage>().apply { addAll(first) } }
    var renaming by remember { mutableStateOf<GroupsPage.OfGroup?>(null) }
    val places = rememberSaveableStateHolder()
    val back = { places.removeState(pages.lastIndex); pages.removeAt(pages.lastIndex); Unit }
    BackStep(pages.isNotEmpty(), back)
    val open = { page: GroupsPage -> pages += page }

    // The groups and the channels first looked at are there again, where they were.
    fun leaveTheSubject() {
        while (pages.lastOrNull().let { it is GroupsPage.PlacingCountry || it is GroupsPage.PlacingTheme || it is GroupsPage.Subject }) back()
    }
    fun place(subject: GroupsPage.Subject, inUse: String?, code: String?, correction: GroupCorrection) {
        leaveTheSubject()
        // What it is already is nothing to pin: it stays with what tells it.
        if (code != null && code == inUse) return
        when (subject) {
            is GroupsPage.OfChannel -> editing.edits.make(OrganizeGesture.PlaceChannel(subject.channel, correction), Named(channel = subject.name))
            is GroupsPage.OfGroup -> editing.edits.make(OrganizeGesture.PlaceGroup(subject.group, correction), Named(group = subject.name))
        }
    }

    val content = mode?.let { lists?.get(it) }
    val page = pages.lastOrNull()
    val of = page as? GroupsPage.OfGroup ?: (page as? GroupsPage.PlacingCountry)?.of as? GroupsPage.OfGroup ?: (page as? GroupsPage.PlacingTheme)?.of as? GroupsPage.OfGroup
    val given = of?.let { given(it.group, corrections) }
    val title = when (page) {
        null -> stringResource(Res.string.settings_group_fixes)
        is GroupsPage.InGroup -> content?.of(page.key)?.title() ?: remember(page) { OrderContainer.decode(page.key) }?.takeIf { it !is ProviderGroup }?.let { groupTitle(it, name = null) }.orEmpty()
        is GroupsPage.InEntry -> groupTitle(page.entry as OrderContainer, name = null)
        is GroupsPage.Subject -> page.name
        is GroupsPage.PlacingCountry -> stringResource(Res.string.groups_country_of, providerName(page.of.name))
        is GroupsPage.PlacingTheme -> stringResource(Res.string.groups_theme_of, providerName(page.of.name))
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.padding(horizontal = 16.dp).heightIn(min = 48.dp).clickable(role = Role.Button) { if (pages.isEmpty()) onClose() else back() }, Alignment.CenterStart) { BackLabel() }
        BasicText(
            title, Modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics { heading() }, style = text(22, CadranColors.Text, FontWeight.ExtraBold), maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        places.SaveableStateProvider(pages.lastIndex) {
            when (page) {
                null -> {
                    if (mode != null) Modes(mode, onMode)
                    content?.let { shown ->
                        // Another mode has other groups, looked at from the first.
                        key(mode) {
                            Lines(shown.groups, { it.row.key }) { group ->
                                val container = group.container
                                // That of the channels without any has no name: nothing can be written of it.
                                val subject = (container as? ProviderGroup)?.let { its -> group.name?.let { GroupsPage.OfGroup(its, it) } }
                                Line(group.title(), aside = LocalUiFormats.current.number(group.channels.size), onMenu = subject?.let { { open(it) } }) { open(GroupsPage.InGroup(group.row.key)) }
                            }
                        }
                    }
                }
                is GroupsPage.InGroup -> if (content != null && lists != null) content.of(page.key).let { group ->
                    Lines(group?.row?.entries.orEmpty(), { it.encode() }) { entry ->
                        if (entry is Channel) ChannelLine(entry, lists, origins, open) else if (group != null) {
                            val channels = group.channelsOf(entry)
                            Line(
                                groupTitle(entry as OrderContainer, name = null), aside = LocalUiFormats.current.number(channels.size),
                                names = channels.take(NAMES_SHOWN).mapNotNull { lists.channels[it]?.name }.joinToString(" · "), detail = originsText(channels, origins),
                            ) { open(GroupsPage.InEntry(page.key, entry)) }
                        }
                    }
                }
                is GroupsPage.InEntry -> if (content != null && lists != null) Lines(content.of(page.key)?.channelsOf(page.entry).orEmpty(), { it.encode() }) { ChannelLine(it, lists, origins, open) }
                is GroupsPage.OfChannel -> {
                    val place = lists?.channels?.get(page.channel)?.place
                    val its = origins[page.channel]
                    Settings {
                        Line(stringResource(Res.string.hidden_items_country), countryTitle(place?.country), detail = its?.country?.let { stringResource(it.title) }) { open(GroupsPage.PlacingCountry(page)) }
                        Line(stringResource(Res.string.hidden_items_theme), themeTitle(place?.theme), detail = its?.theme?.let { stringResource(it.title) }) { open(GroupsPage.PlacingTheme(page)) }
                    }
                }
                is GroupsPage.OfGroup -> if (given != null) Settings {
                    val its = given.corrections
                    val forAll = stringResource(Res.string.groups_for_all)
                    val any = stringResource(Res.string.groups_any)
                    Line(stringResource(Res.string.menu_rename), detail = its?.nameBefore()) { renaming = page }
                    Line(stringResource(Res.string.hidden_items_country), its?.country?.let { countryTitle(it) } ?: any, detail = forAll) { open(GroupsPage.PlacingCountry(page)) }
                    Line(stringResource(Res.string.hidden_items_theme), its?.theme?.let { themeTitle(it) } ?: any, detail = forAll) { open(GroupsPage.PlacingTheme(page)) }
                }
                is GroupsPage.PlacingCountry -> {
                    val subject = page.of
                    val inUse = if (subject is GroupsPage.OfChannel) lists?.channels?.get(subject.channel)?.place?.country else given?.corrections?.country
                    val isChosen = if (subject is GroupsPage.OfChannel) origins[subject.channel]?.country == PlaceOrigin.CHOSEN else inUse != null
                    val reader = LocalReader.current
                    val offered by produceState<List<Pair<String, String>>?>(null, reader, lists != null) {
                        if (lists != null) value = withContext(Dispatchers.Default) { offeredCountries(lists.channels.values, reader) }
                    }
                    if (subject is GroupsPage.OfChannel || given != null) offered?.let { countries ->
                        Places(countries, inUse, isChosen) { place(subject, inUse, it, GroupCorrection.InCountry(it)) }
                    }
                }
                is GroupsPage.PlacingTheme -> {
                    val subject = page.of
                    val inUse = if (subject is GroupsPage.OfChannel) lists?.channels?.get(subject.channel)?.place?.theme else given?.corrections?.theme
                    val isChosen = if (subject is GroupsPage.OfChannel) origins[subject.channel]?.theme == PlaceOrigin.CHOSEN else inUse != null
                    val themes = remember { ClassifyDictionaries.bundled.themes.themes.keys.toList() }.map { it to (themeName(it) ?: it) }
                    if (lists != null && (subject is GroupsPage.OfChannel || given != null)) Places(themes, inUse, isChosen) { place(subject, inUse, it, GroupCorrection.WithTheme(it)) }
                }
            }
        }
    }

    renaming?.let { asked ->
        val its = given?.corrections
        NameSheet(
            NameQuestion(stringResource(Res.string.menu_rename), its?.nameBefore(), stringResource(Res.string.ask_group_name), its?.name ?: asked.name, original = Res.string.ask_name_original.takeIf { its?.name != null }),
            onSave = { name ->
                renaming = null
                leaveTheSubject()
                editing.edits.make(Given(OrganizeGesture.RenameGroup(asked.group.encode()), name), Named(group = name ?: asked.name))
            },
            onCancel = { renaming = null },
        )
    }
}

private fun GroupsContent.of(key: String): ShownGroup? = groups.firstOrNull { it.row.key == key }

/** What its provider calls a group that was given another name. */
@Composable
private fun GroupCorrections.nameBefore(): String? = deliveredName?.takeIf { name != null }?.let { stringResource(Res.string.ask_name_delivered, providerName(it)) }

private class ReadCorrections(val corrections: GroupCorrections?)

/** What the household gave [group], none when it cannot be read; null until it is known. */
@Composable
private fun given(group: ProviderGroup, read: suspend (ProviderGroup) -> GroupCorrections?): ReadCorrections? =
    key(group) { produceState<ReadCorrections?>(null, group) { value = ReadCorrections(read(group)) }.value }

/** The ways to look at the groups, and what the one in use shows. */
@Composable
private fun Modes(mode: GroupMode, onMode: (GroupMode) -> Unit) = Column(Modifier.padding(horizontal = 16.dp)) {
    FlowRow(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        GroupMode.entries.forEach {
            val color = if (it == mode) LocalUiAppColors.current.accent else CadranColors.HairlineStrong
            Box(
                Modifier.heightIn(min = 48.dp).border(1.dp, color, ROUND).selectable(it == mode, role = Role.RadioButton) { onMode(it) }.padding(horizontal = 14.dp, vertical = 8.dp),
                Alignment.Center,
            ) { BasicText(stringResource(it.title), style = text(15, if (it == mode) color else CadranColors.Text, FontWeight.Bold)) }
        }
    }
    BasicText(stringResource(mode.about), Modifier.padding(vertical = 8.dp), style = text(13, CadranColors.TextSecondary))
}

@Composable
private fun <T : Any> Lines(all: List<T>, key: (T) -> Any, line: @Composable (T) -> Unit) =
    if (all.isEmpty()) BasicText(stringResource(Res.string.list_empty), Modifier.padding(16.dp), style = text(15, CadranColors.TextSecondary))
    else LazyColumn(Modifier.fillMaxSize()) { items(all, key) { line(it) } }

@Composable
private fun Settings(lines: @Composable () -> Unit) = Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { lines() }

@Composable
private fun ChannelLine(channel: Channel, lists: GroupLists, origins: Map<Channel, ChannelOrigins>, onOpen: (GroupsPage) -> Unit) {
    val its = lists.channels[channel] ?: return
    // One the provider gave no name shows its number: a line is never empty.
    val number = LocalUiFormats.current.number(its.number)
    val name = its.name.ifBlank { number }
    Line(name, aside = number, detail = placeText(its.place, origins[channel])) { onOpen(GroupsPage.OfChannel(channel, name)) }
}

/** [title], what goes at its end or, with large texts, under it, [names] of its channels, and what tells it; [onMenu] corrects what it opens. */
@Composable
private fun Line(title: String, aside: String? = null, names: String? = null, detail: String? = null, onMenu: (() -> Unit)? = null, onOpen: () -> Unit) {
    val isUnder = LocalDensity.current.fontScale >= LARGE_TEXTS
    val label = onMenu?.let { menuLabel(title) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 56.dp).touched(onMenu, label, onClick = onOpen).padding(start = 16.dp, end = if (onMenu == null) 16.dp else 4.dp, top = 6.dp, bottom = 6.dp),
            Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                BasicText(title, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                names?.let { BasicText(it, style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                detail?.let { BasicText(it, style = text(13, CadranColors.TextSecondary)) }
                if (isUnder) aside?.let { BasicText(it, style = text(14, CadranColors.TextSecondary, FontWeight.Bold)) }
            }
            if (!isUnder) aside?.let { BasicText(it, Modifier.widthIn(max = ASIDE_WIDTH), style = text(14, CadranColors.TextSecondary, FontWeight.Bold, TextAlign.End)) }
            SignImage(Sign.NEXT, CadranColors.TextSecondary, 18.sp)
        }
        if (onMenu != null && label != null) MenuButton(label, onMenu)
    }
}

/** The [places] to choose from, open around the one [inUse]; null, always in sight over them, goes back to what QorveL finds, where something was chosen. */
@Composable
private fun Places(places: List<Pair<String, String>>, inUse: String?, isChosen: Boolean, onChoose: (String?) -> Unit) = Column(Modifier.fillMaxSize().selectableGroup()) {
    if (isChosen) Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) { Choice(stringResource(Res.string.guide_choice_original), false) { onChoose(null) } }
    val state = rememberLazyListState((places.indexOfFirst { it.first == inUse } - 1).coerceAtLeast(0))
    LazyColumn(Modifier.fillMaxWidth().weight(1f), state, PaddingValues(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(places, { it.first }) { (code, name) -> Choice(name, code == inUse) { onChoose(code) } }
    }
}

/** More would not fit on a line. */
private const val NAMES_SHOWN = 12
private val ASIDE_WIDTH = 152.dp
private const val LARGE_TEXTS = 1.3f
