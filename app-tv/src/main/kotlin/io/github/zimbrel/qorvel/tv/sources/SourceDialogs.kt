package io.github.zimbrel.qorvel.tv.sources

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.Guide
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.sources.SourceEntry
import io.github.zimbrel.qorvel.core.sources.xtream.XtreamStreamFormat
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.sources_add_guide
import io.github.zimbrel.qorvel.resources.sources_connections
import io.github.zimbrel.qorvel.resources.sources_connections_about
import io.github.zimbrel.qorvel.resources.sources_delete_ask
import io.github.zimbrel.qorvel.resources.sources_delete_confirm
import io.github.zimbrel.qorvel.resources.sources_delete_guide_message
import io.github.zimbrel.qorvel.resources.sources_delete_message
import io.github.zimbrel.qorvel.resources.sources_format
import io.github.zimbrel.qorvel.resources.sources_guide_address
import io.github.zimbrel.qorvel.resources.sources_guide_address_change
import io.github.zimbrel.qorvel.resources.sources_guides_help
import io.github.zimbrel.qorvel.resources.sources_guides_none
import io.github.zimbrel.qorvel.resources.sources_guides_of
import io.github.zimbrel.qorvel.resources.sources_interval
import io.github.zimbrel.qorvel.resources.sources_linked
import io.github.zimbrel.qorvel.resources.sources_move_add
import io.github.zimbrel.qorvel.resources.sources_move_ask
import io.github.zimbrel.qorvel.resources.sources_move_continue
import io.github.zimbrel.qorvel.resources.sources_move_message
import io.github.zimbrel.qorvel.resources.sources_name
import io.github.zimbrel.qorvel.resources.sources_offered
import io.github.zimbrel.qorvel.resources.sources_offered_add
import io.github.zimbrel.qorvel.resources.sources_offset
import io.github.zimbrel.qorvel.resources.sources_offset_about
import io.github.zimbrel.qorvel.resources.sources_rename
import io.github.zimbrel.qorvel.resources.sources_replace_ask
import io.github.zimbrel.qorvel.resources.sources_replace_message
import io.github.zimbrel.qorvel.resources.sources_replace_new
import io.github.zimbrel.qorvel.resources.sources_used_by
import io.github.zimbrel.qorvel.tv.device.HomeNetworkAsk
import io.github.zimbrel.qorvel.tv.organize.Answer
import io.github.zimbrel.qorvel.tv.organize.Question
import io.github.zimbrel.qorvel.tv.organize.QuestionDialog
import io.github.zimbrel.qorvel.tv.settings.Choice
import io.github.zimbrel.qorvel.tv.settings.ChoiceDialog
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.language.LocalFormats
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import kotlinx.coroutines.Deferred
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds

/** What [ask] is of [kept], which follows what is written. */
@Composable
internal fun SourceDialog(
    ask: Ask,
    shown: KeptSource,
    kept: KeptSources,
    manager: SourceManager,
    pass: PinPass?,
    write: (() -> Deferred<SettingEnd>) -> Unit,
    onForm: (FormRequest) -> Unit,
    onClose: () -> Unit,
) {
    val source = shown.source
    fun change(change: SourceChange) {
        onClose()
        write { manager.changeSource(source.id, change, pass) }
    }
    when (ask) {
        Ask.GUIDES -> GuidesOfSource(shown, kept, manager, pass, write, onClose)
        Ask.INTERVAL -> IntervalDialog(source.refresh_interval_ms.milliseconds, { change(SourceChange.Interval(it)) }, onClose)
        Ask.OFFSET -> OffsetDialog(source.offset_minutes.toInt(), { change(SourceChange.Offset(it)) }, onClose)
        Ask.CONNECTIONS -> {
            val count = source.max_connections.toInt()
            val formats = LocalFormats.current
            ChoiceDialog(
                stringResource(Res.string.sources_connections), (CONNECTIONS + count).distinct().sorted().map { Choice(it, formats.number(it)) }, count,
                { change(SourceChange.Connections(it)) }, onClose, stringResource(Res.string.sources_connections_about),
            )
        }
        Ask.FORMAT -> ChoiceDialog(
            stringResource(Res.string.sources_format), (listOf(null) + XtreamStreamFormat.entries).map { Choice(it, formatText(it)) }, source.stream_format_override,
            { change(SourceChange.Format(it)) }, onClose,
        )
        Ask.NAME -> QuestionDialog(
            Question(Res.string.sources_rename, subject = null, Res.string.sources_name, proposed = source.name, Answer.NAME),
            onSave = { name -> name?.let { change(SourceChange.Name(it)) } }, onClose,
        )
        Ask.ADDRESS -> AskingDialog(
            stringResource(Res.string.sources_move_ask, source.name), stringResource(Res.string.sources_move_message), onClose,
            Res.string.sources_move_add to { onForm(FormRequest.Add) },
            Res.string.sources_move_continue to { onForm(FormRequest.Move(source.id)) },
        )
        Ask.DELETE -> AskingDialog(
            stringResource(Res.string.sources_delete_ask, source.name), stringResource(Res.string.sources_delete_message), onClose,
            Res.string.sources_delete_confirm to { change(SourceChange.Delete) },
        )
    }
}

