package io.github.zimbrel.qorvel.tv.live

import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.CountryTheme
import io.github.zimbrel.qorvel.core.overlay.EffectiveChannel
import io.github.zimbrel.qorvel.core.overlay.NumberedChannel
import io.github.zimbrel.qorvel.core.overlay.Variant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The name a typed number shows of what it found. */
class NumberedNameTest {
    private val alone = Channel("s", "1")
    private val other = Channel("s", "2")
    private val line = Channel("s", "3")
    private val hd = Channel("s", "4")
    private val channels = mapOf(
        alone to channel("Alpha", 1, mark = "FHD"),
        other to channel("Beta", 2),
        line to channel("Gamma", 3).copy(
            variants = listOf(Variant(line, "Gamma", 3, false, "FHD"), Variant(hd, "Gamma", 4, false, "HD"), Variant(Channel("s", "5"), "Gamma SD", 5, false, "SD")),
        ),
    )

    @Test
    fun aLineAloneToldFromAnotherOfItsNameSaysItsMark() {
        assertEquals("Alpha · FHD", channels.nameOf(NumberedChannel(alone, "g")))
        assertEquals("Beta", channels.nameOf(NumberedChannel(other, "g")))
    }

    @Test
    fun aQualityOfALineSaysItsMarkUnlessItsNameDoes() {
        assertEquals("Gamma · HD", channels.nameOf(NumberedChannel(line, "g", hd)))
        assertEquals("Gamma SD", channels.nameOf(NumberedChannel(line, "g", Channel("s", "5"))))
        assertEquals("Gamma", channels.nameOf(NumberedChannel(line, "g")))
        assertNull(channels.nameOf(NumberedChannel(Channel("s", "9"), "g")))
    }

    private fun channel(name: String, number: Int, mark: String? = null) =
        EffectiveChannel(name, number, CountryTheme(null, null), hasReplay = false, replayDays = null, mark = mark)
}
