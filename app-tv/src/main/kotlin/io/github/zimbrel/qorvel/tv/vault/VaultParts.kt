package io.github.zimbrel.qorvel.tv.vault

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Build
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isSensitiveData
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.remote.RemoteAction
import io.github.zimbrel.qorvel.core.remote.RemoteContext
import io.github.zimbrel.qorvel.core.vault.wordsStartingWith
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.vault_leave_go
import io.github.zimbrel.qorvel.resources.vault_leave_stay
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.live.backgroundAround
import io.github.zimbrel.qorvel.tv.remote.RemoteBack
import io.github.zimbrel.qorvel.tv.remote.rememberGestureDetector
import io.github.zimbrel.qorvel.tv.remote.remoteKeys
import io.github.zimbrel.qorvel.tv.startup.drawTicks
import io.github.zimbrel.qorvel.tv.ui.LocalStepBack
import io.github.zimbrel.qorvel.tv.ui.rememberStepBackPast
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What every screen of the vault stands in. [onBack] is for Back, and for the arrow to the start with nothing left on that side. There is no [content]
 * where Android cannot be asked to keep it out of the pictures of the screen.
 */
@Composable
internal fun VaultFrame(onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val isHidden = isHiddenFromScreenshots()
    val currentBack by rememberUpdatedState(onBack)
    val detector = rememberGestureDetector { action, _ -> if (action == RemoteAction.GO_BACK) currentBack() }
    RemoteBack(RemoteContext.BROWSE, detector)
    val stepBack = rememberStepBackPast(onBack)
    Box(modifier.fillMaxSize().backgroundAround(null).testTag(VAULT_TAG).remoteKeys(RemoteContext.BROWSE, detector).onKeyEvent(stepBack::onKey)) {
        Brand(Modifier.padding(start = 32.dp, top = 22.dp))
        if (isHidden) CompositionLocalProvider(LocalStepBack provides stepBack) { WithBoundedText { content() } }
    }
}

/** Has Android refuse to copy the picture of the window as long as this is shown; false when there is no window to ask it of. */
@Composable
private fun isHiddenFromScreenshots(): Boolean {
    val window = LocalActivity.current?.window ?: return false
    DisposableEffect(window) {
        val wasHidden = window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { if (!wasHidden) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    return true
}

/**
 * The start of a word, [letters], and what goes on with it. It is typed on the letters of the screen, not on the keyboard of the device: that one may be
 * anybody's, learn what is typed and send it.
 *
 * The remote goes by itself to the only word left, but where the screen is read: it would be said out loud, unasked.
 *
 * @param turn changes with the word that is asked for: the remote is on the first letter then.
 */
@Composable
internal fun WordKeys(letters: String, turn: Any, onType: (Char) -> Unit, onChoose: (String) -> Unit) {
    val first = remember { FocusRequester() }
    val only = remember { FocusRequester() }
    val found = remember(letters) { wordsStartingWith(letters) }
    val isReadAloud = rememberIsReadAloud()
    // They may be back with letters already typed, once whoever was asked whether to leave goes on.
    LaunchedEffect(first) { first.requestFocus() }
    // What was found goes with the letters, and would take the remote with it.
    LaunchedEffect(turn, letters.isEmpty()) { if (letters.isEmpty()) first.requestFocus() }
    LaunchedEffect(found) { if (found.size == 1 && !isReadAloud) only.requestFocus() }

    Text(
        letters.ifEmpty { NOTHING_TYPED }, Modifier.secret(),
        color = if (letters.isEmpty()) CadranColors.TextSecondary else CadranColors.Text, style = cadranTitle(30.sp),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ('a'..'z').chunked(LETTERS_IN_A_ROW).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { letter -> Letter(letter, letters, { onType(letter) }, if (letter == 'a') Modifier.focusRequester(first) else Modifier) }
            }
        }
    }
    // Room for them from the start, for what is under them to stay in place.
    Row(Modifier.heightIn(min = 40.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        found.take(SUGGESTED).forEachIndexed { index, word ->
            Button({ onChoose(word) }, (if (index == 0) Modifier.focusRequester(only) else Modifier).secret(), contentPadding = TIGHT, colors = cadranButtonColors()) {
                Text(word, Modifier.secret(), maxLines = 1)
            }
        }
    }
}

/** Pale when no word goes on with it. It stays in reach of the remote then: the way from one letter to another never changes. */
@Composable
private fun Letter(letter: Char, before: String, onType: () -> Unit, modifier: Modifier) {
    val leadsOn = remember(before) { wordsStartingWith(before + letter).isNotEmpty() }
    Button(onType, modifier.size(LETTER_WIDTH, LETTER_HEIGHT).secret(), contentPadding = PaddingValues(0.dp), colors = cadranButtonColors()) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { Text(letter.uppercase(), Modifier.alpha(if (leadsOn) 1f else 0.35f).secret(), style = cadranText(15.sp)) }
    }
}

