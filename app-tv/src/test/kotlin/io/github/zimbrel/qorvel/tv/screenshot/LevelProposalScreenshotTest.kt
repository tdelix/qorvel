package io.github.zimbrel.qorvel.tv.screenshot

import io.github.zimbrel.qorvel.core.device.LevelProposal
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.tv.device.LevelProposalDialog
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import org.junit.Test

/** The proposal of a lighter level, the remote on the refusal; the German texts, the longest, stand for the other languages. */
class LevelProposalScreenshotTest : ScreenshotTest() {

    private val proposal = LevelProposal(RenderLevel.RICH, RenderLevel.STANDARD)

    @Test
    fun theProposal() = screenshot("level-proposal") {
        AppScreen { LevelProposalDialog(proposal, onAccept = {}, onRefuse = {}) }
    }

    @Test
    fun theProposalInGerman() = screenshot("level-proposal-de") {
        InterfaceLanguage("de") { AppScreen { LevelProposalDialog(proposal, onAccept = {}, onRefuse = {}) } }
    }
}
