package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.core.sync.JournalPage
import io.github.zimbrel.qorvel.core.vault.CreationStorage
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
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * What a device holding the 24 words asks of the Docker storage at [baseUrl], as the engine of the app asks nothing of it. The tokens are bearers and
 * appear nowhere else: a failure says its status and nothing of the request, and carries no cause. Nothing here starts by itself.
 */
class HttpRecoveryStorage(private val client: HttpClient, baseUrl: String) : RecoveryStorage, CreationStorage {
    private val origin = baseUrl.trimEnd('/')
    private val base = "$origin/api/v1"
    private val b64 = Base64.getUrlEncoder().withoutPadding()

    override suspend fun createVault(code: String, vault: String, device: String, recoveryTokenHash: ByteArray, keyring: ByteArray): VaultCreation {
        val response = told {
            client.request("$base/vaults") {
                method = HttpMethod.Post
                header("X-QorveL-Creation-Code", code.trim())
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject {
                    put("vault", vault)
                    put("device", device)
                    put("recoveryTokenHash", b64.encodeToString(recoveryTokenHash))
                    put("keyring", b64.encodeToString(keyring))
                }.toString())
            }
        }
        return when (response.status) {
            HttpStatusCode.Forbidden -> VaultCreation.CodeRefused
            HttpStatusCode.Conflict -> VaultCreation.Exists
            else -> VaultCreation.Created(text(response, HttpStatusCode.Created).let { Json.parseToJsonElement(it).jsonObject.getValue("deviceToken").jsonPrimitive.content })
        }
    }

    override suspend fun findVault(recoveryToken: ByteArray): String? {
        val response = ask(HttpMethod.Get, "/recovery", b64.encodeToString(recoveryToken))
        if (response.status == HttpStatusCode.Unauthorized) return null
        return text(response, HttpStatusCode.OK).let { Json.parseToJsonElement(it).jsonObject.getValue("vault").jsonPrimitive.content }
    }

    override suspend fun addDevice(vault: String, device: String, recoveryToken: ByteArray): String? {
        val response = ask(HttpMethod.Post, "/vaults/$vault/devices", b64.encodeToString(recoveryToken)) {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("device", device) }.toString())
        }
        if (response.status == HttpStatusCode.Conflict) return null
        return text(response, HttpStatusCode.Created).let { Json.parseToJsonElement(it).jsonObject.getValue("deviceToken").jsonPrimitive.content }
    }

    override suspend fun keyring(vault: String, deviceToken: String, version: Long?): KeyringVersion? = told {
        val store = HttpSyncStore(client, origin, vault, deviceToken)
        if (version == null) store.keyring().let { KeyringVersion(it.version, it.value) }
        else store.keyringVersion(version)?.let { KeyringVersion(version, it) }
    }

    override suspend fun entries(vault: String, deviceToken: String, position: String?, limit: Int): JournalPage = told {
        HttpJournalStorage(client, origin, vault, deviceToken).readSince(position, limit)
    }

    override suspend fun dropDevice(vault: String, deviceToken: String, id: String): Unit = told { HttpSyncStore(client, origin, vault, deviceToken).dropDevice(id) }

    override suspend fun swapKeyring(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray): Boolean = told {
        HttpSyncStore(client, origin, vault, b64.encodeToString(recoveryToken)).swapKeyring(expected, next)
    }

    override suspend fun changeCode(vault: String, expected: Long, next: ByteArray, recoveryToken: ByteArray, newTokenHash: ByteArray): Boolean {
        val response = ask(HttpMethod.Put, "/vaults/$vault/recovery", b64.encodeToString(recoveryToken)) {
            header(HttpHeaders.IfMatch, "\"$expected\"")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("keyring", b64.encodeToString(next))
                put("recoveryTokenHash", b64.encodeToString(newTokenHash))
            }.toString())
        }
        if (response.status in CODE_REFUSED) return false
        text(response, HttpStatusCode.NoContent)
        return true
    }

    private suspend fun ask(method: HttpMethod, path: String, token: String, block: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {}): HttpResponse = told {
        client.request(base + path) {
            this.method = method
            header(HttpHeaders.Authorization, "Bearer $token")
            block()
        }
    }

    private suspend fun text(response: HttpResponse, ok: HttpStatusCode): String {
        if (response.status != ok) throw SyncHttpException(response.status.value, null, response.headers[HttpHeaders.RetryAfter]?.toLongOrNull())
        return response.bodyAsText()
    }

    /** The failures of the engine of the client, without what they carry: the address and the headers of the request. */
    private suspend fun <T> told(request: suspend () -> T): T = try {
        request()
    } catch (e: CancellationException) {
        throw e
    } catch (e: SyncHttpException) {
        throw SyncHttpException(e.status, e.code, e.retryAfterSeconds)
    } catch (e: StoreException) {
        throw e
    } catch (_: Exception) {
        throw SyncHttpException(0, "unreachable")
    }

    private companion object {
        /** A token that is not that of the vault, a hash that it does not take, another keyring that came first. */
        val CODE_REFUSED = setOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden, HttpStatusCode.Conflict, HttpStatusCode.PreconditionFailed)
    }
}
