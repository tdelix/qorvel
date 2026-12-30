package io.github.zimbrel.qorvel.ui

import java.awt.Toolkit
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * The clipboard of a computer. No system has one name for a secret there: a history of the clipboard keeps it as anything else.
 *
 * @param calls where it is asked: the app that has what is there may take its time to answer.
 */
class DesktopClipboard(private val calls: CoroutineDispatcher, private val clipboard: () -> Clipboard = { Toolkit.getDefaultToolkit().systemClipboard }) : SecretClipboard {
    /** What was put there last, until another app puts something else. */
    @Volatile
    private var own: String? = null

    override suspend fun put(text: String): Boolean = asked(false) {
        own = null
        setContents(StringSelection(text)) { _, _ -> if (own === text) own = null }
        own = text
        true
    }

    override suspend fun isOurs(): Boolean? = asked(null) { own?.let { it == text() } ?: false }

    override suspend fun clear() = asked(Unit) {
        own = null
        setContents(StringSelection(""), null)
    }

    override suspend fun read(): String? = asked(null) { text() }

    private fun Clipboard.text(): String? = if (isDataFlavorAvailable(DataFlavor.stringFlavor)) getData(DataFlavor.stringFlavor) as? String else null

    /** Another app may be at it, or have gone with what it had there. */
    private suspend fun <T> asked(otherwise: T, act: Clipboard.() -> T): T = withContext(calls) {
        try {
            clipboard().act()
        } catch (_: Exception) {
            otherwise
        }
    }
}
