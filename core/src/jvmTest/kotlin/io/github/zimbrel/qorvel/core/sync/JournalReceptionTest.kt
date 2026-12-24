package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.entryBody
import io.github.zimbrel.qorvel.core.crypto.entryPlace
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.randomBytes
import io.github.zimbrel.qorvel.core.crypto.sealSigned
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.overlay.Hlc
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.SourceAccess
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.profile.Pin
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

/** What a device believes of the journal, and what it leaves out. Fictive values only. */
class JournalReceptionTest : SyncBench() {
    /** An entry of the phone, whatever it says. */
    private suspend fun entry(counter: Long, records: String, epoch: Long? = null, author: JournalBench = phone): ByteArray = author.household.open()!!.use { vault ->
        val place = entryPlace(vault.keyring.vault, Identifier(randomBytes(Identifier.SIZE)), epoch ?: vault.keyring.epoch)
        sealSigned(entryBody(vault.author, counter, Json.parseToJsonElement(records).jsonArray), place, vault.keyring.vaultKey, vault.pairs.signing.privateKey)
    }

    private fun name(name: String, clock: String = AT) = """[{"record":"channel_meta/S/one","field":"name","value":"$name","clock":"$clock"}]"""

    private suspend fun nameOf(device: JournalBench = tv) = device.overlay.read("channel_meta/S/one")["name"]?.value

    private suspend fun receive(reception: JournalReception, vararg entries: ByteArray, isKeyringLast: Boolean = true): Reception =
        tv.household.open()!!.use { reception.receive(entries.toList(), "s", "p", it, isKeyringLast) }

    @Test
    fun theFirstOfTwoEntriesOfOneNumberCountsAlone() = test {
        val reception = tv.reception()
        val first = entry(1, name("One"))
        receive(reception, first, first)
        assertEquals(emptySet(), reception.warnings.value)
        receive(reception, first)
        // The same content, encrypted again.
        receive(reception, entry(1, name("One")))
        assertEquals(emptySet(), reception.warnings.value)
        receive(reception, entry(1, name("Two", LATER)))
        assertEquals(setOf(JournalWarning.TWO_ENTRIES_OF_ONE_NUMBER), reception.warnings.value)
        assertEquals(OverlayValue.Text("One"), nameOf())
    }

