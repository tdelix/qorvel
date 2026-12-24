package io.github.zimbrel.qorvel.core.crypto

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * One package to read when the encryption is reviewed. The other modules cannot call libsodium: core takes it as an
 * implementation dependency, which their compilation does not see.
 */
class LibsodiumIsolationTest {

    @Test
    fun onlyTheCryptoPackageCallsLibsodium() {
        val binding = "com." + "ionspin"
        val callers = File(System.getProperty("qorvel.core.sources")).walk()
            .filter { it.extension == "kt" && binding in it.readText() }
            .map { it.parentFile.invariantSeparatorsPath.substringAfter("/kotlin/") }
            .toSet()
        assertTrue(callers.isNotEmpty(), "no source read")
        assertEquals(setOf("io/github/zimbrel/qorvel/core/crypto"), callers)
    }
}
