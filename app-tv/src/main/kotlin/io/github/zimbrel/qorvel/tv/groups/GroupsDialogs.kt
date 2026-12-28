package io.github.zimbrel.qorvel.tv.groups

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem as TvListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.classify.ClassifyDictionaries
import io.github.zimbrel.qorvel.core.db.ChannelOrigins
import io.github.zimbrel.qorvel.core.db.PlaceOrigin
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
import io.github.zimbrel.qorvel.resources.groups_placed
import io.github.zimbrel.qorvel.resources.groups_theme_of
import io.github.zimbrel.qorvel.resources.guide_choice_original
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.guide_gaps_undone
import io.github.zimbrel.qorvel.resources.hidden_items_country
import io.github.zimbrel.qorvel.resources.hidden_items_theme
import io.github.zimbrel.qorvel.resources.menu_rename
import io.github.zimbrel.qorvel.tv.channels.ChannelLists
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.Answer
import io.github.zimbrel.qorvel.tv.organize.Given
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.Question
import io.github.zimbrel.qorvel.tv.organize.QuestionDialog
import io.github.zimbrel.qorvel.tv.settings.Choice
import io.github.zimbrel.qorvel.tv.settings.rememberGestures
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.text.countryTitle
import io.github.zimbrel.qorvel.tv.ui.text.groupTitle
import io.github.zimbrel.qorvel.tv.ui.text.themeName
import io.github.zimbrel.qorvel.tv.ui.text.themeTitle
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What is open over the groups. The names are those of when it was opened: what it is about may leave the list meanwhile. */
internal sealed interface GroupsAsk {
    /** Which of the channels of [entry], a theme or a country of [group], the remote on the one that was just looked at, if any. */
    class Channels(val group: ShownGroup, val entry: ListItem, val startsOn: Channel? = null) : GroupsAsk

    /** What to correct: the country or the theme of a channel, or of all those of a group, and the name of that one. */
    sealed interface Subject : GroupsAsk {
        val name: String
    }

    class OfChannel(val channel: Channel, override val name: String, val from: Channels? = null) : Subject
    class OfGroup(val group: ProviderGroup, override val name: String) : Subject
    class Renaming(val of: OfGroup) : GroupsAsk
    class PlacingCountry(val of: Subject) : GroupsAsk
    class PlacingTheme(val of: Subject) : GroupsAsk
}

