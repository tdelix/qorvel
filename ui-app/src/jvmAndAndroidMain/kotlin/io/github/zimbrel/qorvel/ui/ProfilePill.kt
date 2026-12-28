package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.brand_name
import io.github.zimbrel.qorvel.resources.brand_sign
import io.github.zimbrel.qorvel.resources.profiles_manage
import io.github.zimbrel.qorvel.resources.profiles_not_changed
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.resources.rail_profile
import io.github.zimbrel.qorvel.tv.profiles.PinSource
import io.github.zimbrel.qorvel.tv.profiles.Wanted
import io.github.zimbrel.qorvel.tv.profiles.pinToAsk
import io.github.zimbrel.qorvel.tv.profiles.profileAbout
import io.github.zimbrel.qorvel.tv.profiles.profileInitial
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.profiles.ERROR
import io.github.zimbrel.qorvel.ui.profiles.PinSheet
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The profile in use and those to go to from any screen; [onManage] leads to what is done with them. */
class ProfileSwitch internal constructor(
    internal val current: ViewerProfile,
    internal val profiles: List<ViewerProfile>,
    internal val pin: (id: String) -> PinSource,
    internal val use: (id: String, pass: PinPass?) -> Deferred<Boolean>,
    internal val onManage: () -> Unit,
)

/** Null as long as there is no other profile to go to. */
@Composable
fun rememberProfileSwitch(viewers: Viewers, onManage: () -> Unit): ProfileSwitch? {
    val current = viewers.current.collectAsState().value?.profile
    val profiles by remember(viewers) { viewers.all }.collectAsState(emptyList())
    val manage by rememberUpdatedState(onManage)
    return remember(viewers, current, profiles) {
        if (current == null || profiles.size < 2) null else ProfileSwitch(current, profiles, viewers::pin, viewers::use) { manage() }
    }
}

