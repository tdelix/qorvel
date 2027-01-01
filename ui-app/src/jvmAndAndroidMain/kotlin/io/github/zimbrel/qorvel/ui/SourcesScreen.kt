package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.core.db.SubscriptionEnd
import io.github.zimbrel.qorvel.core.db.address
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_guides
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.source_cancel
import io.github.zimbrel.qorvel.resources.source_title
import io.github.zimbrel.qorvel.resources.sources_channels
import io.github.zimbrel.qorvel.resources.sources_connections
import io.github.zimbrel.qorvel.resources.sources_connections_about
import io.github.zimbrel.qorvel.resources.sources_delete
import io.github.zimbrel.qorvel.resources.sources_delete_ask
import io.github.zimbrel.qorvel.resources.sources_delete_confirm
import io.github.zimbrel.qorvel.resources.sources_delete_message
import io.github.zimbrel.qorvel.resources.sources_due
import io.github.zimbrel.qorvel.resources.sources_every_hours
import io.github.zimbrel.qorvel.resources.sources_failing
import io.github.zimbrel.qorvel.resources.sources_format
import io.github.zimbrel.qorvel.resources.sources_format_automatic
import io.github.zimbrel.qorvel.resources.sources_interval
import io.github.zimbrel.qorvel.resources.sources_last
import io.github.zimbrel.qorvel.resources.source_move_title
import io.github.zimbrel.qorvel.resources.sources_move_add
import io.github.zimbrel.qorvel.resources.sources_move_ask
import io.github.zimbrel.qorvel.resources.sources_move_continue
import io.github.zimbrel.qorvel.resources.sources_move_message
import io.github.zimbrel.qorvel.resources.sources_name
import io.github.zimbrel.qorvel.resources.sources_offset
import io.github.zimbrel.qorvel.resources.sources_offset_about
import io.github.zimbrel.qorvel.resources.sources_offset_none
import io.github.zimbrel.qorvel.resources.sources_refresh
import io.github.zimbrel.qorvel.resources.sources_refreshing
import io.github.zimbrel.qorvel.resources.sources_rename
import io.github.zimbrel.qorvel.resources.sources_shrunk
import io.github.zimbrel.qorvel.resources.sources_shrunk_to
import io.github.zimbrel.qorvel.resources.sources_streams
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.resources.sources_to_retype
import io.github.zimbrel.qorvel.resources.source_type_m3u
import io.github.zimbrel.qorvel.resources.source_type_stalker
import io.github.zimbrel.qorvel.resources.source_type_xtream
import io.github.zimbrel.qorvel.resources.ask_save
import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.refresh.guideAddressOf
import io.github.zimbrel.qorvel.resources.sources_add_guide
import io.github.zimbrel.qorvel.resources.sources_delete_guide
import io.github.zimbrel.qorvel.resources.sources_delete_guide_message
import io.github.zimbrel.qorvel.resources.sources_guide
import io.github.zimbrel.qorvel.resources.sources_guide_address
import io.github.zimbrel.qorvel.resources.sources_guide_address_change
import io.github.zimbrel.qorvel.resources.sources_guide_address_invalid
import io.github.zimbrel.qorvel.resources.sources_guide_announced
import io.github.zimbrel.qorvel.resources.sources_guide_lost
import io.github.zimbrel.qorvel.resources.sources_guide_own
import io.github.zimbrel.qorvel.resources.sources_guide_own_lost
import io.github.zimbrel.qorvel.resources.sources_guide_to_retype
import io.github.zimbrel.qorvel.resources.sources_guides
import io.github.zimbrel.qorvel.resources.sources_guides_of
import io.github.zimbrel.qorvel.resources.sources_linked
import io.github.zimbrel.qorvel.resources.sources_offered
import io.github.zimbrel.qorvel.resources.sources_offered_add
import io.github.zimbrel.qorvel.resources.sources_replace_ask
import io.github.zimbrel.qorvel.resources.sources_replace_message
import io.github.zimbrel.qorvel.resources.sources_replace_new
import io.github.zimbrel.qorvel.resources.sources_used_by
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.GuideChange
import io.github.zimbrel.qorvel.tv.sources.OfferedGuide
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.runtime.produceState
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import io.github.zimbrel.qorvel.tv.sources.KeptSource
import io.github.zimbrel.qorvel.tv.sources.subscriptionText
import io.github.zimbrel.qorvel.tv.ui.text.guideText
import io.github.zimbrel.qorvel.tv.ui.text.listText
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.tv.sources.SourceChange
import io.github.zimbrel.qorvel.tv.sources.SourceFlow
import io.github.zimbrel.qorvel.tv.sources.SourceManager
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import kotlin.math.absoluteValue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What the user is changing of the source open. */
internal enum class SourceAsk { GUIDES, INTERVAL, CONNECTIONS, OFFSET, FORMAT, NAME, ADDRESS, DELETE }

