package io.github.zimbrel.qorvel.tv.profiles

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.profile.NobodyInUse
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_gone
import io.github.zimbrel.qorvel.resources.profiles_gone_help
import io.github.zimbrel.qorvel.resources.profiles_gone_new_adult
import io.github.zimbrel.qorvel.resources.profiles_not_changed
import io.github.zimbrel.qorvel.resources.who_help
import io.github.zimbrel.qorvel.resources.who_pin
import io.github.zimbrel.qorvel.resources.who_title
import io.github.zimbrel.qorvel.tv.AppGraph
import io.github.zimbrel.qorvel.tv.QuitDialog
import io.github.zimbrel.qorvel.tv.channels.Brand
import io.github.zimbrel.qorvel.tv.ui.DialogLook
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.UnderTitle
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Who watches, in the place of the screens until it is answered: none of them is there, so nothing plays nor is asked of a provider. */
@Composable
internal fun WhoWatchesScreen(graph: AppGraph, onQuit: () -> Unit) {
    val nobody = graph.nobody.collectAsState().value
    val current = graph.profile.collectAsState().value
    if (current == null && nobody == null) return
    val profiles by remember(graph) { graph.profiles() }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var isChanging by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    var isQuitting by remember { mutableStateOf(false) }
    // Whoever comes back to the app finds it as it was before the question.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { isQuitting = false }
    fun use(id: String, pass: PinPass?) {
        if (isChanging) return
        if (id == current?.id) return graph.who.answered()
        isChanging = true
        hasFailed = false
        scope.launch {
            if (graph.useProfile(id, pass).await()) graph.who.answered() else hasFailed = true
            isChanging = false
        }
    }
    // By the way out of a forgotten PIN.
    LaunchedEffect(graph) { graph.left.collect { use(it.id, it.pass) } }
    WhoWatches(current, profiles, graph::pin, ::use, hasFailed, nobody, onLeave = { isQuitting = true })
    if (isQuitting) QuitDialog(onQuit, onCancel = { isQuitting = false })
}

/**
 * @param current null when there is [nobody], who is told why it is asked: no profile is kept by Back then, which is [onLeave].
 * @param onUse who watches was told, with the PIN that it asks for; [current] too, whose PIN is not spared by Back.
 */
@Composable
internal fun WhoWatches(
    current: ViewerProfile?,
    profiles: List<ViewerProfile>,
    pin: (profileId: String) -> PinSource,
    onUse: (id: String, pass: PinPass?) -> Unit,
    hasFailed: Boolean = false,
    nobody: NobodyInUse? = null,
    onLeave: () -> Unit = {},
) {
    var unlocking by remember { mutableStateOf<Unlocking?>(null) }
    // Whoever comes back to the app may be the child: no PIN is left in its field, and none that is still looked at opens anything.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { unlocking = null }
    val choose = { profile: ViewerProfile ->
        val asked = pinToWatch(profile, current, profiles)
        if (asked == null) onUse(profile.id, null) else unlocking = Unlocking(profile.id, asked)
    }
    BackHandler { if (current == null) onLeave() else choose(current) }
    WithBoundedText {
        Box(Modifier.fillMaxSize()) {
            Brand(Modifier.padding(start = ScreenBand.BRAND_START, top = 22.dp))
            // Many of them have more of the screen, under the name of the app.
            val top = if (profiles.size > FEW) 60.dp else 104.dp
            Column(Modifier.align(Alignment.TopCenter).padding(top = top, bottom = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val title = if (nobody == null) Res.string.who_title else Res.string.profiles_gone
                Text(stringResource(title), Modifier.padding(horizontal = 20.dp).semantics { heading() }, style = cadranTitle(28.sp), textAlign = TextAlign.Center)
                nobody?.newAdult?.let { Text(stringResource(Res.string.profiles_gone_new_adult, profileDisplayName(it.name)), Modifier.padding(horizontal = 20.dp).padding(top = 8.dp), textAlign = TextAlign.Center) }
                if (hasFailed) {
                    Text(stringResource(Res.string.profiles_not_changed), Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Assertive }, color = MaterialTheme.colorScheme.error)
                }
                Box(Modifier.width(DialogLook.CARDS.width + DialogLook.CARDS.margin * 2)) {
                    UnderTitle(Modifier.padding(top = 6.dp), DialogLook.CARDS) {
                        profiles.forEachIndexed { index, profile ->
                            key(profile.id) {
                                val focus = remember { FocusRequester() }
                                val isCurrent = profile.id == current?.id
                                val about = listOfNotNull(profileAbout(profile, isCurrent = false), stringResource(Res.string.who_pin).takeIf { pinToWatch(profile, current, profiles) != null })
                                ProfileCard(profile, isCurrent, about.joinToString(" · ").takeIf { it.isNotEmpty() }, onClick = { choose(profile) }, Modifier.focusRequester(focus))
                                if (isCurrent || (current == null && index == 0)) LaunchedEffect(Unit) { focus.requestFocus() }
                            }
                        }
                    }
                }
            }
            Text(
                if (current == null) stringResource(Res.string.profiles_gone_help) else stringResource(Res.string.who_help, profileDisplayName(current.name)),
                Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp).padding(bottom = 22.dp),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
    unlocking?.let { at ->
        key(at) {
            PinDialog(
                remember { pin(at.asked.id) },
                onRight = {
                    if (unlocking === at) {
                        unlocking = null
                        onUse(at.wanted, it)
                    }
                },
                onCancel = { unlocking = null },
                whose = at.asked.takeIf { it.id != current?.id }?.let { profileDisplayName(it.name) },
            )
        }
    }
}

/** As many cards as fit under the title without more room. */
private const val FEW = 4