/** The top of a phone held upright: the name of the app, and the profile in use at its end. */
@Composable
internal fun ProfileBar(name: String, onOpen: () -> Unit) = Row(
    Modifier.fillMaxWidth().heightIn(min = 48.dp).background(CadranColors.Surface).padding(start = 16.dp, end = 8.dp),
    Arrangement.SpaceBetween, Alignment.CenterVertically,
) {
    Brand()
    val spoken = "${stringResource(Res.string.rail_profile)}, $name"
    // What is touched is higher than what shows.
    Box(
        Modifier.padding(start = 16.dp).weight(1f, fill = false).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = spoken },
        Alignment.Center,
    ) {
        Row(
            Modifier.heightIn(min = 36.dp).background(CadranColors.SurfaceActive, CircleShape).border(1.dp, CadranColors.HairlineStrong, CircleShape).padding(start = 5.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            ProfileRound(name, ROUND, isLit = true)
            BasicText(name, Modifier.weight(1f, fill = false).clearAndSetSemantics {}, style = text(14, CadranColors.Text, FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            OpenSign()
        }
    }
}

/** The same at the head of the menu on the side, as narrow as its names: the round over the name. */
@Composable
internal fun ProfileHead(name: String, onOpen: () -> Unit) {
    val spoken = "${stringResource(Res.string.rail_profile)}, $name"
    Box(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = spoken }.padding(4.dp), Alignment.Center) {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally) {
            Row(Modifier.background(CadranColors.SurfaceActive, CircleShape).border(1.dp, CadranColors.HairlineStrong, CircleShape).padding(start = 3.dp, end = 8.dp, top = 3.dp, bottom = 3.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                ProfileRound(name, ROUND - 2.dp, isLit = true)
                OpenSign()
            }
            BasicText(name, Modifier.clearAndSetSemantics {}, style = text(12, CadranColors.Text, FontWeight.Bold, TextAlign.Center), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * Who watches, over the screens: a touch on a card uses it, on the one in use closes. From a child's profile its PIN is asked for first. The
 * screens are made again for another profile, and this goes with them. [below] is left above it, for what opened it to be seen.
 */
@Composable
internal fun ProfileSheet(switch: ProfileSwitch, onClose: () -> Unit, below: Dp = 0.dp) {
    var unlocking by remember { mutableStateOf<Unlocking?>(null) }
    var isChanging by remember { mutableStateOf(false) }
    var hasFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    OnDeparture(onClose)
    fun use(id: String, pass: PinPass?) {
        unlocking = null
        if (isChanging) return
        isChanging = true
        hasFailed = false
        scope.launch {
            if (switch.use(id, pass).await()) onClose() else hasFailed = true
            isChanging = false
        }
    }
    unlocking?.let { at ->
        return key(at) { PinSheet(remember { switch.pin(at.asked.id) }, onRight = { if (unlocking === at) use(at.wanted, it) }, onCancel = { if (unlocking === at) unlocking = null }) }
    }
    Sheet(onClose) {
        ProfilePanel(
            switch, hasFailed,
            onChoose = { profile ->
                val asked = pinToAsk(Wanted.Use(profile.id), switch.current, switch.profiles)
                if (profile.id == switch.current.id) onClose() else if (asked == null) use(profile.id, null) else unlocking = Unlocking(profile.id, asked)
            },
            onManage = { onClose(); switch.onManage() },
            Modifier.padding(top = below).then(it),
        )
    }
}

/** The PIN of [asked] is given before [wanted] is used. */
internal class Unlocking(val wanted: String, val asked: ViewerProfile)

@Composable
internal fun ProfilePanel(switch: ProfileSwitch, hasFailed: Boolean, onChoose: (ViewerProfile) -> Unit, onManage: () -> Unit, modifier: Modifier = Modifier) =
    SheetPanel(stringResource(Res.string.profiles_title), modifier) {
        if (hasFailed) ProfileNotChanged()
        switch.profiles.forEach { profile ->
            val isCurrent = profile.id == switch.current.id
            key(profile.id) { ProfileCard(profile, isCurrent, profileAbout(profile, isCurrent)) { onChoose(profile) } }
        }
        GuideButton(stringResource(Res.string.profiles_manage), isMain = false, onManage)
    }

@Composable
internal fun ProfileNotChanged() =
    BasicText(stringResource(Res.string.profiles_not_changed), style = text(15, ERROR), modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive })

/** A profile to choose: its round, its name, and [about] under it. The one in use has the colour of the app around it. */
@Composable
internal fun ProfileCard(profile: ViewerProfile, isCurrent: Boolean, about: String?, onClick: () -> Unit) {
    val name = profileDisplayName(profile.name)
    val shape = RoundedCornerShape(10.dp)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).border(1.dp, if (isCurrent) LocalUiAppColors.current.accent else CadranColors.Hairline, shape)
            .selectable(isCurrent, role = Role.RadioButton, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        ProfileRound(name, ROUND, isLit = isCurrent)
        Column {
            BasicText(name, style = text(16, CadranColors.Text, FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (about != null) BasicText(about, style = text(13, CadranColors.TextSecondary))
        }
    }
}

/** The first letter of [name] in a round of [side], in the colour of the app where it [isLit]. The name is said beside it. */
@Composable
internal fun ProfileRound(name: String, side: Dp, isLit: Boolean) {
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    Box(Modifier.size(side * scale).background(if (isLit) LocalUiAppColors.current.accent else CadranColors.HairlineStrong, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
        BasicText(profileInitial(name), style = text(side.value.toInt() / 2, if (isLit) CadranColors.OnAccent else CadranColors.Text, FontWeight.ExtraBold), maxLines = 1, softWrap = false)
    }
}

/** More opens under it. */
@Composable
private fun OpenSign() = Spacer(
    Modifier.size(10.dp).drawBehind {
        val bottom = Offset(size.width / 2, size.height * 0.68f)
        listOf(0.12f, 0.88f).forEach { drawLine(CadranColors.Text, Offset(size.width * it, size.height * 0.32f), bottom, 1.6.dp.toPx(), StrokeCap.Round) }
    },
)

/** The sign and the name of the app, laid out as on the TV: drawn, they do not grow with the texts, nor are they mirrored. */
@Composable
internal fun Brand(modifier: Modifier = Modifier) = Box(modifier.size(97.dp, 22.dp).clearAndSetSemantics { contentDescription = "QorveL" }, AbsoluteAlignment.TopLeft) {
    Image(painterResource(Res.drawable.brand_sign), contentDescription = null, modifier = Modifier.size(22.dp))
    Image(painterResource(Res.drawable.brand_name), contentDescription = null, modifier = Modifier.absoluteOffset(32.29.dp, 2.38.dp).size(64.63.dp, 13.69.dp))
}

private val ROUND = 26.dp
