package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.StorageException
import io.github.zimbrel.qorvel.core.vault.HostStorage
import io.github.zimbrel.qorvel.core.vault.PairingUnderWayException
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.seconds

/** What a device of [vault], known by its [deviceToken], asks of the Docker storage at [baseUrl] to add another one: the exchange goes through [pairing], which asks at its own pace. */
class HttpHostStorage(
    client: HttpClient,
    baseUrl: String,
    private val vault: String,
    deviceToken: String,
    pace: StoragePace = StoragePace(),
    private val pairing: PairingClient = PairingClient(client, baseUrl, deviceToken, pace = pace),
) : HostStorage {
    /** The device whose approval the storage has, or may have. */
    private var approved: String? = null

    /** For the user to know when another code is worth asking for. */
    private suspend fun <T> telling(ask: suspend () -> T): T = try {
        ask()
    } catch (e: PairingRefused) {
        throw e.retryAfterSeconds?.let { StorageException(retryAfter = it.seconds) } ?: e
    }

    /** The storage opens one mailbox for a device at a time. */
    override suspend fun open(mailbox: String) {
        try {
            telling { pairing.open(vault, mailbox) }
        } catch (e: PairingRefused) {
            throw if (e.status == HttpStatusCode.Conflict.value) PairingUnderWayException() else e
        }
    }

    override suspend fun commitment(mailbox: String): ByteArray = telling { pairing.waitSlot(mailbox, PairingSlot.Commitment) }

    override suspend fun commitmentNow(mailbox: String): ByteArray? = try {
        telling { pairing.read(mailbox, PairingSlot.Commitment) }
    } catch (_: PairingEnded) {
        null
    }

    /** A slot that is taken was filled by this very device, whose answer was lost: a new attempt settles it. */
    override suspend fun respond(mailbox: String, response: ByteArray) = try {
        telling { pairing.fill(mailbox, PairingSlot.Response, response) }
    } catch (e: PairingRefused) {
        throw if (e.status == HttpStatusCode.Conflict.value) PairingEnded() else e
    }

    override suspend fun reveal(mailbox: String): ByteArray = telling { pairing.waitSlot(mailbox, PairingSlot.Reveal) }

    override suspend fun approve(mailbox: String, device: String, enrolmentTokenHash: ByteArray) {
        try {
            pairing.approve(vault, mailbox, device, enrolmentTokenHash)
            approved = device
        } catch (e: PairingRefused) {
            if (e.code != "device_exists") throw e
            // It has its token by a former approval of this very device, whose answer was lost. Otherwise nobody here knows who has it.
            if (approved != device) throw PairingEnded()
        } catch (e: PairingEnded) {
            throw e
        } catch (e: Exception) {
            approved = device
            throw e
        }
    }

    override suspend fun isOpen(mailbox: String): Boolean = try {
        pairing.read(mailbox, PairingSlot.Reveal)
        true
    } catch (_: PairingEnded) {
        false
    }

    override suspend fun close(mailbox: String) = pairing.close(vault, mailbox)

    override fun askAgain() = pairing.askAgain()
}