/** What is being changed of the guide open. */
internal enum class GuideAsk { LINKS, INTERVAL, OFFSET, ADDRESS, DELETE }

/**
 * The sources kept, and what can be changed of each: the list, then one source. A change goes on whatever becomes of the screen; one
 * that was not made is said, never a half one. No credential shows, and no address beyond its host.
 *
 * @param onForm leaves for the form of [flow]: a new source, or the credentials of a saved one asked again.
 * @param onClose leaves the list; null where nothing is before it.
 * @param onTwins leads to what the household has twice; null where there is nothing.
 * @param pass that of the child's profile in use, null for the others.
 */
@Composable
fun SourcesScreen(manager: SourceManager, flow: SourceFlow, onForm: () -> Unit, modifier: Modifier = Modifier, pass: PinPass? = null, onClose: (() -> Unit)? = null, onTwins: (() -> Unit)? = null) =
    SourcesScreenAt(manager, flow, onForm, modifier, pass, null, null, null, null, onClose = onClose, onTwins = onTwins)

/** [SourcesScreen] opened on the source [firstId] and on [firstAsk], for the tests of what comes after a touch. */
@Composable
internal fun SourcesScreenAt(manager: SourceManager, flow: SourceFlow, onForm: () -> Unit, modifier: Modifier, pass: PinPass?, firstId: String?, firstAsk: SourceAsk?, firstGuide: String? = null, firstGuideAsk: GuideAsk? = null, firstAdding: Boolean = false, onClose: (() -> Unit)? = null, onTwins: (() -> Unit)? = null) {
    val kept by remember(manager) { manager.kept }.collectAsState(null)
    val refreshing by manager.refreshing.collectAsState(emptySet())
    var openId by remember { mutableStateOf(firstId) }
    var ask by remember { mutableStateOf(firstAsk) }
    var guideId by remember { mutableStateOf(firstGuide) }
    var guideAsk by remember { mutableStateOf(firstGuideAsk) }
    var adding by remember { mutableStateOf(firstAdding) }
    var notMade by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun renew(id: String) {
        flow.renew(id)
        onForm()
    }

    fun write(change: () -> kotlinx.coroutines.Deferred<SettingEnd>) {
        scope.launch { notMade = change().await() != SettingEnd.DONE }
    }

    val now = kept
    val source = now?.sources?.firstOrNull { it.source.id == openId }
    val guide = now?.guides?.firstOrNull { it.id == guideId }
    // Back goes from what is asked to the source or the guide it is asked of, then to the list.
    BackStep(adding || guide != null || source != null) {
        when {
            adding -> adding = false
            guide != null -> if (guideAsk != null) guideAsk = null else guideId = null
            else -> if (ask != null) ask = null else openId = null
        }
    }
    // The source being open is gone (deleted): back to the list.
    LaunchedEffect(source == null && openId != null && now != null) { if (source == null && now != null) openId = null }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (notMade) Text(stringResource(Res.string.profiles_failed), ERROR, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        when {
            now == null -> Text(stringResource(Res.string.sources_title), CadranColors.TextSecondary)
            adding -> NewGuide(onClose = { adding = false }, onSave = { address -> adding = false; write { manager.addGuide(address, pass) } })
            guide != null && guideAsk == null -> GuideDetail(
                guide, now, guide.id in refreshing, onBack = { guideId = null },
                onRefresh = { write { manager.refreshGuide(guide.id, pass) } }, onAsk = { guideAsk = it },
            )
            guide != null -> GuideAskScreen(
                guideAsk!!, guide, now, onClose = { guideAsk = null },
                change = { change -> guideAsk = null; write { manager.changeGuide(guide.id, change, pass) } },
                link = { change -> write { manager.changeGuide(guide.id, change, pass) } },
            )
            source == null -> SourceList(
                now, refreshing, onOpen = { openId = it; notMade = false }, onAdd = { flow.edit(); onForm() },
                onOpenGuide = { guideId = it; notMade = false }, onAddGuide = { adding = true }, onClose = onClose, onTwins = onTwins,
            )
            ask == null -> SourceDetail(
                source, now, source.source.id in refreshing,
                onBack = { openId = null },
                onRefresh = { write { manager.refreshSource(source.source.id, pass) } },
                // The address of a list is all there is to change of it.
                onAsk = { if (it == SourceAsk.ADDRESS && source.source.type == SourceType.M3U) renew(source.source.id) else ask = it },
                onRenew = { renew(source.source.id) },
            )
            else -> SourceAskScreen(
                ask!!, source, now, manager, flow, pass, onForm, ::write, onClose = { ask = null },
                change = { change -> ask = null; write { manager.changeSource(source.source.id, change, pass) } },
            )
        }
    }
}

