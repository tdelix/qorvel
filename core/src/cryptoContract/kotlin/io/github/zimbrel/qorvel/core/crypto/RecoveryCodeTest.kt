package io.github.zimbrel.qorvel.core.crypto

import java.security.MessageDigest
import java.util.Locale
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlinx.coroutines.test.runTest

/** The 24 words against the reference vectors of BIP-39 for the English list. */
class RecoveryCodeTest {

    private val vectors = CryptoVectors.shared
    private val cases = vectors.bip39.filter { it.entropy.length == 64 }

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun theListIsTheOneOfTheStandard() {
        val published = BIP39_ENGLISH_WORDS.joinToString("") { "$it\n" }.encodeToByteArray()
        assertEquals(
            "2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda",
            MessageDigest.getInstance("SHA-256").digest(published).toHexString(),
        )
    }

    @Test
    fun entropyGivesTheReferenceWords() {
        assertEquals(8, cases.size, "reference vectors of 24 words")
        cases.forEach { assertEquals(it.words, RecoveryCode.of(SecretBytes(it.entropy.hexToByteArray())).words.joinToString(" "), it.name) }
    }

    @Test
    fun theReferenceWordsGiveTheEntropyBack() {
        cases.forEach { assertEquals(it.entropy, entropyOf(it.words), it.name) }
    }

    @Test
    fun codesOfAnotherLengthAreRefusedThoughValidElsewhere() {
        val shorter = vectors.bip39 - cases.toSet()
        assertEquals(16, shorter.size, "reference vectors of 12 and 18 words")
        shorter.forEach {
            assertEquals(it.words.split(" ").size, assertIs<RecoveryCode.Reading.WrongWordCount>(RecoveryCode.read(it.words)).count, it.name)
            assertFailsWith<IllegalArgumentException>(it.name) { RecoveryCode.of(SecretBytes(it.entropy.hexToByteArray())) }
        }
    }

    @Test
    fun capitalsAndWhiteSpaceAreTolerated() {
        assertEquals(2, vectors.bip39Tolerated.size)
        vectors.bip39Tolerated.forEach { assertEquals(it.entropy, entropyOf(it.typed), it.name) }
    }

    /** In Turkish, the small letter of I is not i. */
    @Test
    fun capitalsAreReadAlikeInEveryLanguage() {
        val before = Locale.getDefault()
        Locale.setDefault(Locale.forLanguageTag("tr"))
        try {
            cases.forEach { assertEquals(it.entropy, entropyOf(it.words.uppercase()), it.name) }
            assertEquals(listOf("indicate"), RecoveryCode.complete("INDI"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun eachMistakeHasItsOwnRefusal() {
        assertEquals(setOf("wordCount", "unknownWord", "checksum"), vectors.bip39Refused.map { it.error }.toSet())
        vectors.bip39Refused.forEach { case ->
            val reading = RecoveryCode.read(case.typed)
            when (case.error) {
                "wordCount" -> assertEquals(case.count, assertIs<RecoveryCode.Reading.WrongWordCount>(reading, case.name).count, case.name)
                "unknownWord" -> assertEquals(case.position, assertIs<RecoveryCode.Reading.UnknownWord>(reading, case.name).position, case.name)
                else -> assertIs<RecoveryCode.Reading.WrongChecksum>(reading, case.name)
            }
        }
    }

    @Test
    fun noTextOfACodeOrOfAReadingHoldsAWord() {
        val code = RecoveryCode.of(SecretBytes(cases.last().entropy.hexToByteArray()))
        val readings = listOf(cases.last().words, "qorvel " + cases.last().words.substringAfter(" ")).map { RecoveryCode.read(it) }
        val texts = (readings + code).map { it.toString() }
        (code.words + "qorvel" + cases.last().entropy).forEach { secret ->
            texts.forEach { assertFalse(Regex("\\b$secret\\b", RegexOption.IGNORE_CASE) in it, it) }
        }
    }

    @Test
    fun fourLettersFindTheWord() {
        BIP39_ENGLISH_WORDS.forEach { word ->
            assertEquals(word, RecoveryCode.complete(word.take(4)).first(), word)
            if (word.length >= 4) assertEquals(listOf(word), RecoveryCode.complete(word.take(4)), word)
        }
    }

    @Test
    fun fewerLettersOfferEveryWordThatStartsSo() {
        assertEquals(listOf("zebra", "zero", "zone", "zoo"), RecoveryCode.complete(" Z"))
        assertEquals(emptyList(), RecoveryCode.complete("xq"))
        assertEquals(emptyList(), RecoveryCode.complete(" "))
    }

    private fun entropyOf(typed: String): String =
        assertIs<RecoveryCode.Reading.Valid>(RecoveryCode.read(typed)).entropy.read { it.toHexString() }
}
