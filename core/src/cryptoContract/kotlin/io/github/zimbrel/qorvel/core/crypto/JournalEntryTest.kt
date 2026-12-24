package io.github.zimbrel.qorvel.core.crypto

import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Entries of the journal against the shared vectors. */
class JournalEntryTest {

    private val vectors = CryptoVectors.shared
    private val first = vectors.journalEntry.first()

    @BeforeTest
    fun load() = runTest { Libsodium.load() }

    @Test
    fun aKnownNonceGivesTheEntryOfTheVectors() {
        assertEquals(listOf(256, 256, 256, 256, 1_024, 1_024), vectors.journalEntry.map { it.sealed.length / 2 - 61 }, "tiers of the cases")
        vectors.journalEntry.forEach { case ->
            val body = entryBody(identifier(case.author), case.counter, case.records())
            assertEquals(case.body, body.toHexString(), case.name)
            val sealed = sealSigned(body, case.place(), secret(case.vaultKey), secret(case.authorSeed), case.nonce.hexToByteArray())
            assertEquals(case.sealed, sealed.toHexString(), case.name)
        }
    }

    @Test
    fun anEntryGivesBackWhatItsAuthorWrote() {
        vectors.journalEntry.forEach { case ->
            assertEquals(case.epoch, signedEpoch(case.sealed.hexToByteArray()), case.name)
            val entry = open(case, case.sealed.hexToByteArray())
            assertEquals(identifier(case.entry), entry.identifier, case.name)
            assertEquals(case.epoch, entry.epoch, case.name)
            assertEquals(identifier(case.author), entry.author, case.name)
            assertEquals(case.counter, entry.counter, case.name)
            assertEquals(case.records(), entry.records, case.name)
            assertEquals(case.body, entry.body.toHexString(), case.name)
        }
    }

    @Test
    fun everyChangeIsRefusedByItsOwnCheck() {
        val errors = setOf("version", "length", "decryption", "padding", "content", "author", "signature")
        assertEquals(errors, vectors.journalEntryRefused.map { it.error }.toSet())
        vectors.journalEntryRefused.forEach { case ->
            assertRefused(case.error, case.name) {
                openEntry(case.sealed.hexToByteArray(), identifier(case.vault), secret(case.vaultKey)) { author ->
                    case.authorPublic.hexToByteArray().takeIf { author == identifier(case.author) }
                }
            }
        }
    }

    @Test
    fun theEpochOfWhatIsNoEntryIsNotRead() {
        assertRefused("length", "empty") { signedEpoch(ByteArray(0)) }
        assertRefused("version", "other version") { signedEpoch(byteArrayOf(2)) }
        assertRefused("length", "over the largest tier") { signedEpoch(byteArrayOf(1) + ByteArray(44 + 1_048_576 + 16)) }
    }

    /** What a device sends again after its branch of the vault lost: same body, new place. */
    @Test
    fun theSameBodyIsSealedAgainElsewhere() {
        val body = first.body.hexToByteArray()
        val place = entryPlace(identifier(first.vault), Identifier(randomBytes(16)), 2)
        val sealed = List(2) { sealSigned(body, place, secret(first.vaultKey), secret(first.authorSeed)) }
        assertFalse(sealed[0].contentEquals(sealed[1]), "two nonces")
        sealed.forEach {
            val entry = open(first, it)
            assertContentEquals(body, entry.body)
            assertEquals(place.identifier, entry.identifier)
            assertEquals(2L, entry.epoch)
        }
    }

    @Test
    fun aBodyOverTheLargestTierIsRefusedBeforeItIsSent() {
        val largest = ByteArray(524_288 - 64 - 1)
        assertEquals(45 + 524_288 + 16, seal(largest).size)
        assertRefused("tooLarge", "one byte more") { seal(largest + 0) }
    }

    @Test
    fun aFieldAddedLaterIsIgnored() {
        val body = first.body.hexToByteArray().decodeToString().replaceFirst("{", "{\"later\":{\"author\":1},").encodeToByteArray()
        assertEquals(first.records(), open(first, seal(body)).records)
    }

    @Test
    fun anAuthorOrACounterNoReaderWouldTakeIsNotWritten() {
        val records = JsonArray(emptyList())
        listOf(0L, -1L, 1L shl 53).forEach { counter ->
            assertFailsWith<IllegalArgumentException> { entryBody(identifier(first.author), counter, records) }
        }
        assertFailsWith<IllegalArgumentException> { entryBody(Identifier.RECOVERY, 1, records) }
    }

    @Test
    fun theTextOfAnEntryTellsNothingOfItsContent() {
        assertEquals("JournalEntry(${first.entry})", open(first, first.sealed.hexToByteArray()).toString())
    }

    private fun seal(body: ByteArray) = sealSigned(body, first.place(), secret(first.vaultKey), secret(first.authorSeed))

    private fun open(case: CryptoVectors.EntryCase, entry: ByteArray): JournalEntry =
        openEntry(entry, identifier(case.vault), secret(case.vaultKey)) { author ->
            case.authorPublic.hexToByteArray().takeIf { author == identifier(case.author) }
        }

    private fun CryptoVectors.EntryCase.place() = entryPlace(identifier(vault), identifier(entry), epoch)

    private fun CryptoVectors.EntryCase.records(): JsonArray =
        Json.parseToJsonElement(body.hexToByteArray().decodeToString()).jsonObject.getValue("records").jsonArray

    private fun identifier(hex: String) = Identifier(hex.hexToByteArray())

    private fun secret(hex: String) = SecretBytes(hex.hexToByteArray())
}
