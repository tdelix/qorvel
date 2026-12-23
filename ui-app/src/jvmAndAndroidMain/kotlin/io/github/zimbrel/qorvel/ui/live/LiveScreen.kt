package io.github.zimbrel.qorvel.ui.live

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
import io.github.zimbrel.qorvel.resources.live_next_channel
import io.github.zimbrel.qorvel.resources.live_no_channel
import io.github.zimbrel.qorvel.resources.live_pause_action
import io.github.zimbrel.qorvel.resources.live_paused
import io.github.zimbrel.qorvel.resources.live_play_action
import io.github.zimbrel.qorvel.resources.live_previous_channel
import io.github.zimbrel.qorvel.resources.live_reconnecting
import io.github.zimbrel.qorvel.tv.live.LivePlayback
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.HeightClass
import io.github.zimbrel.qorvel.ui.LOGO_SIZE
import io.github.zimbrel.qorvel.ui.LocalUiAppColors
import io.github.zimbrel.qorvel.ui.LocalUiAppFont
import io.github.zimbrel.qorvel.ui.Sign
import io.github.zimbrel.qorvel.ui.SignImage
import io.github.zimbrel.qorvel.ui.WidthClass
import io.github.zimbrel.qorvel.ui.WindowSizeClass
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import io.github.zimbrel.qorvel.ui.rememberWindowSizeClass
import kotlin.math.abs
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/** How long the controls stay over the picture once nothing touched them. */
private const val CONTROLS_STAY_MS = 4_000L

/** How far a finger goes along the picture, in dp, to make a swipe of it. */
private const val SWIPE_DP = 64

/**
 * The live screen: the picture, which [video] draws and is made once whatever the size of the window, the controls over it, what is
 * said of the channel when it does not play, and the channels of the group under it unless the picture fills the window. [name] is the
 * text of a channel. A tap shows or hides the controls, a swipe along the picture goes to the next channel or the previous one; the
 * system's Back goes to [LiveSession.touched] first.
 *
 * @param pin asks for the PIN of the profile, for what is above its age limit.
 * @param pictureAlone the window is the small one of the system, which no finger reaches inside: nothing but the picture and what is said of it.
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
    list: (@Composable (Modifier) -> Unit)? = null,
) {
    val state by session.state.collectAsState()
    val touch by session.touch.collectAsState()
    val playback by session.playback.collectAsState()
    // Taken away by itself, while it plays and fills the window; kept as long as a message asks for a touch.
    LaunchedEffect(touch.controls, state.channel, playback) {
        if (touch.controls && touch.fullscreen && playback == LivePlayback.Playing && !state.paused) {
            delay(CONTROLS_STAY_MS)
            session.touched(Touch.CONTROLS_TIMEOUT)
        }
    }
    // A phone on its side has no height left under the picture: the controls and the channels go beside it, as in a wide window.
    val wide = (sizeClass.width == WidthClass.EXPANDED || sizeClass.height == HeightClass.SHORT) && !touch.fullscreen
    val title = name(state.channel)
    val drawVideo by rememberUpdatedState(video)
    val alone by rememberUpdatedState(pictureAlone)
    val asks by rememberUpdatedState(pin)
    // Moved with the layout, never made again: the engine's surface is bound once, whatever the size or the turn of the window.
    val picture = remember(session) { movableContentOf { m: Modifier ->
        Box(m.background(Color.Black).swipes(session).pointerInput(session) { detectTapGestures { session.touched(Touch.TAP) } }) {
            drawVideo(Modifier.fillMaxSize())
            Notice(playback, session, offersChoices = !alone, asks)
            // Over the picture only where it fills the window: elsewhere they have their own line, which no message hides. Clear of a notch.
            if (touch.fullscreen && touch.controls && !alone) Controls(session, name(state.channel), state.paused, true, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)), logo?.let { shown -> @Composable { shown(state.channel) } }, programme(state.channel))
        }
    } }
    val channelList: @Composable (Modifier) -> Unit = list ?: { m -> ChannelList(channels, state.channel, name, session::tune, m) }
    when {
        touch.fullscreen || pictureAlone -> Box(modifier.fillMaxSize()) { picture(Modifier.fillMaxSize()) }
        wide -> Row(modifier.fillMaxSize()) {
            Column(Modifier.weight(2f).fillMaxHeight()) {
                picture(Modifier.fillMaxWidth().weight(1f))
                Controls(session, title, state.paused, false, Modifier, logo?.let { shown -> @Composable { shown(state.channel) } }, programme(state.channel))
            }
            channelList(Modifier.weight(1f))
        }
        else -> Column(modifier.fillMaxSize()) {
            picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Controls(session, title, state.paused, false, Modifier, logo?.let { shown -> @Composable { shown(state.channel) } }, programme(state.channel))
            channelList(Modifier.weight(1f))
        }
    }
}

private fun <C : Any> Modifier.swipes(session: LiveSession<C>): Modifier = pointerInput(session) {
    var travelled = 0f
    detectHorizontalDragGestures(
        onDragStart = { travelled = 0f },
        onDragEnd = {
            if (abs(travelled) >= SWIPE_DP * density) session.touched(if (travelled < 0) Touch.SWIPE_NEXT else Touch.SWIPE_PREVIOUS)
        },
    ) { _, amount -> travelled += amount }
}

@Composable
private fun <C : Any> Controls(
    session: LiveSession<C>, title: String, paused: Boolean, fullscreen: Boolean, modifier: Modifier,
    logo: (@Composable () -> Boolean)?, programme: String?,
) {
    Column(modifier.fillMaxWidth().background(CadranColors.Banner.copy(alpha = 0.85f)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        // The logo stands for the name: a channel shows both only when it has no logo to show.
        val named = @Composable { BasicText(title, style = text(16, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // As high with one as with the other: nothing moves when the logo comes.
        if (logo == null) named() else Box(Modifier.heightIn(min = LOGO_SIZE), contentAlignment = Alignment.CenterStart) { if (!logo()) named() }
        programme?.let { BasicText(it, style = text(13, CadranColors.TextSecondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Control(Sign.PREVIOUS, stringResource(Res.string.live_previous_channel)) { session.zap(forward = false) }
            Control(if (paused) Sign.PLAY else Sign.PAUSE, stringResource(if (paused) Res.string.live_play_action else Res.string.live_pause_action)) { session.togglePause() }
            Control(Sign.NEXT, stringResource(Res.string.live_next_channel)) { session.zap(forward = true) }
            Control(if (fullscreen) Sign.LEAVE_FULLSCREEN else Sign.FULLSCREEN, stringResource(if (fullscreen) Res.string.live_leave_fullscreen else Res.string.live_fullscreen)) {
                session.touched(if (fullscreen) Touch.LEAVE_FULLSCREEN else Touch.ENTER_FULLSCREEN)
            }
        }
    }
}

/** A control the size of a finger, the word that names it said to the screen reader and the sign shown. */
@Composable
private fun Control(sign: Sign, label: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { SignImage(sign, CadranColors.Text, 28.sp) }
}

