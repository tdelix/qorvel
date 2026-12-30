package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.live_no_channel
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.search_channels
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LOGO_SIZE
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** Whether the window is as short as a phone held sideways, however wide it is. */
val WindowSizeClass.isSideways: Boolean get() = height == HeightClass.SHORT

/** The menu of the app where the frame has no room for it: the [entries] that work, and what a touch on one does. */
data class LiveMenu(val entries: List<MainEntry>, val onSelect: (MainEntry) -> Unit)

/** The width of the drawer in texts of the ordinary size, and what it always leaves of the picture beside it. */
private val DRAWER = 330.dp
private val BESIDE_DRAWER = 56.dp

/** How far a finger goes, in dp, to open the drawer or to close it, and how near an edge the gestures of the system start at least. */
private val SWIPE = 64.dp
private val EDGE = 24.dp

/**
 * The live screen of a phone held sideways: [picture] over the whole window, [controls] over it once touched, and the channels in a drawer at
 * the end of the reading, under the menu of the app. A swipe towards the start or up opens the drawer, one towards the end closes it, as a
 * touch on the picture and Back do. No swipe zaps here. [covered] is told how much the drawer covers.
 */
@Composable
internal fun <C : Any> Sideways(
    session: LiveSession<C>, touch: TouchState, menu: LiveMenu?, covered: MutableIntState, picture: @Composable () -> Unit,
    list: @Composable (Modifier) -> Unit, modifier: Modifier, controls: @Composable (Modifier) -> Unit,
) {
    Box(modifier.fillMaxSize().drawerSwipes(touch.list) { session.touched(it) }) {
        picture()
        when {
            touch.list -> ListDrawer(menu, covered, onClose = { session.touched(Touch.CLOSE_LIST) }, list)
            touch.controls -> controls(Modifier.align(Alignment.BottomCenter))
            else -> ChannelsReach { session.touched(Touch.OPEN_LIST) }
        }
    }
}

/** No channel is there to begin with: the drawer is open at once, and stays, over a window that says so. */
@Composable
fun NoChannelSideways(menu: LiveMenu, modifier: Modifier = Modifier, hasChannels: Boolean = false, list: @Composable (Modifier) -> Unit) {
    val covered = remember { mutableIntStateOf(0) }
    Box(modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.besideDrawer(covered.intValue).fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(24.dp), contentAlignment = Alignment.Center) {
            if (!hasChannels) BasicText(stringResource(Res.string.live_no_channel), style = text(15, CadranColors.Text, align = TextAlign.Center))
        }
        ListDrawer(menu, covered, onClose = null, list)
    }
}

/** Leaves the [covered] pixels of the drawer free; nothing when it is null. */
@Composable
internal fun Modifier.besideDrawer(covered: Int?): Modifier =
    if (covered == null) this else padding(end = with(LocalDensity.current) { covered.toDp() })

/** What a swipe asks of the drawer, [along] the reading and [down] the window, each in pixels: a swipe is one from [enough] on. */
internal fun drawerTouch(isOpen: Boolean, along: Float, down: Float, enough: Float): Touch? = when {
    isOpen -> Touch.CLOSE_LIST.takeIf { along >= enough && along > abs(down) }
    abs(along) > abs(down) -> Touch.OPEN_LIST.takeIf { along <= -enough }
    else -> Touch.OPEN_LIST.takeIf { down <= -enough }
}

/**
 * The swipes that open the drawer and close it. One that starts at an edge is the system's: Back from the sides, the way home from the
 * bottom. One that the system takes on its way does nothing.
 */
@Composable
private fun Modifier.drawerSwipes(isOpen: Boolean, onTouch: (Touch) -> Unit): Modifier {
    val open by rememberUpdatedState(isOpen)
    val told by rememberUpdatedState(onTouch)
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures
    return pointerInput(direction, gestures) {
        awaitEachGesture {
            // Taken already by what is under the finger, which a swipe then takes back from it.
            val start = awaitFirstDown(requireUnconsumed = false)
            val edge = EDGE.toPx()
            val isInside = start.position.x >= maxOf(edge, gestures.getLeft(this, direction).toFloat()) &&
                start.position.x <= size.width - maxOf(edge, gestures.getRight(this, direction).toFloat()) &&
                (open || start.position.y <= size.height - maxOf(edge, gestures.getBottom(this).toFloat()))
            if (!isInside) return@awaitEachGesture
            var travelled = Offset.Zero
            // Over the drawer, what goes up or down is the list's.
            val dragged = if (open) {
                awaitHorizontalTouchSlopOrCancellation(start.id) { change, over -> change.consume(); travelled = Offset(over, 0f) }
            } else {
                awaitTouchSlopOrCancellation(start.id) { change, over -> change.consume(); travelled = over }
            }
            if (dragged == null) return@awaitEachGesture
            val isDone = drag(dragged.id) { change -> travelled += change.positionChange(); change.consume() }
            val along = if (direction == LayoutDirection.Ltr) travelled.x else -travelled.x
            if (isDone) drawerTouch(open, along, travelled.y, SWIPE.toPx())?.let(told)
        }
    }
}

