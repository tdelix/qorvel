package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.Gesture
import io.github.zimbrel.qorvel.core.remote.KeyBinding
import io.github.zimbrel.qorvel.core.remote.KeyPress
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.remote.RemoteKeys
import io.github.zimbrel.qorvel.core.remote.RemoteMapping
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_current
import io.github.zimbrel.qorvel.resources.remote_do_back_to_live_or_quit
import io.github.zimbrel.qorvel.resources.settings_remote_default
import io.github.zimbrel.qorvel.resources.settings_remote_double_lost
import io.github.zimbrel.qorvel.resources.settings_remote_everywhere_about
import io.github.zimbrel.qorvel.resources.settings_remote_free
import io.github.zimbrel.qorvel.resources.settings_remote_later
import io.github.zimbrel.qorvel.resources.settings_remote_learn
import io.github.zimbrel.qorvel.resources.settings_remote_learned
import io.github.zimbrel.qorvel.resources.settings_remote_learning
import io.github.zimbrel.qorvel.resources.settings_remote_learning_about
import io.github.zimbrel.qorvel.resources.settings_remote_protected
import io.github.zimbrel.qorvel.resources.settings_remote_short_lost
import io.github.zimbrel.qorvel.resources.settings_remote_title
import io.github.zimbrel.qorvel.resources.settings_remote_unset
import io.github.zimbrel.qorvel.tv.live.LiveInset
import io.github.zimbrel.qorvel.tv.remote.CONTEXTS_WITH_A_SCREEN
import io.github.zimbrel.qorvel.tv.remote.GestureDetector
import io.github.zimbrel.qorvel.tv.remote.actionOn
import io.github.zimbrel.qorvel.tv.remote.choicesFor
import io.github.zimbrel.qorvel.tv.remote.keptEverywhere
import io.github.zimbrel.qorvel.tv.remote.serves
import io.github.zimbrel.qorvel.tv.remote.withoutOwn
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What each key of the remote does on each screen, in the place of the settings: a row for a key, a column for a screen. It learns any key
 * of the remote. The keys that keep their role say so instead of offering another.
 *
 * @param mapping the one in use.
 * @param heightScale how much larger than designed the texts are.
 * @param onSet gives what it returns to the remote of the device.
 * @param onMode what the remote does here now, for who says it.
 */