@Composable
internal fun GuideSettingDialog(
    ask: Ask,
    guide: Guide,
    kept: KeptSources,
    manager: SourceManager,
    pass: PinPass?,
    write: (() -> Deferred<SettingEnd>) -> Unit,
    homeNetwork: HomeNetworkAsk,
    onClose: () -> Unit,
) {
    fun change(change: GuideChange) {
        onClose()
        write { manager.changeGuide(guide.id, change, pass) }
    }
    when (ask) {
        Ask.GUIDES -> {
            val linked = kept.sourcesOf(guide.id).map { it.source.id }
            val isLinked = stringResource(Res.string.sources_linked)
            LinksDialog(
                stringResource(Res.string.sources_used_by),
                kept.sources.map { it.source }.map { source ->
                    val uses = source.id in linked
                    LinkLine(source.name, stringResource(source.type.label), isLinked.takeIf { uses }) {
                        write { manager.changeGuide(guide.id, if (uses) GuideChange.Unlink(source.id) else GuideChange.Link(source.id), pass) }
                    }
                },
                onClose,
            )
        }
        Ask.INTERVAL -> IntervalDialog(guide.refreshIntervalMs.milliseconds, { change(GuideChange.Interval(it)) }, onClose)
        Ask.OFFSET -> OffsetDialog(guide.offsetMinutes, { change(GuideChange.Offset(it)) }, onClose)
        Ask.ADDRESS -> QuestionDialog(
            // Never the one it has: it often carries the account.
            Question(Res.string.sources_guide_address_change, subject = guide.name(), Res.string.sources_guide_address, proposed = "", Answer.GUIDE),
            onSave = { address -> address?.let { typed -> homeNetwork.before(SourceEntry.M3u(typed).typedHostName) { change(GuideChange.Address(typed)) } } }, onClose,
        )
        Ask.DELETE -> AskingDialog(
            stringResource(Res.string.sources_delete_ask, guide.name()), stringResource(Res.string.sources_delete_guide_message), onClose,
            Res.string.sources_delete_confirm to { change(GuideChange.Delete) },
        )
        Ask.CONNECTIONS, Ask.FORMAT, Ask.NAME -> error("a guide has none")
    }
}

@Composable
internal fun NewGuideDialog(onSave: (String) -> Unit, onClose: () -> Unit) = QuestionDialog(
    Question(Res.string.sources_add_guide, subject = null, Res.string.sources_guide_address, proposed = "", Answer.GUIDE),
    onSave = { address -> address?.let(onSave) }, onClose,
)

