package io.github.zimbrel.qorvel.tv.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import io.github.zimbrel.qorvel.tv.channels.ListNotice
import io.github.zimbrel.qorvel.tv.ui.LocalLineKeys
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.rememberLineKeys
import io.github.zimbrel.qorvel.tv.ui.rememberStepBack

/**
 * The lines of [items] over the settings, one of which the remote is on: [onOk] is for that one, once OK is let go, and the remote goes on to the
 * next when it leaves.
 *
 * @param id what stays of an item when the rest of it changes.
 * @param onMove an arrow left the remote on that item, the same one at either end.
 * @param spoken what to read aloud of them, the remote being on the line of that index.
 * @param content draws them in the same way.
 */
@Composable
internal fun <T : Any> SettingPanel(
    items: List<T>,
    id: (T) -> Any,
    notice: ListNotice,
    onOk: (T) -> Unit,
    onClose: () -> Unit,
    spoken: @Composable (selected: Int) -> String,
    onMove: (T?) -> Unit = {},
    content: @Composable (selected: Int) -> Unit,
) {
    val shown by rememberUpdatedState(items)
    var place by remember { mutableStateOf(Place(null, 0)) }
    fun Place.index() = shown.indexOfFirst { id(it) == item }.takeIf { it >= 0 } ?: index.coerceIn(0, shown.lastIndex.coerceAtLeast(0))
    fun move(by: Int) {
        val index = (place.index() + by).coerceIn(0, shown.lastIndex.coerceAtLeast(0))
        place = Place(shown.getOrNull(index)?.let(id), index)
    }
    fun step(by: Int) {
        move(by)
        onMove(shown.getOrNull(place.index()))
    }
    // The key pressed here: one pressed before is not for the panel, and a question must not open under a key still down, whose release would answer it.
    var okDown by remember { mutableStateOf<Key?>(null) }
    BackHandler(onBack = onClose)
    val stepBack = rememberStepBack(onClose)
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
                    when (event.key) {
                        Key.DirectionUp -> step(-1)
                        Key.DirectionDown -> step(1)
                        in OK_KEYS -> if (event.nativeKeyEvent.repeatCount == 0) okDown = event.key
                    }
                } else if (event.type == KeyEventType.KeyUp && event.key == okDown) {
                    okDown = null
                    if (!event.nativeKeyEvent.isCanceled) {
                        move(0)
                        shown.getOrNull(place.index())?.let(onOk)
                    }
                }
                true
            }
            .focusRequester(focus)
            .focusable(),
    ) {
        val selected = place.index()
        val text = spoken(selected)
        Spacer(Modifier.size(1.dp).semantics { liveRegion = LiveRegionMode.Polite; contentDescription = text })
        val keys = rememberLineKeys(
            onOk = {
                notice.hide()
                move(0)
                shown.getOrNull(place.index())?.let(onOk)
            },
            onStep = ::step,
        )
        CompositionLocalProvider(LocalLineKeys provides keys) { content(selected) }
    }
}

/** The [item] the remote is on, and the line it takes the place of once it is gone. */
private class Place(val item: Any?, val index: Int)

internal val KEYS = OK_KEYS + setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight)
