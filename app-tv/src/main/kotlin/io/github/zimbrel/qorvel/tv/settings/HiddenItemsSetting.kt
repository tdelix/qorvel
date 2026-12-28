package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.HiddenItem
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.organize_gone_deleted
import io.github.zimbrel.qorvel.resources.organize_shown_again
import io.github.zimbrel.qorvel.tv.channels.ChannelListKey
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.channels.Said
import io.github.zimbrel.qorvel.tv.organize.HiddenItemsPanel
import io.github.zimbrel.qorvel.tv.organize.HiddenItemsStep
import io.github.zimbrel.qorvel.tv.organize.ListOrganizer
import io.github.zimbrel.qorvel.tv.organize.OrganizeGesture
import io.github.zimbrel.qorvel.tv.organize.OrganizeMode
import io.github.zimbrel.qorvel.tv.organize.answer
import io.github.zimbrel.qorvel.tv.organize.shown
import io.github.zimbrel.qorvel.tv.organize.shownAgain
import io.github.zimbrel.qorvel.tv.organize.spoken
import io.github.zimbrel.qorvel.tv.organize.step
import io.github.zimbrel.qorvel.tv.organize.title
import io.github.zimbrel.qorvel.tv.remote.DefaultMapping
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack
import kotlin.math.abs

/**
 * What the profile hid, over the settings, as over the list, [mode] being where the keys left it: OK shows the selected one again, or ticks
 * several of them from a long one. From a child's profile the PIN is asked for once.
 */
@Composable
internal fun HiddenItemsSetting(
    hidden: List<HiddenItem>, mode: () -> OrganizeMode.HiddenItems, onKeys: (OrganizeMode.HiddenItems) -> Unit,
    organizer: ListOrganizer, level: RenderLevel, heightScale: Float, notice: ListNotice, onClose: () -> Unit, modifier: Modifier,
) {
    val write = rememberGestures(organizer, notice)
    val items by rememberUpdatedState(hidden)
    fun take(step: HiddenItemsStep) {
        onKeys(step.mode ?: return onClose())
        when (val gesture = step.gesture) {
            is OrganizeGesture.Show -> items.firstOrNull { it.item == gesture.item }?.let { item ->
                write(gesture, Said(if (item.isGone) Res.string.organize_gone_deleted else Res.string.organize_shown_again) { listOf(item.title()) })
            }
            is OrganizeGesture.ShowAll -> write(gesture, shownAgain(gesture.items.size))
            else -> Unit
        }
    }
    fun press(key: ChannelListKey) = take(mode().step(items.map { it.item }, key))
    BackHandler { press(ChannelListKey.BACK) }
    val stepBack = rememberStepBack({ press(ChannelListKey.BACK) })
    // What the keys do here is fixed, as in the rest of the settings.
    val detector = rememberGestureDetector(DefaultMapping) { action, _ -> OF_OK[action]?.let(::press) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    Box(
        Modifier
            .fillMaxSize()
            // All of them: what is under it is not to be reached meanwhile.
            .onKeyEvent { event ->
                if (event.key !in KEYS) return@onKeyEvent false
                stepBack.onKey(event)
                if (event.type == KeyEventType.KeyDown) {
                    notice.hide()
                    ARROWS[event.key]?.let(::press)
                }
                if (event.key in OK_KEYS) detector.onKeyEvent(RemoteContext.LIVE_CHANNELS, event.nativeKeyEvent)
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        val shown = mode().shown(hidden)
        val text = shown.spoken()
        Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })
        val keys = rememberLineKeys(
            onOk = { notice.hide(); press(ChannelListKey.OK) }, onHeld = { notice.hide(); press(ChannelListKey.MENU) },
            onStep = { by -> repeat(abs(by)) { press(if (by < 0) ChannelListKey.UP else ChannelListKey.DOWN) } },
        )
        CompositionLocalProvider(LocalLineKeys provides keys) {
            HiddenItemsPanel(shown, level, heightScale, onAnswer = { yes -> take(mode().answer(items.map { it.item }, yes)) }, modifier.width(440.dp))
        }
    }
}

private val ARROWS = mapOf(Key.DirectionUp to ChannelListKey.UP, Key.DirectionDown to ChannelListKey.DOWN)

/** What OK does, short or long, as on the list. */
private val OF_OK = mapOf(RemoteAction.PLAY_CHANNEL to ChannelListKey.OK, RemoteAction.MENU to ChannelListKey.MENU)
