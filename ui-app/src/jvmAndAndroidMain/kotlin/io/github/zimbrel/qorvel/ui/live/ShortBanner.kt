package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.live_banner_fold
import io.github.zimbrel.qorvel.resources.live_banner_open
import io.github.zimbrel.qorvel.resources.live_details_line
import io.github.zimbrel.qorvel.resources.live_no_programme
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.LOGO_SIZE
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.numbered
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** Longer than the bars of the system take to come back. */
private val SETTLES = 1.seconds

/** The whole channels the list must be able to show under the banner, its groups scrolled away: with less, the banner is a short one. */
internal const val CHANNELS_IN_SIGHT = 3

/** The banner under the picture of a window held upright, where it is a short one: held by the screen around it, for it to be found again as it was left. */
@Stable
class HeldBanner {
    /** Whether the viewer asked for all of it: it stays so until he folds it. */
    internal var isOpen by mutableStateOf(false)

    /** The list whose rankings are to be had in the banner, null where the list has their line itself, or none. */
    internal var ranks by mutableStateOf<HeldChannelList?>(null)

    /** Whether it is a short one where it shows, null until that was laid out. */
    internal var isShort by mutableStateOf<Boolean?>(null)

    private val rooms = LinkedHashMap<Window, Dp>()
    private var settled by mutableIntStateOf(0)

    /** More room than there was, which is waited for: see [settle]. */
    internal var growth by mutableStateOf<Growth?>(null)
        private set

    /** A window as it stands, and the width this has in it: turned, it may have the size of after and the layout of before. */
    internal data class Window(val size: IntSize, val width: Dp, val density: Float)

    internal data class Growth(val window: Window, val room: Dp)

    /**
     * The room under the picture of [window], [now] being what there is at this moment. Less than before counts at once; more, only once it lasts: the bars
     * of the system come back little by little after a picture that had the whole screen. What a keyboard takes of it does not count. To be asked as the
     * screen is measured, and never as it is composed: a window then has its new size, and what is in it the height of before.
     */
    internal fun roomIn(window: Window, now: Dp, isKeyboardShown: Boolean): Dp {
        // Read for the screen to be measured again once more room is kept.
        val before = if (settled >= 0) rooms[window] else null
        growth = if (before != null && now > before && !isKeyboardShown) Growth(window, now) else null
        if (!isKeyboardShown && (before == null || now < before)) keep(window, now)
        return if (before == null || !isKeyboardShown && now < before) now else before
    }

    /** [grown] lasted: it is what the window has. */
    internal fun settle(grown: Growth) {
        if (growth != grown) return
        growth = null
        keep(grown.window, grown.room)
        settled++
    }

    private fun keep(window: Window, room: Dp) {
        rooms[window] = room
        if (rooms.size > WINDOWS_KEPT) rooms.remove(rooms.keys.first())
    }

    private companion object {
        /** That of a phone upright and sideways, and the last ones of a window that is being resized. */
        const val WINDOWS_KEPT = 8
    }
}

/** The banner that has the line of the rankings in the place of the list under it, where it is a short one; null where the list always has it. */
internal val LocalRankingPlace = compositionLocalOf<HeldBanner?> { null }

/** The heights that the texts of the device give to the lines of the banner and to one of the list. */
internal data class LineHeights(val name: Dp, val title: Dp, val small: Dp, val sign: Dp, val channel: Dp) {
    /** A control, as large as a finger at least. */
    val control: Dp get() = maxOf(48.dp, sign)
}

/**
 * The height of the banner with all it may have to say, in a window of [width]: a name, a programme with its hours, what follows, and the controls. It tells
 * nothing of the channel that plays nor of what is drawn, from which the choice of a short banner would come and go.
 */
internal fun fullestBanner(width: Dp, lines: LineHeights): Dp {
    val isWide = width - 24.dp >= ROOM_FOR_WHAT_FOLLOWS
    // What follows is beside where there is room, and the summary under the hours.
    val more = if (isWide) lines.small else 4.dp + lines.small
    return 8.dp + toldOfTheProgramme(lines) + more + 4.dp + 3.dp + 4.dp + lines.control + 8.dp
}

/** The first line of the whole banner: the logo or the name, the programme and its hours. */
private fun toldOfTheProgramme(lines: LineHeights): Dp = maxOf(LOGO_SIZE, lines.name) + lines.title + lines.small

/** What the open banner has at most of [room]: a channel stays in sight under it, but its first line is always whole, for the arrow that folds it, which gives the pause back. */
internal fun openBannerAtMost(room: Dp, lines: LineHeights): Dp = maxOf(room - lines.channel, 8.dp + maxOf(toldOfTheProgramme(lines), lines.control))

/** Whether a banner of [fullest] would leave the list less than [CHANNELS_IN_SIGHT] whole channels of [room]. */
internal fun isBannerShort(room: Dp, fullest: Dp, channel: Dp): Boolean = room - fullest < channel * CHANNELS_IN_SIGHT

@Composable
private fun lineHeights(): LineHeights {
    val measurer = rememberTextMeasurer()
    val signs = with(LocalDensity.current) { 28.sp.toDp() to 15.sp.toDp() }
    val small = heightOf(measurer, 13, FontWeight.Normal)
    return LineHeights(
        name = heightOf(measurer, 16, FontWeight.Bold), title = maxOf(heightOf(measurer, 14, FontWeight.SemiBold), signs.second), small = small, sign = signs.first,
        channel = maxOf(56.dp, heightOf(measurer, 15, FontWeight.Bold) + small + 12.dp),
    )
}