/** [content] next to the dial, which has the number of a word in its middle and one tick for each of the 24. */
@Composable
internal fun BesideDial(place: Int, isLit: (place: Int) -> Boolean, content: @Composable ColumnScope.() -> Unit) {
    Row(Modifier.padding(start = 64.dp, top = 70.dp, end = 24.dp), horizontalArrangement = Arrangement.spacedBy(40.dp)) {
        // Told by the texts beside it.
        Box(Modifier.padding(top = 40.dp).size(220.dp).drawBehind { drawTicks { isLit(it + 1) } }.clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            Text("$place", color = CadranColors.Text, style = cadranTitle(44.sp))
        }
        Lines(Modifier.fillMaxHeight().widthIn(max = 560.dp), content = content)
    }
}

@Composable
internal fun Lines(modifier: Modifier, scroll: ScrollState = rememberScrollState(), content: @Composable ColumnScope.() -> Unit) =
    Column(modifier.verticalScroll(scroll).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)

/**
 * Asks before words are lost: [about] says what becomes of them. In their place, and not in a window of its own: the screen goes on being hidden from
 * screenshots, and shows none of them.
 */
@Composable
internal fun Leaving(ask: StringResource, about: StringResource, onStay: () -> Unit, onLeave: () -> Unit) =
    Lines(Modifier.padding(start = 235.dp, top = 150.dp).widthIn(max = 520.dp)) {
        Text(stringResource(ask), Modifier.said(), color = CadranColors.Text, style = cadranTitle(30.sp))
        Text(stringResource(about), Modifier.said(), color = CadranColors.TextSecondary, style = cadranText(15.sp))
        Buttons {
            Button(onStay, Modifier.focusedFirst(), colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_leave_stay)) }
            Button(onLeave, colors = cadranButtonColors()) { Text(stringResource(Res.string.vault_leave_go)) }
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Buttons(content: @Composable RowScope.() -> Unit) =
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
internal fun Help(text: String, size: Int = 15) = Text(text, color = CadranColors.TextSecondary, style = cadranText(size.sp))

internal fun Modifier.said() = semantics { liveRegion = LiveRegionMode.Polite }

/** From Android 14 on, only the services made for whoever cannot see are given it; before, any service that is on may read it. */
internal fun Modifier.secret() = semantics { isSensitiveData = true }

/** Whether something on the device speaks what is on the screen, now. */
@Composable
internal fun rememberIsReadAloud(): Boolean {
    val context = LocalContext.current
    val services = remember(context) { context.getSystemService(AccessibilityManager::class.java) } ?: return false
    var isReadAloud by remember(services) { mutableStateOf(services.speaks()) }
    DisposableEffect(services) {
        val onChange = AccessibilityManager.AccessibilityStateChangeListener { isReadAloud = services.speaks() }
        services.addAccessibilityStateChangeListener(onChange)
        // One more among those that are on already is told of from Android 13 on.
        val stopServices = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) services.onServicesChange { isReadAloud = services.speaks() } else null
        // It may have changed since it was read.
        isReadAloud = services.speaks()
        onDispose {
            services.removeAccessibilityStateChangeListener(onChange)
            stopServices?.invoke()
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { isReadAloud = services.speaks() }
    return isReadAloud
}

private fun AccessibilityManager.speaks() = isEnabled && getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_SPOKEN).isNotEmpty()

/** Calls [act] at each change of the services that are on, until what is returned is called. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun AccessibilityManager.onServicesChange(act: () -> Unit): () -> Unit {
    val listener = AccessibilityManager.AccessibilityServicesStateChangeListener { act() }
    addAccessibilityServicesStateChangeListener(listener)
    return { removeAccessibilityServicesStateChangeListener(listener) }
}

/** Has the remote as it comes, and as [key] changes. */
@Composable
internal fun Modifier.focusedFirst(key: Any? = null): Modifier {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus, key) { focus.requestFocus() }
    return focusRequester(focus)
}

private const val NOTHING_TYPED = "…"
private const val LETTERS_IN_A_ROW = 9
private const val SUGGESTED = 5
private val LETTER_WIDTH = 46.dp
private val LETTER_HEIGHT = 34.dp
private val TIGHT = PaddingValues(horizontal = 14.dp, vertical = 8.dp)

internal const val VAULT_TAG = "vault"
