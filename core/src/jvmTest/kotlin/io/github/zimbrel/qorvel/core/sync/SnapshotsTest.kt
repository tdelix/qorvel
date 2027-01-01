package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.backup.ExportOutcome
import io.github.zimbrel.qorvel.core.backup.ImportOutcome
import io.github.zimbrel.qorvel.core.backup.RestoreReading
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.SealedKeyring
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.openSnapshotHeader
import io.github.zimbrel.qorvel.core.crypto.sealBackup
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.EpgMatchStore
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.settings.SettingTarget
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.DeviceDescription
import io.github.zimbrel.qorvel.core.vault.PutOutcome
import io.github.zimbrel.qorvel.core.vault.SeenDevices
import io.github.zimbrel.qorvel.core.vault.RestoreOutcome
import io.github.zimbrel.qorvel.core.vault.VaultCreation
import io.github.zimbrel.qorvel.core.vault.VaultOnStorage
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/** What stands for a journal that is not whole any more. Fictive values only. */
class SnapshotsTest : SyncBench() {
    private val tabletId = "00000000-0000-4000-8000-0000000000d3"
    private lateinit var viewer: String
    private lateinit var source: String
    private val asked = mutableListOf<String>()

    private fun item(number: Int) = Delivered(Channel(source, "c$number"), "Channel $number")

    private suspend fun JournalBench.favourites() = editor.profile(viewer).favourites().map { it.key }.toSet()

    private suspend fun JournalBench.name(name: String) = overlay.write("channel_meta/$source/one", mapOf("name" to OverlayValue.Text(name))).issued()

    private suspend fun JournalBench.name() = (overlay.read("channel_meta/$source/one")["name"]?.value as? OverlayValue.Text)?.value

    private suspend fun furnish() {
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        val guide = tv.guides.add("https://example.invalid/fictive-guide.xml")
        tv.guides.link(source, guide, GuideOrigin.MANUAL)
        tv.history.add(viewer, Channel(source, "one"), 1.minutes)
        tv.editor.profile(viewer).addFavourites(listOf(item(1), item(2))).issued()
        storage.before = { asked += it }
    }

    private fun shared(body: suspend () -> Unit) = test(::furnish) { body() }

    /** [device] publishes one, as after a long time; the storage then deletes what it stands for. */
    private suspend fun publish(device: JournalBench = tv, isPurged: Boolean = true) {
        device.sql("UPDATE snapshot_read SET entry_count = 2001")
        val before = storage.snapshots.size
        open(device)
        assertEquals(before + 1, storage.snapshots.size)
        if (isPurged) storage.purged = storage.snapshots.last().position.toInt()
    }

    @Test
    fun aSnapshotIsMadeOnceMuchWasWritten() = shared {
        exchange()
        assertEquals(0, storage.snapshots.size)
        tv.sql("UPDATE snapshot_read SET entry_count = 1999")
        tv.name("One")
        open(tv)
        open(tv)
        assertEquals(0, storage.snapshots.size)
        publish(isPurged = false)
        open(tv)
        phone.sql("UPDATE snapshot_read SET byte_count = 5000000")
        asked.clear()
        open(phone)
        assertEquals(1, storage.snapshots.size, "that of the television counts for the phone too")
        assertFalse(FakeStorage.ATTACHMENT in asked, "it tells nothing new")
        assertEquals(listOf("0 0 1"), phone.texts("SELECT entry_count || ' ' || byte_count || ' ' || is_whole FROM snapshot_read"))
        assertTrue(storage.attachments.values.none { "fictive" in it.decodeToString() })
    }

    @Test
    fun aDeviceThatJoinsStartsFromTheSnapshotAndGoesOn() = shared {
        open(tv)
        publish()
        tv.editor.profile(viewer).removeFavourite(item(1).item).issued()
        tv.name("Later")
        open(tv)
        open(phone)
        assertEquals(setOf("c2"), phone.favourites())
        assertEquals("Later", phone.name())
        assertEquals(1, asked.count { it == FakeStorage.ATTACHMENT })
        exchange()
        assertSame()
        assertHidden(phone, "fictive")
        assertEquals(1, asked.count { it == FakeStorage.ATTACHMENT }, "it is taken once")
        // The phone publishes the next one: its counters are those of the snapshot and its own.
        phone.name("Last")
        open(phone)
        publish(phone)
        exchange()
        assertSame()
    }

    /** What this device had not read yet is gone from the journal. */
    @Test
    fun whatWasDeletedMeanwhileComesWithTheSnapshot() = shared {
        exchange()
        clock.instant += 40.days
        tv.name("One")
        tv.editor.profile(viewer).removeFavourite(item(1).item).issued()
        open(tv)
        open(tv)
        publish()
        tv.editor.profile(viewer).addFavourite(item(3)).issued()
        phone.editor.profile(viewer).addFavourite(item(4)).issued()
        open(tv)
        val engine = open(phone)
        assertEquals("One", phone.name())
        assertEquals(setOf("c2", "c3", "c4"), phone.favourites())
        assertEquals(emptySet(), engine.warnings.value)
        exchange()
        assertSame()
    }

    /** Nobody remembers the removal any more. */
    @Test
    fun aDeviceAwayForLongDropsWhatWasRemovedAndTellsWhatItChanged() = shared {
        exchange()
        phone.editor.profile(viewer).addFavourite(item(5)).issued()
        phone.name("Phone")
        clock.instant += 1.days
        tv.editor.profile(viewer).removeFavourite(item(1).item).issued()
        tv.guides.guidesOf(source).forEach { tv.guides.unlink(source, it.guideId) }
        open(tv)
        open(tv)
        publish()
        assertEquals(2, tv.tombstones())
        clock.instant += 181.days
        publish()
        assertEquals(0, tv.tombstones())
        val engine = open(phone)
        assertEquals(setOf(JournalWarning.AWAY_TOO_LONG), engine.warnings.value)
        assertEquals(setOf("c2", "c5"), phone.favourites())
        assertEquals(emptyList(), phone.guides.guidesOf(source))
        open(tv)
        assertEquals(setOf("c2", "c5"), tv.favourites())
        assertEquals("Phone", tv.name())
        assertEquals(emptySet(), phone.waiting())
        assertEquals(emptySet(), open(phone).warnings.value)
    }

