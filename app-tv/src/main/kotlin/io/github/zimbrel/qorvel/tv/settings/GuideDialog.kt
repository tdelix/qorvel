package io.github.zimbrel.qorvel.tv.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.ListItem
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.db.GuideOffer
import io.github.zimbrel.qorvel.core.epg.lookingLike
import io.github.zimbrel.qorvel.core.epg.named
import io.github.zimbrel.qorvel.core.overlay.GuideChannel
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.ask_cancel
import io.github.zimbrel.qorvel.resources.guide_choice_filter
import io.github.zimbrel.qorvel.resources.guide_choice_none
import io.github.zimbrel.qorvel.resources.guide_choice_original
import io.github.zimbrel.qorvel.resources.guide_choice_title
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.OK_KEYS
import io.github.zimbrel.qorvel.tv.ui.RemoteTextField
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemBorder
import io.github.zimbrel.qorvel.tv.ui.theme.cadranListItemColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/**
 * Chooses a channel of the guides for the one called [name]: those that look like it first, or those with the words that are typed.
 *
 * @param isChosen it has one already: null is then for what QorveL finds by itself.
 */
@Composable
internal fun GuideDialog(name: String, offers: suspend () -> List<GuideOffer>, isChosen: Boolean, onChoose: (GuideChannel?) -> Unit, onCancel: () -> Unit) {
    val all by produceState<List<GuideOffer>?>(null) { value = offers().let { read -> withContext(Dispatchers.Default) { read.lookingLike(name) } } }
    val typed = rememberTextFieldState()
    val text = typed.text.toString()
    val shown by produceState<List<GuideOffer>?>(null, all, text) { value = all?.let { read -> withContext(Dispatchers.Default) { read.named(text) } } }
    val field = remember { FocusRequester() }
    val first = remember { FocusRequester() }
    val cancel = remember { FocusRequester() }
    var isOnCancel by remember { mutableStateOf(false) }
    var wasOnCancel by remember { mutableStateOf(false) }
    var isOkDown by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    // At the top, for the on-screen keyboard not to cover it.
    CadranDialog(onCancel, Modifier.fillMaxSize().wrapContentSize(Alignment.TopCenter).padding(top = 24.dp, bottom = 12.dp).asking(stringResource(Res.string.guide_choice_title, name)), margin = 0.dp, closesOnLeft = false) {
        Text(stringResource(Res.string.guide_choice_title, name), style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val down = { (if (shown.isNullOrEmpty()) cancel else first).requestFocus() }
        RemoteTextField(
            typed, stringResource(Res.string.guide_choice_filter), onUp = { true }, onDown = down, onAction = { down() }, KeyboardOptions(imeAction = ImeAction.Search), Modifier.focusRequester(field),
        )
        val found = shown
        if (found?.isEmpty() == true) Text(stringResource(Res.string.guide_choice_none))
        if (!found.isNullOrEmpty()) {
            // Told apart by their guide where there are several.
            val hosts = remember(all) { all.orEmpty().mapTo(HashSet()) { it.channel.guideId }.size > 1 }
            LazyColumn(Modifier.heightIn(max = LIST_HEIGHT), list, contentPadding = PaddingValues(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(found, key = { _, it -> "${it.channel.guideId} ${it.channel.xmltvId}" }) { index, offer ->
                    ListItem(
                        selected = false,
                        onClick = { onChoose(offer.channel) },
                        headlineContent = { Text(offer.names.firstOrNull() ?: offer.channel.xmltvId, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(listOfNotNull(offer.channel.xmltvId, offer.host?.takeIf { hosts }).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = if (index == 0) Modifier.focusRequester(first).focusProperties { up = field } else Modifier,
                        colors = cadranListItemColors(),
                        border = cadranListItemBorder(),
                    )
                }
            }
        }
        if (isChosen) Button({ onChoose(null) }, colors = cadranButtonColors()) { Text(stringResource(Res.string.guide_choice_original)) }
        Button(onCancel, Modifier.focusRequester(cancel).onFocusChanged {
            isOnCancel = it.isFocused
            if (isOnCancel) wasOnCancel = true
        }.onPreviewKeyEvent { event ->
            if (event.key in OK_KEYS) isOkDown = event.type == KeyEventType.KeyDown
            false
        }, colors = cadranButtonColors()) { Text(stringResource(Res.string.ask_cancel)) }
        // On what is proposed, once it is there; until then, on what gives up, unless it goes to the text.
        LaunchedEffect(shown != null) {
            if (shown == null) {
                cancel.requestFocus()
                return@LaunchedEffect
            }
            withFrameNanos {}
            // Its release would choose the guide the remote goes to.
            snapshotFlow { isOkDown }.first { !it }
            // It went to the text meanwhile. Guides read before the window was there never let it on what gives up.
            if (wasOnCancel && !isOnCancel) return@LaunchedEffect
            (if (shown.isNullOrEmpty()) field else first).requestFocus()
        }
        LaunchedEffect(text) { list.scrollToItem(0) }
    }
}

private val LIST_HEIGHT = 230.dp
