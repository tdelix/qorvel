package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.AttachmentFacts
import io.github.zimbrel.qorvel.core.crypto.AttachmentPlace
import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.KeyringSigner
import io.github.zimbrel.qorvel.core.crypto.RefusedBytesException
import io.github.zimbrel.qorvel.core.crypto.SeenCounters
import io.github.zimbrel.qorvel.core.crypto.asBytes
import io.github.zimbrel.qorvel.core.crypto.next
import io.github.zimbrel.qorvel.core.crypto.openAttachment
import io.github.zimbrel.qorvel.core.crypto.unwrapFileKey
import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.FIXED_INSTANT
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.epg.GuideMatchMethod
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.SharedRecord
import io.github.zimbrel.qorvel.core.overlay.SourceIndexContent
import io.github.zimbrel.qorvel.core.sources.Catchup
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.vault.JoinTries
import io.github.zimbrel.qorvel.core.vault.PlacesChosen
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.Sink
import kotlinx.io.readString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

internal suspend fun JournalBench.indexRecordOf(source: String): SourceIndexContent? = SourceIndexContent.of(overlay.read(SharedRecord.SourceIndex(source).encode()))

/** The index of [source] that this device knows of, taken from [stored] by its identifier and read with the key it has now. */
internal suspend fun JournalBench.indexTextOf(source: String, stored: suspend (String) -> ByteArray): String = household.open()!!.use { vault ->
    val attachment = indexRecordOf(source)!!.attachment
    val place = AttachmentPlace(vault.keyring.vault, Identifier.parse(attachment.id)!!)
    unwrapFileKey(JsonPrimitive(attachment.key).asBytes()!!, vault.keyring.vaultKey, place, vault.keyring.epoch).use { key ->
        val facts = AttachmentFacts(JsonPrimitive(attachment.sha256).asBytes()!!, attachment.size.toInt(), attachment.rawSize)
        val content = Buffer()
        openAttachment(Buffer().apply { write(stored(attachment.id)) }, content, place, key, facts)
        content.readString()
    }
}

/** The list of a source, from the device that refreshes it to another one of the vault. Fictive values only. */
class SourceIndexPublisherTest : SyncBench() {

    private class FakeAttachments : AttachmentStorage {
        val kept = linkedMapOf<String, ByteArray>()
        var isDown = false
        var during: suspend () -> Unit = {}

        override suspend fun put(id: String, sealed: ByteArray) {
            during()
            if (isDown) throw IOException("down")
            check(kept.put(id, sealed) == null)
        }

        var looks = 0

        /** Whether it is there, and nothing of it. */
        override suspend fun read(id: String, to: Sink, most: Long): Boolean {
            check(most == 0L) { "a publisher reads nothing" }
            looks++
            if (isDown) throw IOException("down")
            return id in kept
        }

        var inForce: suspend () -> ByteArray = { error("no vault") }

        override suspend fun keyring(): ByteArray = inForce()
    }

    private val attachments = FakeAttachments()
    private lateinit var source: String

    private fun publisher(device: JournalBench) =
        SourceIndexPublisher(device.database, device.household, attachments, device.secrets, device.hlc, device.guard, clock, DeviceSettingStore(device.database, clock), io)

    private suspend fun publish(device: JournalBench = tv) = publisher(device).publish(source)

    private fun withSource(body: suspend () -> Unit) = test(before = {
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        attachments.inForce = { tv.latestKeyring() }
    }) { body() }

    private fun JournalBench.latestKeyring() = database.keyringQueries.selectLatest().executeAsOne().sealed_

    /** What a refresh leaves in the tables of [device]. */
    private suspend fun refresh(device: JournalBench = tv, groups: List<ReadCategory> = GROUPS, channels: List<ReadChannel> = CHANNELS) {
        ChannelStore(device.database, device.secrets, io).replaceCache(source, groups, channels)
        ChannelClassifier(device.database, DeviceSettingStore(device.database, clock), io).classifyDue()
    }

    private suspend fun record(device: JournalBench): SourceIndexContent? = device.indexRecordOf(source)

    private suspend fun textOn(device: JournalBench): String = device.indexTextOf(source, attachments.kept::getValue)

    private fun String.list(name: String): List<JsonObject> = Json.parseToJsonElement(this).jsonObject.getValue(name).jsonArray.map { it.jsonObject }

    private fun JsonObject.values(vararg names: String): List<String?> = names.map { this[it]?.jsonPrimitive?.contentOrNull }