@Composable
private fun SourceList(
    kept: KeptSources, refreshing: Set<String>, onOpen: (String) -> Unit, onAdd: () -> Unit, onOpenGuide: (String) -> Unit, onAddGuide: () -> Unit, onClose: (() -> Unit)?, onTwins: (() -> Unit)?,
) {
    onClose?.let { BackLine(it) }
    Heading(stringResource(Res.string.sources_title))
    kept.sources.forEach { entry ->
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(entry.source.id) }.padding(vertical = 8.dp)) {
            // A name the user typed, or a host: isolated, so that its direction never reorders what is around it.
            Text(providerName(entry.source.name), CadranColors.Text, 17, FontWeight.Bold)
            Text(entry.standing(refreshing), CadranColors.TextSecondary, 14)
        }
    }
    Button(stringResource(Res.string.source_title), onAdd, Modifier.fillMaxWidth())
    Heading(stringResource(Res.string.app_guides))
    kept.guides.forEach { guide ->
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpenGuide(guide.id) }.padding(vertical = 8.dp)) {
            Text(providerName(guide.name()), CadranColors.Text, 17, FontWeight.Bold)
            Text(guide.standing(guide.id in refreshing), CadranColors.TextSecondary, 14)
        }
    }
    Button(stringResource(Res.string.sources_add_guide), onAddGuide, Modifier.fillMaxWidth())
    // Last: it may come while the list is there.
    onTwins?.let { Entry(Res.string.twins_title, null, onClick = it) }
}