/** What is open over the groups, if anything: Back closes one window after the other, a choice all of them. */
@Composable
internal fun GroupsDialogs(
    ask: GroupsAsk?,
    lists: ChannelLists,
    origins: Map<Channel, ChannelOrigins>,
    source: GroupsSource,
    organizer: ListOrganizer,
    notice: ListNotice,
    onAsk: (GroupsAsk?) -> Unit,
) {
    val write = rememberGestures(organizer, notice, asksEachTime = true)
    val of = (ask as? GroupsAsk.OfGroup) ?: (ask as? GroupsAsk.Renaming)?.of ?: (ask as? GroupsAsk.PlacingCountry)?.of as? GroupsAsk.OfGroup ?: (ask as? GroupsAsk.PlacingTheme)?.of as? GroupsAsk.OfGroup
    val given = of?.let { given(it.group, source) }
    fun place(subject: GroupsAsk.Subject, inUse: String?, code: String?, correction: GroupCorrection) {
        onAsk(null)
        // What it is already is nothing to pin: it stays with what tells it.
        if (code != null && code == inUse) return
        val gesture = when (subject) {
            is GroupsAsk.OfChannel -> OrganizeGesture.PlaceChannel(subject.channel, correction)
            is GroupsAsk.OfGroup -> OrganizeGesture.PlaceGroup(subject.group, correction)
        }
        write(gesture, Said(if (code == null) Res.string.guide_gaps_undone else Res.string.groups_placed, listOf(subject.name)))
    }
    when (ask) {
        null -> Unit
        is GroupsAsk.Channels -> LongChoiceDialog(
            groupTitle(ask.entry as OrderContainer, name = null),
            // One that was just corrected may not have left yet.
            remember(ask) { ask.group.channelsOf(ask.entry) }.mapNotNull { channel -> lists.channels[channel]?.let { Choice(channel, it.name) } },
            chosen = ask.startsOn, about = { placeText(it.value, lists, origins) }, isInUse = false,
            onChoose = { channel -> onAsk(GroupsAsk.OfChannel(channel, lists.channels[channel]?.name.orEmpty(), from = GroupsAsk.Channels(ask.group, ask.entry, startsOn = channel))) },
            onCancel = { onAsk(null) },
        )
        is GroupsAsk.OfChannel -> {
            val place = lists.channels[ask.channel]?.place
            val its = origins[ask.channel]
            SubjectDialog(ask.name, onCancel = { onAsk(ask.from) }) { first ->
                Setting(Res.string.hidden_items_country, its?.country?.let { stringResource(it.title) }, countryTitle(place?.country), first) { onAsk(GroupsAsk.PlacingCountry(ask)) }
                Setting(Res.string.hidden_items_theme, its?.theme?.let { stringResource(it.title) }, themeTitle(place?.theme)) { onAsk(GroupsAsk.PlacingTheme(ask)) }
            }
        }
        is GroupsAsk.OfGroup -> if (given != null) {
            val corrections = given.corrections
            SubjectDialog(ask.name, onCancel = { onAsk(null) }) { first ->
                val delivered = corrections?.deliveredName?.takeIf { corrections.name != null }
                Setting(Res.string.menu_rename, delivered?.let { stringResource(Res.string.ask_name_delivered, it) }, value = null, first) { onAsk(GroupsAsk.Renaming(ask)) }
                val forAll = stringResource(Res.string.groups_for_all)
                val any = stringResource(Res.string.groups_any)
                Setting(Res.string.hidden_items_country, forAll, corrections?.country?.let { countryTitle(it) } ?: any) { onAsk(GroupsAsk.PlacingCountry(ask)) }
                Setting(Res.string.hidden_items_theme, forAll, corrections?.theme?.let { themeTitle(it) } ?: any) { onAsk(GroupsAsk.PlacingTheme(ask)) }
            }
        }
        is GroupsAsk.Renaming -> if (given != null) {
            val isRenamed = given.corrections?.name != null
            QuestionDialog(
                Question(
                    Res.string.menu_rename, subject = given.corrections?.deliveredName?.takeIf { isRenamed }?.let { stringResource(Res.string.ask_name_delivered, it) },
                    Res.string.ask_group_name, proposed = given.corrections?.name ?: ask.of.name, Answer.NAME,
                    original = if (isRenamed) Res.string.ask_name_original else null,
                ),
                onSave = { text ->
                    onAsk(null)
                    write(Given(OrganizeGesture.RenameGroup(ask.of.group.encode()), text), Said(if (text == null) Res.string.guide_gaps_undone else Res.string.groups_placed, listOf(text ?: ask.of.name)))
                },
                onCancel = { onAsk(ask.of) },
            )
        }
        is GroupsAsk.PlacingCountry -> {
            val subject = ask.of
            val inUse = if (subject is GroupsAsk.OfChannel) lists.channels[subject.channel]?.place?.country else given?.corrections?.country
            val isChosen = if (subject is GroupsAsk.OfChannel) origins[subject.channel]?.country == PlaceOrigin.CHOSEN else inUse != null
            val reader = LocalConfiguration.current.locales[0]
            val offered by produceState<List<Choice<String?>>?>(null, reader) { value = withContext(Dispatchers.Default) { offeredCountries(lists.channels.values, reader).map { (code, name) -> Choice<String?>(code, name) } } }
            if (subject is GroupsAsk.OfChannel || given != null) offered?.let { countries ->
                PlaceDialog(stringResource(Res.string.groups_country_of, subject.name), countries, inUse, isChosen, onCancel = { onAsk(subject) }) { place(subject, inUse, it, GroupCorrection.InCountry(it)) }
            }
        }
        is GroupsAsk.PlacingTheme -> {
            val subject = ask.of
            val inUse = if (subject is GroupsAsk.OfChannel) lists.channels[subject.channel]?.place?.theme else given?.corrections?.theme
            val isChosen = if (subject is GroupsAsk.OfChannel) origins[subject.channel]?.theme == PlaceOrigin.CHOSEN else inUse != null
            val themes = remember { ClassifyDictionaries.bundled.themes.themes.keys.toList() }.map { Choice<String?>(it, themeName(it) ?: it) }
            if (subject is GroupsAsk.OfChannel || given != null) {
                PlaceDialog(stringResource(Res.string.groups_theme_of, subject.name), themes, inUse, isChosen, onCancel = { onAsk(subject) }) { place(subject, inUse, it, GroupCorrection.WithTheme(it)) }
            }
        }
    }
}

