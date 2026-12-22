package io.github.zimbrel.qorvel.core.crypto

import java.io.File
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The groups of spec/crypto/vectors-v1.json this code plays; bytes are in hexadecimal. The other groups are left out. */
@Serializable
internal class CryptoVectors(
    val version: Int,
    val hmacSha256: List<HmacCase>,
    val hkdfSha256: List<HkdfCase>,
    val bip39: List<Bip39Case>,
    val bip39Tolerated: List<ToleratedCase>,
    val bip39Refused: List<RefusedCase>,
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

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        val shared: CryptoVectors by lazy { json.decodeFromString(File(System.getProperty("qorvel.crypto.vectors")).readText()) }
    }
}
