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
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.refresh.SourceSetup
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.app_back
import io.github.zimbrel.qorvel.resources.app_continue
import io.github.zimbrel.qorvel.resources.app_see_channels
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
import io.github.zimbrel.qorvel.resources.source_move_message
import io.github.zimbrel.qorvel.resources.sources_name
import io.github.zimbrel.qorvel.resources.sources_offset
import io.github.zimbrel.qorvel.resources.sources_offset_about
import io.github.zimbrel.qorvel.resources.sources_offset_none
import io.github.zimbrel.qorvel.resources.sources_refresh
import io.github.zimbrel.qorvel.resources.sources_refreshing
import io.github.zimbrel.qorvel.resources.sources_rename
import io.github.zimbrel.qorvel.resources.sources_shrunk
import io.github.zimbrel.qorvel.resources.sources_title
import io.github.zimbrel.qorvel.resources.sources_to_retype
import io.github.zimbrel.qorvel.resources.source_type_m3u
import io.github.zimbrel.qorvel.resources.source_type_stalker
import io.github.zimbrel.qorvel.resources.source_type_xtream
import io.github.zimbrel.qorvel.resources.app_save
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.sources.KeptSource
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
internal enum class SourceAsk { INTERVAL, CONNECTIONS, OFFSET, FORMAT, NAME, ADDRESS, DELETE }

/**
 * The sources kept, and what can be changed of each: the list, then one source. A change goes on whatever becomes of the screen; one
 * that was not made is said, never a half one. No credential shows, and no address beyond its host.
 *
 * @param onForm leaves for the form of [flow]: a new source, or the credentials of a saved one asked again.
 * @param pass that of the child's profile in use, null for the others.
 */
@Composable
fun SourcesScreen(manager: SourceManager, flow: SourceFlow, onForm: () -> Unit, modifier: Modifier = Modifier, pass: PinPass? = null) =
    SourcesScreenAt(manager, flow, onForm, modifier, pass, null, null)

/** [SourcesScreen] opened on the source [firstId] and on [firstAsk], for the tests of what comes after a touch. */
@Composable
internal fun SourcesScreenAt(manager: SourceManager, flow: SourceFlow, onForm: () -> Unit, modifier: Modifier, pass: PinPass?, firstId: String?, firstAsk: SourceAsk?) {
    val kept by remember(manager) { manager.kept }.collectAsState(null)
    val refreshing by manager.refreshing.collectAsState(emptySet())
    var openId by remember { mutableStateOf(firstId) }
    var ask by remember { mutableStateOf(firstAsk) }
    var notMade by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun write(change: () -> kotlinx.coroutines.Deferred<SettingEnd>) {
        scope.launch { notMade = change().await() != SettingEnd.DONE }
    }

    val now = kept
    val source = now?.sources?.firstOrNull { it.source.id == openId }
    // The source being open is gone (deleted): back to the list.
    LaunchedEffect(source == null && openId != null && now != null) { if (source == null && now != null) openId = null }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (notMade) Text(stringResource(Res.string.profiles_failed), ERROR, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })
        when {
            now == null -> Text(stringResource(Res.string.sources_title), CadranColors.TextSecondary)
            source == null -> SourceList(now, refreshing, onOpen = { openId = it; notMade = false }, onAdd = { flow.edit(); onForm() })
            ask == null -> SourceDetail(
                source, now, source.source.id in refreshing,
                onBack = { openId = null },
                onRefresh = { write { manager.refreshSource(source.source.id, pass) } },
                onAsk = { ask = it },
                onRenew = { flow.renew(source.source.id); onForm() },
            )
            else -> SourceAskScreen(
                ask!!, source, flow, onForm, onClose = { ask = null },
                change = { change -> ask = null; write { manager.changeSource(source.source.id, change, pass) } },
            )
        }
    }
}

@Composable
private fun SourceList(kept: KeptSources, refreshing: Set<String>, onOpen: (String) -> Unit, onAdd: () -> Unit) {
    Heading(stringResource(Res.string.sources_title))
    kept.sources.forEach { entry ->
        Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(entry.source.id) }.padding(vertical = 8.dp)) {
            // A name the user typed, or a host: isolated, so that its direction never reorders what is around it.
            Text(providerName(entry.source.name), CadranColors.Text, 17, FontWeight.Bold)
            Text(entry.standing(refreshing), CadranColors.TextSecondary, 14)
        }
    }
    Button(stringResource(Res.string.source_title), onAdd, Modifier.fillMaxWidth())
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
        listOfNotNull(stringResource(source.type.label()), source.host?.let(::providerName)).joinToString(" · "),
        CadranColors.TextSecondary,
    )
    Text(pluralStringResource(Res.plurals.sources_channels, entry.channels, formats.number(entry.channels)), CadranColors.TextSecondary)
    if (entry.lacksSecrets) Entry(source, Res.string.sources_to_retype, null, onRenew)
    else Entry(source, Res.string.sources_refresh, stringResource(Res.string.sources_refreshing).takeIf { isRefreshing } ?: lastUpdate(source.last_refreshed_at ?: source.last_checked_at), onRefresh)
    Entry(source, Res.string.sources_interval, everyHours(source.refresh_interval_ms.milliseconds)) { onAsk(SourceAsk.INTERVAL) }
    if (source.type != SourceType.XTREAM) Entry(source, Res.string.sources_connections, formats.number(source.max_connections)) { onAsk(SourceAsk.CONNECTIONS) }
    Entry(source, Res.string.sources_offset, offsetText(source.offset_minutes.toInt())) { onAsk(SourceAsk.OFFSET) }
    if (source.type == SourceType.XTREAM) Entry(source, Res.string.sources_format, formatText(source.stream_format_override)) { onAsk(SourceAsk.FORMAT) }
    Entry(source, Res.string.sources_rename, null) { onAsk(SourceAsk.NAME) }
    Entry(source, Res.string.source_move_title, null) { onAsk(SourceAsk.ADDRESS) }
    Entry(source, Res.string.sources_delete, null, ERROR) { onAsk(SourceAsk.DELETE) }
}

@Composable
private fun SourceAskScreen(ask: SourceAsk, entry: KeptSource, flow: SourceFlow, onForm: () -> Unit, onClose: () -> Unit, change: (SourceChange) -> Unit) {
    val source = entry.source
    val formats = LocalUiFormats.current
    when (ask) {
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
            Button(stringResource(Res.string.app_save), { name.text.toString().trim().takeIf { it.isNotEmpty() }?.let { change(SourceChange.Name(it)) } }, Modifier.fillMaxWidth())
        }
        SourceAsk.ADDRESS -> {
            BackLine(onClose)
            Heading(stringResource(Res.string.source_move_title))
            Text(stringResource(Res.string.source_move_message, providerName(source.name)), CadranColors.TextSecondary)
            Button(stringResource(Res.string.app_continue), { flow.move(source.id); onForm() }, Modifier.fillMaxWidth())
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
        Text("‹ " + stringResource(Res.string.app_back), LocalUiAppColors.current.accent, 15, FontWeight.Bold)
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
