package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.secret.AesGcmCipher
import io.github.zimbrel.qorvel.tv.guide.GUIDE_GROUPS_TAG
import io.github.zimbrel.qorvel.tv.guide.GUIDE_TITLE_TAG
import io.github.zimbrel.qorvel.tv.sources.SourceTestApp.Companion.TIMEOUT_MS
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/** How the channels are grouped, chosen in the settings alone, for the list and the guide of the profile in use. Fictive values only. */
@OptIn(ExperimentalTestApi::class)
class RankingSettingTest : ProfilesAppTest() {

    /** The list goes on at once on the same channel, in the group it has there; so does the next launch. */
    @Test
    fun theRankingChosenIsThatOfTheListAndOfTheNextLaunch() {
        val key = AesGcmCipher.sessionKey()
        graph = app.start(key)
        showPortal()
        press(Remote.DOWN)
        awaitCursor("Epsilon")
        rankBy("Thème")
        compose.waitUntil(TIMEOUT_MS) { runBlocking { graph.ranking() } == ChannelRanking.THEME }
        awaitCursor("Epsilon")
        await("Infos")
        press(Remote.LEFT)
        awaitCursor("Infos")
        compose.waitUntilAtLeastOneExists(hasContentDescription("Infos"), TIMEOUT_MS)
        press(Remote.RIGHT)
        close()

        graph = app.start(key)
        show()
        awaitCursor("Delta")
        await("Infos")
        rankBy("Pays + thème")
        awaitCursor("Delta")
        press(Remote.LEFT, Remote.LEFT)
        assertEquals("a country, folded", ChannelRanking.COUNTRY_THEME, runBlocking { graph.ranking() })
        compose.waitUntilAtLeastOneExists(hasContentDescription("1 thème", substring = true), TIMEOUT_MS)
    }

    @Test
    fun theGuideGroupsTheChannelsAsTheSettingSays() {
        graph = app.start()
        showPortal()
        rankBy("Thème")
        awaitCursor("Delta")
        compose.onNode(isFocused()).performKeyInput { pressKey(Key.Guide) }
        // Read, and not only open: until then nothing is under the remote, and the key pressed is lost.
        compose.waitUntilExactlyOneExists(hasTestTag(GUIDE_TITLE_TAG) and hasText("Delta"), TIMEOUT_MS)
        repeat(8) { if (compose.onAllNodes(hasTestTag(GUIDE_GROUPS_TAG)).fetchSemanticsNodes().isEmpty()) press(Remote.LEFT) }
        awaitCursor("Infos")
        compose.onNode(hasText("Classer", substring = true)).assertDoesNotExist()
    }

    @Test
    fun again01() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again02() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again03() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again04() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again05() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again06() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again07() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again08() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again09() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again10() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again11() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again12() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again13() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again14() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again15() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again16() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again17() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again18() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again19() = theGuideGroupsTheChannelsAsTheSettingSays()

    @Test
    fun again20() = theGuideGroupsTheChannelsAsTheSettingSays()
}
