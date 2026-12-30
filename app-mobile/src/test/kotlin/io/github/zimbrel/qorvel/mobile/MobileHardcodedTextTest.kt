package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** No visible text is written in the Compose code of app-mobile: it comes from `:resources`, in the five languages. */
class MobileHardcodedTextTest {
    @Test
    fun theSourcesOfTheAppHoldNoHardcodedText() {
        val root = File(HardcodedText.SOURCE_DIR)
        assertTrue(HardcodedText.sources(root).any { it.name == "MobileRoot.kt" })
        assertEquals(emptyList<String>(), HardcodedText.violations(root))
    }
}