@Composable
private fun SourceDetail(
    entry: KeptSource,
    kept: KeptSources,
    isRefreshing: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onAsk: (SourceAsk) -> Unit,
    onRenew: () -> Unit,
) {
    val source = entry.source
    val formats = LocalUiFormats.current
    BackLine(onBack)
    Heading(providerName(source.name))
    Text(
        listOfNotNull(stringResource(source.type.label()), source.address()?.hostName?.let(::providerName)).joinToString(" · "),
        CadranColors.TextSecondary,
    )
    if (source.type == SourceType.XTREAM) {
        val streams = source.max_connections
        Text(pluralStringResource(Res.plurals.sources_streams, streams.toInt(), formats.number(streams)), CadranColors.TextSecondary)
        subscriptionText(entry.subscription, { formats.date(it) })?.let { Text(it, if (entry.subscription is SubscriptionEnd.Expired) ERROR else CadranColors.TextSecondary) }
    }
    Text(pluralStringResource(Res.plurals.sources_channels, entry.channels, formats.number(entry.channels)), CadranColors.TextSecondary)
    source.failure?.let { WhyNotReceived(it.listText) }
    source.shrunk_to?.let { Text(pluralStringResource(Res.plurals.sources_shrunk_to, it.toInt(), formats.number(it)), CadranColors.TextSecondary) }
    if (entry.lacksSecrets) Entry(source, Res.string.sources_to_retype, null, onRenew)
    else Entry(source, Res.string.sources_refresh, stringResource(Res.string.sources_refreshing).takeIf { isRefreshing } ?: lastUpdate(source.last_checked_at ?: source.last_refreshed_at), onRefresh)
    val guideNames = kept.guidesOf(source.id).map { it.name() }.joinToString(", ").ifEmpty { null }
    Entry(source, Res.string.sources_guides, guideNames) { onAsk(SourceAsk.GUIDES) }
    Entry(source, Res.string.sources_interval, everyHours(source.refresh_interval_ms.milliseconds)) { onAsk(SourceAsk.INTERVAL) }
    if (source.type != SourceType.XTREAM) Entry(source, Res.string.sources_connections, formats.number(source.max_connections)) { onAsk(SourceAsk.CONNECTIONS) }
    Entry(source, Res.string.sources_offset, offsetText(source.offset_minutes.toInt())) { onAsk(SourceAsk.OFFSET) }
    if (source.type == SourceType.XTREAM) Entry(source, Res.string.sources_format, formatText(source.stream_format_override)) { onAsk(SourceAsk.FORMAT) }
    Entry(source, Res.string.sources_rename, null) { onAsk(SourceAsk.NAME) }
    Entry(source, Res.string.source_move_title, null) { onAsk(SourceAsk.ADDRESS) }
    Entry(source, Res.string.sources_delete, null, ERROR) { onAsk(SourceAsk.DELETE) }
}

/** Why the last update of what is there failed, read aloud as it comes. */
@Composable
private fun WhyNotReceived(why: StringResource) = Text(stringResource(why), ERROR, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })

