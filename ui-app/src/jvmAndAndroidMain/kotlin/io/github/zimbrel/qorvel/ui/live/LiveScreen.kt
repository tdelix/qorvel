package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.data_retry
import io.github.zimbrel.qorvel.resources.live_blocked
import io.github.zimbrel.qorvel.resources.live_blocked_action
import io.github.zimbrel.qorvel.resources.live_blocked_age
import io.github.zimbrel.qorvel.resources.live_blocked_awaited
import io.github.zimbrel.qorvel.resources.live_blocked_unrated
import io.github.zimbrel.qorvel.resources.live_channels_list
import io.github.zimbrel.qorvel.resources.live_fullscreen
import io.github.zimbrel.qorvel.resources.live_leave_fullscreen
import io.github.zimbrel.qorvel.resources.live_loading
import io.github.zimbrel.qorvel.resources.live_no_channel
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_paused
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.live_reconnecting
import io.github.zimbrel.qorvel.resources.live_refreshing
import io.github.zimbrel.qorvel.resources.live_switched
import io.github.zimbrel.qorvel.resources.search_channels
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.ChannelEngines
import io.github.zimbrel.qorvel.ui.LOGO_SIZE
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiAppFont
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.missingPlayerText
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** How long the controls stay over the picture once nothing touched them. */
private const val CONTROLS_STAY_MS = 4_000L

/**
 * The live screen: the picture, which [video] draws and is made once whatever the size of the window, the controls over it, what is
 * said of the channel when it does not play, and the channels of the group under it unless the picture fills the window. [name] is the
 * text of a channel. A tap shows or hides the controls; the system's Back goes to [LiveSession.touched] first.
 *
 * In a window as short as a phone held sideways, the picture fills it, whatever was asked for upright, and the channels are in a drawer
 * over it, under [menu]: see [Sideways].
 *
 * @param pin asks for the PIN of the profile, for what is above its age limit.
 * @param pictureAlone the window is the small one of the system, which no finger reaches inside: nothing but the picture and what is said of it.
 * @param progress how far the programme shown now is, from 0 to 1; null when it is not known.
 * @param source what a channel that took the place of the one asked for is told by, its quality or what its source is called; null when it is not known.
 * @param listAlone the viewer ticks or moves channels in [list]: it has the window without the picture, where there is no room for both.
 */
