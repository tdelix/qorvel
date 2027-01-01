package io.github.zimbrel.qorvel.core.backup

import io.github.zimbrel.qorvel.core.crypto.DevicePairStore
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KEYRING_LABEL
import io.github.zimbrel.qorvel.core.crypto.KEY_BYTES
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringBody
import io.github.zimbrel.qorvel.core.crypto.KeyringDevice
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.NONCE_BYTES
import io.github.zimbrel.qorvel.core.crypto.PaddingTiers
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SecretBytes
import io.github.zimbrel.qorvel.core.crypto.aeadSeal
import io.github.zimbrel.qorvel.core.crypto.ed25519PublicKey
import io.github.zimbrel.qorvel.core.crypto.ed25519Sign
import io.github.zimbrel.qorvel.core.crypto.insideData
import io.github.zimbrel.qorvel.core.crypto.pad
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sealBackup
import io.github.zimbrel.qorvel.core.crypto.sealEnvelope
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.crypto.u16
import io.github.zimbrel.qorvel.core.crypto.u32
import io.github.zimbrel.qorvel.core.crypto.vaultKeyPurpose
import io.github.zimbrel.qorvel.core.crypto.x25519PublicKey
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.inMemoryDriver
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import io.github.zimbrel.qorvel.core.profile.PinAttempt
import io.github.zimbrel.qorvel.core.profile.PinPass
import io.github.zimbrel.qorvel.core.profile.ProfileChange
import io.github.zimbrel.qorvel.core.secret.FakeDeviceKey
import io.github.zimbrel.qorvel.core.sources.SecretField
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.github.zimbrel.qorvel.core.sync.JournalCounters
import io.github.zimbrel.qorvel.core.sync.ReceivedRecords
import io.github.zimbrel.qorvel.core.sync.SealOutcome
import io.github.zimbrel.qorvel.core.sync.SourceDeposits
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.HouseholdVault
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultState
import io.github.zimbrel.qorvel.core.vault.WordsFault
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.Uuid
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlinx.io.Buffer
import kotlinx.io.RawSource
import kotlinx.io.buffered
import kotlinx.io.readByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray

/** A vault taken back on a device that has none, all the others being lost. Fictive values only. */
class VaultRestoreTest {
    private val drivers = List(3) { inMemoryDriver() }
    private val clock = SettableClock()
    private val testScope = TestScope()
    private val io = StandardTestDispatcher(testScope.testScheduler)
    private lateinit var tv: JournalBench
    private lateinit var blank: JournalBench
    private lateinit var words: String
    private lateinit var source: String
    private lateinit var child: String

    @AfterTest
    fun closeDrivers() = drivers.forEach { it.close() }

    private fun test(body: suspend () -> Unit) = testScope.runTest {
        tv = JournalBench.launch(drivers[0], clock, io)
        tv.profiles.ensureDefault()
        words = tv.makeVault()
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        tv.guides.link(source, tv.guides.add("https://example.invalid/guide.xml"), GuideOrigin.MANUAL)
        child = tv.profiles.createChild("Zoé", tv.pins.secretOf(Pin.of("1234")!!))!!
        tv.editor.profile(child).addFavourite(Delivered(Channel(source, "one"), "One"))
        tv.history.add(child, Channel(source, "one"), 5.minutes)
        clock.instant += 1.minutes
        blank = JournalBench.launch(drivers[1], clock, io, BLANK)
        body()
    }

    private suspend fun JournalBench.export() = Buffer().also { assertEquals(ExportOutcome.Done(emptyList()), backup.export(it)) }.readByteArray()

    private suspend fun JournalBench.read(file: ByteArray, typed: String = words) = restore.read(Buffer().apply { write(file) }, typed)

    private suspend fun JournalBench.found(file: ByteArray) = assertIs<RestoreReading.Found>(read(file)).vault

    /** No storage brings the turn of anybody: it would wait for good. */
    @Test
    fun aSourceTakenBackIsReadHereWithoutAStorage() = test {
        blank.found(tv.export()).use { assertEquals(RestoreOutcome.RESTORED, it.restore(DeviceDescription("Bedroom", "android-tv"))) }
        val taken = blank.registry.all().single()
        assertEquals(source to null, taken.id to taken.last_refreshed_at)
        val deposits = SourceDeposits(blank.database, blank.household, io)
        assertFalse(deposits.awaitsItsTurn(taken))
        assertNull(deposits.asideOf(taken))
    }