@Composable
private fun SourceAskScreen(
    ask: SourceAsk, entry: KeptSource, kept: KeptSources, manager: SourceManager, flow: SourceFlow, pass: PinPass?, onForm: () -> Unit,
    write: (() -> kotlinx.coroutines.Deferred<SettingEnd>) -> Unit, onClose: () -> Unit, change: (SourceChange) -> Unit,
) {
    val source = entry.source
    val formats = LocalUiFormats.current
    when (ask) {
        SourceAsk.GUIDES -> GuidesOfSource(entry, kept, manager, pass, write, onClose)
        SourceAsk.INTERVAL -> ChoicePage(
            Res.string.sources_interval, null, (INTERVALS + source.refresh_interval_ms.milliseconds).distinct().sorted().map { it to everyHours(it) },
            source.refresh_interval_ms.milliseconds, { change(SourceChange.Interval(it)) }, onClose,
        )
        SourceAsk.OFFSET -> ChoicePage(
            Res.string.sources_offset, stringResource(Res.string.sources_offset_about), (OFFSETS + source.offset_minutes.toInt()).distinct().sorted().map { it to offsetText(it) },
            source.offset_minutes.toInt(), { change(SourceChange.Offset(it)) }, onClose,
        )
        SourceAsk.CONNECTIONS -> ChoicePage(
            Res.string.sources_connections, stringResource(Res.string.sources_connections_about),
            (CONNECTIONS + source.max_connections.toInt()).distinct().sorted().map { it to formats.number(it) },
            source.max_connections.toInt(), { change(SourceChange.Connections(it)) }, onClose,
        )
        SourceAsk.FORMAT -> ChoicePage(
            Res.string.sources_format, null, (listOf<XtreamStreamFormat?>(null) + XtreamStreamFormat.entries).map { it to formatText(it) },
            source.stream_format_override, { change(SourceChange.Format(it)) }, onClose,
        )
        SourceAsk.NAME -> {
            val name = remember { TextFieldState(source.name) }
            BackLine(onClose)
            Heading(stringResource(Res.string.sources_rename))
            Text(stringResource(Res.string.sources_name), CadranColors.TextSecondary, 13)
            BasicTextField(
                state = name,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND).border(1.dp, CadranColors.Hairline, ROUND).padding(12.dp),
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = style(16, CadranColors.Text),
                cursorBrush = SolidColor(LocalUiAppColors.current.accent),
                inputTransformation = InputTransformation.maxLength(SourceSetup.MAX_NAME_LENGTH),
            )
            Button(stringResource(Res.string.ask_save), { name.text.toString().trim().takeIf { it.isNotEmpty() }?.let { change(SourceChange.Name(it)) } }, Modifier.fillMaxWidth())
        }
        SourceAsk.ADDRESS -> {
            BackLine(onClose)
            Heading(stringResource(Res.string.sources_move_ask, providerName(source.name)))
            Text(stringResource(Res.string.sources_move_message), CadranColors.TextSecondary)
            Button(stringResource(Res.string.sources_move_add), { flow.edit(); onForm() }, Modifier.fillMaxWidth())
            Button(stringResource(Res.string.sources_move_continue), { flow.move(source.id); onForm() }, Modifier.fillMaxWidth())
        }
        SourceAsk.DELETE -> {
            // What is lost is said first, and only this source goes.
            BackLine(onClose)
            Heading(stringResource(Res.string.sources_delete_ask, providerName(source.name)))
            Text(stringResource(Res.string.sources_delete_message), CadranColors.TextSecondary)
            Button(stringResource(Res.string.sources_delete_confirm), { change(SourceChange.Delete) }, Modifier.fillMaxWidth(), danger = true)
            Button(stringResource(Res.string.source_cancel), onClose, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun <T> ChoicePage(title: StringResource, about: String?, choices: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit, onClose: () -> Unit) {
    BackLine(onClose)
    Heading(stringResource(title))
    about?.let { Text(it, CadranColors.TextSecondary, 14) }
    choices.forEach { (value, label) ->
        val isChosen = value == chosen
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND)
                .border(1.dp, if (isChosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
                .clickable(role = Role.RadioButton) { onChoose(value) }.padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) { Text(label, CadranColors.Text, 16, if (isChosen) FontWeight.Bold else FontWeight.Normal) }
    }
}

@Composable
private fun BackLine(onBack: () -> Unit) {
    Box(Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onBack), contentAlignment = Alignment.CenterStart) {
        BackLabel()
    }
}

@Composable
private fun Entry(title: StringResource, value: String?, color: Color = CadranColors.Text, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp)) {
        Text(stringResource(title), color, 16, FontWeight.Bold)
        value?.let { Text(it, CadranColors.TextSecondary, 14) }
    }
}

/** One thing to know or to change of the source: its [title], what it is now, and what OK on it does. */
@Composable
private fun Entry(source: io.github.zimbrel.qorvel.core.db.Source, title: StringResource, value: String?, onClick: () -> Unit) = Entry(source, title, value, CadranColors.Text, onClick)

@Composable
private fun Entry(@Suppress("UNUSED_PARAMETER") source: io.github.zimbrel.qorvel.core.db.Source, title: StringResource, value: String?, color: Color, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp)) {
        Text(stringResource(title), color, 16, FontWeight.Bold)
        value?.let { Text(it, CadranColors.TextSecondary, 14) }
    }
}

@Composable
private fun KeptSource.standing(refreshing: Set<String>): String {
    val formats = LocalUiFormats.current
    val state = when {
        lacksSecrets -> stringResource(Res.string.sources_to_retype)
        source.id in refreshing -> stringResource(Res.string.sources_refreshing)
        source.failure != null -> stringResource(Res.string.sources_failing)
        source.shrunk_to != null -> stringResource(Res.string.sources_shrunk)
        else -> stringResource(source.type.label())
    }
    return "$state · " + pluralStringResource(Res.plurals.sources_channels, channels, formats.number(channels))
}

