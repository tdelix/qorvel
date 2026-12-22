package io.github.zimbrel.qorvel.server.sync

import org.slf4j.Logger
import java.security.SecureRandom

/** The creation code of a storage: who runs it sets it, or it is drawn at the first start. Only its hash is compared and kept. */
object CreationCode {
    private const val SETTING = "creation_code_hash"
    private const val MIN_LENGTH = 12
    private const val GROUPS = 5
    private const val GROUP_SIZE = 5

    // No 0, 1, i, l, o: a code is read from a log and typed on a TV.
    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    /** A code of 25 characters from 31, about 124 bits, in groups of five. */
    fun draw(random: SecureRandom): String =
        (1..GROUPS).joinToString("-") { (1..GROUP_SIZE).map { ALPHABET[random.nextInt(ALPHABET.length)] }.joinToString("") }

    /**
     * The hash of the code in force. [configured] (QORVEL_CREATION_CODE) wins and is never written down. Without it, the hash of the code
     * drawn at an earlier start is used; the first time, a code is drawn, only its hash is stored, and the code goes to [log] once: the one
     * secret a log may hold.
     */
    fun resolve(configured: String?, store: SyncStore, log: Logger, random: SecureRandom): ByteArray {
        val code = configured?.trim().orEmpty()
        if (code.isNotEmpty()) {
            require(code.length >= MIN_LENGTH) { "QORVEL_CREATION_CODE is too short: $MIN_LENGTH characters at least" }
            return sha256(code.toByteArray())
        }
        store.setting(SETTING)?.let { return it }
        val drawn = draw(random)
        val hash = sha256(drawn.toByteArray())
        store.putSetting(SETTING, hash)
        log.info("Creation code, shown this once: {}", drawn)
        return hash
    }
}
