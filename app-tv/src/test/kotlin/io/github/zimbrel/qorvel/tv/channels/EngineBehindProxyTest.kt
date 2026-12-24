package io.github.zimbrel.qorvel.tv.channels

import androidx.compose.runtime.mutableStateOf
import io.github.zimbrel.qorvel.core.device.EngineChoice
import io.github.zimbrel.qorvel.core.model.ChannelRanking
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.tv.organize.MenuAction
import io.github.zimbrel.qorvel.tv.organize.UseEngine
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What reads a channel is not to be chosen while the device has a proxy: Media3 reads them all then, whatever was chosen. */
@RunWith(RobolectricTestRunner::class)
class EngineBehindProxyTest {
    private val lists = listsOf(listOf(ListedSample(1, "Hexa", "FR", null), ListedSample(2, "Stade", "FR", null)))
    private val cursor = ChannelListCursor(
        ChannelListState(ChannelRanking.COUNTRY, ChannelListFocus.CHANNELS, Channel("s", "1")),
        mutableStateOf(lists), mutableStateOf(emptyList()), MenuAction.entries.toSet(), engineOf = { EngineChoice.LIBVLC },
    )

    @After
    fun tearDown() = leaveProxy()

    private fun useProxy() {
        System.setProperty(PROXY, "proxy.invalid")
    }

    private fun leaveProxy() {
        System.clearProperty(PROXY)
    }

    private fun press(key: ChannelListKey) = cursor.press(key, now = 0, shown = null) { null }

    private fun entries() = checkNotNull(cursor.menu) { "no menu" }.entries

    /** Opens the menu of the channel and chooses [entry]. */
    private fun choose(entry: MenuAction) {
        press(ChannelListKey.MENU)
        repeat(entries().indexOf(entry)) { press(ChannelListKey.DOWN) }
        press(ChannelListKey.OK)
    }

    @Test
    fun theMenuOffersNoEngineBehindAProxyAndAllTheRest() {
        press(ChannelListKey.MENU)
        val usual = entries()
        assertTrue(MenuAction.CHOOSE_ENGINE in usual)
        press(ChannelListKey.BACK)

        useProxy()
        press(ChannelListKey.MENU)
        assertEquals(usual - MenuAction.CHOOSE_ENGINE, entries())
    }

    @Test
    fun withoutTheProxyTheEngineIsOfferedAgainOnTheOneChosenBefore() {
        useProxy()
        press(ChannelListKey.MENU)
        assertFalse(MenuAction.CHOOSE_ENGINE in entries())
        press(ChannelListKey.BACK)

        leaveProxy()
        choose(MenuAction.CHOOSE_ENGINE)
        assertEquals(UseEngine(EngineChoice.LIBVLC), cursor.menu?.selected)
    }

    /** The proxy came while the engines were listed: OK would replace the choice kept, for nothing. */
    @Test
    fun aProxyThatComesWhileTheEnginesAreListedLeavesTheChoiceAsItIs() {
        choose(MenuAction.CHOOSE_ENGINE)
        press(ChannelListKey.UP)
        assertEquals(UseEngine(EngineChoice.MEDIA3), cursor.menu?.selected)

        useProxy()
        assertNull(press(ChannelListKey.OK).gesture)
        assertNull(cursor.menu)
    }

    private companion object {
        const val PROXY = "http.proxyHost"
    }
}