/** What the household gave [group], none when it cannot be read; null until it is known. */
@Composable
private fun given(group: ProviderGroup, source: GroupsSource): ReadCorrections? =
    key(group) { produceState<ReadCorrections?>(null, group) { value = ReadCorrections(source.corrections(group)) }.value }

private class ReadCorrections(val corrections: GroupCorrections?)

@Composable
private fun SubjectDialog(name: String, onCancel: () -> Unit, settings: @Composable (first: FocusRequester) -> Unit) = CadranDialog(onCancel, Modifier.asking(name)) {
    val first = remember { FocusRequester() }
    Text(name, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { settings(first) }
    Button(onCancel, colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
    LaunchedEffect(Unit) { first.requestFocus() }
}

@Composable
private fun Setting(title: StringResource, about: String?, value: String?, focus: FocusRequester? = null, onOpen: () -> Unit) = TvListItem(
    selected = false,
    onClick = onOpen,
    headlineContent = { Text(stringResource(title)) },
    supportingContent = about?.let { { Text(it) } },
    trailingContent = value?.let { { Text(it, maxLines = 1) } },
    modifier = if (focus != null) Modifier.focusRequester(focus) else Modifier,
    colors = cadranListItemColors(),
    border = cadranListItemBorder(),
)

/** The [places] to choose from, the remote on the one [inUse]; null, the first one, goes back to what QorveL finds, where something was chosen. */
@Composable
private fun PlaceDialog(title: String, places: List<Choice<String?>>, inUse: String?, isChosen: Boolean, onCancel: () -> Unit, onChoose: (String?) -> Unit) = LongChoiceDialog(
    title, (if (isChosen) listOf(Choice<String?>(null, stringResource(Res.string.guide_choice_original))) else emptyList()) + places, chosen = inUse, about = { null }, onChoose, onCancel,
)

/** As many [choices] as there are, few of which are drawn; the remote starts on [chosen], or on the first one. [isInUse] when that one is what holds now. */
@Composable
private fun <T> LongChoiceDialog(title: String, choices: List<Choice<T>>, chosen: T?, about: @Composable (Choice<T>) -> String?, onChoose: (T) -> Unit, onCancel: () -> Unit, isInUse: Boolean = true) = CadranDialog(onCancel, Modifier.asking(title), closesOnLeft = false) {
    val at = remember { if (chosen == null) 0 else choices.indexOfFirst { it.value == chosen }.coerceAtLeast(0) }
    val focus = remember { FocusRequester() }
    Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
    LazyColumn(
        Modifier.heightIn(max = LIST_HEIGHT), rememberLazyListState((at - 1).coerceAtLeast(0)),
        contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        itemsIndexed(choices) { index, choice ->
            TvListItem(
                selected = isInUse && chosen != null && choice.value == chosen,
                onClick = { onChoose(choice.value) },
                headlineContent = { Text(choice.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = about(choice)?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                modifier = if (index == at) Modifier.focusRequester(focus) else Modifier,
                colors = cadranListItemColors(),
                border = cadranListItemBorder(),
            )
        }
    }
    LaunchedEffect(Unit) {
        withFrameNanos {}
        focus.requestFocus()
    }
}

/** Where the list has [channel], each part with what tells it. */
@Composable
internal fun placeText(channel: Channel, lists: ChannelLists, origins: Map<Channel, ChannelOrigins>): String? = lists.channels[channel]?.let { placeText(it.place, origins[channel]) }

private val LIST_HEIGHT = 300.dp
