package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.crypto.Identifier
import io.github.zimbrel.qorvel.core.crypto.Keyring
import io.github.zimbrel.qorvel.core.crypto.KeyringReader
import io.github.zimbrel.qorvel.core.crypto.Libsodium
import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.openEntry
import io.github.zimbrel.qorvel.core.crypto.signedEpoch
import io.github.zimbrel.qorvel.core.db.GuideOrigin
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.overlay.Channel
import io.github.zimbrel.qorvel.core.overlay.Delivered
import io.github.zimbrel.qorvel.core.overlay.OverlayState
import io.github.zimbrel.qorvel.core.overlay.OverlayValue
import io.github.zimbrel.qorvel.core.overlay.issued
import io.github.zimbrel.qorvel.core.settings.SettingRegistry
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.File
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * A journal as this module wrote it, and the state it gives, spec/sync/journal-v1.json: whoever else reads journals has to find the same state in it.
 * -Pqorvel.recordJournal writes it again, for a change of the format that is meant. Fictive values only, the 24 words included.
 */
class JournalForReadersTest : SyncBench() {
    private val case = File(System.getProperty("qorvel.journal.case"))

    @Test
    fun theJournalGivesTheStateItWasWrittenWith() {
        if (System.getProperty("qorvel.journal.record") != null) record()
        val journal = Json.parseToJsonElement(case.readText()).jsonObject
        assertEquals(stateOf(journal.getValue("state").jsonArray), read(journal))
    }

    private fun stateOf(records: JsonArray) = ReceivedRecords.of(records).let { OverlayState().mergedWith(it.fields, it.entries) }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    private fun JsonObject.bytes(name: String) = getValue(name).jsonArray.map { Base64.decode(it.jsonPrimitive.content) }

    private fun read(journal: JsonObject): OverlayState {
        var state = OverlayState()
        runTest { Libsodium.load() }
        val vault = Identifier.parse(journal.text("vault"))!!
        val words = (RecoveryCode.read(journal.text("words")) as RecoveryCode.Reading.Valid).entropy.use(RecoveryKeys::of)
        val keyrings = journal.bytes("keyrings")
        words.use {
            words.sealingPair().use { pair ->
                val reader = KeyringReader(Identifier.RECOVERY, pair.privateKey)
                val keyring = keyrings.drop(1).fold(Keyring.openWithWords(keyrings.first(), vault, words)) { held, next -> held.use { it.openNext(next, reader)!! } }
                journal.bytes("entries").forEach { sealed ->
                    val entry = keyring.vaultKeyOf(signedEpoch(sealed))!!.use { key ->
                        openEntry(sealed, vault, key) { author -> keyring.body.devices.find { it.identifier == author }?.signingKey }
                    }
                    val records = ReceivedRecords.of(JsonArray(entry.records))
                    state = state.mergedWith(records.fields, records.entries)
                }
            }
        }
        return state
    }

    private lateinit var viewer: String
    private lateinit var source: String

    private fun item(number: Int) = Delivered(Channel(source, "c$number"), "Channel $number")

    /** Two devices write in turn, one takes the other out, which changes the key and publishes a snapshot, and writes again. */
    private fun record() = test({
        tv.profiles.ensureDefault()
        viewer = tv.profiles.current().id
        source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
        tv.sql("UPDATE source SET last_refreshed_at = 1")
        tv.guides.link(source, tv.guides.add("https://example.invalid/fictive-guide.xml"), GuideOrigin.MANUAL)
    }) {
        tv.editor.profile(viewer).addFavourites(listOf(item(1), item(2))).issued()
        tv.history.add(viewer, Channel(source, "one"), 1.minutes)
        exchange()
        clock.instant += 1.minutes
        phone.editor.profile(viewer).removeFavourite(item(1).item).issued()
        phone.editor.profile(viewer).hide(item(3)).issued()
        phone.overlay.write("channel_meta/$source/c2", mapOf("name" to OverlayValue.Text("Été 24/7 « deux »"))).issued()
        exchange()
        clock.instant += 1.minutes
        tv.overlay.write("channel_meta/$source/c2", mapOf("name" to OverlayValue.Cleared, "logo_url" to OverlayValue.Text("https://example.invalid/fictive.png"))).issued()
        exchange()
        assertSame()
        open(tv).revoke(setOf(phone.id))
        open(tv)
        clock.instant += 1.minutes
        tv.editor.profile(viewer).addFavourites(listOf(item(4))).issued()
        open(tv)
        val (state, _) = SharedStateReader(tv.database, tv.secrets, SettingRegistry.ALL, io).read { }
        assertEquals(1, storage.snapshots.size)
        case.writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), toJson(state)) + "\n")
    }

    private fun toJson(state: SharedState) = buildJsonObject {
        val snapshot = storage.snapshots.single()
        put("words", words)
        put("vault", "${Identifier(tv.database.vaultQueries.selectOne().executeAsOne().vault_id)}")
        putJsonArray("keyrings") { storage.keyrings.values.forEach { add(Base64.encode(it.single())) } }
        putJsonArray("entries") { storage.entries.forEach { add(Base64.encode(it)) } }
        putJsonObject("snapshot") {
            // How many entries it stands for.
            put("covers", snapshot.position.toInt())
            put("header", Base64.encode(snapshot.header))
            put("attachment", Base64.encode(storage.attachments.values.single()))
        }
        put("state", state.toRecords())
    }
}