@Composable
private fun heightOf(measurer: TextMeasurer, size: Int, weight: FontWeight): Dp {
    val line = measurer.measure("Ég", text(size, CadranColors.Text, weight), maxLines = 1)
    return with(LocalDensity.current) { line.size.height.toDp() }
}

/**
 * What is under the picture of a window held upright: the [banner], which [keys] are for, then the [list]. Where the whole banner would leave the list next to
 * nothing, it is a short one, told so by isShort, whose arrow opens the whole of it, with the line of the rankings, and folds it again: nothing else does.
 */
@Composable
internal fun UnderPicture(
    held: HeldBanner, modifier: Modifier, keys: Modifier = Modifier, keyboard: WindowInsets = WindowInsets.ime,
    banner: @Composable (isShort: Boolean, arrow: (@Composable () -> Unit)?) -> Unit,
    list: @Composable (Modifier) -> Unit,
) {
    val lines = lineHeights()
    val growth = held.growth
    LaunchedEffect(growth) {
        if (growth == null) return@LaunchedEffect
        delay(SETTLES)
        held.settle(growth)
    }
    Column(modifier.fillMaxWidth()) {
        BannerOf(held, lines, keys, keyboard, banner)
        // Beside the layout that chooses the banner and not in it: in two of those, one in the other, the texts that fit their place are drawn in their smallest size.
        CompositionLocalProvider(LocalRankingPlace provides held) { list(Modifier.weight(1f)) }
    }
}

/** The banner that what it is given as the highest it may be leaves the list room for. */
@Composable
private fun BannerOf(held: HeldBanner, lines: LineHeights, keys: Modifier, keyboard: WindowInsets, banner: @Composable (isShort: Boolean, arrow: (@Composable () -> Unit)?) -> Unit) {
    val info = LocalWindowInfo.current
    SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val width = constraints.maxWidth.toDp()
        val height = constraints.maxHeight.toDp()
        val room = held.roomIn(HeldBanner.Window(info.containerSize, width, density), height, isKeyboardShown = keyboard.getBottom(this) > 0)
        val isShort = isBannerShort(room, fullestBanner(width, lines), lines.channel)
        held.isShort = isShort
        val drawn = subcompose(Unit) { Banner(held, isShort, openBannerAtMost(height, lines), lines, keys, banner) }.map { it.measure(constraints) }
        layout(constraints.maxWidth, drawn.maxOf { it.height }) { drawn.forEach { it.place(0, 0) } }
    }
}

@Composable
private fun Banner(held: HeldBanner, isShort: Boolean, atMost: Dp, lines: LineHeights, keys: Modifier, banner: @Composable (isShort: Boolean, arrow: (@Composable () -> Unit)?) -> Unit) {
    if (!isShort) Box(keys) { banner(false, null) }
    // In the largest texts the open one may be higher than what there is: the rest is a scroll away.
    else Column(Modifier.heightIn(max = atMost).verticalScroll(rememberScrollState())) {
        val isOpen = held.isOpen
        Box(keys) {
            banner(!isOpen) { Spacer(Modifier.size(lines.control)) }
            // The same one over both, in the place each leaves it: the keys and the screen reader stay on it.
            val top = if (isOpen) 8.dp else SHORT_TOP + (maxOf(lines.control, lines.name + lines.title) - lines.control) / 2
            Box(Modifier.align(Alignment.TopEnd).padding(top = top, end = if (isOpen) 12.dp else SHORT_END)) {
                Control(if (isOpen) Sign.CLOSE else Sign.OPEN, stringResource(if (isOpen) Res.string.live_banner_fold else Res.string.live_banner_open)) { held.isOpen = !isOpen }
            }
        }
        if (isOpen) held.ranks?.let { RankingLine(it) }
    }
}

private val SHORT_TOP = 6.dp
private val SHORT_END = 4.dp

/** The banner on one line: the channel, its programme, which a touch tells all of, the pause, the whole screen and the place of the [arrow] to the rest; then how far it is. */
@Composable
internal fun ShortControls(session: LiveSession<*>, title: String, paused: Boolean, isReplay: Boolean, about: LiveAbout, modifier: Modifier, arrow: @Composable () -> Unit) {
    val details = stringResource(Res.string.live_details_line)
    Column(
        modifier.fillMaxWidth().background(CadranColors.Banner.copy(alpha = 0.85f)).padding(start = 12.dp, top = SHORT_TOP, end = SHORT_END, bottom = 6.dp),
        Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).heightIn(min = 48.dp).then(about.onDetails?.let { Modifier.clickable(onClickLabel = details, role = Role.Button, onClick = it) } ?: Modifier),
                Arrangement.Center,
            ) {
                BasicText(title.numbered(about.number ?: 0, isShown = true), style = text(16, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                BasicText(about.title?.let { providerName(it) } ?: stringResource(Res.string.live_no_programme), style = text(14, CadranColors.Text, FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PlayControls(session, paused, onZap = null)
            FullscreenControl(session, fullscreen = false)
            arrow()
        }
        // As high without one: the list does not move from a channel to the next.
        Box(Modifier.padding(end = 8.dp).fillMaxWidth().height(3.dp)) { if (isReplay) ReplayShare(session) else ProgressBar(about.progress) }
    }
}