    @Test
    fun theWordsAndTheFileTakeEverythingBack() = test {
        val file = tv.export()
        val outcome = blank.found(file).use { vault ->
            assertEquals(listOf("Living room" to "android-tv"), vault.devices.map { it.name to it.platform })
            assertEquals("RestorableVault(hidden)", "$vault")
            vault.restore(HERE)
        }
        assertEquals(RestoreOutcome.RESTORED, outcome)

        val next = JournalBench.launch(drivers[1], clock, io, BLANK)
        assertEquals(VaultState.OPEN, next.household.state())
        assertEquals("Panel", next.rows.get(source)?.name)
        assertEquals("fictive-pass", next.secrets.get(SecretField.PASSWORD.keyOf(source)))
        assertEquals("https://example.invalid/guide.xml", next.guides.guidesOf(source).single().let { next.guides.get(it.guideId) }?.url)
        assertIs<PinAttempt.Right>(next.pins.attempt(child, Pin.of("1234")!!))
        assertEquals(setOf(Channel(source, "one")), next.editor.profile(child).favourites())
        assertEquals(listOf("one"), next.texts("SELECT channel_key FROM history"))
        assertEquals(tv.profiles.all().map { it.id }.toSet(), next.profiles.all().map { it.id }.toSet())
    }

    @Test
    fun theWordsAddThisDeviceAfterTheKeyringOfTheFile() = test {
        val file = tv.export()
        blank.found(file).use { it.restore(HERE, without = emptySet()) }
        blank.household.open()!!.use { restored ->
            assertEquals(listOf(2L, 2L), listOf(restored.keyring.version, restored.keyring.epoch))
            assertEquals(listOf("Living room", "Bedroom"), restored.keyring.body.devices.map { it.name })
            assertContentEquals(restored.pairs.signing.publicKey, restored.keyring.signingKeyOf(restored.author))
            // The device that made the file takes it as what comes next.
            tv.household.open()!!.use { former ->
                assertEquals(former.keyring.vault, restored.keyring.vault)
                former.keyring.openNext(restored.keyring.bytes, KeyringReader(former.author, former.pairs.sealing.privateKey))!!.use { assertContentEquals(restored.keyring.hash, it.hash) }
            }
        }
        assertEquals(listOf("1", "2"), blank.texts("SELECT version || '' FROM keyring ORDER BY version"))
        // It writes at once, for itself and for the others.
        clock.instant += 1.minutes
        blank.registry.setOffset(source, 60)
        assertEquals(SealOutcome.DONE, blank.seal())
        assertEquals(1L, blank.entries().first().counter)
        assertEquals(ExportOutcome.Done(emptyList()), blank.backup.export(Buffer()))
    }

    /** What the file says of a device that stays is read again from the journal. Of one that leaves, nobody else will: it is taken as the keyring says it. */
    @Test
    fun theEntriesThatTheFileStandsForAreKnownHereOnceTheirDeviceIsOut() = test {
        assertEquals(SealOutcome.DONE, tv.seal())
        val written = tv.household.open()!!.use { JournalCounters(tv.database).writtenBy(it.author) }
        assertTrue(written.values.single().max > 0)
        val file = tv.export()
        assertEquals(RestoreOutcome.RESTORED, blank.found(file).use { vault -> vault.restore(HERE, without = vault.devices.map { it.id }.toSet()) })
        assertEquals(written, JournalCounters(blank.database).held())
        assertEquals("0", blank.texts("SELECT last_counter || '' FROM vault").single(), "they are not its own")
        val other = JournalBench.launch(drivers[2], clock, io, OTHER)
        assertEquals(RestoreOutcome.RESTORED, other.found(file).use { it.restore(HERE, without = emptySet()) })
        assertEquals(emptyMap(), JournalCounters(other.database).held())
    }

    /** A file may be older than the sale, the theft or the leaving of a device that it names. */
    @Test
    fun theDevicesOfTheFileLoseTheirPlaceUnlessTheyAreKept() = test {
        tv.admit(JournalBench.launch(drivers[2], clock, io, OTHER))
        assertEquals(RestoreOutcome.RESTORED, blank.found(tv.export()).use { it.restore(HERE) })
        blank.household.open()!!.use { restored ->
            assertEquals(listOf(false, false, true), restored.keyring.body.devices.map { it.isActive })
        }
    }

