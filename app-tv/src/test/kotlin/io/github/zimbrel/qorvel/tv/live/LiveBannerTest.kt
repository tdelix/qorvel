package io.github.zimbrel.qorvel.tv.live

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import io.github.zimbrel.qorvel.core.catchup.ReplaySlot
import kotlin.time.Duration.Companion.hours
import io.github.zimbrel.qorvel.core.db.OnAir
import io.github.zimbrel.qorvel.core.device.RenderLevel
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.player.StreamInfo
import io.github.zimbrel.qorvel.tv.player.VideoSize
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.language.TRANSLATED_LANGUAGES
import io.github.zimbrel.qorvel.tv.ui.theme.CadranColors
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.time.Duration.Companion.seconds

/** What the banner says, and how little it composes to say it. */
@Config(qualifiers = "fr-w960dp-h540dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class LiveBannerTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val now = mutableStateOf(SAMPLE_TIME)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()

    private fun show(
        content: LiveBannerContent,
        language: String = "fr",
        logo: BannerLogo = BannerLogo.None,
        open: Boolean = false,
        row: BannerRow<BannerItem> = BannerRow(emptyList()),
        onItem: (BannerItem) -> Unit = {},
        around: @Composable (@Composable () -> Unit) -> Unit = { it() },
    ) {
        activity.setContent {
            InterfaceLanguage(language) {
                QorvelTheme { around { Box(Modifier.fillMaxSize()) { LiveBanner(content, now, RenderLevel.STANDARD, logo = logo, open = open, row = row, onItem = onItem) } } }
            }
        }
        compose.waitForIdle()
    }

    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text))
        .fetchSemanticsNodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    private fun descriptions(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    @Test
    fun itSaysWhatIsKnownOfTheChannelAndItsProgrammes() {
        show(
            LiveBannerContent(
                SAMPLE_CHANNEL.copy(place = CountryTheme("FR", "sport")), showsNumbers = true, SAMPLE_ON_AIR,
                StreamInfo(hasPicture = true, audioChannels = 2, hdr = true), VideoSize(1920, 1080),
            ),
        )
        assertEquals(
            listOf(
                "11", "HEXA", "Le Quiz du soir", "20:30 – 21:00 · encore 19 min · Sport · France",
                "Divertissement en famille, en direct du studio.", "FHD", "HDR", "Stéréo", "Replay 7 j",
                "20:41", "21:00", "Les Voisins", "21:30", "Questions pour tous",
            ),
            texts(),
        )
    }

    /** At the text size of the device, as high as its texts need, no more: the picture is what is watched. */
    @Test
    fun itIsSeventyFourDpHighAndNoMoreThanItsTextsAtTheLargestSize() {
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR))
        compose.onNodeWithTag(BANNER_TAG).assertHeightIsEqualTo(74.dp)
        for (scale in listOf(1.3f, 2f)) {
            show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR)) { banner ->
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), banner)
            }
            compose.onNodeWithTag(BANNER_TAG).assertHeightIsEqualTo(74.dp * 1.3f)
        }
    }

    /** The logo says the channel: its name is not written beside it, but read with it. */
    @Test
    fun theLogoTakesThePlaceOfTheNameAndTheNameIsReadWithIt() {
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR), logo = SHOWN)
        compose.onNodeWithTag(BANNER_LOGO_TAG).assertIsDisplayed()
        assertTrue(texts().toString(), texts().none { "HEXA" in it || it == "Hexa" })
        assertTrue(descriptions().toString(), "Hexa" in descriptions())
    }

    /** No monogram stands for a logo the channel does not have, but its name; nothing for one still looked for. */
    @Test
    fun withoutALogoTheNameIsBesideTheDial() {
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR))
        assertEquals(listOf("11", "HEXA", "Le Quiz du soir"), texts().take(3))
        assertTrue(texts().none { "·" in it && "HEXA" in it })
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR), logo = BannerLogo.Pending)
        assertEquals(listOf("11", "Le Quiz du soir"), texts().take(2))
        assertTrue(descriptions().toString(), "Hexa" in descriptions())
    }

    /** The logo in the dial says the channel as beside it: its name is written without one alone, and read once in every case. */
    @Test
    fun withoutTheNumbersTheLogoInTheDialTakesThePlaceOfTheName() {
        val content = LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = false, SAMPLE_ON_AIR)
        val replayed = content.copy(replay = LiveReplay(ReplaySlot(SAMPLE_TIME - 2.hours, SAMPLE_TIME - 1.hours), "Avant"))
        for ((shown, title) in listOf(content to "Le Quiz du soir", replayed to "Avant")) for (open in listOf(false, true)) {
            for (logo in listOf(SHOWN, BannerLogo.Pending)) {
                show(shown, logo = logo, open = open)
                assertEquals("$logo $open", title, texts().first())
                assertTrue("$logo $open: ${texts()}", texts().none { it.contains("Hexa", ignoreCase = true) })
                assertEquals("$logo $open: read once", 1, descriptions().count { it == "Hexa" })
            }
            show(shown, logo = BannerLogo.None, open = open)
            assertEquals("$open", listOf("HEXA", title), texts().take(2))
            assertEquals("$open: read twice", 0, descriptions().count { it == "Hexa" })
        }
    }

    @Test
    fun theLogoInTheDialIsInItsMiddle() {
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = false, SAMPLE_ON_AIR), logo = SHOWN)
        val mark = compose.onNodeWithTag(BANNER_LOGO_TAG).assertIsDisplayed().getUnclippedBoundsInRoot()
        val banner = compose.onNodeWithTag(BANNER_TAG).getUnclippedBoundsInRoot()
        assertEquals("as large as the ring leaves", 32.dp to 32.dp, mark.right - mark.left to mark.bottom - mark.top)
        assertEquals("in the middle of the dial", banner.left + 37.dp to banner.top + 37.dp, mark.left + 16.dp to mark.top + 16.dp)
    }

    /** The title is where it stays from the start: the logo that comes moves nothing. */
    @Test
    fun aLogoThatComesMovesNoText() {
        for (showsNumbers in listOf(true, false)) {
            val places = listOf(BannerLogo.Pending, SHOWN).map { logo ->
                show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers, SAMPLE_ON_AIR), logo = logo)
                compose.onNodeWithText("Le Quiz du soir").getUnclippedBoundsInRoot()
            }
            assertEquals("$showsNumbers", places[0], places[1])
        }
    }

    /** The name that stands for the title is not beside the dial too. */
    @Test
    fun withoutTheNumbersTheNameThatIsTheTitleIsThereOnce() {
        for (logo in listOf(SHOWN, BannerLogo.Pending, BannerLogo.None)) {
            show(LiveBannerContent(UNPLACED, showsNumbers = false, OnAir.NOTHING), logo = logo)
            assertEquals("$logo", listOf("Hexa", "Replay 7 j", "20:41"), texts())
            assertEquals("$logo", emptyList<String>(), descriptions())
        }
    }

    @Test
    fun aRadioIsSaidToBeSoundAlone() {
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR, StreamInfo(hasPicture = false, audioChannels = 1, hdr = true), VideoSize(1920, 1080)))
        assertTrue(texts().toString(), texts().containsAll(listOf("Audio seul", "Mono", "Replay 7 j")))
        assertTrue(texts().toString(), texts().none { it == "FHD" || it == "HDR" })
    }

    /**
     * A line of several qualities says so by a sign beside its definition, read aloud with how to see them; its quality and how to list
     * them are for the banner opened in full. Not for a channel alone, nor over a replay, which is the line's.
     */
    @Test
    fun aLineOfSeveralQualitiesHasItsSignBesideTheDefinition() {
        val line = Channel("s", "11")
        val qualities = sampleQualities(line)
        show(LiveBannerContent(qualities, showsNumbers = true, SAMPLE_ON_AIR, picture = VideoSize(1920, 1080), variant = qualities.variants[1].channel))
        assertTrue(texts().toString(), texts().none { "qualités" in it })
        assertEquals(listOf("Plusieurs qualités, OK long pour choisir"), descriptions())
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR, picture = VideoSize(1920, 1080)))
        assertEquals("a channel alone", emptyList<String>(), descriptions())
        show(LiveBannerContent(qualities, showsNumbers = true, picture = VideoSize(1920, 1080), replay = LiveReplay(ReplaySlot(SAMPLE_TIME - 2.hours, SAMPLE_TIME - 1.hours), "Avant")))
        assertEquals("a replay", emptyList<String>(), descriptions())
    }

    /** A line alone shown by the name of another in its group says the mark of its quality, which tells them apart; once. */
    @Test
    fun aLineOfTheSameNameAsAnotherSaysItsMark() {
        show(LiveBannerContent(SAMPLE_CHANNEL.copy(mark = "FHD"), showsNumbers = true, SAMPLE_ON_AIR))
        assertTrue(texts().toString(), "FHD" in texts())
        assertTrue(texts().toString(), texts().none { "qualités" in it })
        show(LiveBannerContent(SAMPLE_CHANNEL.copy(mark = "HD"), showsNumbers = true, SAMPLE_ON_AIR, picture = VideoSize(1920, 1080)))
        assertTrue(texts().toString(), texts().containsAll(listOf("FHD", "HD")))
        show(LiveBannerContent(SAMPLE_CHANNEL.copy(mark = "FHD"), showsNumbers = true, SAMPLE_ON_AIR, picture = VideoSize(1920, 1080)))
        assertEquals("said by the plate", 1, texts().count { it == "FHD" })
    }

    /** Opened, it says the quality playing on a line of its own, read as an action, and how to list the qualities and close. */
    @Test
    fun openedItSaysTheQualityPlayingAndHowToListThem() {
        val line = Channel("s", "11")
        val qualities = sampleQualities(line)
        val acted = mutableListOf<BannerItem>()
        show(LiveBannerContent(qualities, showsNumbers = true, SAMPLE_ON_AIR, variant = qualities.variants[1].channel), open = true, row = BannerRow(listOf(BannerItem.QUALITIES)), onItem = { acted += it })
        compose.onNodeWithTag(OPEN_BANNER_TAG).assertIsDisplayed()
        compose.onNodeWithTag(QUALITY_LINE_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)).assert(hasText("Qualité : HD"))
        compose.onNodeWithTag(QUALITY_LINE_TAG).performSemanticsAction(SemanticsActions.OnClick)
        assertEquals(listOf(BannerItem.QUALITIES), acted)
        compose.onNode(hasText("OK : qualités · Retour : fermer · se ferme seul après 15 s")).assertIsDisplayed()
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, SAMPLE_ON_AIR), open = true)
        compose.onNodeWithTag(QUALITY_LINE_TAG).assertDoesNotExist()
        compose.onNode(hasText("Retour : fermer · se ferme seul après 15 s")).assertIsDisplayed()
    }

    /** Opened, the texts are whole, the banner as high as they need. */
    @Test
    fun openedTheTextsAreWhole() {
        val long = "Un titre qui ne tient pas sur une ligne du bandeau, loin de là, et qui continue encore"
        val onAir = SAMPLE_ON_AIR.copy(current = programme(-11, 19, long, long + " " + long))
        show(LiveBannerContent(SAMPLE_CHANNEL, showsNumbers = true, onAir), open = true)
        assertEquals(emptyList<String>(), layouts().filter { it.hasVisualOverflow }.map { it.layoutInput.text.text })
        val height = compose.onNodeWithTag(OPEN_BANNER_TAG).fetchSemanticsNode().size.height
        assertTrue("$height", height > with(compose.onRoot().fetchSemanticsNode().layoutInfo.density) { 74.dp.roundToPx() })
        compose.onNodeWithTag(OPEN_BANNER_TAG).assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun withoutAGuideItSaysTheNameAndTheNumber() {
        show(LiveBannerContent(EffectiveChannel("Alpha", 4, CountryTheme(null, null), hasReplay = false, replayDays = null), showsNumbers = true, onAir = OnAir.NOTHING))
        assertEquals(listOf("4", "Alpha", "20:41"), texts())
    }

    @Test
    fun inAHoleOfTheGuideTheNameStaysWithWhatFollows() {
        show(LiveBannerContent(UNPLACED, showsNumbers = true, onAir = SAMPLE_ON_AIR.copy(current = null)))
        assertEquals(listOf("11", "Hexa", "Replay 7 j", "20:41", "21:00", "Les Voisins", "21:30", "Questions pour tous"), texts())
    }

    @Test
    fun aProgrammeWithoutAnEndHasNoTimeLeftAndOneWithoutATitleLeavesTheName() {
        show(LiveBannerContent(UNPLACED, showsNumbers = true, onAir = OnAir("hexa.fr", programme(from = -11, to = null, title = null), emptyList())))
        assertEquals(listOf("11", "Hexa", "depuis 20:30", "Replay 7 j", "20:41"), texts())
    }

    @Test
    fun theTimeLeftFollowsTheMinuteAndNeverFallsToZero() {
        show(LiveBannerContent(UNPLACED, showsNumbers = true, onAir = SAMPLE_ON_AIR))
        now.value = SAMPLE_TIME + 60.seconds
        compose.onNode(hasText("encore 18 min", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("20:42")).assertIsDisplayed()
        now.value = SAMPLE_TIME + (19 * 60).seconds
        compose.onNode(hasText("encore 1 min", substring = true)).assertIsDisplayed()
    }

    /** The ring empties with the minute alone: an old box has neither to compose the banner nor to draw it again every few seconds. */
    @Test
    fun theRingIsDrawnAgainWithTheMinuteAlone() {
        show(LiveBannerContent(UNPLACED, showsNumbers = true, onAir = SAMPLE_ON_AIR.copy(current = programme(from = 0, to = 2, title = "Court"))))
        val composed = { Recomposer.runningRecomposers.value.sumOf { it.changeCount } }
        val accent = { compose.onRoot().captureToImage().toPixelMap().let { map -> map.buffer.count { it == ACCENT } } }
        val before = composed()
        val drawn = accent()

        now.value = SAMPLE_TIME + 30.seconds
        compose.waitForIdle()
        assertEquals("the ring moved within the minute", drawn, accent())
        assertEquals("compositions", before, composed())

        now.value = SAMPLE_TIME + 60.seconds
        compose.waitForIdle()
        assertTrue("the ring did not empty", accent() < drawn - 50)
        assertNotEquals("the count sees compositions", before, composed())
    }

    /** Titles and names may be cut, with an ellipsis; nothing else, in any language nor at the largest text size, but the end of the line of the time. */
    @Test
    fun nothingButTheLongNamesIsCut() {
        val long = "Un nom qui n’en finit pas, ".repeat(8)
        val channel = EffectiveChannel(long, 12345, CountryTheme("FR", "documentary"), hasReplay = true, replayDays = 14)
        val onAir = OnAir(null, programme(-11, 120, long, long), listOf(programme(120, 150, long), programme(150, 180, long)))
        for (scale in listOf(1f, 2f)) {
            for (language in TRANSLATED_LANGUAGES) {
                show(LiveBannerContent(channel, showsNumbers = true, onAir, StreamInfo(true, 2), VideoSize(1920, 1080)), language) { banner ->
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale), banner)
                }
                // The line of the time may lose its end, the theme and the country, at the largest text size: never its times.
                val cut = layouts().filter { it.hasVisualOverflow && long.trim() !in it.layoutInput.text.text && long.uppercase().trim() !in it.layoutInput.text.text }
                    .filterNot { it.keepsItsTimes() }
                assertEquals("$language at $scale", emptyList<String>(), cut.map { it.layoutInput.text.text })
            }
        }
    }

    private fun layouts(): List<TextLayoutResult> =
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.GetTextLayoutResult), useUnmergedTree = true).fetchSemanticsNodes().mapNotNull { node ->
            val results = mutableListOf<TextLayoutResult>()
            compose.runOnUiThread { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results) }
            results.firstOrNull()
        }

    private companion object {
        val SHOWN = BannerLogo.Shown(ImageBitmap(44, 44))

        val UNPLACED = SAMPLE_CHANNEL.copy(place = CountryTheme(null, null))

        /** The line of the time, its start and what is left seen whole. */
        private fun TextLayoutResult.keepsItsTimes(): Boolean {
            val text = layoutInput.text.text
            if (!text.startsWith("20:30 – 22:41 · ")) return false
            val left = text.indexOf(" · ", startIndex = "20:30 – 22:41 · ".length)
            // Cut, it ends on an ellipsis; its text, which is what is read aloud, stays whole.
            return left > 0 && getLineEnd(0, visibleEnd = true) >= left && isLineEllipsized(lineCount - 1) && text.split(" · ").size == 4
        }
        val ACCENT: Int = CadranColors.DefaultAccent.toArgbInt()

        private fun Color.toArgbInt(): Int = (value shr 32).toInt()
    }
}