@Composable
internal fun BoxScope.RemoteTable(
    mapping: RemoteMapping,
    level: RenderLevel,
    heightScale: Float,
    inset: LiveInset?,
    onSet: (change: (RemoteMapping) -> RemoteMapping) -> Unit,
    onMode: (TableMode) -> Unit,
    onClose: () -> Unit,
) {
    val inUse by rememberUpdatedState(mapping)
    var state by remember { mutableStateOf(openRemoteTable(mapping)) }
    // The rest of the press that was learned is nothing else.
    var learnedStill by remember { mutableStateOf<Int?>(null) }
    val press = { key: TableKey ->
        val cell = state
        val choices = cell.choices()
        val step = stepRemoteTable(cell, key, choices.size)
        state = step.state
        val pressed = cell.press
        if (step.chosen != null && pressed != null && choices[step.chosen] != inUse.own(cell.context, pressed)) {
            onSet { it.setTo(cell.context, pressed, choices[step.chosen]) }
        }
    }
    LaunchedEffect(state.mode) { onMode(state.mode) }
    BackHandler {
        when (state.mode) {
            TableMode.GRID -> onClose()
            // Some versions of Android send no key for it.
            TableMode.LEARNING -> state = state.learn(RemoteKeys.BACK)
            TableMode.PICKING -> press(TableKey.BACK)
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val direction = LocalLayoutDirection.current
    Box(
        Modifier
            .fillMaxSize()
            .testTag(REMOTE_TABLE_TAG)
            // All of them: what is under it is not to be reached meanwhile.
            .onPreviewKeyEvent { event ->
                val code = event.nativeKeyEvent.keyCode
                val isFirst = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
                if (isFirst) learnedStill = null
                if (learnedStill == code) return@onPreviewKeyEvent true
                if (state.mode == TableMode.LEARNING) {
                    val learned = GestureDetector.mappable(code) ?: return@onPreviewKeyEvent false
                    if (isFirst) {
                        learnedStill = code
                        state = state.learn(learned)
                    }
                    return@onPreviewKeyEvent true
                }
                val key = tableKey(event.key, direction) ?: return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown && (key != TableKey.OK || isFirst)) press(key)
                true
            }
            .focusRequester(focus)
            .focusable(),
    )
    val spoken = state.spoken(mapping)
    Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = spoken })

    val columns = columnsOf(hasInset = inset != null)
    val line = (25 * heightScale).dp
    Column(
        Modifier.padding(start = 24.dp, top = LINES_TOP).width(widthOf(hasInset = inset != null)).clearAndSetSemantics {},
        Arrangement.spacedBy(3.dp),
    ) {
        Text(stringResource(Res.string.settings_remote_title), color = CadranColors.Text, style = cadranTitle(20.sp), maxLines = 1)
        Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(6.dp)) {
            Gesture.entries.forEach { Cell(stringResource(it.title), isUnderRemote = state.isOnGestures && state.gesture == it, isMarked = state.gesture == it, Modifier.height(line)) }
        }
        val shown = window(TABLE_CONTEXTS.size, state.column, columns)
        Row(Modifier.fillMaxWidth().height(line), verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.width(KEY_WIDTH))
            for (column in shown) {
                Text(
                    stringResource(TABLE_CONTEXTS[column].title), Modifier.weight(1f).padding(horizontal = 7.dp),
                    color = if (column == state.column) MaterialTheme.colorScheme.primary else CadranColors.TextSecondary,
                    // Two of them are as high as a row.
                    style = cadranText(10.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 1.2.em), maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        for (row in window(state.keys.size + 1, state.row, (ROWS / heightScale).toInt())) {
            val isOnRow = row == state.row && !state.isOnGestures
            val key = state.keys.getOrNull(row)
            if (key == null) {
                Row(Modifier.height(line)) { Cell(stringResource(Res.string.settings_remote_learn), isOnRow, isMarked = false, Modifier.height(line)) }
            } else {
                Row(Modifier.fillMaxWidth().height(line), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        keyName(key), Modifier.width(KEY_WIDTH).padding(horizontal = 7.dp), color = CadranColors.Text,
                        style = cadranText(11.sp).copy(fontWeight = FontWeight.Bold, lineHeight = 1.1.em), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    for (column in shown) ActionCell(mapping, TABLE_CONTEXTS[column], KeyPress(key, state.gesture), isOnRow && column == state.column)
                }
            }
        }
        // The cells have the short names.
        val about = if (state.isOnGestures) null else state.press?.let { mapping.whatFor(state.context, it) }
        if (about != null) Text(about, Modifier.padding(start = 7.dp, top = 3.dp), color = CadranColors.TextSecondary, style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
    if (state.mode != TableMode.GRID) {
        Box(Modifier.fillMaxSize().clearAndSetSemantics {}, Alignment.Center) {
            val shape = RoundedCornerShape(if (level == RenderLevel.LIGHT) 0.dp else CadranRadius.Card)
            Column(
                Modifier.width(430.dp).background(CadranColors.Surface, shape).border(1.dp, MaterialTheme.colorScheme.primary, shape).padding(16.dp),
                Arrangement.spacedBy(5.dp),
            ) {
                if (state.mode == TableMode.LEARNING) Learning() else Picking(state, mapping, shownChoices = (CHOICES / heightScale).toInt())
            }
        }
    }
}

@Composable
private fun Learning() {
    Text(stringResource(Res.string.settings_remote_learning), color = CadranColors.Text, style = cadranTitle(16.sp))
    Text(stringResource(Res.string.settings_remote_learning_about), color = CadranColors.TextSecondary, style = cadranText(11.sp))
}

@Composable
private fun Picking(state: RemoteTableState, mapping: RemoteMapping, shownChoices: Int) {
    val press = state.press ?: return
    Text(
        listOf(keyName(press.keyCode), stringResource(state.context.title), stringResource(press.gesture.title)).joinToString(" · "),
        color = CadranColors.Text, style = cadranTitle(15.sp),
    )
    state.learned?.let { Text(stringResource(Res.string.settings_remote_learned, keyName(it)), color = MaterialTheme.colorScheme.primary, style = cadranText(11.sp)) }
    noteFor(mapping, state.context, press)?.let { Text(stringResource(it), color = CadranColors.TextSecondary, style = cadranText(11.sp)) }
    val choices = state.choices()
    val own = mapping.own(state.context, press)
    for (index in window(choices.size, state.choice, shownChoices)) {
        val isUnderRemote = index == state.choice
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (isUnderRemote) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(CadranRadius.RowMin))
                .padding(horizontal = 9.dp, vertical = 5.dp),
            Arrangement.SpaceBetween,
        ) {
            val color = if (isUnderRemote) CadranColors.OnAccent else CadranColors.Text
            Text(mapping.named(choices[index], state.context, press), Modifier.weight(1f), color = color, style = cadranText(12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (choices[index] == own) Text(stringResource(Res.string.profiles_current), color = color, style = cadranText(10.sp), maxLines = 1)
        }
    }
}

/** Marked when it was set here. */
@Composable
private fun RowScope.ActionCell(mapping: RemoteMapping, context: RemoteContext?, press: KeyPress, isUnderRemote: Boolean) =
    Cell(
        mapping.shownTitle(context, press)?.let { stringResource(it.inACell) } ?: "—",
        isUnderRemote, isMarked = mapping.own(context, press) != null, Modifier.weight(1f).fillMaxWidth(),
    )

@Composable
internal fun Cell(text: String, isUnderRemote: Boolean, isMarked: Boolean, modifier: Modifier) = Box(
    modifier
        .padding(1.dp)
        .background(if (isUnderRemote) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(CadranRadius.RowMin))
        .border(1.dp, if (isMarked) MaterialTheme.colorScheme.primary else CadranColors.Hairline, RoundedCornerShape(CadranRadius.RowMin))
        .padding(horizontal = 6.dp, vertical = 3.dp),
    Alignment.CenterStart,
) {
    Text(
        text,
        color = when {
            isUnderRemote -> CadranColors.OnAccent
            isMarked -> MaterialTheme.colorScheme.primary
            else -> CadranColors.TagText
        },
        style = cadranText(10.sp), maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** Right to left, the arrows go to what they point at. */
internal fun tableKey(key: Key, direction: LayoutDirection): TableKey? = when (key) {
    Key.DirectionUp -> TableKey.UP
    Key.DirectionDown -> TableKey.DOWN
    Key.DirectionLeft -> if (direction == LayoutDirection.Ltr) TableKey.LEFT else TableKey.RIGHT
    Key.DirectionRight -> if (direction == LayoutDirection.Ltr) TableKey.RIGHT else TableKey.LEFT
    in OK_KEYS -> TableKey.OK
    else -> null
}

private fun RemoteTableState.choices(): List<RemoteAction?> = press?.let { choicesFor(context, it) }.orEmpty()

/** The [count] rows around [at], of [size]. */
private fun window(size: Int, at: Int, count: Int): IntRange {
    val first = (at - count / 2).coerceIn(0, (size - count).coerceAtLeast(0))
    return first until (first + count).coerceAtMost(size)
}

/** What was set for [press] on [context] itself, every screen when null; null when nothing was. */
private fun RemoteMapping.own(context: RemoteContext?, press: KeyPress): RemoteAction? =
    if (context == null) global[press] else overrides[KeyBinding(context, press.keyCode, press.gesture)]

private fun RemoteMapping.setTo(context: RemoteContext?, press: KeyPress, action: RemoteAction?): RemoteMapping =
    if (context == null) withGlobal(press, action) else with(KeyBinding(context, press.keyCode, press.gesture), action)

private fun RemoteMapping.shown(context: RemoteContext?, press: KeyPress): RemoteAction? =
    if (context == null) keptEverywhere(press).singleOrNull() ?: global[press] else GestureDetector.felt(this, context, press.keyCode, press.gesture)

private fun RemoteMapping.shownTitle(context: RemoteContext?, press: KeyPress): StringResource? =
    // The one press kept everywhere that does not do the same on every screen is a long Back.
    if (context == null && keptEverywhere(press).size > 1) Res.string.remote_do_back_to_live_or_quit else shown(context, press)?.title

/** What is to be known before anything is chosen for [press]. */
private fun noteFor(mapping: RemoteMapping, context: RemoteContext?, press: KeyPress): StringResource? {
    if (context == null) return if (keptEverywhere(press).isNotEmpty()) Res.string.settings_remote_protected else Res.string.settings_remote_everywhere_about
    val bound = mapping.actionOn(context, press.keyCode, press.gesture)
    val felt = GestureDetector.felt(mapping, context, press.keyCode, press.gesture)
    return when {
        choicesFor(context, press).isEmpty() -> Res.string.settings_remote_protected
        context !in CONTEXTS_WITH_A_SCREEN -> Res.string.settings_remote_later
        press.gesture == Gesture.DOUBLE && mapping.actionOn(context, press.keyCode, Gesture.SHORT) == RemoteAction.NAVIGATE -> Res.string.settings_remote_double_lost
        press.gesture == Gesture.SHORT && bound == null && felt != null -> Res.string.settings_remote_short_lost
        else -> null
    }
}

/** A choice in words; taking the setting away says what the key then does. */
@Composable
private fun RemoteMapping.named(action: RemoteAction?, context: RemoteContext?, press: KeyPress): String = when {
    action != null -> stringResource(action.title)
    context == null -> stringResource(Res.string.settings_remote_unset)
    else -> {
        val former = withoutOwn(KeyBinding(context, press.keyCode, press.gesture))
        stringResource(Res.string.settings_remote_default, stringResource(former?.takeIf { serves(context, it) }?.title ?: Res.string.settings_remote_free))
    }
}

@Composable
private fun RemoteMapping.whatFor(context: RemoteContext?, press: KeyPress): String {
    val does = stringResource(shownTitle(context, press) ?: Res.string.settings_remote_free)
    return "${keyName(press.keyCode)} · ${stringResource(context.title)} · ${stringResource(press.gesture.title)} · $does"
}

/** What to read aloud of what the remote is on. */
@Composable
private fun RemoteTableState.spoken(mapping: RemoteMapping): String {
    val pressed = press
    return when {
        mode == TableMode.LEARNING || (pressed == null && !isOnGestures) ->
            stringResource(if (mode == TableMode.LEARNING) Res.string.settings_remote_learning else Res.string.settings_remote_learn)
        isOnGestures || pressed == null -> stringResource(gesture.title)
        mode == TableMode.GRID -> mapping.whatFor(context, pressed)
        else -> {
            val choices = choices()
            val note = noteFor(mapping, context, pressed)?.let { stringResource(it) }
            val on = choices.getOrNull(choice).let { if (choices.isEmpty()) null else mapping.named(it, context, pressed) }
            // All of it when it opens, then the choices alone.
            listOfNotNull(if (choice == 0) mapping.whatFor(context, pressed) else null, note.takeIf { choice == 0 }, on).joinToString(". ")
        }
    }
}

private val KEY_WIDTH = 104.dp

/** Beside the window or without it. */
private fun columnsOf(hasInset: Boolean) = if (hasInset) 4 else 6

private fun widthOf(hasInset: Boolean) = if (hasInset) 580.dp else 890.dp

/** Of what a key does on one screen. */
internal fun cellWidth(hasInset: Boolean): Dp = (widthOf(hasInset) - KEY_WIDTH) / columnsOf(hasInset)

private const val ROWS = 11
private const val CHOICES = 9

internal const val REMOTE_TABLE_TAG = "remote-table"
