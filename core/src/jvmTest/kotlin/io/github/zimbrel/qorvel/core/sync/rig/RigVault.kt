package io.github.zimbrel.qorvel.core.sync.rig

import io.github.zimbrel.qorvel.core.crypto.RecoveryCode
import io.github.zimbrel.qorvel.core.crypto.RecoveryKeys
import io.github.zimbrel.qorvel.core.crypto.StorageOrigin
import io.github.zimbrel.qorvel.core.crypto.sha256
import io.github.zimbrel.qorvel.core.sync.JournalBench
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A vault made on a device and created on the server of the rig; fictive words and tokens, made for the test. */
internal class RigVault(val vault: String, val device: String, val deviceToken: String, val words: String)

internal const val RIG_CREATION_CODE = "the code of the tests"

/**
 * Makes the vault of this device and has the server at [base] create it, the recovery token being that of its words for this origin, or of [pointedBy] when
 * a test wants the storage to point at this vault from other words.
 */
internal suspend fun JournalBench.makeVaultOn(client: HttpClient, base: String, pointedBy: String? = null): RigVault {
    val words = makeVault()
    val (vault, sealed) = household.open()!!.use { it.keyring.vault.toString() to it.keyring.bytes }
    val b64 = Base64.getUrlEncoder().withoutPadding()
    val entropy = (RecoveryCode.read(pointedBy ?: words) as RecoveryCode.Reading.Valid).entropy
    val recoveryHash = RecoveryKeys.of(entropy).use { keys -> keys.storeToken(StorageOrigin(base)).use { token -> token.read { sha256(it) } } }
    entropy.close()
    val response = client.post("$base/api/v1/vaults") {
        header("X-QorveL-Creation-Code", RIG_CREATION_CODE)
        contentType(ContentType.Application.Json)
        setBody(
            buildJsonObject {
                put("vault", vault)
                put("device", household.deviceName)
                put("recoveryTokenHash", b64.encodeToString(recoveryHash))
                put("keyring", b64.encodeToString(sealed))
            }.toString(),
        )
    }
    check(response.status.isSuccess()) { "the server refused the vault: ${response.status}" }
    val token = Json.parseToJsonElement(response.bodyAsText()).jsonObject.getValue("deviceToken").jsonPrimitive.content
    return RigVault(vault, household.deviceName, token, words)
}