/**
 * The picture for who does not touch it: the screen reader says the channel and shows the controls by it, and so does a keyboard. It takes no
 * touch itself, those are the picture's.
 */
@Composable
internal fun BoxScope.PictureReach(session: LiveSession<*>, title: String) {
    val name = providerName(title)
    Box(
        Modifier.matchParentSize()
            .onKeyEvent { event ->
                val isAsked = event.key == Key.Enter || event.key == Key.NumPadEnter || event.key == Key.Spacebar || event.key == Key.DirectionCenter
                if (isAsked && event.type == KeyEventType.KeyUp) session.touched(Touch.TAP)
                isAsked
            }
            .focusable()
            .semantics {
                contentDescription = name
                onClick { session.touched(Touch.TAP); true }
            },
    )
}

/** Where the button of the channels is once the controls show, for the screen reader alone: the list is in its reach at any time. */
@Composable
private fun BoxScope.ChannelsReach(onOpen: () -> Unit) {
    val label = stringResource(Res.string.search_channels)
    Box(
        Modifier.align(Alignment.BottomEnd).controlsRoom().size(48.dp).semantics {
            contentDescription = label
            role = Role.Button
            onClick { onOpen(); true }
        },
    )
}

/** Clear of a notch and of the bars, with room for the thumb. */
@Composable
private fun Modifier.controlsRoom(): Modifier =
    windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)).padding(start = 24.dp, end = 24.dp, bottom = 12.dp)

/**
 * What is on, the pause and the way to the channels, at the bottom of the picture. [onKeyboard] is told whether a keyboard is on one of
 * them: they do not go away under it. [isUnderButton] tells that a message with a button is over the picture: the shade ends before it.
 */