    /** Another storage has nothing of what was told to the former one, unless another device of the household told it. */
    @Test
    fun aStorageThatLacksTheListGetsItAgain() = withSource {
        refresh()
        assertEquals(IndexOutcome.PUBLISHED, publish())
        assertEquals(IndexOutcome.UNCHANGED, publish())
        assertEquals(0, attachments.looks)
        assertEquals(IndexOutcome.UNCHANGED, publisher(tv).publish(source, mayLack = true))
        assertEquals(1, attachments.kept.size)
        attachments.kept.clear()
        assertEquals(IndexOutcome.PUBLISHED, publisher(tv).publish(source, mayLack = true))
        assertEquals(record(tv)!!.attachment.id, attachments.kept.keys.single())
        attachments.isDown = true
        assertFailsWith<IOException> { publisher(tv).publish(source, mayLack = true) }
    }

    @Test
    fun anotherDeviceReadsTheListAsThisOneClassifiedIt() = withSource {
        refresh()
        assertEquals(IndexOutcome.PUBLISHED, publish())
        exchange()

        val told = record(phone)!!
        assertEquals(record(tv), told)
        assertEquals(clock.instant.toEpochMilliseconds(), told.madeAt)
        assertEquals(DEVICE.replace("-", ""), told.author)
        val text = textOn(phone)
        assertEquals("1", Json.parseToJsonElement(text).jsonObject.getValue("version").jsonPrimitive.content)
        assertEquals(listOf(listOf("sport", "Sport", "2", null), listOf("x", "XXX", "5", "true")), text.list("groups").map { it.values("key", "name", "order", "adult") })
        val channels = text.list("channels").associateBy { it.values("key").single() }
        assertEquals(listOf("1", "2", "3", "4"), channels.keys.toList())
        assertEquals(listOf("0", "FR: FICTIVE ONE HD", "sport", "7", "FR", "one.fr", null), channels.getValue("1").values("order", "name", "group", "number", "country", "tvgId", "adult"))
        val (best, other) = listOf("2", "1").map { channels.getValue(it).values("line", "rank", "quality", "shown") }
        assertEquals(best[0], other[0], "the qualities of one channel")
        assertTrue(best[1]!!.toInt() < other[1]!!.toInt())
        assertEquals(listOf("FHD", "HD"), listOf(best[2], other[2]))
        assertFalse("FR:" in other[3]!!)
        assertEquals(listOf("true", "x"), channels.getValue("4").values("adult", "group"))
    }

    /** The default places come from them: a rank counted again would move what the user placed. */
    @Test
    fun thePlacesAreThoseOfTheDeliveryWithTheirGaps() = withSource {
        refresh()
        tv.sql("UPDATE channel SET removed_at = 1 WHERE key = '2'")
        publish()
        assertEquals(listOf("1" to "0", "3" to "2", "4" to "3"), textOn(tv).list("channels").map { it.values("key", "order").let { (key, order) -> key!! to order!! } })
    }

    /** What the user chose is told with the overlay: here it would come back once undone, and make another list on every device. */
    @Test
    fun theGuideIsTheOneFound() = withSource {
        refresh()
        val matches = tv.database.epgMatchQueries
        matches.insert(source, "1", "guide-1", "one.fr", GuideMatchMethod.NAME, 90)
        matches.replaceChosen(source, "2", "guide-2", "chosen", GuideMatchMethod.MANUAL, "guide-1", "one.fr", GuideMatchMethod.NAME, 90)
        matches.replaceChosen(source, "3", "guide-2", "chosen", GuideMatchMethod.MANUAL, null, null, null, null)
        publish()
        assertEquals(
            listOf(listOf("guide-1", "one.fr"), listOf("guide-1", "one.fr"), listOf(null, null), listOf(null, null)),
            textOn(tv).list("channels").map { it.values("guide", "guideChannel") },
        )
    }

    @Test
    fun aRefreshThatChangesNothingPublishesNothing() = withSource {
        refresh()
        publish()
        exchange()
        val before = record(tv)
        clock.instant += 24.hours

        refresh()
        assertEquals(IndexOutcome.UNCHANGED, publish())
        assertEquals(1, attachments.kept.size)
        assertEquals(before, record(tv))
        assertEquals(emptySet(), tv.waiting())

        refresh(channels = CHANNELS.map { if (it.key == "3") it.copy(name = "Renamed") else it })
        assertEquals(IndexOutcome.PUBLISHED, publish())
        assertEquals(2, attachments.kept.size)
        assertNotEquals(before!!.digest, record(tv)!!.digest)
        exchange()
        assertTrue("Renamed" in textOn(phone))
    }

