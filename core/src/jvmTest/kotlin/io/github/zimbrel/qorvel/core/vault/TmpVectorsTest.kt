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
        val wrong = CryptoVectors.shared.keyringLater.filter { case ->
            val found = runCatching { KeyringBody.parse(case.inside.hexToByteArray(), case.epoch).toBytes(case.epoch).toHexString() }
            found.exceptionOrNull()?.let { println(case.name + " " + it::class.simpleName) }
            found.getOrNull() != case.written || found.exceptionOrNull() is StackOverflowError
        }.map { it.name }
        assertEquals(emptyList(), wrong)
    }
}