@Composable
private fun lastUpdate(at: Long?): String {
    val formats = LocalUiFormats.current
    val instant = kotlin.time.Instant.fromEpochMilliseconds(at ?: return stringResource(Res.string.sources_due))
    return stringResource(Res.string.sources_last, "${formats.date(instant)} ${formats.time(instant)}")
}

@Composable
private fun everyHours(interval: Duration): String {
    val hours = interval.inWholeHours.toInt()
    return pluralStringResource(Res.plurals.sources_every_hours, hours, LocalUiFormats.current.number(hours))
}

/** Hours and minutes, with their sign. */
@Composable
private fun offsetText(minutes: Int): String {
    if (minutes == 0) return stringResource(Res.string.sources_offset_none)
    val (hours, rest) = minutes.absoluteValue.let { it / 60 to it % 60 }
    return "${if (minutes < 0) "−" else "+"}$hours:${rest.toString().padStart(2, '0')}"
}

@Composable
private fun formatText(chosen: XtreamStreamFormat?): String = when (chosen) {
    null -> stringResource(Res.string.sources_format_automatic)
    XtreamStreamFormat.TS -> "MPEG-TS"
    XtreamStreamFormat.HLS -> "HLS"
}

private fun SourceType.label(): StringResource = when (this) {
    SourceType.M3U -> Res.string.source_type_m3u
    SourceType.XTREAM -> Res.string.source_type_xtream
    SourceType.STALKER -> Res.string.source_type_stalker
}

@Composable
private fun Heading(label: String) =
    BasicText(label, style = style(22, CadranColors.Text, FontWeight.ExtraBold), modifier = Modifier.semantics { heading() })

@Composable
private fun Text(label: String, color: Color = CadranColors.TextSecondary, size: Int = 15, weight: FontWeight = FontWeight.Normal, modifier: Modifier = Modifier) =
    BasicText(label, style = style(size, color, weight), modifier = modifier)

@Composable
private fun Button(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, danger: Boolean = false) {
    Box(
        modifier.heightIn(min = 48.dp).background(if (danger) ERROR else LocalUiAppColors.current.accent, ROUND).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(label, style = style(16, CadranColors.OnAccent, FontWeight.Bold)) }
}

@Composable
private fun style(size: Int, color: Color, weight: FontWeight = FontWeight.Normal) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, fontFamily = LocalUiAppFont.current)

private val ROUND = RoundedCornerShape(10.dp)
private val ERROR = Color(0xFFF0686C)
private val INTERVALS = listOf(6.hours, 12.hours, 24.hours, 48.hours, 168.hours)
private val CONNECTIONS = (1..5).toList()
private val OFFSETS = (-12 * 60..12 * 60 step 30).toList()

// Guides

@Composable
private fun Guide.name(): String = host?.let(SourceAddress::hostNameOf) ?: stringResource(Res.string.sources_guide)

@Composable
private fun Guide.standing(isRefreshing: Boolean): String = when {
    isRefreshing -> stringResource(Res.string.sources_refreshing)
    url == null -> stringResource(Res.string.sources_guide_to_retype)
    failure != null -> stringResource(Res.string.sources_failing)
    else -> stringResource(Res.string.sources_guide)
}

