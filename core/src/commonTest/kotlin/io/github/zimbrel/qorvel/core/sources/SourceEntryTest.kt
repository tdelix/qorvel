package io.github.zimbrel.qorvel.core.sources

import io.github.zimbrel.qorvel.core.model.SourceAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** What the user typed, checked and turned into an address and secrets. Fictive values only. */
class SourceEntryTest {

    private fun assertRefused(error: EntryError, entry: SourceEntry) {
        val refusal = assertFailsWith<InvalidEntry> { entry.resolve() }
        assertEquals(error, refusal.error)
        listOf("fict", "panel", "http").forEach { assertFalse(it in refusal.message.orEmpty(), "quotes the entry") }
    }

    private fun assertFields(resolved: ResolvedEntry, vararg expected: Pair<SecretField, String>) =
        assertEquals(expected.toMap(), resolved.secrets.fields())

    @Test
    fun aGetPhpLinkIsAnXtreamAccountFromEitherField() {
        val link = "https://panel.invalid:8443/panel/get.php?username=fict%40user&password=fict%2Fpass&type=m3u_plus"
        listOf(SourceEntry.M3u(" $link "), SourceEntry.Xtream(link, "", "")).forEach { entry ->
            val resolved = entry.resolve()
            assertEquals(listOf(SourceAddress("panel.invalid:8443", "https", "/panel")), resolved.addresses)
            assertFields(resolved, SecretField.USERNAME to "fict@user", SecretField.PASSWORD to "fict/pass")
            assertEquals(link, resolved.listUrl)
        }
        assertEquals("http://panel.invalid", SourceEntry.M3u("panel.invalid/get.php?username=fa&password=fb").resolve().addresses.single().url)
    }

    @Test
    fun aListKeepsItsHostAloneInClear() {
        val url = "https://fictuser:fictpass@list.invalid:8080/a/list.m3u?token=fict"
        val resolved = SourceEntry.M3u(url).resolve()
        assertEquals(listOf(SourceAddress("list.invalid:8080", "https")), resolved.addresses)
        assertFields(resolved, SecretField.LIST_URL to url)
        assertNull(resolved.listUrl)

        assertFields(SourceEntry.M3u("HTTP://list.invalid/a").resolve(), SecretField.LIST_URL to "http://list.invalid/a")
        assertFields(SourceEntry.M3u("list.invalid/a").resolve(), SecretField.LIST_URL to "http://list.invalid/a")
    }

    @Test
    fun anXtreamServerLosesItsTrailingSlashAndTakesHttpByDefault() {
        val resolved = SourceEntry.Xtream(" panel.invalid:8080/tv/ ", " fictuser ", "fict pass").resolve()
        assertEquals(listOf(SourceAddress("panel.invalid:8080", "http", "/tv")), resolved.addresses)
        assertFields(resolved, SecretField.USERNAME to "fictuser", SecretField.PASSWORD to "fict pass")
        assertEquals("https", SourceEntry.Xtream("Https://panel.invalid", "a", "b").resolve().addresses.single().scheme)
    }

    @Test
    fun aMacIsWrittenOneWayAndTheSerialNumberMayBeEmpty() {
        listOf("00:1A:79:0F:1C:7E", "00-1a-79-0f-1c-7e", " 001a790f1c7e ").forEach { mac ->
            val resolved = SourceEntry.Stalker("http://portal.invalid/c/", mac, "").resolve()
            assertEquals(listOf(SourceAddress("portal.invalid", "http", "/portal.php")), resolved.addresses)
            assertFields(resolved, SecretField.MAC to "00:1A:79:0F:1C:7E", SecretField.SERIAL_NUMBER to "")
        }
        assertEquals(2, SourceEntry.Stalker("portal.invalid", "001a790f1c7e", "fict").resolve().addresses.size)
    }

    @Test
    fun whatCannotBeUsedIsRefusedByKindWithoutItsValue() {
        assertRefused(EntryError.MISSING, SourceEntry.M3u("  "))
        assertRefused(EntryError.MISSING, SourceEntry.Xtream("http://panel.invalid", "fictuser", ""))
        assertRefused(EntryError.MISSING, SourceEntry.Xtream("", "fictuser", "fictpass"))
        assertRefused(EntryError.MISSING, SourceEntry.Stalker("http://portal.invalid/c/", "", ""))
        assertRefused(EntryError.ADDRESS, SourceEntry.M3u("http://"))
        assertRefused(EntryError.ADDRESS, SourceEntry.M3u("ftp://list.invalid/a.m3u"))
        assertRefused(EntryError.ADDRESS, SourceEntry.Xtream("http://panel.invalid/?a=fict", "a", "b"))
        assertRefused(EntryError.ADDRESS, SourceEntry.Stalker("http://portal.invalid/?a=fict", "001a790f1c7e", ""))
        assertRefused(EntryError.MAC, SourceEntry.Stalker("http://portal.invalid/c/", "00:1A:79:0F:1C", ""))
        assertRefused(EntryError.CREDENTIAL_IN_ADDRESS, SourceEntry.Xtream("http://host.invalid/panel", "panel", "b"))
    }

    @Test
    fun theHostOfATypedAddressComesWithoutPortPathNorCredential() {
        assertEquals("list.example", SourceEntry.M3u("http://user:pass@list.example:8080/get.php?x=1").typedHostName)
        assertEquals("Panel.example", SourceEntry.Xtream("Panel.example:25461/live", "", "").typedHostName)
        assertEquals("portal.example", SourceEntry.Stalker("portal.example/c/", "", "").typedHostName)
        listOf("", "http://", "ftp://x").forEach { assertNull(SourceEntry.M3u(it).typedHostName, it) }
    }

    @Test
    fun toStringLeavesOutEveryValue() {
        val entries = listOf(
            SourceEntry.M3u("http://fict.invalid/get.php?username=fictuser&password=fictpass"),
            SourceEntry.Xtream("http://fict.invalid", "fictuser", "fictpass"),
            SourceEntry.Stalker("http://fict.invalid/c/", "00:1A:79:0F:1C:7E", "fictserial"),
        )
        (entries + entries.map { it.resolve() }).forEach { value ->
            listOf("fictuser", "fictpass", "00:1A", "fictserial", "get.php").forEach { assertFalse(it in value.toString(), "leaks $it") }
        }
    }
}
