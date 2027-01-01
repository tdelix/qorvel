package io.github.zimbrel.qorvel.tv.movies

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.organize_failed
import io.github.zimbrel.qorvel.resources.organize_undone
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.ENTRY_HEIGHT
import io.github.zimbrel.qorvel.tv.organize.Entry
import io.github.zimbrel.qorvel.tv.organize.MENU_TAG
import io.github.zimbrel.qorvel.tv.organize.OrganizePanel
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.ToldLine
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** One thing to do in a [TitlesMenu], under its [label], with what is to be known of it [aside], on two lines when it [isAsideLong]; [isHiding] when it takes something out of the screen. */
internal class TitlesMenuLine(val label: Said, val isHiding: Boolean, val aside: Said? = null, val isAsideLong: Boolean = false, val onChosen: () -> Unit)

/** Where a [TitlesMenu] opens on the wall, for what it is of to stay in sight: the categories are never covered. */
internal enum class TitlesMenuSide { BESIDE_THE_BAND, AT_THE_END }

/** What a long OK opens: the name of what it is of, then what there is to do with it, the remote being on the [first] line. */
internal class TitlesMenu(val title: Said, val lines: List<TitlesMenuLine>, val side: TitlesMenuSide, val first: Int = 0)

/** What came of a change: what is to be said when nothing was written, and what takes back one that was, if it can be. */
internal class TitlesChange(val failure: Said?, val takeBack: TakeBack? = null)

/**
 * The menu a long OK opens over the titles, what came of it, and Back that takes it back, as on the list of the channels. The remote stays
 * where it is under the menu, which has its keys; the next key but Back takes the offer to go back away.
 */
@Stable
internal class TitlesMenus(private val scope: CoroutineScope) {
    private val notice = ListNotice()
    private var takeBack: TakeBack? = null
    private var menu by mutableStateOf<TitlesMenu?>(null)
    private var selected by mutableIntStateOf(0)

    /** OK went down in the menu: it acts as it is let go, so that its release is not for the screen under it. */
    private var isOkDown = false

    /** Counts the keys: one pressed while something is written takes the offer to go back away. */
    private var presses = 0

    /** The arrow that closed the menu, until it is let go. */
    private var closing: Key? = null

    val isOpen: Boolean get() = menu != null

    fun open(menu: TitlesMenu) {
        forget()
        selected = menu.first.coerceIn(menu.lines.indices)
        isOkDown = false
        this.menu = menu
    }

    fun close() {
        menu = null
    }

    /** Back is for the screen again, whatever is still being written. */
    fun forget() {
        presses++
        takeBack = null
        notice.hide()
    }

    /** Back: closes the menu, else takes back what was just done. False when it is for the screen. */
    fun onBack(): Boolean {
        if (isOpen) {
            close()
            return true
        }
        // As any other key, it takes away the offer of what is still being written.
        val back = takeBack ?: return false.also { presses++ }
        forget()
        scope.launch { notice.show(Said(if (back()) Res.string.organize_undone else Res.string.organize_failed)) }
        return true
    }

    /** For [androidx.compose.ui.input.key.onPreviewKeyEvent] of the screen: true for a key of the menu, [towardsStart] being the arrow that closes it. */
    fun onKey(event: KeyEvent, towardsStart: Key): Boolean {
        // Its press ends elsewhere, by the system since Android 16.
        if (event.key == Key.Back) return false
        val isPress = event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0
        if (isPress) {
            closing = null
            presses++
        }
        if (closing == event.key) return true
        val open = menu
        if (open == null) {
            if (isPress) forget()
            return false
        }
        when (event.key) {
            Key.DirectionUp -> if (event.type == KeyEventType.KeyDown) selected = (selected - 1).coerceAtLeast(0)
            Key.DirectionDown -> if (event.type == KeyEventType.KeyDown) selected = (selected + 1).coerceAtMost(open.lines.lastIndex)
            towardsStart -> if (isPress) {
                closing = event.key
                close()
            }
            in OK_KEYS -> if (isPress) isOkDown = true else if (event.type == KeyEventType.KeyUp) {
                if (isOkDown && !event.nativeKeyEvent.isCanceled) choose(open)
                isOkDown = false
            }
        }
        return true
    }

    private fun choose(open: TitlesMenu) {
        // Asked for twice before the screen is drawn again, it is closed the second time.
        if (menu !== open) return
        presses++
        close()
        open.lines[selected].onChosen()
    }

    /** Makes [change], says [done] of it once it is written, and offers to take it back. */
    fun write(done: Said, change: suspend () -> TitlesChange) {
        val before = presses
        scope.launch {
            val its = change()
            takeBack = its.takeBack?.takeIf { presses == before }
            notice.show(its.failure ?: done, offersUndo = takeBack != null)
        }
    }

    /** The menu, beside what it is of and no higher than [top], and the notice above the keys. */
    @Composable
    fun Content(level: RenderLevel, noticeBottom: Dp = 40.dp, top: Dp = LINES_TOP) = WithBoundedText { scale ->
        Box(Modifier.fillMaxSize()) {
            menu?.let { open ->
                val title = open.title.said()
                val keys = rememberLineKeys(onOk = { choose(open) }, onStep = { selected = (selected + it).coerceIn(0, open.lines.lastIndex) })
                CompositionLocalProvider(LocalLineKeys provides keys) {
                    OrganizePanel(
                        title, open.lines.size, selected, ENTRY_HEIGHT, level, scale,
                        Modifier.align(if (open.side == TitlesMenuSide.AT_THE_END) Alignment.TopEnd else Alignment.TopStart)
                            .padding(start = ScreenBand.WIDTH + MENU_GAP, end = MENU_GAP, top = top, bottom = 40.dp).width(if (open.lines.any { it.isAsideLong }) WIDE_MENU_WIDTH * LocalDensity.current.fontScale else MENU_WIDTH).testTag(MENU_TAG),
                    ) { index, modifier -> Entry(open.lines[index].label.said(), index == selected, open.lines[index].isHiding, level, modifier, open.lines[index].aside?.said(), open.lines[index].isAsideLong) }
                }
                // The focus stays under the menu: what is selected in it is told.
                ToldLine(title, open.lines[selected].label.said())
            }
            notice.Content(onGone = { takeBack = null }, Modifier.align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = noticeBottom))
        }
    }
}

@Composable
internal fun rememberTitlesMenus(): TitlesMenus {
    val scope = rememberCoroutineScope()
    return remember(scope) { TitlesMenus(scope) }
}

/** The arrow that goes back. */
@Composable
internal fun arrowTowardsStart(): Key = if (LocalLayoutDirection.current == LayoutDirection.Ltr) Key.DirectionLeft else Key.DirectionRight

/** From the band, and from the end of the screen. */
internal val MENU_GAP = 8.dp

/** Less than half of the wall. */
private val MENU_WIDTH = 285.dp

/** For a label and what is long to say of it to be whole side by side, in the texts of the usual size. */
private val WIDE_MENU_WIDTH = 310.dp
