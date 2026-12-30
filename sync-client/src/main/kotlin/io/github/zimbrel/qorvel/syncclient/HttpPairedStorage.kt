package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.vault.FirstSlot
import io.github.zimbrel.qorvel.core.vault.KeyringVersion
import io.github.zimbrel.qorvel.core.vault.GuestStorage
import io.ktor.client.HttpClient
import io.ktor.http.HttpStatusCode

/** What a device that another one lets in asks of the Docker storage at [baseUrl]: the exchange goes through [pairing], which asks at its own pace. */
class HttpPairedStorage(client: HttpClient, baseUrl: String, pace: StoragePace = StoragePace(), private val pairing: PairingClient = PairingClient(client, baseUrl, pace = pace)) : GuestStorage {
    private val storage = HttpRecoveryStorage(client, baseUrl, pace = pace)

    override suspend fun look(mailbox: String): FirstSlot = try {
        if (pairing.read(mailbox, PairingSlot.Commitment) == null) FirstSlot.EMPTY else FirstSlot.FILLED
    } catch (_: PairingEnded) {
        FirstSlot.NO_MAILBOX
    }

    override suspend fun commit(mailbox: String, commitment: ByteArray, closeTokenHash: ByteArray) = leave(mailbox, PairingSlot.Commitment, commitment, closeTokenHash)

    override suspend fun response(mailbox: String): ByteArray = pairing.waitSlot(mailbox, PairingSlot.Response)

    override suspend fun reveal(mailbox: String, reveal: ByteArray) = leave(mailbox, PairingSlot.Reveal, reveal)

    override suspend fun giveUp(mailbox: String, closeToken: ByteArray) = pairing.closeByCommitter(mailbox, closeToken)

    /** Somebody else has filled the slot, or this very device, whose answer was lost: a new attempt settles both. */
    private suspend fun leave(mailbox: String, slot: PairingSlot, bytes: ByteArray, closeTokenHash: ByteArray? = null) = try {
        pairing.fill(mailbox, slot, bytes, closeTokenHash)
    } catch (e: PairingRefused) {
        throw if (e.status == HttpStatusCode.Conflict.value) PairingEnded() else e
    }

    override suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): String = pairing.waitEnrolment(mailbox, enrolmentToken)

    override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = storage.keyring(vault, deviceToken, version)
}
