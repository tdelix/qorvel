package io.github.zimbrel.qorvel.syncclient

import io.github.zimbrel.qorvel.spec.store.Capability
import io.github.zimbrel.qorvel.spec.store.Sealed
import io.github.zimbrel.qorvel.spec.store.StoreConformance
import io.github.zimbrel.qorvel.spec.store.Subject
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.system.exitProcess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.internal.TextListener
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener

/**
 * The conformance suite against a server that runs, in its container: `QORVEL_CONTAINER_URL` is its origin and
 * `QORVEL_CONTAINER_CODE` its creation code. Each case creates a vault of its own, which stays: never a server in use, and
 * `QORVEL_MAX_VAULTS` above the number of cases.
 *
 * A container keeps the time of its machine: the cases that need a clock moved forward are skipped.
 */
class ContainerConformanceTest : StoreConformance() {
    override fun subject(): Subject {
        val vault = Sealed.id()
        val first = Sealed.keyring(vault, 1)
        val store = HttpSyncStore(client, URL, vault, createVault(vault, first))
        return Subject(store, vault, first, Capability.entries.toSet() - Capability.ControlledClock)
    }

    private fun createVault(vault: String, keyring: ByteArray): String {
        val base64 = Base64.getUrlEncoder().withoutPadding()
        val body = buildJsonObject {
            put("vault", vault)
            put("device", Sealed.id())
            put("recoveryTokenHash", base64.encodeToString(Sealed.hash()))
            put("keyring", base64.encodeToString(keyring))
        }
        val request = HttpRequest.newBuilder(URI("$URL/api/v1/vaults"))
            .header("Content-Type", "application/json")
            .header("X-QorveL-Creation-Code", setting("QORVEL_CONTAINER_CODE"))
            .POST(HttpRequest.BodyPublishers.ofString(body.toString()))
            .build()
        val response = java.net.http.HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        check(response.statusCode() == 201) { "the vault is not created: HTTP ${response.statusCode()}" }
        return Json.parseToJsonElement(response.body()).jsonObject.getValue("deviceToken").jsonPrimitive.content
    }

    private companion object {
        val URL = setting("QORVEL_CONTAINER_URL").trimEnd('/')
        val client = HttpClient(OkHttp)

        fun setting(name: String) = checkNotNull(System.getenv(name)?.trim()?.ifEmpty { null }) { "$name is not set" }
    }
}

/** What the container must play: all but the four cases of the clock and the fork of a storage without compare-and-swap. */
private const val CASES = 35
private const val SKIPPED = 5

/** Plays the suite and says what was played, skipped and failed. Fails too when a case is skipped that should not be. */
fun main() {
    val skipped = mutableListOf<Description>()
    val junit = JUnitCore()
    junit.addListener(TextListener(System.out))
    junit.addListener(object : RunListener() {
        override fun testAssumptionFailure(failure: Failure) {
            skipped += failure.description
        }
    })
    val result = junit.run(ContainerConformanceTest::class.java)
    val played = result.runCount - skipped.size
    println("cases ${result.runCount}, played $played, passed ${played - result.failureCount}, failed ${result.failureCount}, skipped ${skipped.size}")
    skipped.forEach { println("skipped: ${it.methodName}") }
    exitProcess(if (result.wasSuccessful() && result.runCount == CASES && skipped.size == SKIPPED) 0 else 1)
}