@Composable
private fun GuideDetail(guide: Guide, kept: KeptSources, isRefreshing: Boolean, onBack: () -> Unit, onRefresh: () -> Unit, onAsk: (GuideAsk) -> Unit) {
    val from = guide.announcedBy?.let { by -> kept.sources.firstOrNull { it.source.id == by } }
    val users = kept.sourcesOf(guide.id)
    BackLine(onBack)
    Heading(providerName(guide.name()))
    guide.failure?.let { WhyNotReceived(it.guideText) }
    // Nothing can be asked of an address that cannot be read; never the address itself, which often carries the account.
    if (guide.url != null) {
        // Checked without success too: no update then.
        val updatedAt = guide.lastCheckedAt.takeIf { guide.failure == null } ?: guide.lastRefreshedAt
        Entry(Res.string.sources_refresh, if (isRefreshing) stringResource(Res.string.sources_refreshing) else lastUpdate(updatedAt), onClick = onRefresh)
    }
    Entry(
        if (guide.url == null) Res.string.sources_guide_to_retype else Res.string.sources_guide_address,
        when {
            guide.url == null -> stringResource(if (from != null) Res.string.sources_guide_lost else Res.string.sources_guide_own_lost)
            from != null -> stringResource(Res.string.sources_guide_announced, providerName(from.source.name))
            else -> stringResource(Res.string.sources_guide_own)
        },
    ) { onAsk(GuideAsk.ADDRESS) }
    Entry(Res.string.sources_used_by, users.joinToString(", ") { providerName(it.source.name) }.ifEmpty { null }) { onAsk(GuideAsk.LINKS) }
    Entry(Res.string.sources_interval, everyHours(guide.refreshIntervalMs.milliseconds)) { onAsk(GuideAsk.INTERVAL) }
    Entry(Res.string.sources_offset, offsetText(guide.offsetMinutes)) { onAsk(GuideAsk.OFFSET) }
    Entry(Res.string.sources_delete_guide, null, color = ERROR) { onAsk(GuideAsk.DELETE) }
}

