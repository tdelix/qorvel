package io.github.zimbrel.qorvel.tv.sources

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_failed
import io.github.zimbrel.qorvel.resources.source_memory_only
import io.github.zimbrel.qorvel.resources.source_title
import io.github.zimbrel.qorvel.resources.sources_add_guide
import io.github.zimbrel.qorvel.resources.sources_help
import io.github.zimbrel.qorvel.resources.sources_help_left
import io.github.zimbrel.qorvel.resources.sources_unreadable
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.settings.SETTINGS_START
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.settings.settingsWidth
import io.github.zimbrel.qorvel.tv.ui.LineColumn
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.ScreenLine
import io.github.zimbrel.qorvel.tv.ui.TitleAboveLines
import io.github.zimbrel.qorvel.tv.ui.WithBandText
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What the form of the sources is opened for: what it asks for is typed there alone. */
sealed interface FormRequest {
    data object Add : FormRequest

    /** The secrets of a source, the address of a list among them. */
    data class Renew(val id: String) : FormRequest

    /** Its server and its account. */
    data class Move(val id: String) : FormRequest
}

/** Opens the form as it is asked to. */
fun SourceFlow.open(request: FormRequest) = when (request) {
    FormRequest.Add -> edit()
    is FormRequest.Renew -> renew(request.id)
    is FormRequest.Move -> move(request.id)
}

/** What is to be read or to be typed over the sources, about the line the remote is on at the left. */
internal enum class Ask { GUIDES, INTERVAL, CONNECTIONS, OFFSET, FORMAT, NAME, ADDRESS, DELETE }

/** One thing to know or to change of a source or of a guide; OK on it does [onOpen]. */
internal class SourceLine(val title: StringResource, val about: String? = null, val value: String? = null, val onOpen: () -> Unit)

private class Read(val kept: KeptSources?)

/**
 * The sources and the guides in the band of the screen, what is known of the one the remote is on beside them, on the whole screen. No credential shows
 * here, nor an address beyond its host.
 *
 * @param pass that of the child's profile in use, for as long as the app is in front: the screen closes with it.
 * @param onForm leaves for the form of the sources.
 * @param inset where the channel that plays on under it has its picture: nothing is painted there.
 * @param startsOnAdd the remote starts on the line that adds a source, the form of which was just left.
 * @param startsOnMore what [more] leads to is open from the start, over them.
 */
@Composable
internal fun SourcesScreen(
    manager: SourceManager,
    level: RenderLevel,
    onForm: (FormRequest) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    pass: PinPass? = null,
    inset: LiveInset? = null,
    startsOnAdd: Boolean = false,
    more: SourcesEntry? = null,
    startsOnMore: Boolean = false,
    onStop: (sources: Set<String>) -> Unit = {},
) {
    val read by produceState<Read?>(null, manager) { manager.kept.collect { value = Read(it) } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (pass != null) onClose() }
    val hasMore by remember(more) { more?.isThere ?: flowOf(false) }.collectAsState(false)
    var isMoreOpen by remember(startsOnMore) { mutableStateOf(startsOnMore) }
    var startsOn by remember { mutableStateOf(if (startsOnMore) MORE else ADD_SOURCE.takeIf { startsOnAdd }) }
    BackHandler(onBack = onClose)
    if (isMoreOpen && more != null) {
        more.screen(OpenedFromSources(pass, onStop, onLocked = onClose) { isMoreOpen = false })
        return
    }
    Box(modifier.fillMaxSize().backgroundAround(inset).testTag(SOURCES_TAG)) {
        ScreenBand {}
        val kept = read?.kept
        if (kept == null) Waiting(isLost = read != null) else Kept(manager, kept, level, pass, onForm, onClose, isNarrow = inset != null, startsOn, more?.title.takeIf { hasMore }) {
            startsOn = MORE
            isMoreOpen = true
        }
    }
}

/** Keeps the remote here meanwhile. */
@Composable
private fun Waiting(isLost: Boolean) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Box(Modifier.fillMaxSize().focusRequester(focus).focusable(), Alignment.Center) {
        if (isLost) Text(stringResource(Res.string.sources_unreadable), color = CadranColors.TextSecondary, style = cadranText(16.sp))
    }
}

