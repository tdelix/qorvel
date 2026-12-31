package io.github.zimbrel.qorvel.ui.vault

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.guide_close
import io.github.zimbrel.qorvel.resources.twins_done_profiles
import io.github.zimbrel.qorvel.resources.twins_notice
import io.github.zimbrel.qorvel.resources.twins_notice_see
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.resources.update_later
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.vault.HouseholdTwins
import io.github.zimbrel.qorvel.tv.vault.rememberTwinsToTell
import io.github.zimbrel.qorvel.ui.AppData
import io.github.zimbrel.qorvel.ui.guide.GuideButton
import io.github.zimbrel.qorvel.ui.live.Sheet
import io.github.zimbrel.qorvel.ui.live.SheetPanel
import io.github.zimbrel.qorvel.ui.live.text
import org.jetbrains.compose.resources.stringResource

/**
 * Tells the viewer once that the household has something twice, which [onSee] leads to: not a child, nor while something [covers][isCovered] the screens or
 * the page of the vault shows, where a code may be waiting. Tells as well that the profile in use became another one, the screens being made again for it.
 */
@Composable
fun TwinsNotice(data: AppData, isCovered: Boolean, onSee: () -> Unit) {
    val twins = data.twins ?: return
    val isAtVault by data.hidesFromPictures.collectAsState()
    val viewer by data.viewers.current.collectAsState()
    TwinsToldOf(twins, mayBegin = !isCovered && !isAtVault && viewer?.profile?.isChild == false, onSee)
    val isMerged by data.hasMergedProfiles.collectAsState()
    if (isMerged && !isCovered) Sheet(data::mergedProfilesTold) {
        SheetPanel(stringResource(Res.string.twins_title), it) {
            Told(stringResource(Res.string.twins_done_profiles))
            GuideButton(stringResource(Res.string.guide_close), isMain = true, data::mergedProfilesTold)
        }
    }
}

@Composable
internal fun TwinsToldOf(twins: HouseholdTwins, mayBegin: Boolean, onSee: () -> Unit) {
    var isTelling by rememberTwinsToTell(twins, mayBegin)
    if (isTelling) Sheet({ isTelling = false }) { TwinsNoticePanel(onSee = { isTelling = false; onSee() }, onLater = { isTelling = false }, it) }
}

@Composable
internal fun TwinsNoticePanel(onSee: () -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) = SheetPanel(stringResource(Res.string.twins_title), modifier) {
    BasicText(stringResource(Res.string.twins_notice), Modifier.said(), style = text(15, CadranColors.TextSecondary))
    Choices {
        GuideButton(stringResource(Res.string.twins_notice_see), isMain = true, onSee)
        GuideButton(stringResource(Res.string.update_later), isMain = false, onLater)
    }
}