    @Test
    fun whatIsProposedDependsOnWhereTheDevicesWereRead() {
        val devices = listOf(VaultDevice("a1", "Living room", "android-tv"), VaultDevice("b2", "Bedroom", "fire-tv"))
        val all = setOf("a1", "b2")
        assertEquals(ProposedPlaces(leaving = all), proposedPlaces(devices, DevicesFrom.BACKUP))
        assertEquals(ProposedPlaces(leaving = emptySet()), proposedPlaces(devices, DevicesFrom.STORAGE))
        assertEquals(ProposedPlaces(leaving = all, unanswered = all), proposedPlaces(devices, DevicesFrom.SPOILED_STORAGE))
    }

    @Test
    fun theDevicesLeftOutLoseTheirPlaceAndTheKeysChange() = test {
        val file = tv.export()
        val lost = blank.found(file).use { vault ->
            assertFailsWith<IllegalArgumentException> { vault.restore(HERE, without = setOf("fictive")) }
            vault.devices.single().id.also { assertEquals(RestoreOutcome.RESTORED, vault.restore(HERE, without = setOf(it))) }
        }
        blank.household.open()!!.use { restored ->
            assertEquals(2L, restored.keyring.epoch)
            val device = restored.keyring.body.devices.single { "${it.identifier}" == lost }
            assertFalse(device.isActive)
            assertEquals(0L, device.seen!!.max, "it had sent nothing")
            assertNull(restored.keyring.signingKeyOf(device.identifier))
        }
        // Its later backups are refused from then on.
        clock.instant += 1.minutes
        tv.registry.setOffset(source, 90)
        assertEquals(ImportOutcome.UNKNOWN_AUTHOR, blank.backup.import(Buffer().apply { write(tv.export()) }, words))
    }

    /** The others stay, and what the author of the file had told of itself is still taken. */
    @Test
    fun oneDeviceOfSeveralIsLeftOut() = test {
        val other = JournalBench.launch(drivers[2], clock, io, OTHER)
        tv.admit(other)
        assertEquals(SealOutcome.DONE, tv.seal())
        val told = tv.entries().last().counter
        blank.found(tv.export()).use { vault ->
            val lost = vault.devices.single { it.name == "Living room" }.id
            assertEquals(2, vault.devices.size)
            assertEquals(RestoreOutcome.RESTORED, vault.restore(HERE, without = setOf(lost)))
        }
        blank.household.open()!!.use { restored ->
            assertEquals(listOf("Living room" to told, "Bedroom" to null, "Bedroom" to null), restored.keyring.body.devices.map { it.name to it.seen?.max })
            other.household.open()!!.use { left ->
                left.keyring.openNext(restored.keyring.bytes, KeyringReader(left.author, left.pairs.sealing.privateKey))!!.close()
            }
        }
    }

    /** The profiles of the backup say nothing of it: those that are here do. */
    @Test
    fun whereAnAdultHasAPinItIsNeededToTakeAVaultBack() = test {
        blank.profiles.ensureDefault()
        val granny = blank.profiles.current().id
        blank.profiles.setPin(granny, blank.pins.secretOf(Pin.of("1379")!!))
        blank.found(tv.export()).use { vault ->
            val before = blank.everything()
            for (passes in listOf(emptyList(), listOf(PinPass(child)))) for (isInPlace in listOf(false, true)) assertEquals(RestoreOutcome.PIN_NEEDED, vault.restore(HERE, isInPlace = isInPlace, by = passes))
            assertEquals(before, blank.everything())
            assertEquals(RestoreOutcome.RESTORED, vault.restore(HERE, by = listOf(PinPass(granny))))
        }
    }

    @Test
    fun aRestoreThatIsDoneIsSaidEvenToWhoLeaves() = test {
        val vault = blank.found(tv.export())
        var said: RestoreOutcome? = null
        val job = testScope.launch { said = vault.restore(HERE) }
        while (blank.texts("SELECT count(*) || '' FROM vault") == listOf("0")) yield()
        job.cancel()
        job.join()
        vault.close()
        assertEquals(RestoreOutcome.RESTORED, said)
    }

