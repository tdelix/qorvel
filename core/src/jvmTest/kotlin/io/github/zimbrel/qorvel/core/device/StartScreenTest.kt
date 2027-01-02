package io.github.zimbrel.qorvel.core.device

import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.FixedClock
import io.github.zimbrel.qorvel.core.db.createDatabase
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.overlay.Channel
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration

/** What the app opens on at its launch, on this device, and where that leads for the channels of a profile. */
class StartScreenTest {

    private val driver = inMemoryDriver()
    private val settings = DeviceSettingStore(createDatabase(driver), FixedClock(FIXED_INSTANT))

    @AfterTest
    fun closeDriver() = driver.close()

    private fun channel(key: String) = Channel("source", key)

    private val alpha = channel("alpha")
    private val beta = channel("beta")
    private val gamma = channel("gamma")

    @Test
    fun theLastChannelWatchedIsWhatOpensUntilAnotherChoiceIsMade() {
        assertEquals(StartScreen.LAST_CHANNEL, StartScreenStore(settings).load())
        assertEquals(null, StartScreenStore(settings).choice(), "nobody chose it")
        StartScreen.entries.forEach {
            StartScreenStore(settings).save(it)
            assertEquals(it, StartScreenStore(settings).choice())
            assertEquals(it, StartScreenStore(settings).load())
        }
    }

    @Test
    fun aValueThatIsNotAChoiceGivesTheDefault() {
        listOf("", "soon", "LIST", "guide ", "0").forEach { stored ->
            settings.put(StartScreenStore.SETTING_KEY, stored)
            assertEquals(StartScreen.DEFAULT, StartScreenStore(settings).load(), stored)
            assertEquals(null, StartScreenStore(settings).choice(), stored)
        }
    }

    @Test
    fun theListOpensWhateverWasWatched() {
        assertEquals(StartTarget.List, StartScreen.LIST.target(listOf(alpha), setOf(alpha)))
    }

    @Test
    fun theGuideOpensOnTheLastChannelStillShownElseOnNone() {
        assertEquals(StartTarget.Guide(beta), StartScreen.GUIDE.target(listOf(alpha, beta), setOf(beta)))
        assertEquals(StartTarget.Guide(null), StartScreen.GUIDE.target(emptyList(), setOf(alpha)))
        assertEquals(StartTarget.Guide(null), StartScreen.GUIDE.target(listOf(alpha), emptySet()))
    }

    @Test
    fun theLastChannelIsTheMostRecentOneStillInTheList() {
        val shown = setOf(alpha, beta, gamma)
        assertEquals(StartTarget.Live(alpha), StartScreen.LAST_CHANNEL.target(listOf(alpha, beta), shown))
        // Hidden, locked or gone from the source: the one watched before it.
        assertEquals(StartTarget.Live(beta), StartScreen.LAST_CHANNEL.target(listOf(alpha, beta, gamma), setOf(beta, gamma)))
        assertEquals(StartTarget.Live(gamma), StartScreen.LAST_CHANNEL.target(listOf(alpha, beta, gamma), setOf(gamma)))
    }

    @Test
    fun withoutAChannelStillThereTheListOpens() {
        assertEquals(StartTarget.List, StartScreen.LAST_CHANNEL.target(emptyList(), setOf(alpha)))
        assertEquals(StartTarget.List, StartScreen.LAST_CHANNEL.target(listOf(alpha, beta), setOf(gamma)))
        assertEquals(StartTarget.List, StartScreen.LAST_CHANNEL.target(listOf(alpha), emptySet()))
    }

    /** With a list for each source, that of the last channel may be read after another one. */
    @Test
    fun aChannelWhoseListIsStillToComeIsWaitedForAndNotTakenForGone() {
        val isAwaited = { channel: Channel -> channel == alpha }
        assertEquals(null, StartScreen.LAST_CHANNEL.target(listOf(alpha, beta), setOf(beta), isAwaited = isAwaited))
        assertEquals(null, StartScreen.GUIDE.target(listOf(gamma, alpha), setOf(beta), isAwaited = isAwaited))
        assertEquals(StartTarget.Live(beta), StartScreen.LAST_CHANNEL.target(listOf(beta, alpha), setOf(beta), isAwaited = isAwaited), "the last one is there")
        assertEquals(null, StartScreen.LAST_CHANNEL.target(listOf(alpha), setOf(alpha), isAwaited = isAwaited), "about to be made again, it may have been hidden")
        assertEquals(StartTarget.List, StartScreen.LIST.target(listOf(alpha), setOf(beta), isAwaited = isAwaited))
    }

    @Test
    fun whatOpensTellsTheSourceWhoseListGoesWithIt() {
        fun resumed(line: Channel?, playing: Channel?) = StartTarget.Resume(ResumeScreen.LIST, line, null, playing?.let { ResumedPlaying(it, null, null, Duration.ZERO) })
        val other = Channel("other", "alpha")
        assertEquals(
            listOf(null, null, "source", "other", "source", null),
            listOf(StartTarget.List, StartTarget.Guide(alpha), StartTarget.Live(alpha), resumed(other, alpha), resumed(null, alpha), resumed(null, null)).map { it.sourceId },
        )
    }

    @Test
    fun noChannelOpensWhereNoKeyLeadsOutOfThePicture() {
        assertEquals(StartTarget.List, StartScreen.LAST_CHANNEL.target(listOf(alpha), setOf(alpha), canLeaveLive = false))
        assertEquals(StartTarget.Guide(alpha), StartScreen.GUIDE.target(listOf(alpha), setOf(alpha), canLeaveLive = false))
    }
}