@Composable
private fun Kept(
    manager: SourceManager,
    kept: KeptSources,
    level: RenderLevel,
    pass: PinPass?,
    onForm: (FormRequest) -> Unit,
    onClose: () -> Unit,
    isNarrow: Boolean,
    startsOn: String?,
    more: StringResource?,
    onMore: () -> Unit,
) {
    val refreshing by manager.refreshing.collectAsState(emptySet())
    val keys = kept.sources.map { it.source.id } + kept.guides.map { it.id } + listOfNotNull(ADD_SOURCE, ADD_GUIDE, MORE.takeIf { more != null })
    var chosen by remember { mutableStateOf(startsOn ?: keys.first()) }
    val shown = chosen.takeIf { it in keys } ?: keys.first()
    var isOnLines by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    val onShown = remember { FocusRequester() }
    val onFirstLine = remember { FocusRequester() }
    // At first, and once what was shown is gone, the remote with it.
    LaunchedEffect(shown == chosen) {
        chosen = shown
        onShown.requestFocus()
    }
    val notice = remember { ListNotice() }
    val scope = rememberCoroutineScope()
    val write = { change: () -> Deferred<SettingEnd> ->
        notice.hide()
        // Asked for here: a screen left at once would never start it.
        val end = change()
        scope.launch {
            when (end.await()) {
                SettingEnd.DONE -> Unit
                // The profile in use is no longer the one whose PIN was given.
                SettingEnd.LOCKED -> onClose()
                SettingEnd.FAILED -> {
                    ask = null
                    notice.show(Said(Res.string.profiles_failed))
                }
            }
        }
        Unit
    }
    val source = kept.sources.firstOrNull { it.source.id == shown }
    val guide = kept.guides.firstOrNull { it.id == shown }

    val names = kept.sources.map { it.source.name } + kept.guides.map { it.name() } + stringResource(Res.string.source_title) + stringResource(Res.string.sources_add_guide) + listOfNotNull(more?.let { stringResource(it) })
    WithBandText(names) {
        LineColumn(Modifier.padding(start = ScreenBand.MARGIN).width(ScreenBand.WIDTH - ScreenBand.MARGIN * 2)) {
            @Composable
            fun Left(id: String, title: String, about: String?, isTrouble: Boolean = false, onOpen: (() -> Unit)? = null) = key(id) {
                ScreenLine(
                    level, isSelected = id == shown, onClick = onOpen ?: { onFirstLine.requestFocus(); Unit },
                    Modifier
                        .then(if (id == shown) Modifier.focusRequester(onShown) else Modifier)
                        .focusProperties { end = if (onOpen == null) onFirstLine else FocusRequester.Cancel }
                        .onFocusChanged {
                            if (it.isFocused) {
                                chosen = id
                                isOnLines = false
                            }
                        },
                    title, about, isInBand = true, isTrouble = isTrouble,
                )
            }
            kept.sources.forEach { Left(it.source.id, it.source.name, it.standing(), it.isInTrouble) }
            kept.guides.forEach { Left(it.id, it.name(), it.standing(), it.isInTrouble) }
            Left(ADD_SOURCE, stringResource(Res.string.source_title), about = null) { onForm(FormRequest.Add) }
            Left(ADD_GUIDE, stringResource(Res.string.sources_add_guide), about = null) { ask = Ask.ADDRESS }
            // Last: it may come once the remote is on another one.
            more?.let { Left(MORE, stringResource(it), about = null, onOpen = onMore) }
        }
    }
    WithBoundedText {
        val beside = Modifier.padding(start = SETTINGS_START).width(settingsWidth(hasInset = isNarrow))
        (source?.source?.name ?: guide?.name())?.let { TitleAboveLines(it, beside) }
        LineColumn(beside) {
            if (kept.memoryOnly) Text(stringResource(Res.string.source_memory_only), Modifier.padding(bottom = 4.dp), color = MaterialTheme.colorScheme.primary, style = cadranText(12.sp))
            val lines = when {
                source != null -> source.lines(kept, isRefreshing = shown in refreshing, onRefresh = { write { manager.refreshSource(shown, pass) } }, onForm) { ask = it }
                guide != null -> guide.lines(kept, isRefreshing = shown in refreshing, onRefresh = { write { manager.refreshGuide(shown, pass) } }) { ask = it }
                else -> emptyList()
            }
            key(shown) {
                lines.forEachIndexed { index, line ->
                    // By its place: what the first one says changes once its secrets are lost.
                    key(index) {
                        ScreenLine(
                            level, isSelected = false, line.onOpen,
                            Modifier
                                .then(if (index == 0) Modifier.focusRequester(onFirstLine) else Modifier)
                                .focusProperties { start = onShown }
                                .onFocusChanged { if (it.isFocused) isOnLines = true },
                            stringResource(line.title), line.about, line.value,
                        )
                    }
                }
            }
        }
    }
    Box(Modifier.fillMaxSize()) {
        WithBoundedText {
            Text(
                stringResource(if (isOnLines) Res.string.sources_help else Res.string.sources_help_left),
                Modifier.align(Alignment.BottomStart).padding(start = SETTINGS_START, end = 20.dp, bottom = 6.dp),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            notice.Content(onGone = {}, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = 36.dp))
        }
    }
    val close = { ask = null }
    when {
        ask == null -> Unit
        source != null -> SourceDialog(checkNotNull(ask), source, kept, manager, pass, write, onForm, close)
        guide != null -> GuideSettingDialog(checkNotNull(ask), guide, kept, manager, pass, write, close)
        else -> NewGuideDialog(onSave = { address -> close(); write { manager.addGuide(address, pass) } }, close)
    }
}

private const val ADD_SOURCE = "add-source"
private const val ADD_GUIDE = "add-guide"
private const val MORE = "more"

internal const val SOURCES_TAG = "sources"
