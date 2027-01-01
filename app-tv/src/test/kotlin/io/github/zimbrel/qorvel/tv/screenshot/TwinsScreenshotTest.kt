package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sync.TwinMerge
import io.github.zimbrel.qorvel.resources.Res
import io.github.zimbrel.qorvel.resources.twins_title
import io.github.zimbrel.qorvel.tv.sources.FakeSourceManager
import io.github.zimbrel.qorvel.tv.sources.KeptSource
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.tv.sources.OpenedFromSources
import io.github.zimbrel.qorvel.tv.sources.SourcesEntry
import io.github.zimbrel.qorvel.tv.sources.SourcesScreen
import io.github.zimbrel.qorvel.tv.sources.sampleSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.vault.FakeTwins
import io.github.zimbrel.qorvel.tv.vault.TwinsNotice
import io.github.zimbrel.qorvel.tv.vault.TwinsScreen
import kotlinx.coroutines.flow.flowOf
import org.junit.Test
import org.robolectric.RuntimeEnvironment

/** What a household has twice. No render level changes it: nothing moves. */
class TwinsScreenshotTest : ScreenshotTest() {
    @Composable
    private fun InLanguage(language: String, fontScale: Float = 1f, content: @Composable () -> Unit) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) { AppScreen(content = content) }
    }

    @Composable
    private fun Screen(twins: FakeTwins) = TwinsScreen(twins, remember { OpenedFromSources(pass = null, onStop = {}, onLocked = {}) {} })

    private fun merge(language: String) {
        // The screens shown before are still there, with the same buttons.
        compose.onAllNodes(hasText(MERGE.getValue(language))).onLast().performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun theLineOfTheSources() = screenshot("twins-line") {
        val kept = KeptSources(listOf("Panneau", "Panneau du salon").map { KeptSource(sampleSource(it, it, SourceType.XTREAM, FakeTwins.JULY), 1_234, lacksSecrets = false) }, emptyList(), emptyList(), memoryOnly = false)
        InLanguage("fr") { SourcesScreen(remember { FakeSourceManager(kept) }, RenderLevel.STANDARD, onForm = {}, onClose = {}, more = remember { SourcesEntry(Res.string.twins_title, flowOf(true)) {} }) }
    }

    @Test
    fun aProposalInEachLanguage() {
        MERGE.keys.forEach { screenshot("twins-sources-$it") { InLanguage(it) { Screen(remember { FakeTwins(FakeTwins.sources()) }) } } }
        screenshot("twins-profiles") { InLanguage("fr") { Screen(remember { FakeTwins(FakeTwins.profiles()) }) } }
        screenshot("twins-none") { InLanguage("fr") { Screen(remember { FakeTwins() }) } }
    }

    /** Closed once it is drawn: its window would stay over the screens shown after. */
    private fun notice(name: String, language: String, fontScale: Float = 1f) {
        var isOpen by mutableStateOf(true)
        screenshot(name) { InLanguage(language, fontScale) { if (isOpen) TwinsNotice(onSee = {}, onClose = {}) } }
        isOpen = false
        compose.waitForIdle()
    }

    @Test
    fun theNoticeInEachLanguage() = MERGE.keys.forEach { notice("twins-notice-$it", it) }

    @Test
    fun whichPasswordInEachLanguage() = MERGE.keys.forEach { language ->
        val twins = FakeTwins(FakeTwins.sources(gone = "Panneau")).apply { ends += TwinMerge.ACCESS_TO_CHOOSE }
        screenshot("twins-access-$language", then = { merge(language) }) { InLanguage(language) { Screen(twins) } }
    }

    @Test
    fun largeTexts() {
        screenshot("twins-sources-large") { InLanguage("de", fontScale = 2f) { Screen(remember { FakeTwins(FakeTwins.sources()) }) } }
        // A window takes the size of the texts from the device.
        RuntimeEnvironment.setFontScale(2f)
        notice("twins-notice-large", "de", fontScale = 2f)
        RuntimeEnvironment.setFontScale(1f)
        val twins = FakeTwins(FakeTwins.sources(gone = "Panneau")).apply { ends += TwinMerge.ACCESS_TO_CHOOSE }
        screenshot("twins-access-large", then = { merge("de") }) { InLanguage("de", fontScale = 2f) { Screen(twins) } }
    }

    private companion object {
        val MERGE = mapOf("fr" to "Réunir", "en" to "Merge", "nl" to "Samenvoegen", "de" to "Zusammenführen", "es" to "Unir")
    }
}
