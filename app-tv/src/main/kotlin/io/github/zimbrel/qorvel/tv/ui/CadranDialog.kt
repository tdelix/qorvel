package io.github.zimbrel.qorvel.tv.ui

import android.view.WindowManager
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.SurfaceDefaults
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.tv.guide.MoreSign
import io.github.zimbrel.qorvel.tv.remote.LongBackThroughDialog
import io.github.zimbrel.qorvel.tv.remote.TouchedThrough
import io.github.zimbrel.qorvel.tv.ui.theme.CadranRadius
import io.github.zimbrel.qorvel.tv.ui.theme.WithBoundedText

/**
 * [content] over the screen, which keeps none of the keys meanwhile; [modifier] places it. It scrolls where large texts need more room.
 * Back closes it by [onBack]; a long one goes on to live from there. So does Left, once nothing is on that side of what has the focus: at once
 * from buttons one above another, from the first one of a row, from the start of a field.
 *
 * @param margin what is left above and under it, at least: none where [modifier] says it.
 * @param isDimmed whether the screen under it is darkened: not when it is to be looked at.
 * @param title what stays at the top while the rest scrolls, for what may be long: arrows then say that there is more above or below.
 * @param closesOnLeft not where values are to be chosen: Left is not to give up the one the remote is on.
 * @param isSecret whether Android is to refuse to copy the picture of it.
 * @param onLongBack closes it whatever [onBack] does first.
 * @param around what is said beside it, over the darkened screen; for a [modifier] that takes the whole of it.
 */
@Composable
internal fun CadranDialog(onBack: () -> Unit, modifier: Modifier = Modifier, margin: Dp = 24.dp, isDimmed: Boolean = true, closesOnLeft: Boolean = true, title: String? = null, look: DialogLook = DialogLook.USUAL, isSecret: Boolean = false, onLongBack: () -> Unit = onBack, around: (@Composable BoxScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    // A window starts again from the language of the device, whatever the one chosen.
    val configuration = LocalConfiguration.current
    InDeviceDensity {
        Dialog(onBack, DialogProperties(dismissOnClickOutside = false, usePlatformDefaultWidth = false, securePolicy = if (isSecret) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit)) {
            val window = (LocalView.current.parent as? DialogWindowProvider)?.window
            if (!isDimmed) SideEffect { window?.setDimAmount(0f) }
            // As large as that of the app: fitted to what it holds, it leaves room for the bar a phone has at the top, and cuts what is said at the bottom.
            if (around != null) SideEffect {
                window?.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
                window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            }
            TouchedThrough(window)
            LongBackThroughDialog(window, onClose = onLongBack)
            val stepBack = rememberStepBackPast(onBack).takeIf { closesOnLeft }
            CompositionLocalProvider(LocalConfiguration provides configuration, LocalStepBack provides stepBack) {
                ReducedByMargin {
                    Box {
                        Surface(
                            modifier = Modifier.inScreenMargin().padding(vertical = margin).then(modifier).width(look.width),
                            shape = RoundedCornerShape(look.corner),
                            colors = SurfaceDefaults.colors(
                                containerColor = MaterialTheme.colorScheme.surface,
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        ) {
                            WithBoundedText {
                                val keys = Modifier.onKeyEvent { stepBack?.onKey(it) == true }
                                if (title == null) {
                                    Column(keys.verticalScroll(rememberScrollState()).padding(look.margin), verticalArrangement = Arrangement.spacedBy(look.spacing), content = content)
                                } else {
                                    Column {
                                        Text(title, Modifier.padding(start = look.margin, top = look.margin, end = look.margin), style = MaterialTheme.typography.titleLarge)
                                        UnderTitle(keys, look, content)
                                    }
                                }
                            }
                        }
                        around?.let { Box(Modifier.matchParentSize().inScreenMargin()) { WithBoundedText { _ -> it() } } }
                    }
                }
            }
        }
    }
}

/** [content] between the arrows that say there is more. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UnderTitle(modifier: Modifier, look: DialogLook, content: @Composable ColumnScope.() -> Unit) = Box {
    val scroll = rememberScrollState()
    // The remote on the first or the last line may leave that much beyond it: nothing.
    val beyond = with(LocalDensity.current) { GROWTH.roundToPx() }
    val hasAbove by remember(scroll, beyond) { derivedStateOf { scroll.value > beyond } }
    val hasBelow by remember(scroll, beyond) { derivedStateOf { scroll.maxValue - scroll.value > beyond } }
    val usual = LocalBringIntoViewSpec.current
    CompositionLocalProvider(LocalBringIntoViewSpec provides remember(usual, beyond) { WithRoomToGrow(usual, beyond.toFloat()) }) {
        Column(
            modifier.padding(top = look.spacing - GROWTH, bottom = look.margin - GROWTH).verticalScroll(scroll).padding(horizontal = look.margin, vertical = GROWTH),
            verticalArrangement = Arrangement.spacedBy(look.spacing), content = content,
        )
    }
    if (hasAbove) MoreSign(isUp = true, Modifier.align(Alignment.TopCenter).testTag(DIALOG_MORE_ABOVE_TAG), behind = Color.Transparent)
    if (hasBelow) MoreSign(isUp = false, Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).testTag(DIALOG_MORE_BELOW_TAG), behind = Color.Transparent)
}

/** How wide a dialog is, how round, and what is left around and between what it holds. */
internal enum class DialogLook(val width: Dp, val corner: Dp, val margin: Dp, val spacing: Dp) {
    USUAL(480.dp, CadranRadius.Card, margin = 24.dp, spacing = 16.dp),

    /** For cards, which have their own edges. */
    CARDS(400.dp, 16.dp, margin = 20.dp, spacing = 12.dp),

    /** For the words of the vault, whose letters are nine in a row, and four of which are side by side; close to each other, for all to be in sight. */
    WORDS(760.dp, CadranRadius.Card, margin = 24.dp, spacing = 10.dp),
}

/** What scrolls with [content] at each end, for a line that grows under the remote; the arrows are in the rest of the margins, which stay. */
private val GROWTH = 4.dp

/** Scrolls as [usual] does, and [room] further for a line at an end: whole there before it grows, it would be cut once grown. */
@OptIn(ExperimentalFoundationApi::class)
internal class WithRoomToGrow(private val usual: BringIntoViewSpec, private val room: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = usual.calculateScrollDistance(offset - room, size + 2 * room, containerSize)
}

internal const val DIALOG_MORE_ABOVE_TAG = "dialog-more-above"
internal const val DIALOG_MORE_BELOW_TAG = "dialog-more-below"