    @Test
    fun whatIsNotOfTheHouseholdIsLeftOutAndTheRestIsRead() = test {
        val reception = tv.reception()
        val changed = entry(1, name("Changed")).also { it[it.size - 1] = (it.last() + 1).toByte() }
        assertEquals(Reception.DONE, receive(reception, changed, ByteArray(3), ByteArray(0), entry(2, name("Two"))))
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), reception.warnings.value)
        assertEquals(OverlayValue.Text("Two"), nameOf())
        assertEquals("p", reception.position("s"))
    }

    /** What another version of the app writes, or nobody: neither fails, nor blocks what follows. */
    @Test
    fun theRecordsThatMeanNothingAreIgnored() = test {
        val reception = tv.reception()
        val records = """[
            1, null, "x", [], {}, {"record":"a"}, {"record":"a","field":"b","value":{},"clock":"$AT"}, {"record":"a","field":"b","value":1.5,"clock":"$AT"},
            {"record":"a","field":"b","value":9007199254740993,"clock":"$AT"}, {"record":"a","field":"b","value":"x","clock":"never"},
            {"record":"a","element":"b","tag":"$AT","removedAt":"x"}, {"record":"a","element":"b","tag":"$AT"},
            {"record":"a","field":"b","value":"x","clock":"${Hlc(Hlc.MAX_PHYSICAL_MILLIS, 0, PHONE).encode()}"},
            {"record":"source/device","field":"access","value":"XTREAM/http/other.invalid//u/p","clock":"$AT"},
            {"record":"source/S","field":"access","value":"XTREAM/http/half.invalid//u/p","clock":"$AT"}, {"record":"profile/half","field":"name","value":"Half","clock":"$AT"},
            {"record":"epg_source/half","field":"url","value":"https://example.invalid/","clock":"$AT"},
            {"record":"unknown/x","field":"later","value":"kept","clock":"$AT"},
            {"record":"channel_meta/S/one","field":"name","value":"One","clock":"$AT"}]"""
        assertEquals(Reception.DONE, receive(reception, entry(1, records)))
        assertEquals(OverlayValue.Text("One"), nameOf())
        assertEquals(emptyMap(), tv.overlay.read("a"))
        assertEquals(emptyMap(), tv.overlay.read("source/device"))
        assertEquals(OverlayValue.Text("kept"), tv.overlay.read("unknown/x")["later"]?.value, "a later version will know it")
        assertEquals(emptySet(), tv.content())
        // It goes on from what it heard.
        tv.overlay.write("channel_meta/S/one", mapOf("name" to OverlayValue.Text("Mine"))).issued()
        assertEquals(OverlayValue.Text("Mine"), nameOf())
    }

    /** Signed by a device of the household, and yet nothing a device writes. */
    @Test
    fun anEntryThatNoDeviceCanHoldIsLeftOutAlone() = test {
        val reception = tv.reception()
        fun field(record: String, name: String, value: String) = """{"record":"$record","field":"$name","value":$value,"clock":"$AT"}"""
        val impossible = listOf("name" to "\"Panel\"", "refresh_interval_ms" to "86400000", "created_at" to "1", "access" to "\"XTREAM/http/not a host//u/p\"")
            .joinToString(",", "[", "," + field("channel_meta/S/one", "name", "\"With it\"") + "]") { (name, value) -> field("source/bad", name, value) }
        val entries = arrayOf(entry(1, name("One")), entry(2, impossible), entry(3, name("Three", LATER)))
        assertEquals(Reception.DONE, receive(reception, *entries))
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), reception.warnings.value)
        assertEquals(OverlayValue.Text("Three"), nameOf())
        assertEquals(emptySet(), tv.content())
        assertEquals("p", reception.position("s"))
        assertEquals(SeenCounters(3), JournalCounters(tv.database).held()[Identifier.parse(PHONE.replace("-", ""))], "it is not read again")
    }

    @Test
    fun whatIsWholeInAnEntryThatIsNotIsKept() = test {
        val reception = tv.reception()
        fun field(record: String, name: String, value: String) = """{"record":"$record","field":"$name","value":$value,"clock":"$AT"}"""
        val profile = listOf("name" to "\"Bad\"", "is_child" to "0", "created_at" to "1", "pin_hash" to "\"no digest\"", "pin_salt" to "\"00\"").map { (name, value) -> field("profile/bad", name, value) }
        val records = profile + field("channel_meta/S/one", "name", "\"One\"") + """{"record":"favorites/P","element":"channel/S/one","tag":"$AT","removedAt":null}"""
        assertEquals(Reception.DONE, receive(reception, entry(1, records.joinToString(",", "[", "]"))))
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), reception.warnings.value)
        assertEquals(OverlayValue.Text("One"), nameOf())
        assertEquals(setOf("channel/S/one"), tv.sets.read("favorites/P"))
        assertEquals(emptyMap(), tv.overlay.read("profile/bad"))
        assertEquals(1, tv.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_refused%'").size)
    }

    /** The files of this device went back to before it wrote an entry that the storage has, as a cut of the current may do. */
    @Test
    fun aNumberThatWasGivenBeforeTheFilesWentBackIsNotGivenAgain() = test {
        tv.overlay.write("channel_meta/S/one", mapOf("name" to OverlayValue.Text("One"))).issued()
        open(tv)
        listOf("DELETE FROM entry_seen", "DELETE FROM sync_cursor", "DELETE FROM overlay_field", "DELETE FROM snapshot_read", "UPDATE vault SET last_counter = 0").forEach(tv::sql)
        tv.overlay.write("channel_meta/S/two", mapOf("name" to OverlayValue.Text("Two"))).issued()
        val engine = open(tv)
        assertEquals(2, storage.entries.size)
        assertEquals(emptySet(), warningsOf(engine))
        assertEquals(emptySet(), warningsOf(open(phone)))
        assertEquals(OverlayValue.Text("One"), nameOf(phone))
        assertEquals(OverlayValue.Text("Two"), phone.overlay.read("channel_meta/S/two")["name"]?.value)
        assertEquals(OverlayValue.Text("One"), nameOf())
    }

    /** The secrets of the source could not be read there, and its guide was told without it. */
    @Test
    fun aGuideLinkedBeforeItsSourceCameIsLinkedOnceItDoes() = test {
        val reception = tv.reception()
        fun field(record: String, name: String, value: String) = """{"record":"$record","field":"$name","value":$value,"clock":"$AT"}"""
        fun all(record: String, vararg values: Pair<String, String>) = values.joinToString(",") { (name, value) -> field(record, name, value) }
        val guide = all("epg_source/G", "guide_url" to "\"https://example.invalid/g.xml\"", "refresh_interval_ms" to "86400000", "created_at" to "1")
        receive(reception, entry(1, """[$guide,{"record":"source/S","element":"epg_source/G","tag":"$AT","removedAt":null}]"""))
        assertEquals(emptyList(), tv.guides.guidesOf("S"))
        val source = all("source/S", "name" to "\"Panel\"", "refresh_interval_ms" to "86400000", "created_at" to "1", "access" to "\"XTREAM/http/example.invalid//u/p\"")
        receive(reception, entry(2, "[$source]"))
        assertEquals(listOf("G"), tv.guides.guidesOf("S").map { it.guideId })
    }

    /** What a device tells of a guide may be cut anywhere between two pages. */
    @Test
    fun aGuideToldInTwoPagesIsThereWithItsAddress() = test {
        val reception = tv.reception()
        var counter = 0L
        fun all(record: String, vararg values: Pair<String, String>) =
            values.joinToString(",") { (name, value) -> """{"record":"$record","field":"$name","value":$value,"clock":"$AT"}""" }
        receive(
            reception,
            entry(++counter, "[" + all("source/S", "name" to "\"Panel\"", "refresh_interval_ms" to "86400000", "created_at" to "1", "access" to "\"XTREAM/http/example.invalid//u/p\"") + "]"),
        )
        for ((id, isAddressFirst) in listOf("first" to true, "last" to false)) {
            val address = all("epg_source/$id", "guide_url" to "\"https://$id.invalid/g.xml?password=fictive\"") + """,{"record":"source/S","element":"epg_source/$id","tag":"$AT","removedAt":null}"""
            val rest = all("epg_source/$id", "offset_minutes" to "30", "refresh_interval_ms" to "86400000", "created_at" to "1")
            val pages = if (isAddressFirst) listOf(address, rest) else listOf(rest, address)
            pages.forEach { receive(reception, entry(++counter, "[$it]")) }
            assertEquals(Triple("https://$id.invalid/g.xml?password=fictive", "$id.invalid", 30), tv.guides.get(id)?.let { Triple(it.url, it.host, it.offsetMinutes) }, id)
            assertEquals(true, id in tv.guides.guidesOf("S").map { it.guideId }, id)
        }
        assertHidden(tv, "fictive")
    }

    /** It was deleted between the two. */
    @Test
    fun aGuideWhoseAddressWasClearedIsNotThere() = test {
        val reception = tv.reception()
        fun field(name: String, value: String, clock: String = AT) = """{"record":"epg_source/G","field":"$name","value":$value,"clock":"$clock"}"""
        receive(reception, entry(1, "[${field("guide_url", "\"https://example.invalid/g.xml\"")}]"))
        receive(reception, entry(2, "[${field("guide_url", "null", LATER)}]"))
        receive(reception, entry(3, "[${field("refresh_interval_ms", "86400000")},${field("created_at", "1")}]"))
        assertEquals(emptyList(), tv.guides.all())
    }

    /** As one that is typed: the app would ask for it, or say that it cannot, for as long as the guide is there. */
    @Test
    fun whatCouldNotHaveBeenTypedIsNoAddressOfAGuide() = test {
        val reception = tv.reception()
        fun field(record: String, name: String, value: String, clock: String = AT) = """{"record":"$record","field":"$name","value":$value,"clock":"$clock"}"""
        fun rest(id: String) = listOf("refresh_interval_ms" to "86400000", "created_at" to "1").joinToString(",") { (name, value) -> field("epg_source/$id", name, value) }
        fun name(counter: Long) = field("channel_meta/S/one", "name", "\"$counter\"", Hlc(NOW + counter, 0, PHONE).encode())
        var counter = 0L
        val kept = "https://example.invalid/g.xml?password=fictive"
        val waiting = tv.waiting()
        receive(reception, entry(++counter, "[${field("epg_source/G", "guide_url", "\"$kept\"")},${rest("G")}]"))
        assertEquals(emptySet(), reception.warnings.value)

        val bad = listOf("fictive-pass", "file:///data/fictive.xml", "ftp://example.invalid/g.xml", "content://fictive/g.xml", "http://", "http:///g.xml", " ")
        bad.forEachIndexed { index, address ->
            val later = Hlc(NOW + 100 + index, 0, PHONE).encode()
            for (records in listOf(
                "${field("epg_source/bad$index", "guide_url", "\"$address\"")},${rest("bad$index")}",
                field("epg_source/cut$index", "guide_url", "\"$address\""),
                rest("cut$index"),
                field("epg_source/G", "guide_url", "\"$address\"", later),
            )) {
                assertEquals(Reception.DONE, receive(reception, entry(++counter, "[$records,${name(counter)}]")), address)
                assertEquals(OverlayValue.Text("$counter"), nameOf(), "what comes with it is read: $address")
                assertEquals(listOf("G" to kept), tv.guides.all().map { it.id to it.url }, address)
            }
        }
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), reception.warnings.value)
        assertEquals(1, tv.texts("SELECT key FROM device_setting WHERE key LIKE 'vault_refused%'").size, "to be read again by another version")
        assertEquals(waiting, tv.waiting(), "nobody is told of it")

        val next = "http://moved.invalid/g.xml"
        receive(reception, entry(++counter, "[${field("epg_source/G", "guide_url", "\"$next\"", Hlc(NOW + 1_000, 0, PHONE).encode())}]"))
        assertEquals(listOf(next), tv.guides.all().map { it.url })
    }

    /** What is asked of a provider is asked where a source that is typed could be, and nowhere else. */
    @Test
    fun whatCouldNotHaveBeenTypedIsNoAddressOfASource() = test {
        val reception = tv.reception()
        fun access(scheme: String, host: String, path: String = "") =
            SourceAccess(SourceType.XTREAM, host, scheme, path, mapOf("username" to "fictive-user", "password" to "fictive-pass")).encode()
        val bad = listOf(
            access("file", "example.invalid"), access("ftp", "example.invalid"), access("http", "fictive-user:fictive-pass@example.invalid"),
            access("http", "example.invalid/fictive"), access("http", "example.invalid:0"), access("http", "example.invalid", "/../fictive"), access("http", "example.invalid", "?fictive"),
        )
        bad.forEachIndexed { index, value ->
            val records = listOf("name" to "\"Panel\"", "refresh_interval_ms" to "86400000", "created_at" to "1", "access" to "\"$value\"")
                .joinToString(",", "[", "]") { (name, text) -> """{"record":"source/bad$index","field":"$name","value":$text,"clock":"$AT"}""" }
            assertEquals(Reception.DONE, receive(reception, entry(index + 1L, records)))
            assertEquals(false, "bad$index" in tv.registry.all().map { it.id }, value)
        }
        assertEquals(setOf(JournalWarning.REFUSED_ENTRY), reception.warnings.value)
    }

    /** The adult that was made in the place of the deleted one is in the next page. */
    @Test
    fun noAdultIsAddedBeforeTheJournalIsReadToItsEnd() = test({
        tv.profiles.ensureDefault()
        tv.profiles.createChild("Kid", tv.pins.secretOf(Pin.of("1234")!!))
    }) {
        val reception = tv.reception()
        val adult = tv.profiles.all().single { !it.isChild }.id
        receive(reception, entry(1, """[{"record":"deleted_profiles","element":"$adult","tag":"$AT","removedAt":null}]"""))
        assertEquals(listOf(true), tv.profiles.all().map { it.isChild })
        val next = listOf("name" to "\"Zoé\"", "is_child" to "0", "created_at" to "1").joinToString(",") { (name, value) -> """{"record":"profile/P","field":"$name","value":$value,"clock":"$AT"}""" }
        receive(reception, entry(2, "[$next]"))
        reception.settle()
        assertEquals(listOf("P"), tv.profiles.all().filter { !it.isChild }.map { it.id })
    }

    @Test
    fun aDeviceUnknownSoFarAsksForTheKeyring() = test {
        phone.overlay.write("channel_meta/S/one", mapOf("name" to OverlayValue.Text("One"))).issued()
        open(phone)
        tv.sql("DELETE FROM keyring WHERE version = 2")
        val second = storage.keyrings.put(2, listOf(ByteArray(0)))!!
        assertEquals(SyncState.KEYRING_BEHIND, stateOf())
        assertNull(nameOf())
        assertNull(tv.reception().position(storage.id), "it is read again once the keyring is there")
        // Nobody has a later one: it is not of the household.
        storage.learnFrom(tv)
        assertEquals(SyncState.UP_TO_DATE, stateOf())
        assertNull(nameOf())
        tv.sql("DELETE FROM sync_cursor")
        storage.keyrings[2] = second
        assertEquals(SyncState.UP_TO_DATE, stateOf())
        assertEquals(OverlayValue.Text("One"), nameOf())
    }

    private suspend fun stateOf(): SyncState = coroutineScope {
        val engine = tv.engine(storage)
        val app = launch { engine.run() }
        delay(1.seconds)
        engine.state.value.also { app.cancelAndJoin() }
    }

    /** What it wrote counts as far as whoever revoked it had read. */
    @Test
    fun aRevokedDeviceIsReadUpToWhatItWasKnownFor() = test {
        val reception = tv.reception()
        val entries = listOf(entry(1, name("One")), entry(2, name("Two", LATER)), entry(3, name("Three", LAST)))
        receive(reception, entries[0], entries[1])
        val author = Identifier.parse(PHONE.replace("-", ""))!!
        assertEquals(SeenCounters(2), JournalCounters(tv.database).held()[author])
        val third = JournalBench.launch(driver(), clock, io, "11111111-2222-4333-8444-555555555555", "Third")
        tv.admit(third)
        // The phone is revoked in the one after, of another epoch: its former entries are opened with the former key.
        val revoking = tv.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == author) it.revoked(SeenCounters(3, listOf(2L..2L))) else it }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        third.accept(revoking, epoch = 2)
        val there = third.reception()
        third.household.open()!!.use { vault ->
            assertEquals(2L, vault.keyring.epoch)
            there.receive(listOf(entries[1], entries[0]), "s", "p", vault, isKeyringLast = true)
            assertEquals(OverlayValue.Text("One"), nameOf(third))
            assertEquals(setOf(JournalWarning.REFUSED_ENTRY), there.warnings.value)
            there.receive(listOf(entries[2]), "s", "p", vault, isKeyringLast = true)
            assertEquals(OverlayValue.Text("Three"), nameOf(third))
        }
    }

    private fun warningsOf(engine: SyncEngine) = engine.warnings.value

    /** The storage left out an entry: it is told until the entry comes, whatever is read meanwhile. */
    @Test
    fun aHoleInTheNumbersOfAnAuthorIsToldUntilItIsFilled() = test {
        val entries = listOf(entry(1, name("One")), entry(2, name("Two", LATER)), entry(3, name("Three", LAST)))
        storage.entries += listOf(entries[0], entries[2])
        assertEquals(setOf(JournalWarning.MISSING_ENTRY), warningsOf(open(tv)))
        assertEquals(OverlayValue.Text("Three"), nameOf(), "what is there is read")
        tv.sql("UPDATE snapshot_read SET entry_count = 2001")
        val engine = tv.engine(storage)
        coroutineScope {
            val app = launch { engine.run() }
            delay(1.seconds)
            assertEquals(setOf(JournalWarning.MISSING_ENTRY), engine.warnings.value)
            assertEquals(0, storage.snapshots.size, "nobody is to start from what is not whole")
            storage.append(listOf(entries[1]))
            delay(2.seconds)
            assertEquals(emptySet(), engine.warnings.value)
            app.cancelAndJoin()
        }
        assertEquals(1, storage.snapshots.size)
    }

    /** The end of what a device wrote can be missing without a hole: only whoever revoked it tells how far it went. */
    @Test
    fun whatARevokedDeviceWroteIsMissedToTheLast() = test {
        val entries = listOf(entry(1, name("One")), entry(2, name("Two", LATER)))
        revokePhone(SeenCounters(2))
        storage.learnFrom(tv)
        storage.entries += entries[0]
        assertEquals(setOf(JournalWarning.MISSING_ENTRY), warningsOf(open(tv)))
        storage.entries += entries[1]
        assertEquals(emptySet(), warningsOf(open(tv)))
        assertEquals(OverlayValue.Text("Two"), nameOf())
    }

    /** It still has its keys: a number that a snapshot stands for, and whose entry was not read, proves nothing of who comes with it. */
    @Test
    fun aRevokedDeviceDoesNotWriteAgainWhatASnapshotStandsFor() = test {
        val again = entry(1, name("Again", LATER))
        revokePhone(SeenCounters(1))
        tv.database.transaction { JournalCounters(tv.database).cover(mapOf(Identifier.parse(PHONE.replace("-", ""))!! to SeenCounters(1))) }
        storage.learnFrom(tv)
        storage.entries += again
        assertEquals(emptySet(), warningsOf(open(tv)))
        assertNull(nameOf())
    }

    /** By the television. */
    private suspend fun revokePhone(seen: SeenCounters) {
        val author = Identifier.parse(PHONE.replace("-", ""))!!
        val revoking = tv.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == author) it.revoked(seen) else it }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        tv.accept(revoking, epoch = 2)
    }

    @Test
    fun theCountersReadAreToldWithTheirGaps() {
        assertEquals(SeenCounters(0), seenCountersOf(emptyList()))
        assertEquals(SeenCounters(3), seenCountersOf(listOf(1, 2, 3)))
        assertEquals(SeenCounters(9, listOf(1L..1L, 4L..7L)), seenCountersOf(listOf(2, 3, 8, 9)))
    }

    /** Two storages of one vault, as when it moves: each has its own position, and an entry counts once. */
    @Test
    fun aPositionIsThatOfOneStorage() = test {
        phone.overlay.write("channel_meta/S/one", mapOf("name" to OverlayValue.Text("One"))).issued()
        open(phone)
        open(tv)
        val moved = FakeStorage("moved").apply {
            learnFrom(tv)
            entries += storage.entries
        }
        withTimeoutOrNull(3.seconds) { tv.engine(moved).run() }
        assertEquals(listOf("1", "1"), tv.texts("SELECT position FROM sync_cursor"))
        assertEquals(1, tv.texts("SELECT counter || '' FROM entry_seen").size)
    }

    /** The change that waits here is the earlier: it is not told, and what was heard is not hidden by it. */
    @Test
    fun aChangeThatLostIsNotToldAnyMore() = test({ tv.profiles.ensureDefault() }) {
        val viewer = tv.profiles.current().id
        exchange()
        clock.instant += 1.seconds
        tv.profiles.rename(viewer, "Early")
        clock.instant += 1.seconds
        phone.profiles.rename(viewer, "Late")
        open(phone)
        val entries = storage.entries.size
        open(tv)
        assertEquals(entries, storage.entries.size)
        assertEquals("Late", tv.profiles.current().name)
        assertSame()
    }

    private companion object {
        val NOW = FIXED_INSTANT.toEpochMilliseconds()
        val AT = Hlc(NOW, 0, PHONE).encode()
        val LATER = Hlc(NOW + 1, 0, PHONE).encode()
        val LAST = Hlc(NOW + 2, 0, PHONE).encode()
    }
}
