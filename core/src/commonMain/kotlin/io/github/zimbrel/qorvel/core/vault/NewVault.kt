package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.random.Random

/** What typing the words asked for gives. */
enum class WordsCheck {
    /** The vault is made, or has these words from now on; they are not shown again. */
    MADE,

    /** One of them at least is wrong: others are asked for, and nothing is written. */
    WRONG,

    /** Nothing is made with these words: the vault, or that there is none, changed meanwhile, or the keys of this device are not kept. */
    REFUSED,

    /**
     * The storage did not say whether it has the new words. They stay shown, and typing them again asks it again. Until it answers either code may be that
     * of the vault: whoever leaves keeps both.
     */
    UNANSWERED,
}

/**
 * A recovery code on its way to the paper of the user, shown this once. Whoever shows the [words] keeps them neither in a saved state nor in a log, and
 * hides them from screenshots. [close] is called when they leave the screen, whatever became of them.
 */
interface ShownWords : AutoCloseable {
    /** The 24 words, in their order; none once closed. */
    val words: List<String>

    /** The places, from 1, of the words to type before anything is written. They change after a wrong answer. */
    val asked: List<Int>

    /** Draws other places: the words are looked at again. */
    fun askOthers()

    /** Makes what the words are for, if [typed] are the words [asked] for, in that order, in capitals or not. */
    suspend fun confirm(typed: List<String>): WordsCheck
}

/** The words of a vault that is not made yet, or those that are to take the place of the former. */
class NewVault internal constructor(
    private val entropy: SecretBytes,
    /** What [make] needs besides, wiped with the words. */
    private val with: AutoCloseable? = null,
    private val make: suspend (SecretBytes) -> WordsCheck,
) : ShownWords {
    @Volatile
    private var code: RecoveryCode? = RecoveryCode.of(entropy)
    private val checking = Mutex()

    override val words: List<String> get() = code?.words.orEmpty()

    override var asked: List<Int> = draw()
        private set

    override fun askOthers() {
        asked = draw()
    }

    override suspend fun confirm(typed: List<String>): WordsCheck = try {
        checking.withLock {
            val expected = asked.map { (code ?: return@withLock WordsCheck.REFUSED).words[it - 1] }
            if (typed.map { it.trim().lowercase() } != expected) {
                asked = draw()
                WordsCheck.WRONG
            } else {
                make(entropy).also { if (it == WordsCheck.MADE) code = null }
            }
        }
    } finally {
        // Closed meanwhile, or made: the entropy was still in use then.
        if (code == null) wipe()
    }

    override fun close() {
        code = null
        wipe()
    }

    /** Leaves it to [confirm] while it runs. */
    private fun wipe() {
        if (checking.tryLock()) {
            entropy.close()
            with?.close()
            checking.unlock()
        }
    }

    /** Never the words. */
    override fun toString(): String = "NewVault(hidden)"

    private companion object {
        const val ASKED = 3

        fun draw(): List<Int> = (1..RecoveryCode.WORD_COUNT).shuffled(Random).take(ASKED).sorted()
    }
}
