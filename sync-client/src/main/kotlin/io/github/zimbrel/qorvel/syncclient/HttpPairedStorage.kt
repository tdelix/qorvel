package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.vault.KeyringVersion
import io.github.zimbrel.qorvel.core.vault.PairedStorage
import io.ktor.client.HttpClient

/** What a device that another one lets in asks of the Docker storage at [baseUrl]: the exchange goes through [pairing], which asks at its own pace. */
class HttpPairedStorage(client: HttpClient, baseUrl: String, private val pairing: PairingClient = PairingClient(client, baseUrl)) : PairedStorage {
    private val storage = HttpRecoveryStorage(client, baseUrl)

    override suspend fun enrol(mailbox: String, enrolmentToken: ByteArray): String = pairing.waitEnrolment(mailbox, enrolmentToken)

    override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = storage.keyring(vault, deviceToken, version)
}
