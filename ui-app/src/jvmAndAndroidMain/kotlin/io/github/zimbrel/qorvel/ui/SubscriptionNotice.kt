package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.core.db.EndingSubscription
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.subscription_notice_close
import io.github.zimbrel.qorvel.resources.subscription_notice_title
import io.github.zimbrel.qorvel.tv.sources.endingText
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * Tells the viewer which subscriptions end soon, once a day on this device, each time this is there anew: the app opens, or comes back to the front. It is over what plays too, and waits while
 * something [covers][isCovered] it all or the page of the vault shows. To be known before anything else is told over the screens: whether this has still something to look at, or to say.
 */
@Composable
fun SubscriptionNotice(data: AppData, isCovered: Boolean): Boolean {
    val isAtVault by data.hidesFromPictures.collectAsState()
    val viewer by data.viewers.current.collectAsState()
    return SubscriptionsToldOf(data::subscriptionsToTell, { data.subscriptionsTold() }, mayBegin = !isCovered && !isAtVault, isChild = viewer?.profile?.isChild, data.subscriptionsHeld)
}

/** The subscriptions that are being told of, until the user goes on from there: counted as told once they show, they are held for longer than the screens, which go as the device is locked. */
@Stable
class HeldSubscriptions {
    internal var ending by mutableStateOf(emptyList<EndingSubscription>())

    /** Whether they show now, read as a state: nothing else is told meanwhile. */
    var isTelling by mutableStateOf(false)
        internal set
}

/** One made on a child's profile is used up without [read] being asked, the profile in use unknown while [isChild] is null. [onShown] once they show, for the day to be counted then. */
@Composable
internal fun SubscriptionsToldOf(read: suspend () -> List<EndingSubscription>, onShown: () -> Unit, mayBegin: Boolean, isChild: Boolean?, held: HeldSubscriptions = remember { HeldSubscriptions() }): Boolean {
    var isRead by remember { mutableStateOf(false) }
    var hasBegun by remember { mutableStateOf(false) }
    LaunchedEffect(mayBegin, isChild) {
        if (isRead || !mayBegin || isChild == null) return@LaunchedEffect
        if (!isChild) read().takeIf { it.isNotEmpty() }?.let { held.ending = it }
        isRead = true
    }
    val ending = held.ending
    val isToTell = isChild == false && ending.isNotEmpty()
    // Those held since another day are read again first, for their days. Once it shows, only its answer takes it away.
    if (isRead && isToTell && (mayBegin || hasBegun)) {
        LaunchedEffect(ending) { onShown() }
        DisposableEffect(held) {
            hasBegun = true
            held.isTelling = true
            onDispose {
                hasBegun = false
                held.isTelling = false
            }
        }
        Sheet({ held.ending = emptyList() }) { SubscriptionPanel(ending, { held.ending = emptyList() }, it) }
    }
    return !isRead || isToTell
}

@Composable
internal fun SubscriptionPanel(ending: List<EndingSubscription>, onClose: () -> Unit, modifier: Modifier = Modifier) = SheetPanel(pluralStringResource(Res.plurals.subscription_notice_title, ending.size), modifier) {
    val formats = LocalUiFormats.current
    Column(Modifier.semantics { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(8.dp)) {
        ending.forEach { BasicText(endingText(it, { at -> formats.date(at) }, providerName(it.sourceName)), style = text(15, CadranColors.TextSecondary)) }
    }
    GuideButton(stringResource(Res.string.subscription_notice_close), isMain = true, onClose)
}
