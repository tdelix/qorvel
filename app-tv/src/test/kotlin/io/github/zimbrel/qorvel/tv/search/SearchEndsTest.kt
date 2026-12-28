package io.github.zimbrel.qorvel.tv.search

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.tv.DeviceZone
import io.github.zimbrel.qorvel.tv.channels.ListedSample
import io.github.zimbrel.qorvel.tv.channels.listsOf
import io.github.zimbrel.qorvel.tv.guide.listed
import io.github.zimbrel.qorvel.tv.live.SAMPLE_TIME
import io.github.zimbrel.qorvel.tv.live.SAMPLE_ZONE
import io.github.zimbrel.qorvel.tv.ui.language.InterfaceLanguage
import io.github.zimbrel.qorvel.tv.ui.theme.QorvelTheme
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A second search that starts a little after the first one ends too, whatever the delay between the two and the time the guide takes to
 * answer: the first one is let go, the second one says what it found. Seen once on a device: no answer to the second one in 30 seconds.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
@Config(qualifiers = "fr-w960dp-h540dp-mdpi")
@RunWith(RobolectricTestRunner::class)
class SearchEndsTest {

    @get:Rule(order = 0)
    val zone = DeviceZone(SAMPLE_ZONE)

    @get:Rule(order = 1)
    val compose = createEmptyComposeRule()

    private val random = Random(20261223)
    private val evening = listOf(ListedSample(1, "Canal un", "FR", null, replayDays = 7), ListedSample(2, "Canal deux", "FR", null))

    /** The guide answers after [slow] ms of a read that nothing stops, as one of the database does. */
    private fun show(slow: () -> Long) {
        val source = searchSource(
            clock = object : Clock { override fun now() = SAMPLE_TIME },
            samples = evening,
            asked = { withContext(Dispatchers.IO) { Thread.sleep(slow()) } },
            searching = Dispatchers.Default,
        ) { sample -> if (sample.number == 1) listOf(listed(-10, 5, "Film now"), listed(2, 60, "Film next")) else listOf(listed(-5, 40, "Film also")) }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.get().setContent {
            InterfaceLanguage("fr") {
                QorvelTheme {
                    SearchScreen(listsOf(evening), ChannelRanking.COUNTRY, source, onPlay = {}, onReplay = { _, _ -> }, onTop = {})
                }
            }
        }
        activity.windowFocusChanged(true)
        compose.waitForIdle()
    }

    private fun type(text: String) = compose.onNodeWithTag(SEARCH_TEXT_TAG).performTextReplacement(text)

    private fun exists(text: String) = compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

    /** Waits for [text], and for [gone] not to be there any more: what the text before found stays until the next answer. */
    private fun waitFor(text: String, what: String, gone: String? = null) {
        // As the tests on a device do: the clock of the screen moves on while it waits.
        try {
            compose.waitUntil(10_000) { exists(text) && (gone == null || !exists(gone)) }
        } catch (e: Exception) {
            throw AssertionError("$what: \"$text\" never came in 10 s", e)
        }
    }

    @Test
    fun aSecondSearchAfterTheFirstAlwaysEnds() {
        var slowest = 0L
        show { random.nextLong(0, 300).also { slowest = maxOf(slowest, it) } }
        val failures = mutableListOf<String>()
        repeat(40) { round ->
            val between = (round % 11) * 50L + random.nextLong(0, 50)
            type("")
            // Nothing of the round before is left to be taken for an answer.
            waitFor("au moins deux lettres", "round $round, the text emptied")
            type("film")
            // The delay between two texts: of the clock of the screen, and of the clock of the wall.
            compose.mainClock.advanceTimeBy(between)
            Thread.sleep(between)
            type("zeta")
            // An empty column beside the first answer says it too.
            waitFor("Aucun résultat", "round $round, ${between} ms after the first text", gone = "Film now")
            // What comes late is what the first text was told: it must not be shown again.
            compose.mainClock.advanceTimeBy(1_000)
            Thread.sleep(350)
            compose.waitForIdle()
            // Each read once, then judged: the message says what was read, not what a second read finds.
            val none = exists("Aucun résultat")
            val film = exists("Film now")
            if (!none || film) {
                val tree = compose.onRoot().printToString(maxDepth = 6).lines().filter { "Text" in it || "EditableText" in it }.joinToString(" | ") { it.trim().take(80) }
                // Whether it holds, and for how long: later reads, each after the screen is idle.
                val later = (1..5).joinToString(" ") {
                    compose.waitForIdle()
                    Thread.sleep(100)
                    "[+${it * 100} ms none=${exists("Aucun résultat")} film=${exists("Film now")}]"
                }
                failures += "round $round (${between} ms): read none=$none film=$film; later $later; the screen said: $tree"
            }
        }
        assertTrue("some reads were slow", slowest > 100)
        assertTrue("the answers of the second text, late ones of the first: $failures", failures.isEmpty())
    }

    @Test
    fun aSecondSearchAfterTheFirstAnswerEnds() {
        show { random.nextLong(0, 200) }
        repeat(60) { round ->
            type("film")
            waitFor("Film now", "round $round, the first text")
            compose.mainClock.advanceTimeBy(random.nextLong(0, 500))
            type("zeta")
            waitFor("Aucun résultat", "round $round, after an answer", gone = "Film now")
            type("")
            compose.waitForIdle()
        }
    }
}