/** What the picture lacks says, over it: loading, reconnecting, paused, locked, or why it fails with what the viewer may do. */
@Composable
internal fun <C : Any> Notice(playback: LivePlayback, session: LiveSession<C>, offersChoices: Boolean, pin: PinSource? = null) {
    // What the PIN is asked for: that programme, and not the one that may have come since.
    var opening by remember(session) { mutableStateOf<LivePlayback.Blocked?>(null) }
    println("DBG notice ${opening?.hashCode()} play ${playback.hashCode()} s ${session.hashCode()} $offersChoices")
    opening?.takeIf { offersChoices && it === playback }?.let { blocked ->
        pin?.let { PinSheet(it, onRight = { pass -> if (opening === blocked && session.playback.value === blocked) session.unlock(pass); opening = null }, onCancel = { opening = null }) }
    }
    Box(Modifier.fillMaxSize().padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
        when (playback) {
            LivePlayback.Loading -> Said(stringResource(Res.string.live_loading))
            LivePlayback.Reconnecting -> Said(stringResource(Res.string.live_reconnecting))
            LivePlayback.Held -> Said(stringResource(Res.string.live_paused))
            LivePlayback.Playing -> Unit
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
            is LivePlayback.Failed -> {
                val choices = playback.cause.choices()
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Said(stringResource(playback.cause.text()))
                    if (offersChoices) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (choices.retry) Action(stringResource(Res.string.data_retry)) { session.retry() }
                        if (choices.next) Action(stringResource(Res.string.live_next_channel)) { session.zap(forward = true) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Said(text: String) = BasicText(text, style = text(15, CadranColors.Text, align = TextAlign.Center))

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