@Composable
internal fun SidewaysControls(
    session: LiveSession<*>, title: String, paused: Boolean, programme: String?, progress: Float?,
    logo: (@Composable () -> Boolean)?, onKeyboard: (Boolean) -> Unit, modifier: Modifier = Modifier, isUnderButton: Boolean = false,
    tracks: TracksMenu,
) {
    val told by rememberUpdatedState(onKeyboard)
    DisposableEffect(Unit) { onDispose { told(false) } }
    BoxWithConstraints(
        modifier.fillMaxWidth().background(Brush.verticalGradient(listOfNotNull(Color.Transparent.takeIf { !isUnderButton }, Color.Black.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.9f))))
            .controlsRoom().padding(top = if (isUnderButton) 8.dp else 48.dp).coversPicture().onFocusChanged { told(it.hasFocus) },
    ) {
        // In a narrow window or in the largest texts, the name of the channel comes before the word of the button.
        val hasWord = maxWidth >= 200.dp + 160.dp * LocalDensity.current.fontScale + if (tracks.offered.isEmpty) 0.dp else 60.dp
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    // The logo stands for the name, as under the picture of an upright phone.
                    val named = @Composable { BasicText(title, style = text(18, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (logo == null) named() else Box(Modifier.heightIn(min = LOGO_SIZE), contentAlignment = Alignment.CenterStart) { if (!logo()) named() }
                    programme?.let { BasicText(it, style = text(14, CadranColors.Text), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                TracksControl(tracks)
                Control(if (paused) Sign.PLAY else Sign.PAUSE, stringResource(if (paused) Res.string.live_play_action else Res.string.live_pause_action)) { session.togglePause() }
                ChannelsButton(hasWord) { session.touched(Touch.OPEN_LIST) }
            }
            progress?.let {
                Box(Modifier.fillMaxWidth().height(3.dp).background(Color.White.copy(alpha = 0.25f), RoundedCornerShape(2.dp))) {
                    Box(Modifier.fillMaxWidth(it).fillMaxHeight().background(LocalUiAppColors.current.accent, RoundedCornerShape(2.dp)))
                }
            }
        }
    }
}

@Composable
private fun ChannelsButton(hasWord: Boolean, onOpen: () -> Unit) {
    val label = stringResource(Res.string.search_channels)
    Row(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).background(CadranColors.Banner.copy(alpha = 0.85f), RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = label }.padding(horizontal = if (hasWord) 16.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
    ) {
        SignImage(Sign.LIST, CadranColors.Text, 22.sp)
        if (hasWord) BasicText(label, style = text(15, CadranColors.Text, FontWeight.Bold), maxLines = 1, modifier = Modifier.clearAndSetSemantics {})
    }
}

/** The channels at the end of the window, over the picture, the menu of the app above them. Wider in large texts, never the whole window. */
@Composable
private fun ListDrawer(menu: LiveMenu?, covered: MutableIntState, onClose: (() -> Unit)?, list: @Composable (Modifier) -> Unit) {
    val title = stringResource(Res.string.search_channels)
    val focus = remember { FocusRequester() }
    // A keyboard goes on from the drawer; under a finger nothing takes the focus.
    LaunchedEffect(Unit) { focus.requestFocus() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
        val width = minOf(DRAWER * LocalDensity.current.fontScale.coerceIn(1f, 1.5f), maxWidth - BESIDE_DRAWER)
        Column(
            Modifier.fillMaxHeight().onSizeChanged { covered.intValue = it.width }.background(LocalUiAppColors.current.background.copy(alpha = 0.95f))
                // A touch between two lines is not one on the picture under them.
                .pointerInput(Unit) {}
                // Before the picture for the screen reader, which says that it opened.
                .semantics { paneTitle = title; isTraversalGroup = true; traversalIndex = -1f }
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End + WindowInsetsSides.Vertical)).width(width)
                .focusRequester(focus).focusGroup(),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                menu?.entries?.forEach { entry ->
                    val on = entry == MainEntry.TV
                    DrawerSign(
                        entry.sign, stringResource(entry.label), if (on) LocalUiAppColors.current.accent else CadranColors.TextSecondary,
                        // The TV is the picture under the drawer.
                        Modifier.weight(1f).selectable(on, role = Role.Tab) { onClose?.invoke(); if (!on) menu.onSelect(entry) },
                    )
                }
                onClose?.let { DrawerSign(Sign.CLEAR, stringResource(Res.string.guide_close), CadranColors.Text, (if (menu == null) Modifier else Modifier.weight(1f)).clickable(role = Role.Button, onClick = it)) }
            }
            list(Modifier.weight(1f))
        }
    }
}

private val MainEntry.sign: Sign
    get() = when (this) {
        MainEntry.TV -> Sign.TV
        MainEntry.GUIDE -> Sign.GUIDE
        MainEntry.MOVIES -> Sign.MOVIES
        MainEntry.SERIES -> Sign.SERIES
        MainEntry.SEARCH -> Sign.SEARCH
        MainEntry.SETTINGS -> Sign.SETTINGS
    }

/** A sign the size of a finger; it grows with the texts as far as six of them fit side by side. */
@Composable
private fun DrawerSign(sign: Sign, label: String, color: Color, modifier: Modifier) {
    val size: Dp = 26.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    Box(modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        Image(sign.image, contentDescription = null, modifier = Modifier.size(size), colorFilter = ColorFilter.tint(color))
    }
}

/** How long the controls stay, [usual] being the time for who sees them and touches them: as long as the viewer needs with a screen reader. */
@Composable
internal fun controlsStay(usual: Long): Long =
    LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(usual, containsIcons = true, containsText = true, containsControls = true) ?: usual

/** How far a programme from [start] to [stop] is by [clock], from 0 to 1, as time goes; null when its end is not known. */
@Composable
fun programmeProgress(start: Instant?, stop: Instant?, clock: Clock): Float? {
    if (start == null || stop == null) return null
    val now by produceState(clock.now(), start, stop, clock) {
        while (true) {
            value = clock.now()
            delay(30.seconds)
        }
    }
    return progressAt(start, stop, now)
}

internal fun progressAt(start: Instant, stop: Instant, now: Instant): Float? =
    if (stop <= start) null else ((now - start) / (stop - start)).toFloat().coerceIn(0f, 1f)
