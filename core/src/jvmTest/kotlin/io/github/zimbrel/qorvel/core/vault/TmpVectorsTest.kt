package io.github.zimbrel.qorvel.core.vault

import io.github.zimbrel.qorvel.core.crypto.CryptoVectors
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class TmpVectorsTest {
    @Test
    fun all() = runTest {
        Libsodium.load()
        assertEquals(21, CryptoVectors.shared.keyringLater.size)
        val wrong = CryptoVectors.shared.keyringLater.filter { case ->
            runCatching { KeyringBody.parse(case.inside.hexToByteArray(), case.epoch).toBytes(case.epoch).toHexString() }.getOrNull() != case.written
        }.map { it.name }
        assertEquals(emptyList(), wrong)
    }
}