@Composable
private fun GuideAskScreen(ask: GuideAsk, guide: Guide, kept: KeptSources, onClose: () -> Unit, change: (GuideChange) -> Unit, link: (GuideChange) -> Unit) {
    when (ask) {
        GuideAsk.LINKS -> {
            val linked = kept.sourcesOf(guide.id).map { it.source.id }
            BackLine(onClose)
            Heading(stringResource(Res.string.sources_used_by))
            kept.sources.forEach { entry ->
                val uses = entry.source.id in linked
                Choice(providerName(entry.source.name), uses, if (uses) stringResource(Res.string.sources_linked) else null) {
                    link(if (uses) GuideChange.Unlink(entry.source.id) else GuideChange.Link(entry.source.id))
                }
            }
        }
        GuideAsk.INTERVAL -> ChoicePage(
            Res.string.sources_interval, null, (INTERVALS + guide.refreshIntervalMs.milliseconds).distinct().sorted().map { it to everyHours(it) },
            guide.refreshIntervalMs.milliseconds, { change(GuideChange.Interval(it)) }, onClose,
        )
        GuideAsk.OFFSET -> ChoicePage(
            Res.string.sources_offset, stringResource(Res.string.sources_offset_about), (OFFSETS + guide.offsetMinutes).distinct().sorted().map { it to offsetText(it) },
            guide.offsetMinutes, { change(GuideChange.Offset(it)) }, onClose,
        )
        // Never the one it has: it often carries the account.
        GuideAsk.ADDRESS -> AddressPage(Res.string.sources_guide_address_change, providerName(guide.name()), onClose) { change(GuideChange.Address(it)) }
        GuideAsk.DELETE -> {
            BackLine(onClose)
            Heading(stringResource(Res.string.sources_delete_ask, providerName(guide.name())))
            Text(stringResource(Res.string.sources_delete_guide_message), CadranColors.TextSecondary)
            Button(stringResource(Res.string.sources_delete_confirm), { change(GuideChange.Delete) }, Modifier.fillMaxWidth(), danger = true)
            Button(stringResource(Res.string.source_cancel), onClose, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun NewGuide(onClose: () -> Unit, onSave: (String) -> Unit) = AddressPage(Res.string.sources_add_guide, null, onClose, onSave)

/** Asks the address of a guide. It shows as dots once left, and is refused, as on the TV, until it is one. */
@Composable
private fun AddressPage(title: StringResource, subject: String?, onClose: () -> Unit, onSave: (String) -> Unit) {
    val address = remember { TextFieldState() }
    var focused by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    fun save() {
        val typed = address.text.toString()
        guideAddressOf(typed)?.let(onSave) ?: run { refused = typed }
    }
    BackLine(onClose)
    Heading(stringResource(title))
    subject?.let { Text(it, CadranColors.TextSecondary) }
    Text(stringResource(Res.string.sources_guide_address), CadranColors.TextSecondary, 13)
    BasicTextField(
        state = address,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND)
            .border(1.dp, if (focused) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
            .onFocusChanged { focused = it.isFocused }.padding(12.dp),
        lineLimits = TextFieldLineLimits.SingleLine,
        textStyle = style(16, CadranColors.Text),
        cursorBrush = SolidColor(LocalUiAppColors.current.accent),
        inputTransformation = InputTransformation.maxLength(MAX_GUIDE_ADDRESS),
        outputTransformation = if (!focused) OutputTransformation { replace(0, length, "•".repeat(length)) } else null,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
        onKeyboardAction = KeyboardActionHandler { save() },
    )
    if (refused != null && address.text.toString() == refused) {
        Text(stringResource(Res.string.sources_guide_address_invalid), ERROR, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    Button(stringResource(Res.string.ask_save), ::save, Modifier.fillMaxWidth())
}

/** Links and unlinks every guide for the source, and adds those it announces. */
@Composable
private fun GuidesOfSource(
    shown: KeptSource, kept: KeptSources, manager: SourceManager, pass: PinPass?,
    write: (() -> kotlinx.coroutines.Deferred<SettingEnd>) -> Unit, onClose: () -> Unit,
) {
    val source = shown.source
    val offered by produceState(emptyList<OfferedGuide>(), source.id, kept) { value = manager.offered(source.id) }
    // One that may be a guide there is already.
    var doubted by remember { mutableStateOf<OfferedGuide?>(null) }
    val linked = kept.guidesOf(source.id).map { it.id }
    doubted?.let { offer ->
        val same = offer.mayReplace.mapNotNull { id -> kept.guides.firstOrNull { it.id == id } }
        BackLine { doubted = null }
        Heading(stringResource(Res.string.sources_replace_ask, providerName(offer.host)))
        Text(stringResource(Res.string.sources_replace_message), CadranColors.TextSecondary)
        same.forEach { guide ->
            Choice(providerName(guide.name()), false, guide.standing(false)) { doubted = null; write { offer.accept(guide.id, pass) } }
        }
        Choice(stringResource(Res.string.sources_replace_new), false, null) { doubted = null; write { offer.accept(null, pass) } }
        return
    }
    BackLine(onClose)
    Heading(stringResource(Res.string.sources_guides_of, providerName(source.name)))
    kept.guides.forEach { guide ->
        val uses = guide.id in linked
        Choice(providerName(guide.name()), uses, if (uses) stringResource(Res.string.sources_linked) else null) {
            write { manager.changeGuide(guide.id, if (uses) GuideChange.Unlink(source.id) else GuideChange.Link(source.id), pass) }
        }
    }
    offered.forEach { offer ->
        Choice(providerName(offer.host), false, stringResource(Res.string.sources_offered) + " · " + stringResource(Res.string.sources_offered_add)) {
            if (offer.mayReplace.isEmpty()) write { offer.accept(null, pass) } else doubted = offer
        }
    }
}

/** One line to touch, that stays on the page. */
@Composable
private fun Choice(title: String, chosen: Boolean, about: String?, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface, ROUND)
            .border(1.dp, if (chosen) LocalUiAppColors.current.accent else CadranColors.Hairline, ROUND)
            .clickable(role = Role.Checkbox, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(title, CadranColors.Text, 16, if (chosen) FontWeight.Bold else FontWeight.Normal)
        about?.let { Text(it, CadranColors.TextSecondary, 13) }
    }
}

private const val MAX_GUIDE_ADDRESS = 4 * 2048