/** Links and unlinks every guide, and adds those the source announces. */
@Composable
private fun GuidesOfSource(shown: KeptSource, kept: KeptSources, manager: SourceManager, pass: PinPass?, write: (() -> Deferred<SettingEnd>) -> Unit, onClose: () -> Unit) {
    val source = shown.source
    val offered by produceState(emptyList<OfferedGuide>(), source.id, kept) { value = manager.offered(source.id) }
    // One that may be a guide there is already.
    var doubted by remember { mutableStateOf<OfferedGuide?>(null) }
    val linked = kept.guidesOf(source.id).map { it.id }
    val isLinked = stringResource(Res.string.sources_linked)
    doubted?.let { offer ->
        val same = offer.mayReplace.mapNotNull { id -> kept.guides.firstOrNull { it.id == id } }
        ChoiceDialog(
            stringResource(Res.string.sources_replace_ask, offer.host),
            same.map { Choice<String?>(it.id, it.name(), it.standing()) } + Choice(null, stringResource(Res.string.sources_replace_new)),
            same.firstOrNull()?.id,
            onChoose = { instead ->
                doubted = null
                write { offer.accept(instead, pass) }
            },
            onCancel = { doubted = null }, stringResource(Res.string.sources_replace_message),
        )
        return
    }
    LinksDialog(
        stringResource(Res.string.sources_guides_of, source.name),
        kept.guides.map { guide ->
            val uses = guide.id in linked
            LinkLine(guide.name(), guide.standing().takeIf { guide.url == null || guide.failure != null }, isLinked.takeIf { uses }) {
                write { manager.changeGuide(guide.id, if (uses) GuideChange.Unlink(source.id) else GuideChange.Link(source.id), pass) }
            }
        } + offered.map { offer ->
            LinkLine(offer.host, stringResource(Res.string.sources_offered), stringResource(Res.string.sources_offered_add)) {
                if (offer.mayReplace.isEmpty()) write { offer.accept(null, pass) } else doubted = offer
            }
        },
        onClose,
        stringResource(if (kept.guides.isEmpty() && offered.isEmpty()) Res.string.sources_guides_none else Res.string.sources_guides_help),
    )
}

private class LinkLine(val title: String, val about: String?, val value: String?, val onOk: () -> Unit)

/** Stays open: several may be linked. The remote starts on the first line. */
@Composable
private fun LinksDialog(title: String, lines: List<LinkLine>, onClose: () -> Unit, help: String? = null) = CadranDialog(onClose) {
    val first = remember { FocusRequester() }
    val close = remember { FocusRequester() }
    Text(title, style = MaterialTheme.typography.titleLarge)
    help?.let { Text(it) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        lines.forEachIndexed { index, line ->
            // By its place: what OK does may make it another line, and the remote stays there.
            key(index) {
                ListItem(
                    selected = false,
                    onClick = line.onOk,
                    headlineContent = { Text(line.title) },
                    supportingContent = line.about?.let { { Text(it) } },
                    trailingContent = line.value?.let { { Text(it, maxLines = 1) } },
                    modifier = if (index == 0) Modifier.focusRequester(first) else Modifier,
                    colors = cadranListItemColors(),
                    border = cadranListItemBorder(),
                )
            }
        }
    }
    Button(onClose, Modifier.focusRequester(close), colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_close)) }
    // Again once there are some: those the source announces come a moment later.
    LaunchedEffect(lines.isEmpty()) { (if (lines.isEmpty()) close else first).requestFocus() }
}

@Composable
private fun IntervalDialog(chosen: Duration, onChoose: (Duration) -> Unit, onClose: () -> Unit) = ChoiceDialog(
    stringResource(Res.string.sources_interval), (INTERVALS + chosen).distinct().sorted().map { Choice(it, everyHours(it)) }, chosen, onChoose, onClose,
)

@Composable
private fun OffsetDialog(chosen: Int, onChoose: (Int) -> Unit, onClose: () -> Unit) = ChoiceDialog(
    stringResource(Res.string.sources_offset), (OFFSETS + chosen).distinct().sorted().map { Choice(it, offsetText(it)) }, chosen, onChoose, onClose,
    stringResource(Res.string.sources_offset_about),
)

/** Asks for one of the [answers] about what cannot be taken back. The focus starts on giving up. */
@Composable
private fun AskingDialog(title: String, message: String, onCancel: () -> Unit, vararg answers: Pair<StringResource, () -> Unit>) = CadranDialog(onCancel) {
    val first = remember { FocusRequester() }
    Text(title, style = MaterialTheme.typography.titleLarge)
    Text(message, style = MaterialTheme.typography.bodyLarge)
    Button(onCancel, Modifier.focusRequester(first), colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
    answers.forEach { (text, onChoose) -> Button(onChoose, colors = cadranButtonColors()) { Text(stringResource(text)) } }
    LaunchedEffect(Unit) { first.requestFocus() }
}

private val INTERVALS = listOf(6.hours, 12.hours, 24.hours, 48.hours, 168.hours)
private val CONNECTIONS = (1..5).toList()

/** Every half hour, as far as a time zone may be from another most often. */
private val OFFSETS = (-12 * 60..12 * 60 step 30).toList()
