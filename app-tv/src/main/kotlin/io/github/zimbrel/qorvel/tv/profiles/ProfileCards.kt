package io.github.zimbrel.qorvel.tv.profiles

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ViewerProfile
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.profiles_cards_help
import io.github.zimbrel.qorvel.resources.profiles_manage
import io.github.zimbrel.qorvel.resources.profiles_title
import io.github.zimbrel.qorvel.tv.ui.CadranDialog
import io.github.zimbrel.qorvel.tv.ui.DialogLook
import io.github.zimbrel.qorvel.tv.ui.LINES_TOP
import io.github.zimbrel.qorvel.tv.ui.ScreenBand
import io.github.zimbrel.qorvel.tv.ui.asking
import io.github.zimbrel.qorvel.tv.ui.text.profileDisplayName
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranFocusColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.helpText
import org.jetbrains.compose.resources.stringResource

/**
 * Who watches, beside the profile of the main menu: OK on a card uses it, on the one in use goes back. The remote starts on the one after it,
 * for a second OK to change between two. From a child's profile, its PIN is asked for first.
 *
 * @param onManage to what is done with the profiles.
 */
@Composable
internal fun ProfileChooser(current: ViewerProfile, source: ProfilesSource, onUse: (id: String, pass: PinPass?) -> Unit, onManage: () -> Unit, onClose: () -> Unit) {
    val profiles by remember(source) { source.all }.collectAsState(emptyList())
    var unlocking by remember { mutableStateOf<Unlocking?>(null) }
    // Whoever comes back to the app may be the child: no PIN is left in its field, and none that is still looked at opens anything.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { unlocking = null }
    val title = stringResource(Res.string.profiles_title)
    CadranDialog(
        onClose,
        Modifier.fillMaxSize().wrapContentSize(Alignment.TopStart).padding(start = ScreenBand.WIDTH + 8.dp, top = LINES_TOP, bottom = 40.dp).asking(title),
        margin = 0.dp, title = title, look = DialogLook.CARDS,
        around = {
            Text(
                stringResource(Res.string.profiles_cards_help),
                Modifier.align(Alignment.BottomStart).padding(start = ScreenBand.WIDTH + ScreenBand.HELP_GAP, end = 20.dp, bottom = 6.dp),
                color = CadranColors.TextSecondary, style = helpText(), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        },
    ) {
        val first = profiles.getOrNull((profiles.indexOfFirst { it.id == current.id } + 1).mod(profiles.size.coerceAtLeast(1)))
        profiles.forEach { profile ->
            key(profile.id) {
                val focus = remember { FocusRequester() }
                val isCurrent = profile.id == current.id
                ProfileCard(
                    profile, isCurrent, profileAbout(profile, isCurrent),
                    onClick = {
                        val asked = pinToAsk(Wanted.Use(profile.id), current, profiles)
                        if (isCurrent) onClose() else if (asked == null) onUse(profile.id, null) else unlocking = Unlocking(profile.id, asked)
                    },
                    Modifier.focusRequester(focus),
                )
                // The profiles are read once the dialog is there.
                if (profile.id == first?.id) LaunchedEffect(Unit) { focus.requestFocus() }
            }
        }
        Button(
            onManage, Modifier.padding(top = 2.dp).heightIn(min = 44.dp),
            shape = ButtonDefaults.shape(CARD_SHAPE),
            colors = cadranFocusColors().let {
                ButtonDefaults.colors(
                    containerColor = Color.Transparent, contentColor = it.content, focusedContainerColor = it.focusedContainer, focusedContentColor = it.focusedContent,
                    pressedContainerColor = it.focusedContainer, pressedContentColor = it.focusedContent,
                )
            },
            border = ButtonDefaults.border(outline(1.dp, CadranColors.HairlineStrong), focusedBorder = outline(2.dp, MaterialTheme.colorScheme.onSurface), pressedBorder = outline(2.dp, MaterialTheme.colorScheme.onSurface)),
            scale = ButtonDefaults.scale(focusedScale = FOCUSED_SCALE),
        ) { Text(stringResource(Res.string.profiles_manage), style = cadranText(15.sp).copy(fontWeight = FontWeight.Bold)) }
    }
    unlocking?.let { at ->
        key(at) {
            PinDialog(remember { source.pin(at.asked.id) }, onRight = { if (unlocking === at) onUse(at.wanted, it) }, onCancel = { unlocking = null })
        }
    }
}

/** The PIN of [asked] is given before [wanted] is used. */
internal class Unlocking(val wanted: String, val asked: ViewerProfile)

/** A profile to choose: its round, its name, and [about] under it. The one in use has the colour of the app around it. */
@Composable
internal fun ProfileCard(profile: ViewerProfile, isCurrent: Boolean, about: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val presses = remember { MutableInteractionSource() }
    val isFocused by presses.collectIsFocusedAsState()
    val colors = cadranFocusColors()
    val name = profileDisplayName(profile.name)
    Surface(
        onClick, modifier.fillMaxWidth().semantics { selected = isCurrent },
        interactionSource = presses,
        shape = ClickableSurfaceDefaults.shape(CARD_SHAPE),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color.Transparent, contentColor = colors.content, focusedContainerColor = colors.focusedContainer, focusedContentColor = colors.focusedContent,
            pressedContainerColor = colors.focusedContainer, pressedContentColor = colors.focusedContent,
        ),
        border = ClickableSurfaceDefaults.border(
            outline(1.dp, if (isCurrent) MaterialTheme.colorScheme.primary else CadranColors.Hairline),
            focusedBorder = outline(2.dp, colors.content), pressedBorder = outline(2.dp, colors.content),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = FOCUSED_SCALE),
    ) {
        Row(Modifier.heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            ProfileRound(name, 34.dp, isLit = isCurrent, isUnderRemote = isFocused)
            Column {
                Text(name, style = cadranText(17.sp).copy(fontWeight = FontWeight.Bold), maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (about != null) Text(about, color = if (isFocused) colors.focusedContent else CadranColors.TextSecondary, style = cadranText(13.sp))
            }
        }
    }
}

/** The first letter of [name] in a round of [side], in the colour of the app where it [isLit], and still to be told from it under the remote. */
@Composable
internal fun ProfileRound(name: String, side: Dp, isLit: Boolean, isUnderRemote: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val (behind, letter) = when {
        isLit && isUnderRemote -> scheme.onPrimary to scheme.primary
        isLit -> scheme.primary to scheme.onPrimary
        else -> CadranColors.HairlineStrong to scheme.onSurface
    }
    val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    // The name is said beside it.
    Box(Modifier.size(side * scale).background(behind, CircleShape).clearAndSetSemantics {}, Alignment.Center) {
        Text(profileInitial(name), color = letter, style = cadranText((side.value / 2).sp).copy(fontWeight = FontWeight.ExtraBold), maxLines = 1, softWrap = false)
    }
}

private fun outline(width: Dp, color: Color) = Border(BorderStroke(width, color), shape = CARD_SHAPE)

private val CARD_SHAPE = RoundedCornerShape(10.dp)
private const val FOCUSED_SCALE = 1.03f