@Composable
fun <C : Any> LiveScreen(
    session: LiveSession<C>,
    channels: List<C>,
    name: (C) -> String,
    video: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
    sizeClass: WindowSizeClass = rememberWindowSizeClass(),
    logo: (@Composable (C) -> Boolean)? = null,
    programme: (C) -> String? = { null },
    pictureAlone: Boolean = false,
    pin: PinSource? = null,
    menu: LiveMenu? = null,
    progress: @Composable (C) -> Float? = { null },
    listAlone: Boolean = false,
    source: (C) -> String? = { null },
    list: (@Composable (Modifier) -> Unit)? = null,
) {
    val state by session.state.collectAsState()
    val touch by session.touch.collectAsState()
    val playback by session.playback.collectAsState()
    val tracks by rememberUpdatedState(rememberTracksMenu(session, state.channel, isReachable = !pictureAlone))
    val isSideways = sizeClass.isSideways && !pictureAlone
    // The drawer is the short window's own: upright, the list has its place under the picture.
    LaunchedEffect(sizeClass.isSideways, pictureAlone) { if (!sizeClass.isSideways && !pictureAlone) session.touched(Touch.CLOSE_LIST) }
    var isKeyboardOnControls by remember(session) { mutableStateOf(false) }
    val stay = if (isSideways) controlsStay(CONTROLS_STAY_MS) else CONTROLS_STAY_MS
    // Taken away by itself, while it plays and fills the window; kept as long as a message asks for a touch.
    LaunchedEffect(touch.controls, state.channel, playback, isSideways, isKeyboardOnControls, stay) {
        if (touch.controls && (touch.fullscreen || isSideways) && !isKeyboardOnControls && playback == LivePlayback.Playing && !state.paused) {
            delay(stay)
            session.touched(Touch.CONTROLS_TIMEOUT)
        }
    }
    val wide = sizeClass.width == WidthClass.EXPANDED && !touch.fullscreen
    val title = name(state.channel)
    val drawVideo by rememberUpdatedState(video)
    val alone by rememberUpdatedState(pictureAlone)
    val asks by rememberUpdatedState(pin)
    val switched by session.switched.collectAsState()
    // Of the line, whose own quality comes back quietly.
    val switchedTo by rememberUpdatedState(switched?.takeIf { it == state.played && it != state.channel }?.let(source))
    val whole by rememberUpdatedState(isSideways)
    // What the drawer covers of the picture, in pixels.
    val covered = remember(session) { mutableIntStateOf(0) }
    // Moved with the layout, never made again: the engine's surface is bound once, whatever the size or the turn of the window.
    val picture = remember(session) { movableContentOf { m: Modifier ->
        Box(m.background(Color.Black).pointerInput(session) {
            detectStillTouch(onDoubleClick = { session.toggleFullscreen() }) { session.touched(Touch.TAP) }
        }) {
            drawVideo(Modifier.fillMaxSize())
            if (whole && !touch.list) PictureReach(session, name(state.channel))
            if (whole) Notice(playback, session, offersChoices = true, asks, Modifier.besideDrawer(covered.intValue.takeIf { touch.list }), switchedTo) { session.touched(Touch.OPEN_LIST) }
            else Notice(playback, session, offersChoices = !alone, asks, switchedTo = switchedTo)
            // Over the picture only where it fills the window: elsewhere they have their own line, which no message hides. Clear of a notch.
            if (touch.fullscreen && touch.controls && !alone && !whole) Controls(session, name(state.channel), state.paused, true, Modifier.align(Alignment.BottomCenter).coversPicture().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)), logo?.let { shown -> @Composable { shown(state.channel) } }, programme(state.channel), tracks)
        }
    } }
    val cover = remember(session) { PictureCover() }
    val channelList: @Composable (Modifier) -> Unit = list ?: { m -> ChannelList(channels, state.channel, name, session::tune, m) }
    CompositionLocalProvider(LocalPictureCover provides cover) {
        when {
            isSideways && listAlone -> channelList(modifier.fillMaxSize())
            isSideways -> Sideways(session, touch, menu, covered, { picture(Modifier.fillMaxSize()) }, channelList, modifier) { m ->
                // Seen again, the programme is not the one on air, and nothing tells how far it is.
                val replay = state.replay
                SidewaysControls(
                    session, title, state.paused, if (replay != null) replay.title else programme(state.channel), if (replay != null) null else progress(state.channel),
                    logo?.let { shown -> @Composable { shown(state.channel) } }, { isKeyboardOnControls = it }, m,
                    isUnderButton = playback is LivePlayback.Blocked || playback is LivePlayback.Failed,
                    tracks = tracks,
                )
            }
            touch.fullscreen || pictureAlone -> Box(modifier.fillMaxSize()) { picture(Modifier.fillMaxSize()) }
            listAlone && leavesNoRoomForThePicture(sizeClass) -> channelList(modifier.fillMaxSize())
            wide -> Row(modifier.fillMaxSize()) {
                Column(Modifier.weight(2f).fillMaxHeight()) {
                    picture(Modifier.fillMaxWidth().weight(1f))
                    Controls(session, title, state.paused, false, Modifier, logo?.let { shown -> @Composable { shown(state.channel) } }, programme(state.channel), tracks)
                }
                channelList(Modifier.weight(1f))
            }
            else -> Column(modifier.fillMaxSize()) {
                // Never higher than the room there is: turned, the window has its new size before its new layout, and the picture would stay above it.
                picture(Modifier.align(Alignment.CenterHorizontally).aspectRatio(16f / 9f))
                Controls(session, title, state.paused, false, Modifier, logo?.let { shown -> @Composable { shown(state.channel) } }, programme(state.channel), tracks)
                channelList(Modifier.weight(1f))
            }
        }
    }
}