    /** Unlike a removal, the deletion of a source is never forgotten. */
    @Test
    fun aDeletedSourceIsGoneForWhoeverComesBack() = shared {
        exchange()
        tv.registry.delete(source)
        open(tv)
        open(tv)
        clock.instant += 400.days
        publish()
        open(phone)
        assertEquals(emptyList(), phone.registry.all())
        phone.sql("DELETE FROM sync_cursor")
        open(phone)
        assertEquals(emptyList(), phone.registry.all())
        assertSame()
    }

    private fun JournalBench.tombstones() = texts("SELECT element FROM overlay_set WHERE removed_at IS NOT NULL").size

    /** Sealed, but the storage never got it: the snapshot leaves it out, and nobody removed it. */
    @Test
    fun anAdditionThatNeverLeftIsNotTakenForARemoval() = shared {
        exchange()
        phone.editor.profile(viewer).addFavourite(item(5)).issued()
        storage.before = { if (it == FakeStorage.APPEND) error("cut") }
        open(phone)
        assertEquals(1, phone.journal.sealed(10).size)
        storage.before = {}
        clock.instant += 200.days
        tv.name("One")
        open(tv)
        open(tv)
        publish()
        open(phone)
        assertEquals(setOf("c1", "c2", "c5"), phone.favourites())
        exchange()
        assertSame()
    }

    /** The same of what a backup brought here, which another device had added: it has not been told of by an entry that everybody read. */
    @Test
    fun whatABackupBroughtAndThatNeverLeftIsNotTakenForARemoval() = shared {
        exchange()
        tv.editor.profile(viewer).addFavourite(item(5)).issued()
        val file = Buffer().also { tv.backup.export(it) }.readByteArray()
        // The television goes back to before, as from a copy of its files.
        listOf("DELETE FROM overlay_set WHERE substr(element, -3) = '/c5'", "DELETE FROM outbox").forEach(tv::sql)
        phone.backup.import(Buffer().apply { write(file) }, words)
        assertEquals(setOf("c1", "c2", "c5"), phone.favourites())
        storage.before = { if (it == FakeStorage.APPEND) error("cut") }
        open(phone)
        assertEquals(1, phone.journal.sealed(10).size)
        storage.before = {}
        clock.instant += 200.days
        tv.name("One")
        open(tv)
        open(tv)
        publish()
        open(phone)
        assertEquals(setOf("c1", "c2", "c5"), phone.favourites())
        exchange()
        assertSame()
    }

