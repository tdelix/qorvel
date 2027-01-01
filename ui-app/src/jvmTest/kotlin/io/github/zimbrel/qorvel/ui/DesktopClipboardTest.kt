package io.github.zimbrel.qorvel.ui

import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

/** The clipboard of a computer, in memory: that of the machine that runs the tests is not touched. */
class DesktopClipboardTest {
    private val system = Clipboard("fictive")
    private val own = DesktopClipboard(Dispatchers.Unconfined) { system }

    private fun held() = system.getData(DataFlavor.stringFlavor)

    @Test
    fun whatIsOursIsKnownUntilAnotherAppPutsSomethingElse() = runTest {
        assertNull(own.read())
        assertFalse(own.isOurs()!!)
        assertTrue(own.put("fictive"))
        assertEquals("fictive", held())
        assertTrue(own.isOurs()!!)
        system.setContents(StringSelection("else"), null)
        assertFalse(own.isOurs()!!)
        assertEquals("else", own.read())
        assertTrue(own.put("fictive"))
        own.clear()
        assertEquals("", held())
        assertFalse(own.isOurs()!!)
    }

    @Test
    fun aClipboardThatAnotherAppHoldsIsNoFailure() = runTest {
        val busy = DesktopClipboard(Dispatchers.Unconfined) { error("cannot open the clipboard") }
        assertFalse(busy.put("fictive"))
        assertNull(busy.isOurs())
        assertNull(busy.read())
        busy.clear()
    }
}
