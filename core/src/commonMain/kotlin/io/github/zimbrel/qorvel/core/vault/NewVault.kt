package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.backup.VaultDevice
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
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
     * Another change of the vault came first, be it the one that takes away the places of those that were to leave, after a try that was left [UNANSWERED]: these words are worth nothing and are to be
     * thrown away. Those that they were to replace are still the ones of the vault.
     */
    FORMER_STAY,

    /** Nothing is made: the storage is of a version that cannot refuse the devices that are to leave. The words in force stay, and the storage is to be updated first. */
    STORAGE_TOO_OLD,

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

    /** What the words give, once they made a first vault: given once, for the caller to close, and gone with the words otherwise. Null for any others. */
    fun takeKeys(): FreshKeys?
}

/**
 * Those of an app that lets the user copy them into a password manager, or read them all at once: whoever says that they are kept types none back. An app that
 * cannot give a copy has [ShownWords] alone, and has some of them typed.
 */
interface CopyableWords : ShownWords {
    /** Makes what the words are for, on the word of the user that all of them are kept. */
    suspend fun confirmKept(): WordsCheck
}

/** Those of [new], which nobody gets by [HouseholdVault.prepare]. */
internal class NewVaultToCopy(private val new: NewVault) : CopyableWords, ShownWords by new {
    override suspend fun confirmKept(): WordsCheck = new.confirmUntyped()

    /** Never the words. */
    override fun toString(): String = "$new"
}

/**
 * New words that the [words] in force are to sign, once the devices of the vault were looked at: there is no other way to them than by saying which of these lose their
 * place. The caller closes it.
 */
class NewCode internal constructor(
    /** Those that have a place in the vault, but for this one. */
    val devices: List<VaultDevice>,
    /** Those of [devices] that the user takes out already, and that lose their place in any case. */
    val leaving: Set<String>,
    /** Those of [devices] that owe their place, even by way of others, to one that the user takes out already: they are to be asked about. */
    val cameBy: Set<String>,
    private val words: RecoveryKeys,
    private val make: (without: Set<String>) -> NewVault,
) : AutoCloseable {
    private var code: NewVault? = null

    /**
     * The new words, by which the devices whose identifiers are [without] lose their place with the former ones: of what these wrote, what was read here is the last to
     * count. The others get the new key of the vault. Asked for once.
     */
    fun withdrawing(without: Set<String>): NewVault {
        require(devices.map { it.id }.containsAll(without)) { "not a device that was shown" }
        check(code == null) { "given already" }
        return make(without + leaving).also { code = it }
    }

    override fun close() {
        code?.close() ?: words.close()
    }

    /** Never the words. */
    override fun toString(): String = "NewCode(hidden)"
}

/** The words of a vault that is not made yet, or those that are to take the place of the former. */
class NewVault internal constructor(
    private val entropy: SecretBytes,
    /** What [make] needs besides, wiped with the words. */
    private val with: AutoCloseable? = null,
    /** They are those of a vault that is not made yet. */
    private val isFirst: Boolean = false,
    private val make: suspend (SecretBytes) -> WordsCheck,
) : ShownWords {
    @Volatile
    private var code: RecoveryCode? = RecoveryCode.of(entropy)
    private val checking = Mutex()
    private var keys: FreshKeys? = null

    override val words: List<String> get() = code?.words.orEmpty()

    override var asked: List<Int> = draw()
        private set

    override fun askOthers() {
        asked = draw()
    }

    override suspend fun confirm(typed: List<String>): WordsCheck = confirmIf { code -> typed.map { it.trim().lowercase() } == asked.map { code.words[it - 1] } }

    /** For [NewVaultToCopy] alone. */
    internal suspend fun confirmUntyped(): WordsCheck = confirmIf { true }

    private suspend fun confirmIf(isKept: (RecoveryCode) -> Boolean): WordsCheck = try {
        checking.withLock {
            if (!isKept(code ?: return@withLock WordsCheck.REFUSED)) {
                asked = draw()
                WordsCheck.WRONG
            } else {
                make(entropy).also {
                    // None for words that were left meanwhile: nobody would close them.
                    if (it == WordsCheck.MADE && isFirst && code != null) keys = MadeKeys(RecoveryKeys.of(entropy))
                    if (it == WordsCheck.MADE) code = null
                }
            }
        }
    } finally {
        // Closed meanwhile, or made: the entropy was still in use then.
        if (code == null) wipe()
    }

    override fun takeKeys(): FreshKeys? = keys.also { keys = null }

    override fun close() {
        code = null
        takeKeys()?.close()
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
