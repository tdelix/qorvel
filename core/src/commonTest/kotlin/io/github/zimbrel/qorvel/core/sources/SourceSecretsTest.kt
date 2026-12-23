package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.secret.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SourceSecretsTest {

    @Test
    fun toStringLeavesOutEveryValue() {
        val secrets = listOf(
            SourceSecrets.M3u(listUrl = "http://example.invalid/get.php?username=fictive-user&password=fictive-secret"),
            SourceSecrets.Xtream(username = "fictive-user", password = "fictive-secret"),
            SourceSecrets.Stalker(mac = "00:1A:79:00:00:01", serialNumber = "FICTIVESERIAL"),
        )

        secrets.forEach { secret ->
            val text = secret.toString()
            listOf("fictive-user", "fictive-secret", "example.invalid", "00:1A:79", "FICTIVESERIAL").forEach {
                assertFalse(text.contains(it), "toString leaks $it: $text")
            }
        }
    }

    @Test
    fun vaultFieldNamesNeverChange() {
        // Stored on the devices: renaming one loses the secret it holds.
        assertEquals(
            listOf("list_url", "username", "password", "mac", "serial_number"),
            SecretField.entries.map { it.fieldName },
        )
        SecretField.entries.forEach { assertEquals(SecretKey.of("src-1", it.fieldName), it.keyOf("src-1")) }
    }

    @Test
    fun everySecretGoesUnderItsOwnField() {
        val m3u = SourceSecrets.M3u("http://example.invalid/list.m3u")
        val xtream = SourceSecrets.Xtream("fictive-user", "fictive-secret")
        val stalker = SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVESERIAL")

        assertEquals(mapOf(SecretField.LIST_URL to m3u.listUrl), m3u.fields())
        assertEquals(mapOf(SecretField.USERNAME to "fictive-user", SecretField.PASSWORD to "fictive-secret"), xtream.fields())
        assertEquals(mapOf(SecretField.MAC to "00:1A:79:00:00:01", SecretField.SERIAL_NUMBER to "FICTIVESERIAL"), stalker.fields())
        assertEquals(listOf(SourceType.M3U, SourceType.XTREAM, SourceType.STALKER), listOf(m3u, xtream, stalker).map { it.type })
        assertEquals(SecretField.entries.toSet(), listOf(m3u, xtream, stalker).flatMap { it.fields().keys }.toSet())
    }

    @Test
    fun secretsAreMadeAgainFromTheirFieldsUnlessOneIsMissing() {
        listOf(
            SourceSecrets.M3u("http://example.invalid/list.m3u"),
            SourceSecrets.Xtream("fictive-user", "fictive-secret"),
            SourceSecrets.Stalker("00:1A:79:00:00:01", "FICTIVESERIAL"),
        ).forEach { secrets ->
            val again = SourceSecrets.of(secrets.type, secrets.fields())
            assertEquals(secrets::class, again!!::class)
            assertEquals(secrets.fields(), again.fields())
            secrets.fields().keys.forEach { assertNull(SourceSecrets.of(secrets.type, secrets.fields() - it)) }
        }
    }
}