    /** What an entry said and that no device can hold is not to be buried under a snapshot, which would stand for it. */
    @Test
    fun whoeverRefusedARecordPublishesNoSnapshot() = shared {
        exchange()
        sendWhatNobodyHolds()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        val engine = open(tv)
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), engine.warnings.value)
        assertEquals("With it", tv.name(), "the rest of the entry is kept")
        assertEquals(emptyList(), storage.snapshots)
        assertEquals(emptyList(), tv.texts("SELECT id FROM profile WHERE id = 'bad'"))
    }

    /** Every device refused it, and the one that wrote it is out: nobody else would ever publish again. Whoever revoked it may have read less of it. */
    @Test
    fun whatARevokedDeviceWroteAndNobodyHoldsStopsNoSnapshot() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        open(tv)
        assertEquals(emptyList(), storage.snapshots)
        takeThePhoneOut(SeenCounters(1))
        open(tv)
        assertEquals(1, storage.snapshots.size)
        assertEquals(1, tv.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_refused%'").size, "another version may read it still")
    }

    /** The television has an older version than the tablet, which holds all that the phone wrote: a snapshot that said so would take from it what it lacks. */
    @Test
    fun aSnapshotDoesNotStandForWhatWasRefusedOfARevokedDevice() = shared {
        exchange()
        val tablet = JournalBench.launch(driver(), clock, io, tabletId, "Tablet")
        tv.admit(tablet)
        storage.learnFrom(tv)
        phone.editor.profile(viewer).addFavourite(item(5)).issued()
        open(phone)
        listOf(tv, tablet).forEach { open(it) }
        assertTrue("c5" in tablet.favourites())
        tv.name("Later")
        open(tv)
        val written = lastOfThePhone()
        tv.sql("DELETE FROM overlay_set WHERE substr(element, -3) = '/c5'")
        assertFalse("c5" in tv.favourites())
        tv.database.transaction { RefusedEntries(tv.database, "1").note("fake", emptyList(), setOf(Identifier.parse(phone.id)!! to written), 0) }
        takeThePhoneOut(SeenCounters(written))
        open(tv)
        assertEquals(1, storage.snapshots.size)
        // What the television wrote is nowhere else any more.
        storage.purged = storage.snapshots.last().position.toInt()
        open(tablet)
        assertEquals("Later", tablet.name())
        assertTrue("c5" in tablet.favourites())
    }

    /** The storage has nothing of the journal any more but in that snapshot, which nobody takes: what the television refused will never be read. */
    @Test
    fun theSnapshotOfARevokedDeviceIsReplacedWithoutWhatWasRefusedOfIt() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        val written = lastOfThePhone()
        publish(phone)
        takeThePhoneOut(SeenCounters(written))
        open(tv)
        assertEquals(2, storage.snapshots.size)
        val covered = tv.household.open()!!.use { vault ->
            val keyring = vault.keyring
            keyring.vaultKeyOf(2)!!.use { openSnapshotHeader(storage.snapshots.last().header, keyring.vault, it, keyring::signingKeyOf).covered }
        }
        assertFalse(covered[Identifier.parse(phone.id)!!]?.contains(written) == true)
    }

    /** Whoever joins has nothing else to start from, and a device in the wrong hands may write anything in what it publishes. */
    @Test
    fun whatNobodyHoldsIsLeftOutOfASnapshotAlone() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        val written = lastOfThePhone()
        publish(phone)
        val third = join(JournalBench.launch(driver(), clock, io, tabletId, "Third"))
        val engine = open(third)
        assertEquals("With it", third.name())
        assertEquals(setOf("c1", "c2"), third.favourites())
        assertEquals(listOf(source), third.registry.all().map { it.id })
        assertEquals(emptyList(), third.texts("SELECT id FROM profile WHERE id = 'bad'"))
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), engine.warnings.value)

        // Another version may hold it: no snapshot buries it as long as its author is there.
        third.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(third)
        assertEquals(1, storage.snapshots.size)

        takeThePhoneOut(SeenCounters(written))
        open(third)
        assertEquals(2, storage.snapshots.size)
        assertFalse(written in coveredOfThePhone(storage, third))
        storage.purged = storage.snapshots.last().position.toInt()
        val fourth = JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Fourth")
        tv.admit(fourth)
        storage.learnFrom(tv)
        open(fourth)
        assertEquals("With it", fourth.name())
        assertEquals(setOf("c1", "c2"), fourth.favourites())
    }

    /**
     * The phone made one of the two sources and of the two profiles that both devices had, then published that beside a record that is refused: what goes is not
     * deleted before it is known where all that is of it goes. [body] is given the source and the profile that go.
     */
    private fun mergedInASnapshotWithARefusedRecord(body: suspend (goneSource: String, goneProfile: String) -> Unit) {
        lateinit var goneSource: String
        lateinit var goneProfile: String
        test({
            furnish()
            clock.instant += 1.minutes
            phone.profiles.ensureDefault()
            goneProfile = phone.profiles.current().id
            goneSource = phone.registry.add("Phone", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
            phone.sql("UPDATE source SET last_refreshed_at = 1")
        }) {
            exchange()
            clock.instant += 1.minutes
            val twins = phone.run { TwinStore(database, secrets, registry, rows, profiles, EpgMatchStore(database, io), hlc, guard, settings, io) }
            assertEquals(TwinMerge.DONE, twins.merge(TwinSources(source, goneSource)))
            assertEquals(TwinMerge.DONE, twins.merge(TwinProfiles(viewer, goneProfile)))
            clock.instant += 1.minutes
            body(goneSource, goneProfile)
        }
    }

    @Test
    fun whatIsOfAMergedOneFollowsItOutOfASnapshotWithARefusedRecord() = mergedInASnapshotWithARefusedRecord { goneSource, goneProfile ->
        val ranking = SettingRegistry.ALL.find("ranking")!!
        tv.editor.profile(goneProfile).addFavourite(item(7)).issued()
        tv.editor.profile(viewer).addFavourite(Delivered(Channel(goneSource, "c8"), "Channel 8")).issued()
        tv.movies.write(goneProfile, goneSource, "m/1", 5_000, 60_000)
        tv.ownSettings.keep(SettingTarget(ranking, goneProfile), OverlayValue.Text("own"))
        clock.instant += 1.minutes
        sendWhatNobodyHolds()
        publish(phone)

        val engine = open(tv)
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), engine.warnings.value)
        assertEquals(listOf(source) to listOf(viewer), tv.registry.all().map { it.id } to tv.texts("SELECT id FROM profile"))
        assertEquals(setOf("c1", "c2", "c7", "c8"), tv.favourites())
        assertEquals(5_000L, tv.movies.read(viewer, source, "m/1")?.positionMs)
        assertEquals(OverlayValue.Text("own"), tv.ownSettings.valueOf(SettingTarget(ranking, viewer), shared = null))
        exchange()
        assertEquals(setOf("c1", "c2", "c7", "c8"), phone.favourites())
        assertEquals(5_000L, phone.movies.read(viewer, source, "m/1")?.positionMs)
    }

    /** The adult's profile is in the snapshot: none is to be added while it is read in parts. */
    @Test
    fun aDeviceWithoutAnyProfileTakesThoseOfASnapshotWithARefusedRecordAlone() = mergedInASnapshotWithARefusedRecord { _, _ ->
        phone.movies.write(viewer, source, "m/1", 5_000, 60_000)
        sendWhatNobodyHolds()
        publish(phone)
        val third = join(JournalBench.launch(driver(), clock, io, tabletId, "Third"))
        open(third)
        assertEquals(listOf(source) to listOf(viewer), third.registry.all().map { it.id } to third.texts("SELECT id FROM profile"))
        assertEquals(setOf("c1", "c2"), third.favourites())
        assertEquals(5_000L, third.movies.read(viewer, source, "m/1")?.positionMs)
    }

    /** The same as a later version reads it: the snapshot is taken again, once. */
    @Test
    fun whatWasLeftOutOfASnapshotIsReadAgainAfterAnUpdate() = shared {
        exchange()
        sendWhatNobodyHolds()
        publish(phone)
        val third = join(JournalBench.launch(driver(), clock, io, tabletId, "Third"))
        open(third)
        val attachments = { asked.count { it == FakeStorage.ATTACHMENT } }
        val before = attachments()
        open(third)
        assertEquals(before, attachments())
        repeat(2) { open(third, appVersion = "2") }
        assertEquals(before + 1, attachments())
    }

    /**
     * The former storage had lost an entry of the phone before the television read it: the new one has nothing but what the television tells it. Whoever joins
     * there is to get all that is left, and to be told that something is missing.
     */
    @Test
    fun whoeverJoinsOnANewStorageGetsWhatIsLeftAndIsToldThatAnEntryIsMissing() = shared {
        exchange()
        phone.name("Lost")
        open(phone)
        storage.entries[storage.entries.lastIndex] = storage.entries.first()
        phone.editor.profile(viewer).addFavourite(item(5)).issued()
        open(phone)
        assertEquals(setOf(JournalWarning.MISSING_ENTRY), open(tv).warnings.value)
        assertEquals(setOf("c1", "c2", "c5"), tv.favourites())

        val next = move(tv, "next")
        assertEquals(setOf(JournalWarning.MISSING_ENTRY), openAt(next, tv).warnings.value)
        val tablet = JournalBench.launch(driver(), clock, io, tabletId, "Tablet")
        tv.admit(tablet)
        next.keyrings[4] = listOf(tv.household.keyringOf(4)!!)
        val warnings = openAt(next, tablet).warnings.value
        assertEquals(setOf("c1", "c2", "c5") to setOf(JournalWarning.MISSING_ENTRY), tablet.favourites() to warnings)
    }

    /** What the television left out on the former storage, it does not hold on the new one either: nobody is to take it for read. */
    @Test
    fun aSnapshotOnANewStorageDoesNotStandForWhatWasRefusedOnTheFormerOne() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        val written = lastOfThePhone()
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), open(tv).warnings.value, "it is told at each launch")
        val next = move(tv, "next")
        repeat(2) { assertEquals(setOf(JournalWarning.MISSING_ENTRY), openAt(next, tv).warnings.value) }
        assertEquals(1, next.snapshots.size)
        assertFalse(written in coveredOfThePhone(next, tv))
    }

    /** The storage lost the vault, and is given it again: what was refused of the former journal is not in this one. */
    @Test
    fun aSnapshotIsMadeOnAStorageThatIsGivenTheVaultAgain() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        val written = lastOfThePhone()
        val again = move(tv, "fake")
        repeat(2) { assertEquals(setOf(JournalWarning.MISSING_ENTRY), openAt(again, tv).warnings.value) }
        assertEquals(1, again.snapshots.size)
        assertFalse(written in coveredOfThePhone(again, tv))
    }

    /** The entry is there for another device to read, and the storage would delete it. */
    @Test
    fun newWordsPublishNoSnapshotOverWhatWasRefusedOnTheSameStorage() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        tv.changeCode(words)
        storage.learnFrom(tv)
        repeat(2) { assertEquals(setOf(JournalWarning.REFUSED_ENTRY), open(tv).warnings.value) }
        assertEquals(emptyList(), storage.snapshots)
    }

    /** The same of what another device wrote on the new storage before there was a snapshot. */
    @Test
    fun theFirstSnapshotOfANewStorageWaitsForWhatIsRefusedThere() = shared {
        exchange()
        val next = move(tv, "next")
        tv.database.transaction { RefusedEntries(tv.database, "1").note("next", emptyList(), setOf(Identifier.parse(phone.id)!! to 1L), 0) }
        openAt(next, tv)
        assertEquals(emptyList(), next.snapshots)
    }

    /** A new vault has no past to tell the storage: once that one is in use, a new key is no reason to publish what has a gap. */
    @Test
    fun aNewVaultOnItsStoragePublishesNothingOverAGapLater() = shared {
        val alone = JournalBench.launch(driver(), clock, io, tabletId, "Tablet")
        val next = move(alone, "next", alone.makeVault())
        openAt(next, alone)
        assertEquals(emptyList(), next.snapshots)
        val other = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000e4", "Other")
        val lost = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000f5", "Lost")
        listOf(other, lost).forEach { alone.admit(it) }
        alone.sql("INSERT INTO entry_seen (author, counter, body_sha256) VALUES (x'${other.id}', 2, zeroblob(32))")
        val sealed = alone.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == Identifier.parse(lost.id)) it.revoked(SeenCounters(0)) else it }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        alone.accept(sealed, epoch = 2)
        next.learnFrom(alone)
        assertEquals(setOf(JournalWarning.MISSING_ENTRY), openAt(next, alone).warnings.value)
        assertEquals(emptyList(), next.snapshots)
    }

    /** Whoever takes in the backup of a device that refused something does not hold it either. */
    @Test
    fun aBackupDoesNotStandForWhatWasRefused() = shared {
        exchange()
        phone.name("Before")
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        val written = lastOfThePhone()
        val file = Buffer().also { assertTrue(tv.backup.export(it) is ExportOutcome.Done) }
        val tablet = JournalBench.launch(driver(), clock, io, tabletId, "Tablet")
        tv.admit(tablet)
        assertEquals(ImportOutcome.DONE, tablet.backup.import(file, words))
        val next = move(tablet, "next")
        openAt(next, tablet)
        assertEquals(1, next.snapshots.size)
        assertTrue(written - 1 in coveredOfThePhone(next, tablet))
        assertFalse(written in coveredOfThePhone(next, tablet))
    }

    /** What the latest snapshot of [storage], as [device] opens it, says to have of the phone. */
    private suspend fun coveredOfThePhone(storage: FakeStorage, device: JournalBench): SeenCounters = device.household.open()!!.use { vault ->
        val keyring = vault.keyring
        openSnapshotHeader(storage.snapshots.last().header, keyring.vault, keyring.vaultKey, keyring::signingKeyOf).covered[Identifier.parse(phone.id)!!] ?: SeenCounters(0)
    }

    /** [device] puts the vault on the storage [id], which has nothing but the keyring that the words sign for it. */
    private suspend fun move(device: JournalBench, id: String, words: String = this.words): FakeStorage {
        val next = FakeStorage(id)
        val creation = object : CreationStorage {
            override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation {
                next.keyrings[SealedKeyring(keyring).version] = listOf(keyring)
                return VaultCreation.Created("fictive-token")
            }
        }
        suspend fun put(seen: SeenDevices? = null) = VaultOnStorage(device.household, io).put(creation, "https://next.example.org", "fictive-code", words, seen)
        // The other devices of the vault are looked at first, by a user who finds nothing to say.
        val outcome = put().let { if (it is PutOutcome.DevicesToSee) put(it.seen) else it }
        assertEquals(PutOutcome.Done, outcome)
        return next
    }

    private suspend fun openAt(next: FakeStorage, device: JournalBench): SyncEngine = coroutineScope {
        val engine = device.engine(next)
        val app = launch { engine.run() }
        delay(5.seconds)
        app.cancelAndJoin()
        engine
    }

    private fun lastOfThePhone(): Long = tv.texts("SELECT max(counter) || '' FROM entry_seen WHERE hex(author) = upper('${phone.id}')").single().toLong()

    /** The television revokes the phone, of which it says to have read [seen]. */
    private suspend fun takeThePhoneOut(seen: SeenCounters) {
        val sealed = tv.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == Identifier.parse(phone.id)) it.revoked(seen) else it }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        tv.accept(sealed, epoch = 2)
        storage.learnFrom(tv)
    }

    /** One that does not hold that record either is taken for all that it stands for, and no more. */
    @Test
    fun aSnapshotFromBeforeARefusedRecordDoesNotStandForIt() = shared {
        exchange()
        publish(phone, isPurged = false)
        sendWhatNobodyHolds()
        open(tv)
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        assertEquals(1, storage.snapshots.size)
    }

    /** As many times as there are versions, and not at each launch. */
    @Test
    fun whatIsStillRefusedIsReadAgainOnceAfterAnUpdate() = shared {
        exchange()
        sendWhatNobodyHolds()
        open(tv)
        storage.readFrom.clear()
        open(tv)
        assertEquals(0, storage.readFrom.count { it == null })
        val engine = open(tv, appVersion = "2")
        assertEquals(1, storage.readFrom.count { it == null })
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), engine.warnings.value)
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv, appVersion = "2")
        assertEquals(1, storage.readFrom.count { it == null })
        assertEquals(emptyList(), storage.snapshots)
    }

    /** Every device refused it, and no other can take their place: without that, none would ever publish again. */
    @Test
    fun anUpdateThatReadsWhatWasRefusedPublishesAgain() = shared {
        exchange()
        phone.name("With it")
        open(phone)
        open(tv)
        // The television had a version that could not hold it.
        val counter = lastOfThePhone()
        tv.sql("DELETE FROM overlay_field WHERE record_id = 'channel_meta/$source/one'")
        tv.database.transaction { RefusedEntries(tv.database, "1").note("fake", emptyList(), setOf(Identifier.parse(phone.id)!! to counter), 0) }
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        open(tv)
        assertEquals(null, tv.name())
        assertEquals(0, storage.snapshots.size)

        storage.before = { if (it == FakeStorage.READ) error("cut") }
        val before = storage.requests.size
        open(tv, 60.seconds, appVersion = "2")
        assertTrue(storage.requests.size - before < 20, "${storage.requests.size - before} requests in a minute")
        assertEquals(null, tv.name())
        storage.before = {}
        open(tv, appVersion = "2")
        assertEquals("With it", tv.name())
        assertEquals(1, storage.snapshots.size)
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_refused%'"))
        exchange()
        assertSame()
    }

    /** The phone sends the profile of a later version, or of nobody, and a name with it. */
    private suspend fun sendWhatNobodyHolds() {
        phone.sql(
            "INSERT OR REPLACE INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) " +
                "VALUES ('profile/bad', 'name', 'Bad', 1, 0, 'x'), ('profile/bad', 'is_child', NULL, 1, 0, 'x'), ('profile/bad', 'created_at', NULL, 1, 0, 'x'), " +
                "('profile/bad', 'pin_hash', 'no digest', 1, 0, 'x'), ('profile/bad', 'pin_salt', '00', 1, 0, 'x')",
        )
        phone.sql("UPDATE overlay_field SET value_integer = 1 WHERE record_id = 'profile/bad' AND field IN ('is_child', 'created_at')")
        phone.sql("INSERT INTO outbox (record_id, item, is_element, created_at) SELECT record_id, field, 0, -1 FROM overlay_field WHERE record_id = 'profile/bad'")
        phone.name("With it")
        open(phone)
    }

    /** A field that a later version added to what this one knows: kept by a change made here of another field, told by a snapshot, and there for whoever starts from it. */
    @Test
    fun aFieldOfALaterVersionOutlivesAChangeOfItsRecordAndASnapshot() = shared {
        exchange()
        val guide = tv.guides.all().single().id
        val records = listOf("profile/$viewer", "source/$source", "epg_source/$guide", "channel_meta/$source/one", "layout/$viewer")
        val at = clock.instant.toEpochMilliseconds()
        records.forEach { record ->
            phone.sql("INSERT INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) VALUES ('$record', 'of_a_later_version', 'some', $at, 0, '$PHONE')")
            phone.sql("INSERT INTO outbox (record_id, item, is_element, created_at) VALUES ('$record', 'of_a_later_version', 0, -1)")
        }
        fun JournalBench.kept() = texts("SELECT record_id FROM overlay_field WHERE field = 'of_a_later_version' AND value_text = 'some'").toSet()
        exchange()
        assertEquals(records.toSet(), tv.kept())
        clock.instant += 1.minutes
        tv.profiles.rename(viewer, "Another")
        tv.registry.setOffset(source, 60)
        tv.guides.all().single().let { tv.guides.update(guide, 30, it.refreshIntervalMs) }
        tv.name("One")
        open(tv)
        assertEquals(records.toSet(), tv.kept())
        publish()
        val third = join(JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third"))
        open(third)
        assertEquals("Another", third.profiles.all().single { it.id == viewer }.name)
        assertEquals("One", third.name())
        assertEquals(records.toSet(), third.kept())
    }

    /** The storage as it was when it had [count] entries, as from a copy of its files. */
    private fun putBack(count: Int) {
        storage.entries.subList(count, storage.entries.size).clear()
    }

    /** What the devices sent after the copy is on them alone, and they had forgotten to tell it. */
    @Test
    fun whatAStoragePutBackFromACopyLostIsBroughtBackByASnapshot() = shared {
        exchange()
        val copied = storage.entries.size
        tv.name("After")
        tv.editor.profile(viewer).addFavourite(item(3)).issued()
        exchange()
        assertEquals(0, storage.snapshots.size)
        putBack(copied)
        // Stopped before it is done, a launch leaves it to the next one.
        storage.before = { if (it == FakeStorage.PUBLISH) error("cut") }
        open(tv)
        storage.before = {}
        assertEquals(0, storage.snapshots.size)
        open(tv)
        assertEquals(1, storage.snapshots.size)
        open(phone)
        open(tv)
        assertEquals(1, storage.snapshots.size, "one is enough")
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_read_again%'"))
        val third = join(JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third"))
        open(third)
        assertEquals("After", third.name())
        assertEquals(setOf("c1", "c2", "c3"), third.favourites())
        assertSame()
    }

    /** Whoever made that snapshot sent something at the same time: it is no loss. */
    @Test
    fun aStoragePutBackWithNothingLostGetsNoSnapshot() = shared {
        exchange()
        tv.sql("UPDATE sync_cursor SET position = '999'")
        tv.name("One")
        open(tv)
        open(tv)
        open(phone)
        assertEquals("One", phone.name())
        assertEquals(0, storage.snapshots.size)
        assertEquals(emptyList(), tv.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_read_again%'"))
    }

    /** The snapshot lets it delete what it stands for: without one it would stay full. */
    @Test
    fun aStorageThatIsFullGetsASnapshotOnce() = shared {
        exchange()
        tv.name("One")
        var isFull = true
        var tries = 0
        storage.before = {
            if (it == FakeStorage.PUBLISH) tries++
            if (it == FakeStorage.APPEND && isFull) throw StorageException(isFull = true)
        }
        val engine = tv.engine(storage)
        coroutineScope {
            val app = launch { engine.run() }
            delay(20.seconds)
            assertEquals(SyncState.WAITING, engine.state.value)
            assertEquals(setOf(JournalWarning.STORAGE_FULL), engine.warnings.value)
            assertEquals(1 to 1, tries to storage.snapshots.size)
            assertEquals(1, tv.journal.sealed(10).size, "what was to be sent waits")
            isFull = false
            delay(120.seconds)
            assertEquals(SyncState.UP_TO_DATE, engine.state.value)
            assertEquals(emptySet(), engine.warnings.value)
            app.cancelAndJoin()
        }
        open(phone)
        assertEquals("One", phone.name())
        assertSame()
    }

    /** [mebibytes] of names, in as many fields. */
    private suspend fun JournalBench.weigh(mebibytes: Int) = repeat(mebibytes) {
        sql("INSERT OR REPLACE INTO overlay_field (record_id, field, value_text, hlc_time, hlc_counter, device_id) VALUES ('channel_meta/$source/heavy$it', 'name', replace(hex(zeroblob(524288)), '0', 'x'), 1, 0, 'fictive')")
    }

    /** Nothing makes room on the storage any more, for as long as no snapshot can be published. */
    @Test
    fun aStateTooLargeForASnapshotIsSaidUntilItIsSmaller() = shared {
        exchange()
        tv.weigh(33)
        val engine = tv.engine(storage)
        coroutineScope {
            val app = launch { engine.run() }
            delay(20.seconds)
            assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.STATE_TOO_LARGE), engine.state.value to engine.warnings.value, "before one is due")
            tv.sql("UPDATE snapshot_read SET entry_count = 2001")
            tv.name("One")
            delay(20.seconds)
            assertEquals(SyncState.UP_TO_DATE to setOf(JournalWarning.STATE_TOO_LARGE), engine.state.value to engine.warnings.value)
            assertEquals(0, storage.snapshots.size)
            // What makes it smaller has the snapshot published by the same launch.
            tv.sql("DELETE FROM overlay_field WHERE record_id LIKE '%heavy%'")
            tv.name("Two")
            delay(20.seconds)
            assertEquals(emptySet(), engine.warnings.value)
            assertEquals(1, storage.snapshots.size)
            app.cancelAndJoin()
        }
    }

    @Test
    fun aStateThatIsNearlyTooLargeIsSaidAndPublished() = shared {
        exchange()
        tv.weigh(23)
        assertEquals(emptySet(), open(tv).warnings.value)
        tv.weigh(25)
        publish(isPurged = false)
        assertEquals(setOf(JournalWarning.STATE_NEARLY_TOO_LARGE), open(tv).warnings.value)
    }

    /** Away for longer than removals are remembered, and the snapshot to start again from is of a key that is still to come. */
    @Test
    fun aDeviceAwayForLongDropsWhatWasRemovedOnceTheKeyOfTheSnapshotIsThere() = shared {
        exchange()
        clock.instant += 1.days
        tv.editor.profile(viewer).removeFavourite(item(1).item).issued()
        open(tv)
        clock.instant += 200.days
        val former = storage.keyrings.toMap()
        tv.changeCode(words)
        storage.learnFrom(tv)
        publish()
        assertEquals(emptyList(), tv.texts("SELECT element FROM overlay_set WHERE removed_at IS NOT NULL"))
        val later = storage.keyrings.toMap()
        storage.keyrings.clear()
        storage.keyrings += former
        assertEquals(setOf(JournalWarning.LATER_KEY, JournalWarning.MISSING_ENTRY), open(phone).warnings.value)
        clock.instant += 1.days
        open(phone)
        storage.keyrings += later
        assertEquals(setOf(JournalWarning.AWAY_TOO_LONG), open(phone).warnings.value)
        assertEquals(setOf("c2"), phone.favourites())
        exchange()
        assertSame()
    }

    /** To read the journal again from its beginning is no reason to forget how long ago it was read. */
    @Test
    fun aDeviceAwayForLongIsSoAfterAnUpdateToo() = shared {
        exchange()
        phone.editor.profile(viewer).addFavourite(item(5)).issued()
        phone.database.transaction { RefusedEntries(phone.database, "1").note("fake", emptyList(), setOf(Identifier.parse(tv.id)!! to 1L), 0) }
        clock.instant += 1.days
        tv.editor.profile(viewer).removeFavourite(item(1).item).issued()
        open(tv)
        open(tv)
        clock.instant += 181.days
        publish()
        storage.before = { if (it == FakeStorage.READ) error("cut") }
        open(phone, appVersion = "2")
        storage.before = {}
        assertEquals(setOf(JournalWarning.AWAY_TOO_LONG), open(phone, appVersion = "2").warnings.value)
        assertEquals(setOf("c2", "c5"), phone.favourites())
        exchange()
        assertSame()
    }

    @Test
    fun whoeverChangesTheKeyOfTheVaultPublishesAtOnce() = shared {
        exchange()
        val sealed = tv.household.open()!!.use { vault ->
            val author = Identifier.parse(PHONE.replace("-", ""))!!
            val devices = vault.keyring.body.devices.map { if (it.identifier == author) it.revoked(SeenCounters(0)) else it }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        tv.accept(sealed, epoch = 2)
        storage.learnFrom(tv)
        open(tv)
        assertEquals(1, storage.snapshots.size)
        assertEquals(listOf("2"), tv.texts("SELECT epoch || '' FROM snapshot_read"))
        open(tv)
        assertEquals(1, storage.snapshots.size)
        assertEquals(SyncState.KEYRING_BEHIND, stateOf(phone))
    }

    private suspend fun stateOf(device: JournalBench): SyncState = coroutineScope {
        val engine = device.engine(storage)
        val app = launch { engine.run() }
        delay(1.seconds)
        engine.state.value.also { app.cancelAndJoin() }
    }

    /** A device that only read what is left does not publish its half as if it were all; one that has everything does. */
    @Test
    fun aSnapshotThatCannotBeReadIsReplacedByWhoeverHasEverything() = shared {
        exchange()
        tv.name("One")
        open(tv)
        publish()
        val good = storage.snapshots.last()
        val attachments = storage.attachments.toMap()
        listOf<() -> Unit>(
            { storage.attachments.clear() },
            { storage.attachments.replaceAll { _, bytes -> bytes.copyOf().also { it[100] = (it[100] + 1).toByte() } } },
            { storage.snapshots[0] = StoredSnapshot(good.header.copyOf().also { it[100] = (it[100] + 1).toByte() }, good.position) },
        ).forEach { damage ->
            storage.snapshots.clear()
            storage.snapshots += good
            storage.attachments.clear()
            storage.attachments += attachments
            damage()
            val third = JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third")
            val engine = open(join(third))
            assertEquals(setOf(JournalWarning.REFUSED_SNAPSHOT, JournalWarning.MISSING_ENTRY), engine.warnings.value)
            assertEquals(1, storage.snapshots.size)
            assertEquals(listOf("0"), third.texts("SELECT is_whole || '' FROM snapshot_read"))
            assertEquals(null, third.name())
        }
        val engine = open(tv)
        assertEquals(emptySet(), engine.warnings.value)
        assertEquals(2, storage.snapshots.size)
        assertFalse(storage.snapshots[0].header.contentEquals(storage.snapshots[1].header))
        open(phone)
        assertEquals("One", phone.name())
        assertSame()
    }

    /** As one that already has the keyring in force, which this one is added to. */
    private suspend fun join(device: JournalBench): JournalBench = device.also {
        tv.sql("DELETE FROM keyring WHERE version = 3")
        tv.admit(it)
        storage.learnFrom(tv)
    }

    @Test
    fun aPublicationThatFailsBreaksNothingAndWaitsForTheNextTime() = shared {
        exchange()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        var tries = 0
        storage.before = { if (it == FakeStorage.PUBLISH) error("cut ${++tries}") }
        val engine = tv.engine(storage)
        coroutineScope {
            val app = launch { engine.run() }
            delay(2.seconds)
            assertEquals(SyncState.UP_TO_DATE, engine.state.value)
            tv.name("One")
            delay(2.seconds)
            assertEquals(SyncState.UP_TO_DATE, engine.state.value)
            app.cancelAndJoin()
        }
        assertEquals(1, tries)
        storage.before = {}
        open(tv)
        assertEquals(1, storage.snapshots.size)
        open(phone)
        assertEquals("One", phone.name())
    }

    @Test
    fun aSnapshotWhosePositionIsUnknownIsNotAskedWithoutEnd() = shared {
        exchange()
        publish(isPurged = false)
        storage.snapshots[0] = StoredSnapshot(storage.snapshots[0].header, "999")
        phone.sql("DELETE FROM sync_cursor")
        asked.clear()
        assertEquals(SyncState.WAITING, stateOf(phone))
        assertTrue(asked.count { it != FakeStorage.KEYRING } <= 4, "$asked")
    }

    /** The other one published while this one was making its own. */
    @Test
    fun twoDevicesDoNotPublishTheSame() = shared {
        exchange()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        phone.sql("UPDATE snapshot_read SET entry_count = 2001")
        var reads = 0
        storage.before = { if (it == FakeStorage.READ && ++reads == 2) open(phone) }
        open(tv)
        assertEquals(1, storage.snapshots.size)
        assertNotEquals(0, reads)
    }

    @Test
    fun countersAreAddedAndCompared() {
        val all = SeenCounters(9, listOf(3L..4L, 7L..7L))
        assertEquals(all, all + all)
        assertEquals(all, SeenCounters(0) + all)
        assertEquals(SeenCounters(9), all + SeenCounters(7, listOf(1L..2L)))
        assertEquals(SeenCounters(12, listOf(3L..4L, 7L..7L, 10L..10L)), all + SeenCounters(12, listOf(1L..10L)))
        val (one, other) = List(2) { Identifier(ByteArray(16) { _ -> (it + 1).toByte() }) }
        assertTrue(mapOf(one to SeenCounters(9)) covers mapOf(one to all, other to SeenCounters(0)))
        assertFalse(mapOf(one to all) covers mapOf(one to SeenCounters(3)))
        assertFalse(mapOf(one to all) covers mapOf(other to SeenCounters(1)))
        assertEquals(listOf(true, false, false), listOf(9L in all, 3L in all, 10L in all))
    }

    /** The user gave up the words because somebody saw them: that one is not to open what is published from then on. */
    @Test
    fun aKeyThatChangesDuringAnExchangeOpensNoSnapshotMadeAfterIt() = shared {
        exchange()
        // The reading, the sending of what waits, then the look at the latest snapshot.
        repeat(3) { step ->
            storage.snapshots.clear()
            tv.sql("UPDATE snapshot_read SET entry_count = 2001, header_sha256 = NULL")
            tv.name("Step $step")
            var requests = 0
            storage.before = {
                if (it != FakeStorage.KEYRING && requests++ == step) {
                    words = tv.changeCode(words)
                    storage.learnFrom(tv)
                }
            }
            open(tv)
            storage.before = {}
            assertTrue(storage.snapshots.isNotEmpty(), "$step")
            assertEquals(List(storage.snapshots.size) { step + 2L }, storage.snapshots.map { signedEpoch(it.header) }, "$step")
        }
    }

    /** The same, the storage not being told of it yet. */
    @Test
    fun noSnapshotLeavesOnceTheKeyChangedHere() = shared {
        exchange()
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        var reads = 0
        // The state is read and sealed: what remains is to look at the latest snapshot.
        storage.before = { if (it == FakeStorage.READ && ++reads == 2) words = tv.changeCode(words) }
        open(tv)
        assertEquals(2, reads)
        assertEquals(emptyList(), storage.snapshots)
    }

    /** A device that takes the vault back from [file], the devices [without] losing their place, and that the storage then follows. */
    private suspend fun takenBack(file: ByteArray, without: Set<String> = emptySet()): JournalBench {
        val other = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000c3")
        val outcome = (other.restore.read(Buffer().apply { write(file) }, words) as RestoreReading.Found).vault.use { it.restore(DeviceDescription("Kitchen", "fire-tv"), without) }
        assertEquals(RestoreOutcome.RESTORED, outcome)
        storage.learnFrom(other)
        return other
    }

    /** Nothing proves what a file says that it stands for: taken at its word, it would have what the others did pass for read, then for removed. */
    @Test
    fun aFileThatSaysItStandsForEverythingHidesNothingOfTheDevicesThatStay() = shared {
        exchange()
        phone.editor.profile(viewer).addFavourite(item(3)).issued()
        open(phone)
        open(tv)
        publish()
        phone.name("After")
        open(phone)
        val file = tv.household.open()!!.use { vault ->
            val everything = vault.keyring.body.devices.associate { it.identifier to SeenCounters(1_000_000) }
            Buffer().also { sealBackup(it, vault.keyring, vault.author, vault.pairs.signing.privateKey, everything, JsonArray(emptyList())) }.readByteArray()
        }
        val other = takenBack(file)
        open(other)
        assertEquals("After", other.name())
        assertEquals(setOf("c1", "c2", "c3"), other.favourites())
        assertTrue(JournalCounters(other.database).held().values.all { it.max < 1_000 }, "it tells nobody that it read more")
        listOf(tv, phone).forEach {
            open(it)
            assertEquals("After", it.name())
            assertEquals(setOf("c1", "c2", "c3"), it.favourites())
        }
    }

    /** Takes [device] out with the word of this one, which is closed before it publishes anything. */
    private suspend fun JournalBench.takeOutAndLeave(device: JournalBench) = household.open()!!.use { vault ->
        val next = household.without(setOf(Identifier.parse(device.id)!!), vault.keyring)!!
        assertTrue(storage.replaceKeyring(vault.keyring.version, next) && household.follow(next))
    }

    /** Whoever joins refuses it: those who read it while its device was in are the only ones to have what it stands for. */
    @Test
    fun aSnapshotThatWasReadIsReplacedOnceItsDeviceIsOut() = shared {
        exchange()
        val tablet = JournalBench.launch(driver(), clock, io, tabletId, "Tablet")
        val laptop = JournalBench.launch(driver(), clock, io, "00000000-0000-4000-8000-0000000000c3", "Laptop")
        listOf(tablet, laptop).forEach {
            tv.admit(it)
            storage.learnFrom(tv)
            open(it)
        }
        phone.name("One")
        open(phone)
        publish(phone)
        listOf(tv, laptop).forEach { open(it) }

        laptop.takeOutAndLeave(tablet)
        open(tv)
        assertEquals(1, storage.snapshots.size, "its device is still in")

        laptop.takeOutAndLeave(phone)
        open(tv)
        assertEquals(2, storage.snapshots.size)
        open(tv)
        assertEquals(2, storage.snapshots.size)

        val other = JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third")
        tv.admit(other)
        storage.learnFrom(tv)
        val engine = open(other)
        assertEquals(emptySet(), engine.warnings.value)
        assertEquals("One", other.name())
        assertEquals(setOf("c1", "c2"), other.favourites())
    }

    /** The latest snapshot is of a device that is out, so nobody takes it: the others make one in its place, which gives back what is gone from the journal. */
    @Test
    fun theSnapshotOfADeviceLeftOutOfTheVaultTakenBackIsReplaced() = shared {
        exchange()
        phone.editor.profile(viewer).addFavourite(item(3)).issued()
        open(phone)
        open(tv)
        publish()
        val file = Buffer().also { tv.backup.export(it) }.readByteArray()
        val other = takenBack(file, without = setOf(tv.id))
        open(other)
        open(phone)
        assertEquals(phone.id, storage.snapshots.last().let { last -> phone.household.open()!!.use { vault -> vault.keyring.vaultKeyOf(signedEpoch(last.header))!!.use { key -> "${openSnapshotHeader(last.header, vault.keyring.vault, key, vault.keyring::signingKeyOf).author}" } } })
        val engine = open(other)
        assertEquals(emptySet(), engine.warnings.value)
        assertEquals(setOf("c1", "c2", "c3"), other.favourites())
    }
}