/** A finger that slid did not touch: only one lifted where it came down does. The second click of a mouse in a row is [onDoubleClick]; the first one never waits for it. */
private suspend fun PointerInputScope.detectStillTouch(onDoubleClick: () -> Unit, onTouch: () -> Unit) {
    var last: PointerInputChange? = null
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val up = waitForUpOrCancellation() ?: return@awaitEachGesture
        if ((up.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
        up.consume()
        val before = last?.takeIf { up.type == PointerType.Mouse && down.uptimeMillis - it.uptimeMillis <= viewConfiguration.doubleTapTimeoutMillis }
        val isSecond = before != null && (up.position - before.position).getDistance() <= viewConfiguration.touchSlop
        last = up.takeUnless { isSecond }
        if (isSecond) onDoubleClick() else onTouch()
    }
}

@Composable
private fun <C : Any> Controls(
    session: LiveSession<C>, title: String, paused: Boolean, fullscreen: Boolean, modifier: Modifier,
    logo: (@Composable () -> Boolean)?, programme: String?, tracks: TracksMenu,
) {
    Column(modifier.fillMaxWidth().background(CadranColors.Banner.copy(alpha = 0.85f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        // The logo stands for the name: a channel shows both only when it has no logo to show.
        val named = @Composable { BasicText(title, style = text(16, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // As high with one as with the other: nothing moves when the logo comes.
        if (logo == null) named() else Box(Modifier.heightIn(min = LOGO_SIZE), contentAlignment = Alignment.CenterStart) { if (!logo()) named() }
        programme?.let { BasicText(it, style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Control(if (paused) Sign.PLAY else Sign.PAUSE, stringResource(if (paused) Res.string.live_play_action else Res.string.live_pause_action)) { session.togglePause() }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TracksControl(tracks)
                Control(if (fullscreen) Sign.LEAVE_FULLSCREEN else Sign.FULLSCREEN, stringResource(if (fullscreen) Res.string.live_leave_fullscreen else Res.string.live_fullscreen)) {
                    session.touched(if (fullscreen) Touch.LEAVE_FULLSCREEN else Touch.ENTER_FULLSCREEN)
                }
            }
        }
    }
}

/** A control the size of a finger, the word that names it said to the screen reader and the sign shown. */
@Composable
internal fun Control(sign: Sign, label: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { SignImage(sign, CadranColors.Text, 28.sp) }
}

/**
 * What the picture lacks says, over it: loading, reconnecting, paused, locked, or why it fails with what the viewer may do. [onChannels]
 * leads to the list where it is not on the screen; [switchedTo] is the source that just took the place of the one asked for.
 */
@Composable
internal fun <C : Any> Notice(playback: LivePlayback, session: LiveSession<C>, offersChoices: Boolean, pin: PinSource? = null, modifier: Modifier = Modifier, switchedTo: String? = null, onChannels: (() -> Unit)? = null) {
    val state by session.state.collectAsState()
    // What the PIN is asked for: that programme, and not the one that may have come since.
    var opening by remember(session) { mutableStateOf<LivePlayback.Blocked?>(null) }
    opening?.takeIf { offersChoices && it === playback }?.let { blocked ->
        pin?.let { PinSheet(it, onRight = { pass -> if (opening === blocked && session.playback.value === blocked) session.unlock(pass); opening = null }, onCancel = { opening = null }) }
    }
    Box(modifier.fillMaxSize().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
        when (playback) {
            // Paused before it played, as the app left it: nothing is asked for until the viewer resumes.
            LivePlayback.Loading -> Said(stringResource(if (state.paused) Res.string.live_paused else Res.string.live_loading))
            LivePlayback.Reconnecting -> Said(stringResource(Res.string.live_reconnecting))
            LivePlayback.Refreshing -> Said(stringResource(Res.string.live_refreshing))
            LivePlayback.Held -> Said(stringResource(Res.string.live_paused))
            LivePlayback.Playing -> switchedTo?.takeIf { !state.paused }?.let { SwitchSaid(it) }
            is LivePlayback.Blocked -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Said(stringResource(Res.string.live_blocked))
                Said(
                    when {
                        playback.isAwaited -> stringResource(Res.string.live_blocked_awaited)
                        else -> playback.age?.let { stringResource(Res.string.live_blocked_age, it) } ?: stringResource(Res.string.live_blocked_unrated)
                    },
                )
                if (offersChoices && pin != null) Action(stringResource(Res.string.live_blocked_action)) { opening = playback }
            }
            is LivePlayback.Failed -> missingPlayerText()?.let { Said(it) } ?: run {
                // Where the texts of the device are large, the buttons go on several lines, and what the picture has no room for is a scroll away.
                Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Said(stringResource(playback.cause.text()))
                    if (offersChoices) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (playback.offersLibVlc && ChannelEngines.isOffered()) Action(playWithLibVlc()) { session.playWithLibVlc() }
                        Action(stringResource(Res.string.data_retry)) { session.retry() }
                        // Where another connection is refused, another channel of the source would be too.
                        if (onChannels != null && !playback.cause.isLimitReached()) Action(stringResource(Res.string.search_channels), onChannels)
                    }
                }
            }
        }
    }
}

@Composable
private fun Said(text: String) = BasicText(text, style = text(15, CadranColors.Text, align = TextAlign.Center))

/** Over a picture that moves, at its top: it tells why it is another one, and hides little of it. */
@Composable
private fun BoxScope.SwitchSaid(to: String) = Box(
    Modifier.align(Alignment.TopCenter).background(CadranColors.Banner.copy(alpha = 0.85f), RoundedCornerShape(10.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
) { Said(stringResource(Res.string.live_switched, to)) }

@Composable
private fun Action(label: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).background(LocalUiAppColors.current.accent, RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 18.dp),
        contentAlignment = Alignment.Center,
    ) { BasicText(label, style = text(15, CadranColors.OnAccent, FontWeight.Bold)) }
}

@Composable
private fun <C : Any> ChannelList(channels: List<C>, current: C, name: (C) -> String, onTune: (C) -> Unit, modifier: Modifier) {
    if (channels.isEmpty()) {
        Box(modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { Said(stringResource(Res.string.live_no_channel)) }
        return
    }
    Column(modifier.fillMaxWidth()) {
        BasicText(stringResource(Res.string.live_channels_list), style = text(13, CadranColors.TextSecondary, FontWeight.Bold), modifier = Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp))
        LazyColumn(Modifier.fillMaxWidth()) {
            items(channels) { channel ->
                val on = channel == current
                Box(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).background(if (on) CadranColors.SurfaceActive else Color.Transparent)
                        .clickable(role = Role.Button) { onTune(channel) }.padding(horizontal = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { BasicText(name(channel), style = text(15, if (on) LocalUiAppColors.current.accent else CadranColors.Text, if (on) FontWeight.Bold else FontWeight.Normal), maxLines = 1) }
            }
        }
    }
}

@Composable
internal fun text(size: Int, color: Color, weight: FontWeight = FontWeight.Normal, align: TextAlign = TextAlign.Unspecified) =
    TextStyle(color = color, fontSize = size.sp, fontWeight = weight, textAlign = align, fontFamily = LocalUiAppFont.current)