    /** As on a device just installed, where nothing called the library of the keys yet. */
    @Test
    fun theFirstThingALaunchDoesMayBeToRestore() {
        val java = "${System.getProperty("java.home")}/bin/java"
        val process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), FirstRestore::class.java.name).redirectErrorStream(true).start()
        val told = process.inputStream.bufferedReader().readText()
        assertEquals(0, process.waitFor(), told)
        assertTrue("$DAMAGED_FILE" in told, told)
    }

    @Test
    fun whatIsNoCodeIsSaidBeforeTheFileIsRead() = test {
        val untouched = object : RawSource {
            override fun readAtMostTo(sink: Buffer, byteCount: Long): Long = error("the file was read")
            override fun close() = Unit
        }.buffered()
        val typed = words.split(" ")
        fun wrong(fault: WordsFault) = RestoreReading.WrongWords(fault)
        assertEquals(wrong(WordsFault.WrongCount(23)), blank.restore.read(untouched, typed.drop(1).joinToString(" ")))
        assertEquals(wrong(WordsFault.UnknownWord(5)), blank.restore.read(untouched, typed.mapIndexed { at, word -> if (at == 4) "fictive" else word }.joinToString(" ")))
        assertEquals(wrong(WordsFault.WrongChecksum), blank.restore.read(untouched, "abandon ".repeat(24)))
        assertFalse("fictive" in "${wrong(WordsFault.UnknownWord(5))}")
    }

    @Test
    fun anotherFileOrOtherWordsChangeNothing() = test {
        val file = tv.export()
        val before = blank.everything()
        assertEquals(RestoreReading.Refused(ImportOutcome.NOT_OPENED), blank.read(file, "abandon ".repeat(23) + "art"))
        assertEquals(RestoreReading.Refused(ImportOutcome.NOT_OPENED), blank.read(file.copyOf().also { it[400] = (it[400].toInt() xor 1).toByte() }))
        assertEquals(RestoreReading.Refused(ImportOutcome.DAMAGED), blank.read(file.copyOf(file.size - 1)))
        assertEquals(RestoreReading.Refused(ImportOutcome.UNKNOWN_FORMAT), blank.read("Any text that is long enough to be read.".encodeToByteArray()))
        // Read and left: nothing is written before it is restored.
        blank.found(file).close()
        assertEquals(before, blank.everything())
        assertEquals(VaultState.NONE, blank.household.state())
    }

    @Test
    fun aFailureHalfwayLeavesNoVault() = test {
        val file = tv.export()
        blank.profiles.ensureDefault()
        val before = blank.everything(isWithSettings = false).filterKeys { it != "source_secret" }
        blank.found(file).use { vault ->
            blank.sql("CREATE TRIGGER fail_here BEFORE INSERT ON history BEGIN SELECT RAISE(ABORT, 'fictive'); END")
            val failure = assertFailsWith<Exception> { vault.restore(HERE) }.stackTraceToString()
            assertFalse("fictive-pass" in failure || words.substringBeforeLast(" ") in failure)
            blank.sql("DROP TRIGGER fail_here")
            assertEquals(before, blank.everything(isWithSettings = false).filterKeys { it != "source_secret" })
            assertEquals(VaultState.NONE, blank.household.state())
            assertNull(blank.secrets.get(SecretField.PASSWORD.keyOf(source)))
            assertEquals(RestoreOutcome.RESTORED, vault.restore(HERE), "the same file, once it works")
        }
    }

    /** What the device had before it has a vault is not lost, and waits to be told to the others. */
    @Test
    fun whatThisDeviceHeldStays() = test {
        blank.profiles.ensureDefault()
        val own = blank.profiles.current().id
        val mine = blank.registry.add("Mine", SourceAddress("other.invalid"), SourceSecrets.Xtream("fictive-user", "own-pass"))
        assertEquals(RestoreOutcome.RESTORED, blank.found(tv.export()).use { it.restore(HERE) })
        assertEquals(setOf("Panel", "Mine"), blank.rows.all().map { it.name }.toSet())
        assertEquals("own-pass", blank.secrets.get(SecretField.PASSWORD.keyOf(mine)))
        assertTrue(blank.profiles.all().any { it.id == own })
        assertTrue(setOf("source/$mine name", "profile/$own name").all { it in blank.waiting() })
        assertTrue(setOf("source/$source name", "source/$source access").all { it in blank.waiting() }, "the author may never have sent it")
    }

    @Test
    fun aDeviceWithAVaultRestoresNone() = test {
        val file = tv.export()
        val before = tv.everything()
        assertEquals(RestoreOutcome.HAS_VAULT, tv.found(file).use { it.restore(HERE) })
        assertEquals(before, tv.everything())
        assertEquals(RestoreOutcome.HAS_VAULT, tv.found(file).use { it.restore(HERE, isInPlace = true) }, "it opens it")
        assertEquals(before, tv.everything())
        // Nor one that lost the keys of its own, unless it is asked to: nothing of it is erased.
        val next = withoutItsKeys()
        val lost = next.everything()
        assertEquals(RestoreOutcome.HAS_VAULT, next.found(file).use { it.restore(HERE) })
        assertEquals(lost, next.everything())

        // The identifier of a device of the vault is taken: its keys are others.
        val twin = JournalBench.launch(drivers[2], clock, io)
        assertEquals(RestoreOutcome.KNOWN_DEVICE, twin.found(file).use { it.restore(HERE) })
        assertEquals(VaultState.NONE, twin.household.state())
    }

    @Test
    fun aWrongClockOrWhatNoDeviceWritesRestoresNothing() = test {
        val file = tv.export()
        val at = Hlc(clock.instant.toEpochMilliseconds(), 0, BLANK).encode()
        val digest = listOf("name" to "\"Eve\"", "is_child" to "0", "pin_hash" to "\"xyz\"", "pin_salt" to "\"00\"", "created_at" to "1")
            .joinToString(",", "[", "]") { (name, value) -> """{"record":"profile/P","field":"$name","value":$value,"clock":"$at"}""" }
        assertEquals(RestoreOutcome.DAMAGED, blank.found(sealed(digest)).use { it.restore(HERE) })
        assertEquals(VaultState.NONE, blank.household.state())

        clock.instant = FIXED_INSTANT - 400.days
        val late = JournalBench.launch(drivers[1], clock, io, BLANK)
        assertEquals(RestoreOutcome.CLOCK_REFUSED, late.found(file).use { it.restore(HERE) })
        assertEquals(listOf("0", "0", "0"), listOf("vault", "keyring", "outbox").map { late.texts("SELECT count(*) || '' FROM $it").single() })
    }

    /** A vault that holds nothing yet is a vault all the same. */
    @Test
    fun anEmptyBackupStillGivesTheVaultBack() = test {
        assertEquals(RestoreOutcome.RESTORED, blank.found(sealed("[]")).use { it.restore(HERE) })
        assertEquals(VaultState.OPEN, blank.household.state())
        // As on any device without a profile, the launch gives one.
        blank.profiles.ensureDefault()
        assertEquals(1, blank.profiles.all().count { !it.isChild })
    }

    @Test
    fun onceClosedItRestoresNothing() = test {
        val vault = blank.found(tv.export())
        vault.close()
        assertFailsWith<IllegalStateException> { vault.restore(HERE) }
        assertEquals(VaultState.NONE, blank.household.state())
    }

    /**
     * A file made by a device that lost its place, with what it still knows: which vault it is and the public keys of the words. It names itself as the
     * television, and chose the key.
     */
    private class Forged(val file: ByteArray, val vaultKey: ByteArray, val reader: KeyringReader)

    private suspend fun forged(): Forged = tv.household.open()!!.use { vault ->
        val recovery = vault.keyring.body.recovery
        val (chosen, sealing, signing) = List(3) { randomBytes(KEY_BYTES) }
        val author = Identifier(randomBytes(Identifier.SIZE))
        val self = KeyringDevice(author, "Living room", "android-tv", x25519PublicKey(SecretBytes(sealing)), ed25519PublicKey(SecretBytes(signing)), Identifier.RECOVERY)
        val body = KeyringBody(author, listOf(self), recovery, oldKeys = emptyList())
        val head = byteArrayOf(1) + vault.keyring.vault.toByteArray() + u32(9) + u32(1) + ByteArray(32) { 7 }
        val envelopes = body.recipients.entries.sortedBy { "${it.key}" }.map { (recipient, key) ->
            recipient.toByteArray() + sealEnvelope(SecretBytes(chosen), key, vaultKeyPurpose(vault.keyring.vault, 1, recipient))
        }
        val nonce = randomBytes(NONCE_BYTES)
        val inside = aeadSeal(SecretBytes(chosen), nonce, insideData(head), pad(body.toBytes(1), PaddingTiers.ENTRY))
        val unsigned = envelopes.fold(head + u16(envelopes.size)) { all, one -> all + one } + nonce + u32(inside.size.toLong()) + inside
        val bytes = unsigned + ed25519Sign(SecretBytes(signing), KEYRING_LABEL.encodeToByteArray() + unsigned)
        val reader = KeyringReader(author, SecretBytes(sealing))
        val file = Keyring.reopen(bytes, sha256(bytes), vault.keyring.vault, reader).use { keyring ->
            Buffer().also { sealBackup(it, keyring, author, SecretBytes(signing), emptyMap(), JsonArray(emptyList())) }.readByteArray()
        }
        Forged(file, chosen, reader)
    }

    /** Nothing in a file proves that whoever wrote it still has its place, nor that it did not choose the key. */
    @Test
    fun theKeyOfTheFileIsNeverThatOfTheVaultTakenBack() = test {
        val forged = forged()
        assertEquals(RestoreOutcome.RESTORED, blank.found(forged.file).use { it.restore(HERE) })
        blank.household.open()!!.use { restored ->
            assertFalse(restored.keyring.vaultKey.read { it.contentEquals(forged.vaultKey) })
        }
    }

    /** The new key is for whoever keeps its place: the list is what shuts a former device out, and the user alone knows who is on it. */
    @Test
    fun aDeviceOfTheFileReadsWhatFollowsOnlyIfItKeepsItsPlace() = test {
        val forged = forged()
        assertEquals(RestoreOutcome.RESTORED, blank.found(forged.file).use { vault -> vault.restore(HERE, without = vault.devices.map { it.id }.toSet()) })
        val other = JournalBench.launch(drivers[2], clock, io, OTHER)
        assertEquals(RestoreOutcome.RESTORED, other.found(forged.file).use { it.restore(HERE, without = emptySet()) })
        val opened = listOf(blank, other).map { bench ->
            val (keyring, vault) = bench.household.open()!!.use { it.keyring.bytes to it.keyring.vault }
            try {
                Keyring.reopen(keyring, sha256(keyring), vault, forged.reader).close()
                true
            } catch (e: RefusedBytesException) {
                assertEquals(RefusedBytesException.Check.RECIPIENTS, e.check)
                false
            }
        }
        assertEquals(listOf(false, true), opened)
    }

    /** The television at its next launch, the keys of the device being gone. */
    private suspend fun withoutItsKeys(): JournalBench {
        tv.rows.deleteSecret(DevicePairStore.OWNER)
        return JournalBench.launch(drivers[0], clock, io).also { assertEquals(VaultState.UNREADABLE, it.household.state()) }
    }

    /** Whoever follows it may be told as the database is written, before anything else in the app knows: its backups would have the name of the one of before. */
    @Test
    fun aDeviceThatGoesBackAsAnotherOneIsKnownByItsNewNameAtOnce() = test {
        val file = tv.export()
        val next = withoutItsKeys()
        val former = next.device
        val kept = mutableListOf<String?>()
        val following = testScope.launch(Dispatchers.Unconfined) { HouseholdVault(next.database, next.secrets, next.identity, clock, Dispatchers.Unconfined).keptAs().collect { kept += it } }
        assertEquals(RestoreOutcome.RESTORED, next.found(file).use { it.restore(HERE, isInPlace = true) })
        following.cancel()
        assertNotEquals(former, next.device)
        assertEquals(listOf<String?>(former, next.device), kept.toList())
    }

    /** What it had sent stays its own, what it had not is told again, and no number is given twice under one name. */
    @Test
    fun aDeviceThatLostItsKeysGoesBackAsAnotherOne() = test {
        val file = tv.export()
        assertEquals(SealOutcome.DONE, tv.seal())
        val sent = tv.journal.sealed(100)
        tv.journal.forget(sent)
        clock.instant += 1.minutes
        tv.registry.setOffset(source, 60)
        assertEquals(SealOutcome.DONE, tv.seal())
        assertEquals(1, tv.journal.sealed(100).size)
        val next = withoutItsKeys()
        val former = next.device
        clock.instant += 1.minutes
        assertEquals(RestoreOutcome.RESTORED, next.found(file).use { it.restore(HERE, isInPlace = true) })

        assertNotEquals(former, next.device)
        assertEquals(60L, next.rows.get(source)?.offset_minutes)
        assertEquals("fictive-pass", next.secrets.get(SecretField.PASSWORD.keyOf(source)))
        assertTrue("source/$source name" in next.waiting())
        next.household.open()!!.use { vault ->
            assertEquals(next.device, Uuid.fromByteArray(vault.author.toByteArray()).toString())
            assertEquals(listOf(2L, 2L), listOf(vault.keyring.version, vault.keyring.epoch))
            val (old, new) = vault.keyring.body.devices
            assertEquals(sent.last().counter, old.seen?.max, "not the one that was never sent")
            assertEquals(emptyList(), old.seen?.gaps)
            assertTrue(new.isActive)
            assertContentEquals(vault.pairs.signing.publicKey, new.signingKey)
        }
        assertEquals(SealOutcome.DONE, next.seal())
        assertEquals((1L..next.entries().size).toList(), next.entries().map { it.counter })
        clock.instant += 1.minutes
        next.registry.setOffset(source, 90)
        assertEquals(next.device, next.told().of("source/$source").values.first().hlc.deviceId)

        val later = JournalBench.launch(drivers[0], clock, io, next.texts("SELECT value FROM device_setting WHERE key = 'device_id'").single())
        assertEquals(VaultState.OPEN, later.household.state())
    }

    /** The television two launches later, the Keystore having lost the key that everything encrypted here depends on. */
    private suspend fun withoutItsDataKey(): JournalBench {
        val key = FakeDeviceKey()
        JournalBench.launch(drivers[0], clock, io, key = key)
        return JournalBench.launch(drivers[0], clock, io, key = key).also {
            assertNull(it.secrets.get(SecretField.PASSWORD.keyOf(source)))
            assertNull(it.logo())
            assertEquals(VaultState.UNREADABLE, it.household.state())
        }
    }

    private suspend fun JournalBench.logo() = (overlay.read("channel_meta/$source/one")["logo"]?.value as? OverlayValue.Text)?.value

    private suspend fun JournalBench.setLogo(url: String) = overlay.write("channel_meta/$source/one", mapOf("logo" to OverlayValue.Text(url))).issued()

    /** What it cannot read any more is no answer to what the file says, whatever became of it after the file was made. */
    private fun takesTheSecretsOfTheFile(since: suspend () -> Unit) = test {
        tv.setLogo("https://example.invalid/logo.png")
        val file = tv.export()
        since()
        clock.instant += 1.minutes
        val next = withoutItsDataKey()
        assertEquals(RestoreOutcome.RESTORED, next.found(file).use { it.restore(HERE, isInPlace = true) })
        assertEquals("fictive-pass", next.secrets.get(SecretField.PASSWORD.keyOf(source)))
        assertEquals("https://example.invalid/guide.xml", next.guides.guidesOf(source).single().let { next.guides.get(it.guideId) }?.url)
        assertEquals("https://example.invalid/logo.png", next.logo())
        // The others are told of them, as of the rest.
        assertEquals(SealOutcome.DONE, next.seal())
        assertEquals(emptySet(), next.waiting())
        assertEquals(1, next.entries().flatMap { it.records }.count { "fictive-pass" in "$it" })
    }

    @Test
    fun theSecretsOfTheFileReplaceThoseThatWaitedAndCannotBeRead() = takesTheSecretsOfTheFile {}

    @Test
    fun theSecretsOfTheFileReplaceThoseThatWereToldAndCannotBeRead() = takesTheSecretsOfTheFile { assertEquals(SealOutcome.DONE, tv.seal()) }

    @Test
    fun theSecretsOfTheFileReplaceLaterOnesThatCannotBeRead() = takesTheSecretsOfTheFile {
        clock.instant += 1.minutes
        tv.setLogo("https://example.invalid/later.png")
        tv.registry.update(source, "Panel", SourceAddress("example.invalid"), null, SourceSecrets.Xtream("fictive-user", "later-pass"))
        tv.guides.all().single().let { tv.guides.update(it.id, it.offsetMinutes, it.refreshIntervalMs, "https://example.invalid/later.xml") }
        assertEquals(SealOutcome.DONE, tv.seal())
    }

    /** One that lost its keys, and heard nothing for a week, says again what it had told: as of then, not as of now. */
    @Test
    fun whatADeviceSaysAgainDoesNotUndoWhatTheOthersDidSince() = test {
        tv.setLogo("https://example.invalid/logo.png")
        assertEquals(SealOutcome.DONE, tv.seal())
        // Changed again at the very time of the first change: these come after it by their clock values alone.
        val former = assertIs<PinAttempt.Right>(tv.pins.attempt(child, Pin.of("1234")!!)).pass
        assertEquals(ProfileChange.DONE, tv.profiles.setPin(child, tv.pins.secretOf(Pin.of("4321")!!), former))
        tv.registry.update(source, "Panel again", SourceAddress("again.invalid"), null, SourceSecrets.Xtream("fictive-user", "again-pass"))
        assertEquals(SealOutcome.DONE, tv.seal())
        val file = tv.export()
        val other = JournalBench.launch(drivers[2], clock, io, OTHER)
        assertEquals(RestoreOutcome.RESTORED, other.found(file).use { it.restore(HERE) })
        clock.instant += 1.days
        other.registry.update(source, "Renamed", SourceAddress("other.invalid"), null, SourceSecrets.Xtream("fictive-user", "new-pass"))
        val pass = assertIs<PinAttempt.Right>(other.pins.attempt(child, Pin.of("4321")!!)).pass
        assertEquals(ProfileChange.DONE, other.profiles.setPin(child, other.pins.secretOf(Pin.of("5678")!!), pass))
        other.setLogo("https://example.invalid/new.png")
        assertEquals(SealOutcome.DONE, other.seal())
        clock.instant += 7.days
        val next = withoutItsKeys()
        assertEquals(RestoreOutcome.RESTORED, next.found(file).use { it.restore(HERE, isInPlace = true) })
        assertEquals(SealOutcome.DONE, next.seal())
        assertTrue(other.receiver.receive(ReceivedRecords.of(JsonArray(next.entries().flatMap { it.records }))))
        assertEquals("Renamed", other.rows.get(source)?.name)
        assertEquals("other.invalid", other.rows.get(source)?.host)
        assertEquals("new-pass", other.secrets.get(SecretField.PASSWORD.keyOf(source)))
        assertIs<PinAttempt.Right>(other.pins.attempt(child, Pin.of("5678")!!))
        assertEquals("https://example.invalid/new.png", other.logo())
    }

    /** What waited still is as it was, and keeps its date. */
    @Test
    fun whatWaitedStillKeepsItsDateOnceSaidAgain() = test {
        assertEquals(SealOutcome.DONE, tv.seal())
        val file = tv.export()
        clock.instant += 1.days
        tv.registry.setOffset(source, 60)
        val changedAt = clock.instant.toEpochMilliseconds()
        clock.instant += 7.days
        val next = withoutItsKeys()
        assertEquals(RestoreOutcome.RESTORED, next.found(file).use { it.restore(HERE, isInPlace = true) })
        val told = next.told().of("source/$source")
        assertEquals(changedAt, told.getValue("offset_minutes").hlc.physicalMillis)
        assertTrue(told.getValue("name").hlc.physicalMillis < changedAt)
    }

    /** The file is older than the last keyring that this device took: to go on from that of the file would bring back who left since. */
    @Test
    fun aDeviceThatLostItsKeysGoesOnFromItsOwnLastKeyring() = test {
        val file = tv.export()
        tv.admit(JournalBench.launch(drivers[2], clock, io, OTHER))
        val next = withoutItsKeys()
        next.found(file).use { vault ->
            assertEquals(listOf("Living room", "Bedroom"), vault.devices.map { it.name })
            assertEquals(RestoreOutcome.RESTORED, vault.restore(HERE, isInPlace = true))
        }
        assertEquals("3", next.texts("SELECT max(version) || '' FROM keyring").single())
        assertEquals(VaultState.OPEN, next.household.state())
    }

    /** They were given up since: what they sign, the others would refuse. */
    @Test
    fun theWordsOfBeforeDoNotTakeALaterVaultBack() = test {
        val file = tv.export()
        tv.changeCode(words)
        val next = withoutItsKeys()
        val before = next.everything()
        assertEquals(RestoreReading.Refused(ImportOutcome.NOT_OPENED), next.read(file))
        assertEquals(before, next.everything())
    }

    private suspend fun sealed(state: String): ByteArray = tv.household.open()!!.use { vault ->
        Buffer().also { sealBackup(it, vault.keyring, vault.author, vault.pairs.signing.privateKey, emptyMap(), Json.parseToJsonElement(state).jsonArray) }.readByteArray()
    }

    private companion object {
        const val OTHER = "00000000-0000-4000-8000-0000000000b2"
        const val BLANK = "00000000-0000-4000-8000-0000000000c3"
        val HERE = DeviceDescription("Bedroom", "fire-tv")
    }
}

private val DAMAGED_FILE = RestoreReading.Refused(ImportOutcome.DAMAGED)

/** A process of its own, in which the right words are read before anything else. */
internal object FirstRestore {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val bench = JournalBench.launch(inMemoryDriver(), SettableClock(), Dispatchers.Default)
        println(bench.restore.read(Buffer(), "abandon ".repeat(23) + "art"))
    }
}
