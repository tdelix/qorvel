package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.NobodyInUse
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_gone
import io.github.zimbrel.qorvel.resources.profiles_gone_new_adult
import io.github.zimbrel.qorvel.resources.who_pin
import io.github.zimbrel.qorvel.resources.who_title
import io.github.zimbrel.qorvel.tv.profiles.ForgottenPin
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.pinToWatch
import io.github.zimbrel.qorvel.tv.profiles.profileAbout
import io.github.zimbrel.qorvel.tv.settings.SettingEnd
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Whether the app asks who watches, null until it is read, and how that is changed: from a child's profile, [pin] is asked for. */
class WhoSettings(val isOn: StateFlow<Boolean?>, val change: (isOn: Boolean, pass: PinPass?) -> Deferred<SettingEnd>, val pin: PinSource? = null)

/** Who watches, in the place of the screens until it is answered, which [onAnswered] is told: none of them is there, so nothing plays nor is asked of a provider. */
@Composable
fun WhoWatchesScreen(viewers: Viewers, onAnswered: () -> Unit, modifier: Modifier = Modifier) {
    val nobody = viewers.nobody.collectAsState().value
    val current = viewers.current.collectAsState().value?.profile
    if (current == null && nobody == null) return
    val profiles by remember(viewers) { viewers.all }.collectAsState(emptyList())
    val scope = rememberCoroutineScope()
    var isChanging by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    var unlocking by remember { mutableStateOf<Unlocking?>(null) }
    fun use(id: String, pass: PinPass?) {
        unlocking = null
        if (isChanging) return
        if (id == current?.id) return onAnswered()
        isChanging = true
        hasFailed = false
        scope.launch {
            if (viewers.use(id, pass).await()) onAnswered() else hasFailed = true
            isChanging = false
        }
    }
    fun choose(profile: ViewerProfile) {
        val asked = pinToWatch(profile, current, profiles)
        if (asked == null) use(profile.id, null) else unlocking = Unlocking(profile.id, asked)
    }
    // The one in use is kept, its PIN given all the same; without any, the app is left.
    BackStep(isOpen = current != null) { current?.let(::choose) }
    WhoWatchesPanel(current, profiles, hasFailed, ::choose, modifier, nobody)
    unlocking?.let { at ->
        key(at) {
            PinSheet(
                remember {
                    val its = viewers.pin(at.asked.id)
                    // The way out of a forgotten PIN is an answer too.
                    PinSource(its.attempt, its.waitLeft, its.forgotten?.let { ForgottenPin(it.way, it.words) { id, pass -> use(id, pass) } })
                },
                onRight = { if (unlocking === at) use(at.wanted, it) },
                onCancel = { if (unlocking === at) unlocking = null },
                whose = at.asked.takeIf { it.id != current?.id }?.let { profileDisplayName(it.name) },
            )
        }
    }
}

@Composable
internal fun WhoWatchesPanel(
    current: ViewerProfile?,
    profiles: List<ViewerProfile>,
    hasFailed: Boolean,
    onChoose: (ViewerProfile) -> Unit,
    modifier: Modifier = Modifier,
    nobody: NobodyInUse? = null,
) =
    Box(modifier.fillMaxSize().background(LocalUiAppColors.current.background)) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().heightIn(min = 32.dp), Alignment.CenterStart) { Brand() }
            // On a phone held sideways, the cards come first.
            val top = if (rememberWindowSizeClass().height == HeightClass.SHORT) 0.dp else 40.dp
            Column(Modifier.padding(top = top).widthIn(max = 420.dp).fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
                BasicText(stringResource(if (nobody == null) Res.string.who_title else Res.string.profiles_gone), Modifier.padding(bottom = 10.dp).semantics { heading() }, style = text(24, CadranColors.Text, FontWeight.ExtraBold, TextAlign.Center))
                nobody?.newAdult?.let { BasicText(stringResource(Res.string.profiles_gone_new_adult, profileDisplayName(it.name)), Modifier.padding(bottom = 10.dp), style = text(14, CadranColors.TextSecondary, align = TextAlign.Center)) }
                if (hasFailed) ProfileNotChanged()
                profiles.forEach { profile ->
                    val about = listOfNotNull(profileAbout(profile, isCurrent = false), stringResource(Res.string.who_pin).takeIf { pinToWatch(profile, current, profiles) != null })
                    key(profile.id) { ProfileCard(profile, isCurrent = profile.id == current?.id, about.joinToString(" · ").takeIf { it.isNotEmpty() }) { onChoose(profile) } }
                }
            }
        }
    }
