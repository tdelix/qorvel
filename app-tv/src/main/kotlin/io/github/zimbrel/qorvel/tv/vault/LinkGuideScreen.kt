package io.github.zimbrel.qorvel.tv.vault

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Button
import androidx.tv.material3.Text
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_guide_title
import io.github.zimbrel.qorvel.resources.vault_linked_address
import io.github.zimbrel.qorvel.resources.vault_storage_next
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranButtonColors
import io.github.zimbrel.qorvel.tv.ui.theme.cadranText
import io.github.zimbrel.qorvel.tv.ui.theme.cadranTitle
import org.jetbrains.compose.resources.stringResource

/** What a page of the TV holds: the steps of the short code take two. */
private val PAGES = LinkPart.CODE.steps.toList().let { steps ->
    listOf(
        LinkPart.ONCE to LinkPart.ONCE.steps.toList(),
        LinkPart.PHONE to LinkPart.PHONE.steps.toList(),
        LinkPart.CODE to steps.take(2),
        LinkPart.CODE to steps.drop(2),
        LinkPart.SITE to LinkPart.SITE.steps.toList(),
        LinkPart.AFTER to LinkPart.AFTER.steps.toList(),
    )
}

/**
 * How the devices of the household are linked, a page of the steps at a time for them to be read from afar. Back goes to the page before, then to [onTop].
 *
 * @param origin that of the storage, null until this device exchanges through one: from then on, what is done once is done.
 */
@Composable
internal fun LinkGuideScreen(origin: String?, onTop: () -> Unit, modifier: Modifier = Modifier) {
    val first = if (origin == null) 0 else 1
    var at by remember(first) { mutableIntStateOf(first) }
    VaultFrame({ if (at > first) at-- else onTop() }, modifier) {
        // Each page starts at its top, with the remote on what goes on.
        key(at) {
            Lines(Modifier.padding(start = 235.dp, top = if (LocalDensity.current.fontScale > 1f) 22.dp else 54.dp, end = 32.dp).widthIn(max = 680.dp)) {
                // Whoever opened it knows, and larger texts need its place.
                if (LocalDensity.current.fontScale <= 1f) Text(stringResource(Res.string.vault_guide_title), color = CadranColors.TextSecondary, style = cadranText(15.sp))
                val (part, steps) = PAGES[at]
                Text(stringResource(part.title), Modifier.said(), color = CadranColors.Text, style = cadranTitle(26.sp))
                for (step in steps) Step(step, origin)
                val isLast = at == PAGES.lastIndex
                Button({ if (isLast) onTop() else at++ }, Modifier.focusedFirst(), colors = cadranButtonColors()) {
                    Text(stringResource(if (isLast) Res.string.guide_close else Res.string.vault_storage_next))
                }
            }
        }
    }
}

/** In reach of the remote, which brings it in sight where larger texts hold on more than the screen. */
@Composable
private fun Step(step: LinkStep, origin: String?) = Column(Modifier.semantics(mergeDescendants = true) {}.focusable(), Arrangement.spacedBy(2.dp)) {
    // Larger texts are read from afar as they are: more of the steps hold on the screen.
    val isLarge = LocalDensity.current.fontScale > 1f
    val size = if (isLarge) 14.sp else 17.sp
    step.place()?.let { Text(it, color = CadranColors.Text, style = cadranTitle(if (isLarge) 15.sp else 18.sp)) }
    Text(step.words(mayCopy = false), color = CadranColors.TextSecondary, style = cadranText(size))
    if (step.takesAddress && origin != null) Text(stringResource(Res.string.vault_linked_address, origin.removePrefix("https://")), color = CadranColors.Text, style = cadranText(size))
}
