package io.github.zimbrel.qorvel.core.sync

import io.github.zimbrel.qorvel.core.db.ChannelClassifier
import io.github.zimbrel.qorvel.core.db.ChannelStore
import io.github.zimbrel.qorvel.core.db.DeviceSettingStore
import io.github.zimbrel.qorvel.core.db.SettableClock
import io.github.zimbrel.qorvel.core.db.replaceCache
import io.github.zimbrel.qorvel.core.model.SourceAddress
import io.github.zimbrel.qorvel.core.sources.ReadCategory
import io.github.zimbrel.qorvel.core.sources.ReadChannel
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.core.sources.StreamRef
import io.github.zimbrel.qorvel.core.sync.rig.deviceDriver
import io.github.zimbrel.qorvel.server.ServerConfig
import io.github.zimbrel.qorvel.server.ServerModule
import io.github.zimbrel.qorvel.server.startServer
import io.github.zimbrel.qorvel.syncclient.HttpAttachmentStorage
import io.github.zimbrel.qorvel.syncclient.HttpSyncStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The list of a source, from the database of a device to the real storage server and back. Fictive values only. */
class SourceIndexOnServerTest {
    @Test
    fun theIndexComesBackFromTheServer() = runBlocking {
        val folder = Files.createTempDirectory("qorvel-index-test")
        val server = startServer(ServerConfig(setOf(ServerModule.Sync), port = 0, dataDirectory = folder, creationCode = CODE), host = "127.0.0.1")
        val client = HttpClient(OkHttp)
        val driver = deviceDriver(folder)
        try {
            val clock = SettableClock()
            val tv = JournalBench.launch(driver, clock, Dispatchers.IO)
            val source = tv.registry.add("Panel", SourceAddress("example.invalid"), SourceSecrets.Xtream("fictive-user", "fictive-pass"))
            ChannelStore(tv.database, tv.secrets, Dispatchers.IO).replaceCache(
                source, listOf(ReadCategory("sport", "Sport", 1)), List(300) { ReadChannel("$it", "Fictive $it", groupKey = "sport", stream = StreamRef.ProviderId("$it")) },
            )
            ChannelClassifier(tv.database, DeviceSettingStore(tv.database, clock), Dispatchers.IO).classifyDue()
            tv.makeVault()
            val store = tv.storeOn(client, "http://127.0.0.1:${server.port()}")

            val publisher = SourceIndexPublisher(
                tv.database, tv.household, HttpAttachmentStorage(store), tv.secrets, tv.hlc, tv.guard, clock, DeviceSettingStore(tv.database, clock), Dispatchers.IO,
            )
            assertEquals(IndexOutcome.PUBLISHED, publisher.publish(source))

            val sealed = store.getBlob(tv.indexRecordOf(source)!!.attachment.id)!!
            assertFalse("Fictive" in sealed.decodeToString())
            val channels = Json.parseToJsonElement(tv.indexTextOf(source) { store.getBlob(it)!! }).jsonObject.getValue("channels").jsonArray
            assertEquals(List(300) { "Fictive $it" }, channels.map { it.jsonObject.getValue("name").jsonPrimitive.content })
        } finally {
            driver.close()
            client.close()
            server.stop()
            folder.toFile().deleteRecursively()
        }
    }

    /** Has the server at [base] create the vault of this device. */
    private suspend fun JournalBench.storeOn(client: HttpClient, base: String): HttpSyncStore {
        val base64 = Base64.getUrlEncoder().withoutPadding()
        val (vault, sealed) = household.open()!!.use { it.keyring.vault.toString() to it.keyring.bytes }
        val answer = client.post("$base/api/v1/vaults") {
            header("X-QorveL-Creation-Code", CODE)
            contentType(ContentType.Application.Json)
            setBody(
                buildJsonObject {
                    put("vault", vault)
                    put("device", DEVICE.replace("-", ""))
                    // Nobody comes back with the words here.
                    put("recoveryTokenHash", base64.encodeToString(ByteArray(32)))
                    put("keyring", base64.encodeToString(sealed))
                }.toString(),
            )
        }.bodyAsText()
        return HttpSyncStore(client, base, vault, Json.parseToJsonElement(answer).jsonObject.getValue("deviceToken").jsonPrimitive.content)
    }

    private companion object {
        const val CODE = "the code of the tests"
    }
}
