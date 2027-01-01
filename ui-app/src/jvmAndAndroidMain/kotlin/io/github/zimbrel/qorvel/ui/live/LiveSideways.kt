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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.live_no_channel
import io.github.zimbrel.qorvel.resources.search_channels
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.providerName
import kotlin.math.abs
import org.jetbrains.compose.resources.stringResource

/** Whether the window is as short as a phone held sideways, however wide it is. */
val WindowSizeClass.isSideways: Boolean get() = height == HeightClass.SHORT

/** The menu of the app where the frame has no room for it: the [entries] that work, and what a touch on one does. */
data class LiveMenu(val entries: List<MainEntry>, val onSelect: (MainEntry) -> Unit)

/** The width of the drawer in texts of the ordinary size, and what it always leaves of the picture beside it. */
private val DRAWER = 330.dp
private val BESIDE_DRAWER = 56.dp

/** What the shade of the controls goes above them. */
private val FADE = 48.dp

/**
 * What the line of a replay needs under a message with a button. Whatever the texts: that button, the line, the signs and what parts them. In
 * texts of the ordinary size: two lines of message, what the provider answered, the channel, the programme and the time. And half a window
 * needs one more line of buttons in each, with more lines of message.
 */
private val ROOM_UNDER_BUTTON = 160.dp
private val TEXTS_UNDER_BUTTON = 112.dp
private val MORE_IF_NARROW = 130.dp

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
    Box(modifier.fillMaxSize().drawerSwipes(touch.list, isTaken = { session.moves.isHeld }) { session.touched(it) }) {
        picture()
        when {
            touch.list -> ListDrawer(menu, covered, onClose = { session.touched(Touch.CLOSE_LIST) }, list)
            touch.controls -> controls(Modifier)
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
 * bottom. One that the system takes on its way does nothing, nor does one whose finger came down on what [isTaken], the line of a replay,
 * however it slants.
 */
@Composable
private fun Modifier.drawerSwipes(isOpen: Boolean, isTaken: () -> Boolean, onTouch: (Touch) -> Unit): Modifier {
    val open by rememberUpdatedState(isOpen)
    val told by rememberUpdatedState(onTouch)
    val taken by rememberUpdatedState(isTaken)
    val direction = LocalLayoutDirection.current
    val gestures = WindowInsets.systemGestures
    return pointerInput(direction, gestures) {
        awaitEachGesture {
            // Taken already by what is under the finger, which a swipe then takes back from it.
            val start = awaitFirstDown(requireUnconsumed = false)
            // Told by the line first, which is under this.
            if (taken()) return@awaitEachGesture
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
 * What is on, the pause and the ways to the other channels, at the bottom of the picture; with [isInMiddle] the pause and those ways are at the middle of it. [onKeyboard] is told whether a keyboard is on one of
 * them: they do not go away under it. [isUnderButton] tells that a message with a button is over the picture: the shade ends before it, and
 * less is said under it. [time] tells where a replay is, null for a live; under such a
 * message, only where it [leadsElsewhere] and the window has room for both.
 */
@Composable
internal fun SidewaysControls(
    session: LiveSession<*>, title: String, paused: Boolean, about: LiveAbout,
    logo: (@Composable () -> Boolean)?, onKeyboard: (Boolean) -> Unit, modifier: Modifier = Modifier, isUnderButton: Boolean = false,
    tracks: TracksMenu, qualities: QualitiesMenu, onZap: ((forward: Boolean) -> Unit)?, isInMiddle: Boolean = false,
    time: (@Composable () -> Unit)? = null, leadsElsewhere: Boolean = false,
) {
    val told by rememberUpdatedState(onKeyboard)
    DisposableEffect(Unit) { onDispose { told(false) } }
    MiddleAndBottom(modifier.fillMaxSize().onFocusChanged { told(it.hasFocus) }, FADE, { if (isInMiddle) PlayControls(session, paused, onZap, middle = true) }) { BoxWithConstraints(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOfNotNull(Color.Transparent.takeIf { !isUnderButton }, Color.Black.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.9f))))
            .controlsRoom().padding(top = if (isUnderButton) 8.dp else FADE).coversPicture(),
    ) {
        val scale = LocalDensity.current.fontScale
        // In a narrow window or in the largest texts, the name of the channel comes before the word of the button.
        val beside = (if (isInMiddle) 0.dp else if (onZap == null) 48.dp else 144.dp) + (if (tracks.offered.isEmpty) 0.dp else 60.dp) + (if (qualities.isOffered) qualityWidth() + 12.dp else 0.dp)
        val hasWord = maxWidth >= 82.dp + 230.dp * scale + beside
        // Half a window has no room for them on one line, nor has a whole one in the largest texts: the title is to be read.
        val isNarrow = maxWidth < 42.dp + 150.dp * scale + beside
        // The button is not to go under the line.
        val hasRoom = !isUnderButton || leadsElsewhere && maxHeight >= ROOM_UNDER_BUTTON + TEXTS_UNDER_BUTTON * scale + (if (isNarrow) MORE_IF_NARROW else 0.dp)
        val buttons = @Composable {
            QualitiesControl(qualities)
            TracksControl(tracks)
            if (!isInMiddle) PlayControls(session, paused, onZap)
            ChannelsButton(hasWord) { session.touched(Touch.OPEN_LIST) }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    WhatPlays(title, logo, about, size = 18, Modifier, hasMore = !isUnderButton)
                    if (!isUnderButton && !isNarrow) WhatFollows(about, lines = 1)
                }
                if (!isNarrow) buttons()
            }
            if (isNarrow) Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) { buttons() }
            if (time == null) ProgressBar(about.progress) else if (hasRoom) time()
        }
    } }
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