    @Test
    fun aSecondDeviceWithTheSameListPublishesNothing() = withSource {
        refresh()
        publish()
        exchange()
        refresh(phone)
        assertEquals(IndexOutcome.UNCHANGED, publish(phone))
        assertEquals(1, attachments.kept.size)
    }

    /** One has a guide, the other not: each has its own list, and neither changes. */
    @Test
    fun twoDevicesThatClassifyOtherwiseDoNotTakeTurns() = withSource {
        refresh()
        publish()
        exchange()
        refresh(phone)
        phone.database.epgMatchQueries.insert(source, "1", "guide-1", "one.fr", GuideMatchMethod.NAME, 90)
        assertEquals(IndexOutcome.PUBLISHED, publish(phone))
        exchange()
        repeat(2) {
            listOf(tv, phone).forEach { assertEquals(IndexOutcome.UNCHANGED, publish(it)) }
        }
        tv.sql("UPDATE channel SET name = 'Renamed' WHERE key = '3'")
        assertEquals(IndexOutcome.PUBLISHED, publish())
    }

    @Test
    fun aSourceDeletedMeanwhileIsNotToldOf() = withSource {
        refresh()
        attachments.during = { tv.registry.delete(source) }
        assertEquals(IndexOutcome.NOT_READY, publish())
        assertEquals(null, record(tv))
        assertFalse(tv.waiting().any { "source_index" in it })
    }

    @Test
    fun nothingThatOpensTheSourceNorAnyAddressIsInTheIndex() = test {
        attachments.inForce = { tv.latestKeyring() }
        source = tv.registry.add("List", null, SourceSecrets.M3u("http://example.invalid/get.php?username=fictive-user&password=fictive-pass"))
        val stream = StreamRef.Address("http://stream.example.invalid/fictive-user/fictive-pass/1")
        val channel = ReadChannel(
            "one", "One", logoUrl = "http://example.invalid/fictive-user/logo.png", headers = mapOf("Cookie" to "fictive-token"),
            catchup = Catchup(source = "http://example.invalid/fictive-pass/past"), stream = stream,
        )
        refresh(groups = emptyList(), channels = listOf(channel))
        assertEquals(IndexOutcome.PUBLISHED, publish())

        val text = textOn(tv)
        assertTrue("\"One\"" in text)
        listOf("fictive", "example.invalid", "http", "stream").forEach { assertFalse(it in text, it) }
        val attachment = record(tv)!!.attachment
        // Compressed, padded, and nothing of it in clear at the storage; the key of the file is not in the tables either.
        assertEquals(65_536 + 17 + 25, attachments.kept.getValue(attachment.id).size)
        assertEquals(text.encodeToByteArray().size.toLong(), attachment.rawSize)
        assertFalse("One" in attachments.kept.getValue(attachment.id).decodeToString())
        assertHidden(tv, attachment.key)
    }

    @Test
    fun aListThatIsNotReadyIsNotPublished() = withSource {
        assertEquals(IndexOutcome.NOT_READY, publish(), "never imported")
        ChannelStore(tv.database, tv.secrets, io).replaceCache(source, GROUPS, CHANNELS)
        assertEquals(IndexOutcome.NOT_READY, publish(), "not classified yet")
        assertEquals(IndexOutcome.NOT_READY, publisher(tv).publish("unknown"))
        assertTrue(attachments.kept.isEmpty())
    }

    @Test
    fun withoutAVaultNothingLeaves() = test {
        val alone = JournalBench.launch(driver(), clock, io)
        source = alone.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        refresh(alone)
        assertEquals(IndexOutcome.NO_VAULT, publish(alone))
        assertTrue(attachments.kept.isEmpty())
    }

    /** No record tells of an attachment that is not there. */
    @Test
    fun whatTheStorageRefusedIsPublishedByTheNextRefresh() = withSource {
        refresh()
        exchange()
        attachments.isDown = true
        assertFailsWith<IOException> { publish() }
        assertEquals(null, record(tv))
        assertEquals(emptySet(), tv.waiting())
        attachments.isDown = false
        assertEquals(IndexOutcome.PUBLISHED, publish())
    }

