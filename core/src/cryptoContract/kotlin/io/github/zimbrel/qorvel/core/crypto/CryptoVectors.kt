package io.github.zimbrel.qorvel.core.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The suites of this folder run on the JVM and, in the androidTest of :app-tv, on the libsodium of Android under API 24.
 *
 * The groups of spec/crypto/vectors-v1.json this code plays; bytes are in hexadecimal. The other groups are left out.
 */
@Serializable
internal class CryptoVectors(
    val version: Int,
    val hmacSha256: List<HmacCase>,
    val hkdfSha256: List<HkdfCase>,
    val bip39: List<Bip39Case>,
    val bip39Tolerated: List<ToleratedCase>,
    val bip39Refused: List<RefusedCase>,
    val x25519: List<X25519Case>,
    val x25519LowOrder: List<LowOrderCase>,
    val xchacha20Poly1305: List<AeadCase>,
    val seal: List<SealCase>,
    val sealRefused: List<RefusedSealCase>,
    val ed25519: List<SignatureCase>,
    val ed25519Verify: List<VerdictCase>,
    val padding: List<PaddingCase>,
    val journalEntry: List<EntryCase>,
    val journalEntryRefused: List<RefusedEntryCase>,
    val attachment: List<AttachmentCase>,
    val attachmentGzip: List<GzipCase>,
    val fileKey: List<FileKeyCase>,
    val recoveryKeys: List<RecoveryKeysCase>,
    val originsRefused: List<String>,
    val keyring: List<KeyringCase>,
    val keyringRefused: List<RefusedKeyringCase>,
) {
    /** [mac] may be the first bytes only of the result. */
    @Serializable
    class HmacCase(val name: String, val key: String, val data: String, val mac: String)

    @Serializable
    class HkdfCase(
        val name: String,
        val ikm: String,
        val salt: String,
        val info: String,
        val length: Int,
        val prk: String,
        val okm: String,
    )

    @Serializable
    class Bip39Case(val name: String, val entropy: String, val words: String)

    @Serializable
    class ToleratedCase(val name: String, val typed: String, val entropy: String)

    /** [error] is `wordCount` with [count], `unknownWord` with [position], from 1, or `checksum`. */
    @Serializable
    class RefusedCase(val name: String, val typed: String, val error: String, val count: Int? = null, val position: Int? = null)

    @Serializable
    class X25519Case(val name: String, val private: String, val public: String, val shared: String)

    @Serializable
    class LowOrderCase(val name: String, val public: String)

    @Serializable
    class AeadCase(val name: String, val key: String, val nonce: String, val ad: String, val plain: String, val sealed: String)

    @Serializable
    class SealCase(
        val name: String,
        val recipientPrivate: String,
        val recipientPublic: String,
        val vault: String,
        val epoch: Long,
        val recipient: String,
        val usage: Int,
        val key: String,
        val ephemeralPrivate: String,
        val nonce: String,
        val sealed: String,
    )

    /** [error] is `version`, `length`, `publicKey` or `decryption`. */
    @Serializable
    class RefusedSealCase(
        val name: String,
        val recipientPrivate: String,
        val vault: String,
        val epoch: Long,
        val recipient: String,
        val usage: Int,
        val sealed: String,
        val error: String,
    )

    @Serializable
    class SignatureCase(val name: String, val seed: String, val public: String, val message: String, val signature: String)

    @Serializable
    class VerdictCase(val name: String, val public: String, val message: String, val signature: String, val valid: Boolean)

    /** [tiers] is `entry` or `attachment`; [padded] is null when no tier holds [size] bytes. */
    @Serializable
    class PaddingCase(val tiers: String, val size: Int, val padded: Int?)

    @Serializable
    class EntryCase(
        val name: String,
        val vault: String,
        val vaultKey: String,
        val epoch: Long,
        val entry: String,
        val author: String,
        val authorSeed: String,
        val authorPublic: String,
        val counter: Long,
        val body: String,
        val nonce: String,
        val sealed: String,
    )

    /** The keyring of the reader knows [author] alone, under [authorPublic]. [error] names the check that refuses. */
    @Serializable
    class RefusedEntryCase(
        val name: String,
        val vault: String,
        val vaultKey: String,
        val author: String,
        val authorPublic: String,
        val sealed: String,
        val error: String,
    )

    /** The content is [size] bytes, each its position modulo 251; [sha256] is that of the sealed bytes. */
    @Serializable
    class AttachmentCase(
        val name: String,
        val vault: String,
        val attachment: String,
        val fileKey: String,
        val header: String,
        val size: Int,
        val sealedSize: Long,
        val sha256: String,
    )

    /** [gzip] holds [rawSize] bytes of the same pattern; it is what is padded and encrypted. */
    @Serializable
    class GzipCase(
        val name: String,
        val vault: String,
        val attachment: String,
        val fileKey: String,
        val header: String,
        val gzip: String,
        val size: Int,
        val rawSize: Int,
        val sha256: String,
    )

    @Serializable
    class FileKeyCase(
        val name: String,
        val vault: String,
        val vaultKey: String,
        val epoch: Long,
        val attachment: String,
        val fileKey: String,
        val nonce: String,
        val wrapped: String,
    )

    @Serializable
    class RecoveryKeysCase(
        val name: String,
        val entropy: String,
        val masterKey: String,
        val x25519Private: String,
        val x25519Public: String,
        val ed25519Seed: String,
        val ed25519Public: String,
        val vaultId: String,
        val locator: String,
        val tokens: List<TokenCase>,
    )

    @Serializable
    class TokenCase(val origin: String, val token: String, val sha256: String)

    /**
     * One version of a vault's life. [random] is what its writer draws, in order; [words] are those in force once it is written, and
     * [changesCode] says that they replace others. [inside] is the private part in clear.
     */
    @Serializable
    class KeyringCase(
        val name: String,
        val vault: String,
        val version: Long,
        val epoch: Long,
        val signer: String,
        val signerSeed: String,
        val words: String,
        val changesCode: Boolean,
        val vaultKey: String,
        val random: List<String>,
        val readers: List<ReaderCase>,
        val inside: String,
        val sha256: String,
        val sealed: String,
    )

    @Serializable
    class ReaderCase(val id: String, val x25519Private: String)

    /** The reader holds the version [held], or the words of version 1 alone when it is 0. [error] names the check that refuses. */
    @Serializable
    class RefusedKeyringCase(
        val name: String,
        val held: Int,
        val reader: String,
        val x25519Private: String,
        val sealed: String,
        val error: String,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val shared: CryptoVectors by lazy { json.decodeFromString(cryptoVectorsJson()) }
    }
}
