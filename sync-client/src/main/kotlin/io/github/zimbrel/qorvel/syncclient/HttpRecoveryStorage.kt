package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.sync.StoredSnapshots
import io.github.zimbrel.qorvel.core.vault.CreationStorage
import io.github.zimbrel.qorvel.core.vault.KeptDevices
import io.github.zimbrel.qorvel.core.vault.KeyringVersion
import io.github.zimbrel.qorvel.core.vault.RecoveryStorage
import io.github.zimbrel.qorvel.core.vault.VaultCreation
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.github.zimbrel.qorvel.spec.store.StoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What a device holding the 24 words asks of the Docker storage at [baseUrl], as the engine of the app asks nothing of it. The tokens are bearers and
 * appear nowhere else: a failure says its status and nothing of the request, and carries no cause. Nothing here starts by itself.
 *
 * @param pace that of the storage, which all that asks something of it is to have in common.
 * @param answerMillis how long a request may take, its whole answer read: a storage that gives a byte now and then is never silent for the client.
 */
class HttpRecoveryStorage(private val client: HttpClient, baseUrl: String, private val answerMillis: Long = 60_000, private val pace: StoragePace = StoragePace()) : RecoveryStorage, CreationStorage {
    private val origin = baseUrl.trimEnd('/')
    private val base = "$origin/api/v1"

    override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation {
        // The user is there, and waits.
        pace.askAgain()
        val response = try {
            asked("$base/vaults") {
                method = HttpMethod.Post
                header("X-QorveL-Creation-Code", code.trim())
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("vault", vault)
                    put("device", device)
                    put("recoveryTokenHash", base64Url.encode(recoveryTokenHash))
                    put("keyring", base64Url.encode(keyring))
                }.toString())
            }
        } catch (e: SyncHttpException) {
            if (e.isForeign) return VaultCreation.NotAStorage
            throw e
        }
        return when (response.status) {
            HttpStatusCode.Forbidden -> VaultCreation.CodeRefused
            HttpStatusCode.Conflict -> VaultCreation.Exists
            else -> VaultCreation.Created(text(response, HttpStatusCode.Created).let { Json.parseToJsonElement(it).jsonObject.getValue("deviceToken").jsonPrimitive.content })
        }
    }

    override suspend fun findVault(recoveryToken: ByteArray): String? {
        // As for a creation.
        pace.askAgain()
        val response = ask(HttpMethod.Get, "/recovery", base64Url.encode(recoveryToken))
        if (response.status == HttpStatusCode.Unauthorized) return null
        return text(response, HttpStatusCode.OK).let { Json.parseToJsonElement(it).jsonObject.getValue("vault").jsonPrimitive.content }
    }

    override suspend fun addDevice(vault: String, device: String, recoveryToken: ByteArray): String? {
        val response = ask(HttpMethod.Post, "/vaults/$vault/devices", base64Url.encode(recoveryToken)) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("device", device) }.toString())
        }
        if (response.status == HttpStatusCode.Conflict) return null
        return text(response, HttpStatusCode.Created).let { Json.parseToJsonElement(it).jsonObject.getValue("deviceToken").jsonPrimitive.content }
    }

    override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = told {
        val store = store(vault, deviceToken)
        if (version == null) store.keyringInForce()
        else store.keyringVersion(version)?.let { KeyringVersion(version, it) }
    }

    override suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage = told {
        journal(vault, deviceToken).readSince(position, limit)
    }

    override suspend fun snapshots(vault: String, deviceToken: String): StoredSnapshots = told { journal(vault, deviceToken).snapshots() }

    override suspend fun keepOnly(vault: String, kept: Set<String>, version: Long, hash: ByteArray, noise: ByteArray?, recoveryToken: ByteArray): KeptDevices {
        // As for a creation: the user is there.
        pace.askAgain()
        val response = ask(HttpMethod.Put, "/vaults/$vault/kept-devices", base64Url.encode(recoveryToken)) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                putJsonArray("kept") { kept.forEach { add(it) } }
                put("version", version)
                put("hash", base64Url.encode(hash))
                noise?.let { put("noise", base64Url.encode(it)) }
            }.toString())
        }
        when (response.status) {
            HttpStatusCode.PreconditionFailed -> return KeptDevices.Changed
            HttpStatusCode.NotFound, HttpStatusCode.MethodNotAllowed -> return KeptDevices.StorageTooOld
        }
        text(response, HttpStatusCode.NoContent)
        val inForce = response.headers["X-QorveL-Keyring-Hash"]?.let { runCatching { base64Url.decode(it) }.getOrNull() }
        return KeptDevices.Done(inForce?.takeIf { it.size == 32 } ?: throw SyncHttpException(response.status.value, null))
    }

    override suspend fun swapKeyring(vault: String, expected: Long, inForce: ByteArray, next: ByteArray, recoveryToken: ByteArray): Boolean = told {
        store(vault, base64Url.encode(recoveryToken)).swapKeyring(expected, next, inForce)
    }

    override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean {
        pace.askAgain()
        val response = ask(HttpMethod.Put, "/vaults/$vault/recovery", base64Url.encode(recoveryToken)) {
            header(HttpHeaders.IfMatch, "\"$expected\"")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("keyring", base64Url.encode(next))
                put("recoveryTokenHash", base64Url.encode(newTokenHash))
            }.toString())
        }
        if (response.status in CODE_REFUSED) return false
        text(response, HttpStatusCode.NoContent)
        return true
    }

    private fun store(vault: String, token: String) = HttpSyncStore(client, origin, vault, token, pace = pace)

    private fun journal(vault: String, token: String) = HttpJournalStorage(client, origin, vault, token, pace = pace)

    private suspend fun ask(method: HttpMethod, path: String, token: String, block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {}): HttpResponse = asked(base + path) {
        this.method = method
        header(HttpHeaders.Authorization, "Bearer $token")
        block()
    }

    private suspend fun asked(url: String, block: io.ktor.client.request.HttpRequestBuilder.() -> Unit): HttpResponse =
        told { pace.asking { it.hear(client.request(url, block)) } }

    private suspend fun text(response: HttpResponse, ok: HttpStatusCode): String {
        if (response.status != ok) throw SyncHttpException(response.status.value, null, response.headers[HttpHeaders.RetryAfter]?.toLongOrNull())
        return response.bodyAsText()
    }

    /** The failures of the engine of the client, without what they carry: the address and the headers of the request. */
    private suspend fun <T> told(request: suspend () -> T): T = try {
        // Not `withTimeout`: its failure would pass for the end of the one who asks.
        val answer = withTimeoutOrNull(answerMillis) { Answer(request()) } ?: throw SyncHttpException(0, "unreachable")
        answer.value
    } catch (e: CancellationException) {
        throw e
    } catch (e: SyncHttpException) {
        throw SyncHttpException(e.status, e.code, e.retryAfterSeconds, e.isForeign)
    } catch (e: StoreException) {
        throw e
    } catch (_: Exception) {
        throw SyncHttpException(0, "unreachable")
    }

    /** One that is null is an answer too. */
    private class Answer<T>(val value: T)

    private companion object {
        /** A token that is not that of the vault, a hash that it does not take, another keyring that came first. */
        val CODE_REFUSED = setOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.Conflict, HttpStatusCode.PreconditionFailed)
    }
}
