package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.vault_guide_title
import io.github.zimbrel.qorvel.resources.vault_linked_address
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.LinkPart
import io.github.zimbrel.qorvel.tv.vault.LinkStep
import io.github.zimbrel.qorvel.tv.vault.place
import io.github.zimbrel.qorvel.tv.vault.words
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.text
import io.github.zimbrel.qorvel.ui.settings.SettingsPage
import org.jetbrains.compose.resources.stringResource

/** How the devices of the household are linked, step by step. [origin] is that of the storage, null until this device exchanges through one. */
@Composable
internal fun LinkGuidePage(origin: String?, onClose: () -> Unit) = SettingsPage(stringResource(Res.string.vault_guide_title), onClose) {
    Column(Modifier.widthIn(max = LINE_WIDTH), Arrangement.spacedBy(14.dp)) {
        for (part in LinkPart.entries) {
            Heading(part.title)
            for (step in part.steps) Step(step, origin)
        }
        GuideButton(stringResource(Res.string.guide_close), isMain = true, onClose)
    }
}

/** Read in one go. */
@Composable
private fun Step(step: LinkStep, origin: String?) = Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(3.dp)) {
    step.place()?.let { BasicText(it, style = text(15, CadranColors.Text, FontWeight.Bold)) }
    BasicText(step.words(mayCopy = true), style = text(15, CadranColors.TextSecondary))
    if (step.takesAddress && origin != null) BasicText(stringResource(Res.string.vault_linked_address, origin.removePrefix("https://")), style = text(15, CadranColors.Text))
}