    @Test
    fun aDeviceWithAWrongClockSendsNothing() = withSource {
        refresh()
        tv.guard.observe(FIXED_INSTANT + 10.minutes, FIXED_INSTANT)
        assertEquals(IndexOutcome.CLOCK_REFUSED, publish())
        assertTrue(attachments.kept.isEmpty())
    }

    /** The revoked device knows the key of the former file, and what cites it is under a key that those to come do not start from. */
    @Test
    fun onceADeviceIsRevokedTheListIsPublishedAgainUnderTheNewKey() = withSource {
        refresh()
        publish()
        val former = record(tv)!!
        val next = tv.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == vault.author) it else it.revoked(SeenCounters(0)) }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        tv.accept(next, epoch = 2)
        assertFailsWith<RefusedBytesException> { textOn(tv) }

        assertEquals(IndexOutcome.PUBLISHED, publish())
        assertEquals(former.digest, record(tv)!!.digest)
        assertNotEquals(former.attachment.id, record(tv)!!.attachment.id)
        assertEquals(4, textOn(tv).list("channels").size)
        assertEquals(IndexOutcome.UNCHANGED, publish())
    }

    /** The device that goes knows the key that the list would leave under. */
    @Test
    fun aListWaitsForADeviceThatIsToBeRemoved() = withSource {
        refresh()
        val removals = PendingRemovals(tv.database, clock, io)
        val leaving = setOf(Identifier.parse(phone.id)!!)
        attachments.inForce = { tv.latestKeyring().also { removals.add(leaving) } }
        assertEquals(IndexOutcome.KEYRING_CHANGES, publish())
        assertTrue(attachments.kept.isEmpty())
        assertEquals(null, record(tv))
        assertEquals(emptySet(), tv.waiting().filterTo(HashSet()) { "source_index" in it })

        attachments.inForce = { tv.latestKeyring() }
        val vault = tv.household.open()!!.use { "${it.keyring.vault}" }
        val tries = JoinTries(tv.database, clock, io)
        removals.remove(leaving)
        tries.note(PlacesChosen(vault, setOf(phone.id), setOf(phone.id)))
        assertEquals(IndexOutcome.KEYRING_CHANGES, publish(), "it was to leave by a try that may have come to nothing")
        assertTrue(attachments.kept.isEmpty())

        removals.add(leaving)
        tries.note(PlacesChosen(vault, setOf(phone.id), emptySet()))
        assertEquals(IndexOutcome.PUBLISHED, publish(), "the user keeps it by the last word")

        removals.remove(leaving)
        tries.note(PlacesChosen(vault, setOf(phone.id), setOf(phone.id), along = setOf(phone.id)))
        assertTrue(tv.household.open()!!.use { removals.leaving(it) }.isEmpty(), "it was only proposed to leave")
    }

    /** The storage knows it before this device does, or the other way round. */
    @Test
    fun aListIsNotSentUnderAKeyringThatIsNotInForceAnyMore() = withSource {
        refresh()
        val next = tv.household.open()!!.use { vault ->
            val devices = vault.keyring.body.devices.map { if (it.identifier == vault.author) it else it.revoked(SeenCounters(0)) }
            vault.keyring.next(KeyringSigner(vault.author, vault.pairs.signing.privateKey), devices)
        }
        attachments.inForce = { next }
        assertEquals(IndexOutcome.KEYRING_CHANGES, publish())
        val former = tv.latestKeyring()
        attachments.inForce = { former.also { tv.accept(next, epoch = 2) } }
        assertEquals(IndexOutcome.KEYRING_CHANGES, publish())
        assertTrue(attachments.kept.isEmpty())
        attachments.inForce = { tv.latestKeyring() }
        assertEquals(IndexOutcome.PUBLISHED, publish())
    }

    private companion object {
        /** The orders of the provider, which has others that are not of the live channels. */
        val GROUPS = listOf(ReadCategory("sport", "Sport", 2), ReadCategory("x", "XXX", 5))
        val CHANNELS = listOf(
            ReadChannel("1", "FR: FICTIVE ONE HD", number = 7, groupKey = "sport", tvgId = "one.fr", stream = StreamRef.ProviderId("1")),
            ReadChannel("2", "FR: FICTIVE ONE FHD", groupKey = "sport", stream = StreamRef.ProviderId("2")),
            ReadChannel("3", "Elsewhere", stream = StreamRef.ProviderId("3")),
            ReadChannel("4", "Late", groupKey = "x", stream = StreamRef.ProviderId("4")),
        )
    }
}
