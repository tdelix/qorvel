package io.github.zimbrel.qorvel.ui

import io.github.zimbrel.qorvel.tv.ui.text.HardcodedText
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** No visible text is written in the Compose code of ui-app: it comes from `:resources`, in the five languages. */
class UiAppHardcodedTextTest {
    @Test
    fun theSourcesOfUiAppHoldNoHardcodedText() {
        val root = File(HardcodedText.SOURCE_DIR)
        assertTrue(HardcodedText.sources(root).any { it.name == "UiAppTheme.kt" }, "UiAppTheme.kt not read")
        assertEquals(emptyList<String>(), HardcodedText.violations(root))
    }
}
