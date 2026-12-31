package io.github.zimbrel.qorvel.tv.screenshot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.db.GuideLink
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SubscriptionEnd
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.refresh.RefreshFailure
import io.github.zimbrel.qorvel.tv.guide.GUIDE_INSET
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.sources.FakeSourceManager
import io.github.zimbrel.qorvel.tv.sources.KeptSource
import io.github.zimbrel.qorvel.tv.sources.KeptSources
import io.github.zimbrel.qorvel.tv.sources.SourceManager
import io.github.zimbrel.qorvel.tv.sources.SourcesScreen
import io.github.zimbrel.qorvel.tv.sources.sampleGuide
import io.github.zimbrel.qorvel.tv.sources.sampleSource
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/** The sources and the guides. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class SourcesScreenshotTest : ScreenshotTest() {

    private val today = SAMPLE_TIME - 3.hours
    private val kept = KeptSources(
        listOf(
            KeptSource(sampleSource("panel", "Salon", SourceType.XTREAM, today, connections = 2), 12_480, lacksSecrets = false, SubscriptionEnd.Ends(SAMPLE_TIME + 75.days)),
            KeptSource(sampleSource("list", "Chaînes locales", SourceType.M3U, SAMPLE_TIME - 80.hours, failure = RefreshFailure.UNREACHABLE, shrunkTo = 12), 310, lacksSecrets = false),
            KeptSource(sampleSource("portal", "Chalet", SourceType.STALKER), 0, lacksSecrets = true),
        ),
        listOf(sampleGuide("guide", today, announcedBy = "panel"), sampleGuide("epg", today, failure = RefreshFailure.TRUNCATED)),
        listOf(GuideLink("panel", "guide", GuideOrigin.ANNOUNCED), GuideLink("list", "epg", GuideOrigin.MANUAL)),
        memoryOnly = false,
    )
    private val manager = FakeSourceManager(kept).apply { offers = listOf(offer("tv.example")) }

    @Composable
    private fun Sources(level: RenderLevel = RenderLevel.STANDARD, language: String = "fr", direction: LayoutDirection = LayoutDirection.Ltr, scale: Float = 1f, manager: SourceManager = this.manager, isPlaying: Boolean = false) = InterfaceLanguage(language) {
        CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(LocalDensity.current.density, scale)) {
            AppScreen { SourcesScreen(manager, level, onForm = {}, onClose = {}, inset = GUIDE_INSET.takeIf { isPlaying }) }
        }
    }

    private fun press(keys: List<Key>) = keys.forEach { key ->
        compose.onAllNodes(isFocused()).onLast().performKeyInput { pressKey(key) }
        compose.waitForIdle()
    }

    private fun down(times: Int) = press(List(times) { Key.DirectionDown })

    private fun ask(line: Int) {
        press(listOf(Key.DirectionRight))
        down(line)
        press(listOf(Key.DirectionCenter))
    }

    @Test
    fun aSource() = screenshots("sources") { level -> Sources(level) }

    @Test
    fun aSourceInTrouble() = screenshots("sources-trouble", { down(1); press(listOf(Key.DirectionRight)) }) { level -> Sources(level) }

    @Test
    fun aSourceToTypeAgain() = screenshot("sources-retype", { down(2) }) { Sources() }

    @Test
    fun aGuide() = screenshots("sources-guide", { down(4) }) { level -> Sources(level) }

    @Test
    fun inEachLanguage() = TRANSLATED_LANGUAGES.forEach { language -> screenshot("sources-$language", { down(1) }) { Sources(language = language) } }

    @Test
    fun rightToLeft() = screenshot("sources-rtl", { press(listOf(Key.DirectionLeft)) }) { Sources(direction = LayoutDirection.Rtl) }

    @Test
    fun inLargeTexts() = screenshot("sources-large", { down(1); press(listOf(Key.DirectionRight)) }) { Sources(language = "de", scale = 2f) }

    @Test
    fun besideWhatPlays() = screenshot("sources-playing", { down(1); press(listOf(Key.DirectionRight)) }) { Sources(isPlaying = true) }

    /** The names are of the user and of the hosts: one of them may be longer than the band, a word of it too. */
    @Test
    fun longNames() {
        val long = FakeSourceManager(
            KeptSources(
                sources = listOf(KeptSource(sampleSource("panel", "Chaînes de la maison de campagne et de tous les voisins du village", SourceType.XTREAM, today), 12_480, lacksSecrets = false)),
                guides = listOf(sampleGuide("programmes-de-television-tres-longs", today), sampleGuide("programmesdetelevisiontreslongs", today)),
                links = emptyList(),
                memoryOnly = false,
            ),
        )
        screenshot("sources-long") { Sources(manager = long) }
        screenshot("sources-long-large", { down(2) }) { Sources(manager = long, scale = 2f) }
    }

    @Test
    fun itsGuides() = screenshot("sources-links", { ask(2) }) { Sources() }

    @Test
    fun itsTimeShift() = screenshot("sources-offset", { ask(4) }) { Sources() }

    @Test
    fun anotherAccountInEachLanguage() = (listOf("fr") + TRANSLATED_LANGUAGES).distinct().forEach { language ->
        screenshot("sources-move-$language", { ask(1) }) { Sources(language = language) }
    }

    @Test
    fun deletingIt() = screenshot("sources-delete", { ask(7) }) { Sources() }

    @Test
    fun deletingItInLargeTexts() {
        // Of the device: a window of its own does not take that of the screen under it.
        RuntimeEnvironment.setFontScale(2f)
        screenshot("sources-delete-large", { ask(7) }) { Sources(language = "de", scale = 2f) }
    }
}
