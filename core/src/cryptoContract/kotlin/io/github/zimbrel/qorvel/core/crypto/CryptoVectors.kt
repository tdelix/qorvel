package io.github.zimbrel.qorvel.core.crypto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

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
    val keyringLater: List<LaterFieldsCase>,
    val keyringLimits: List<LaterFieldsCase>,
    val keyringAccepted: List<AcceptedKeyringCase>,
    val keyringFromHost: List<HostKeyringCase>,
    val backup: List<BackupCase>,
    val backupRefused: List<BackupCase>,
    val snapshot: List<SnapshotCase>,
    val snapshotRefused: List<SnapshotCase>,
    val pairing: List<PairingCase>,
    val pairingLinkRefused: List<RefusedLinkCase>,
    val pairingRefused: List<RefusedPairingCase>,
    val pairingInTheMiddle: List<InTheMiddleCase>,
    val pairingShortCode: List<ShortCodeCase>,
    val pairingShortCodeRefused: List<TypedCase>,
    val pairingTexts: List<ShownCase>,
    val laterKey: List<LaterKeyCase>,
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

    /**
     * The reader holds the version [held], or the words of version 1 alone when it is 0. [error] names the check that refuses. For `recipients`, [leftOut]
     * tells whether the keyring has no envelope for the reader, or is sealed to others than those it lists.
     */
    @Serializable
    class RefusedKeyringCase(
        val name: String,
        val held: Int,
        val reader: String,
        val x25519Private: String,
        val sealed: String,
        val error: String,
        val leftOut: Boolean? = null,
    )

    /** A keyring that follows that of the version [held], with as many [devices], at its [epoch]. */
    @Serializable
    class AcceptedKeyringCase(
        val name: String,
        val held: Int,
        val reader: String,
        val x25519Private: String,
        val sealed: String,
        val devices: Int,
        val epoch: Long,
    )

    /** What a [guest] whose sealing key is [x25519Private] reads once [host] let it in, as each showed itself: [error] is null for the keyring it may start from. */
    @Serializable
    class HostKeyringCase(
        val name: String,
        val vault: String,
        val host: ShownKeys,
        val guest: ShownKeys,
        val x25519Private: String,
        val sealed: String,
        val error: String?,
    )

    @Serializable
    class ShownKeys(val id: String, val x25519: String, val ed25519: String) {
        internal fun toKeys() = PairingKeys(Identifier(id.hexToByteArray()), x25519.hexToByteArray(), ed25519.hexToByteArray())
    }

    /** The private part [inside] of a keyring of [epoch], and as this version writes it again: [written], null when it has to be refused. */
    @Serializable
    class LaterFieldsCase(val name: String, val epoch: Long, val inside: String, val written: String?)

    /**
     * The parts of a backup, read with [words] by a device that has the keyring of version [held], or by one that has none when it is 0. [content] is
     * compressed already. The file is [head], then [content], followed by the byte [mark] and zeros up to [paddedSize], encrypted under [fileKey] with
     * [header]; last, only its first [cut] bytes are left, that at [flip] is changed, [append] is added. [error] names the check that refuses it.
     */
    @Serializable
    class BackupCase(
        val name: String,
        val words: String,
        val held: Int,
        val head: String,
        val fileKey: String,
        val header: String,
        val content: String,
        val paddedSize: Int,
        val mark: Int,
        val epoch: Long = 0,
        val author: String = "",
        val covered: JsonObject = JsonObject(emptyMap()),
        val state: JsonArray = JsonArray(emptyList()),
        val size: Int = 0,
        val sha256: String = "",
        val cut: Int? = null,
        val flip: Int? = null,
        val append: String = "",
        val error: String = "",
    )

    /**
     * The [header] of a snapshot, and the parts of its [attachment]: [gzip], the state, padded then encrypted under [fileKey] with the header [stream].
     * [error] names the check that refuses it, [at] whether it is the header or the state that it refuses.
     */
    @Serializable
    class SnapshotCase(
        val name: String,
        val vault: String,
        val vaultKey: String,
        val epoch: Long,
        val attachment: String,
        val author: String,
        val authorPublic: String,
        val fileKey: String,
        val stream: String,
        val gzip: String,
        val sha256: String,
        val header: String,
        val covered: JsonObject = JsonObject(emptyMap()),
        val state: JsonArray = JsonArray(emptyList()),
        val authorSeed: String = "",
        val nonce: String = "",
        val keyNonce: String = "",
        val body: String = "",
        val at: String = "",
        val error: String = "",
    )

    /** [hostRandom] and [guestRandom] are what each side draws, in order. A QR code gives [link], its absence [shortCode]. */
    @Serializable
    class PairingCase(
        val name: String,
        val case: Int,
        val vault: String,
        val origin: String,
        val mailbox: String,
        val host: DeviceCase,
        val guest: DeviceCase,
        val hostRandom: List<String>,
        val guestRandom: List<String>,
        val link: String? = null,
        val shortCode: String? = null,
        val lan: String? = null,
        val commitment: String,
        val response: String,
        val reveal: String,
        val transcript: String,
        val code: String,
        val enrolmentToken: String,
        val enrolmentTokenSha256: String,
    )

    @Serializable
    class DeviceCase(val id: String, val name: String, val platform: String, val x25519: String, val ed25519: String)

    @Serializable
    class RefusedLinkCase(val name: String, val link: String, val error: String)

    /**
     * In the case [pairing], [message] is read at [step] in the place of the right one. For a `reveal`, the host answered [commitment] when
     * there is one, and its keyring also has the devices [known].
     */
    @Serializable
    class RefusedPairingCase(
        val name: String,
        val pairing: Int,
        val step: String,
        val error: String,
        val message: String,
        val commitment: String? = null,
        val known: List<DeviceCase> = emptyList(),
    )

    /** What someone in the middle of the case [pairing] gives to each side, and the code that each then shows. */
    @Serializable
    class InTheMiddleCase(
        val name: String,
        val pairing: Int,
        val toHost: List<String>,
        val toGuest: String,
        val hostCode: String,
        val guestCode: String,
        /** The false QR code that the host reads, and what the guest hears of a false host: where the guest shows the code. */
        val link: String? = null,
        val lan: String? = null,
    )

    @Serializable
    class ShownCase(val name: String, val text: String, val isShown: Boolean)

    @Serializable
    class ShortCodeCase(val name: String, val typed: String, val code: String, val mailbox: String)

    @Serializable
    class TypedCase(val name: String, val typed: String)

    /** The [pages] of a journal, read by [reader] as the versions of [steps] of the keyring come in force. */
    @Serializable
    class LaterKeyCase(val name: String, val reader: String, val x25519Private: String, val pages: List<List<String>>, val steps: List<LaterKeyStep>)

    /**
     * With the version [held] in force, the journal is read from the page [from] to its end. [read] are the entries that count then and did not before, by
     * author and counter; [refused] tells whether one is left out for good, [waits] what is waited for from then on.
     */
    @Serializable
    class LaterKeyStep(val held: Int, val from: Int, val read: List<ReadCase>, val refused: Boolean, val waits: WaitCase?)

    @Serializable
    class ReadCase(val author: String, val counter: Long)

    /** The lowest [epoch] that something waits for, and the first page where something does. */
    @Serializable
    class WaitCase(val page: Int, val epoch: Long)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val shared: CryptoVectors by lazy { json.decodeFromString(cryptoVectorsJson("vectors-v1.json")) }
        val pairingShown: PairingShownVectors by lazy { json.decodeFromString(cryptoVectorsJson("pairing-shown-v1.json")) }
    }
}

/** spec/crypto/pairing-shown-v1.json: the pairing by a QR code that the new device shows. */
@Serializable
internal class PairingShownVectors(
    val attempts: List<CryptoVectors.PairingCase>,
    val links: List<LinkCase>,
    val linkRefused: List<CryptoVectors.RefusedLinkCase>,
    val lanLongest: List<LanCase>,
    val lanRefused: List<LanCase>,
    val refused: List<CryptoVectors.RefusedPairingCase>,
    val inTheMiddle: List<CryptoVectors.InTheMiddleCase>,
) {
    @Serializable
    class LinkCase(val name: String, val link: String, val port: Int, val address: String)

    /** [error] is that of the check that refuses [message], if one does. */
    @Serializable
    class LanCase(val name: String, val message: String, val error: String = "")
}
