package io.github.zimbrel.qorvel.ui.vault

import io.github.zimbrel.qorvel.core.vault.CopyableWords
import io.github.zimbrel.qorvel.core.vault.FreshKeys
import io.github.zimbrel.qorvel.core.vault.WordsCheck
import io.github.zimbrel.qorvel.ui.SecretClipboard
import kotlinx.coroutines.CompletableDeferred

/** Words that open nothing, and make a vault that is not there. */
internal class FakeWords : CopyableWords {
    override var words: List<String> = FakeStorages.WORDS
        private set
    override val asked: List<Int> = emptyList()
    var isClosed = false
        private set
    val keys = FakeKeys()
    private var isMade = false
    var isRefused = false

    /** Has the making wait for it. */
    var gate: CompletableDeferred<Unit>? = null

    override fun askOthers() = Unit

    override suspend fun confirm(typed: List<String>): WordsCheck = error("nothing is typed back here")

    override suspend fun confirmKept(): WordsCheck {
        gate?.await()
        return if (isRefused) WordsCheck.REFUSED else WordsCheck.MADE.also { isMade = true }
    }

    override fun takeKeys(): FreshKeys? = keys.takeIf { isMade }

    override fun close() {
        isClosed = true
        words = emptyList()
    }
}

/** Keys that open nothing. */
internal class FakeKeys : FreshKeys {
    var isClosed = false
        private set

    override fun close() {
        isClosed = true
    }
}

/** A clipboard that nobody else has. [isHidden]: as from behind another app, it does not say what is there. */
internal class FakeClipboard : SecretClipboard {
    var held: String? = null
    var isHidden = false
    var refuses = false
    private var own: String? = null

    /** Has what is put there wait for it. */
    var gate: CompletableDeferred<Unit>? = null
    var puts = 0
        private set

    override suspend fun put(text: String): Boolean {
        gate?.await()
        puts++
        if (refuses) return false
        held = text
        own = text
        return true
    }

    override suspend fun isOurs(): Boolean? = if (isHidden || held == null) null else held == own

    override suspend fun clear() {
        held = null
    }

    override suspend fun read(): String? = held.takeUnless { isHidden }
}
