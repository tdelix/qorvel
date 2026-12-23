package io.github.zimbrel.qorvel.core.sources.m3u

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class M3uKeyTest {

    private fun keysOf(vararg entries: M3uKeyEntry): List<String> = M3uKey.assign(entries.toList())

    private fun entry(tvgId: String?, name: String, group: String? = null) = M3uKeyEntry(tvgId, name, group)

    /** Keys of [entries] read in reverse order, put back in the original order. */
    private fun keysReversed(entries: List<M3uKeyEntry>): List<String> = M3uKey.assign(entries.reversed()).reversed()

    @Test
    fun aUniqueTvgIdIsTheKeyWhateverTheNameAndGroup() {
        assertEquals(listOf("t:fictive.one"), keysOf(entry("fictive.one", "Fictive One", "News")))
        assertEquals(listOf("t:fictive.one"), keysOf(entry("fictive.one", "Renamed", "Other group")))
        assertEquals(listOf("t:fictive.one", "t:fictive.two"), keysOf(entry("fictive.one", "Same"), entry("fictive.two", "Same")))
    }

    @Test
    fun aBlankTvgIdCountsAsAbsent() {
        val key = keysOf(entry("  ", "Fictive One", "News")).single()
        assertEquals("n:" + M3uKey.fingerprint("Fictive One", "News"), key)
    }

    @Test
    fun withoutTvgIdTheNormalizedNameAndGroupMakeTheKey() {
        assertEquals(M3uKey.fingerprint("Canal Été  Plus", "Sport"), M3uKey.fingerprint("canal ete plus ", " SPORT "))
        assertNotEquals(M3uKey.fingerprint("Canal Été Plus", "Sport"), M3uKey.fingerprint("Canal Été Plus", "News"))
        assertEquals(M3uKey.fingerprint("Fictive", null), M3uKey.fingerprint("Fictive", ""))
    }

    @Test
    fun nameAndGroupDoNotRunIntoEachOther() {
        assertNotEquals(M3uKey.fingerprint("AB", "C"), M3uKey.fingerprint("A", "BC"))
    }

    @Test
    fun theHashIsFnv1a64() {
        assertEquals("cbf29ce484222325", M3uKey.fnv1a64(""))
        assertEquals("af63dc4c8601ec8c", M3uKey.fnv1a64("a"))
    }

    // The key is a durable format (channel primary key, synced overlay): this literal must never change.
    @Test
    fun theFingerprintFormatIsFrozen() {
        assertEquals("n:067e034ffffef172", keysOf(entry(null, "Fictive One", "News")).single())
    }

    // The stream address, which may carry credentials, never enters the key; an entry with nothing to name it still gets one.
    @Test
    fun anEntryWithoutNameGroupOrTvgIdGetsAFingerprint() {
        val key = keysOf(entry(null, "", null)).single()
        assertTrue(key.matches(Regex("n:[0-9a-f]{16}")), key)
    }

    @Test
    fun everyEntryOfASharedTvgIdCarriesItsFingerprint() {
        val keys = keysOf(entry("x", "Fictive HD", "News"), entry("x", "Fictive SD", "News"))
        assertEquals(
            listOf("t:x|n:" + M3uKey.fingerprint("Fictive HD", "News"), "t:x|n:" + M3uKey.fingerprint("Fictive SD", "News")),
            keys,
        )
        assertFalse("t:x" in keys)
    }

    @Test
    fun keysDoNotDependOnTheOrderOfTheList() {
        val entries = listOf(
            entry("x", "Fictive HD", "News"),
            entry(null, "Fictive Two", "News"),
            entry("x", "Fictive SD", "News"),
            entry("y", "Fictive Three"),
        )
        assertEquals(M3uKey.assign(entries), keysReversed(entries))
    }

    @Test
    fun whenAVariantDisappearsTheOtherGetsANewKeyNeverAnotherChannelsKey() {
        val before = keysOf(entry("x", "Fictive HD", "News"), entry("x", "Fictive SD", "News"))
        val after = keysOf(entry("x", "Fictive SD", "News")).single()
        assertEquals("t:x", after)
        assertFalse(after in before)
    }

    @Test
    fun identicalEntriesAreNumbered() {
        val fingerprint = M3uKey.fingerprint("Fictive", "News")
        assertEquals(
            listOf("t:x|n:$fingerprint", "t:x|n:$fingerprint#2", "t:x|n:$fingerprint#3"),
            keysOf(entry("x", "Fictive", "News"), entry("x", "Fictive", "News"), entry("x", "Fictive", "News")),
        )
        assertEquals(
            listOf("n:$fingerprint", "n:$fingerprint#2"),
            keysOf(entry(null, "Fictive", "News"), entry(null, "Fictive", "News")),
        )
    }

    // A literal tvg-id shaped like a shared or numbered key never takes another entry's key, in either order.
    @Test
    fun aTvgIdImitatingADerivedKeyNeverCollides() {
        val hd = M3uKey.fingerprint("Fictive HD", "News")
        val entries = listOf(
            entry("x", "Fictive HD", "News"),
            entry("x", "Fictive SD", "News"),
            entry("x|n:$hd", "Impostor"),
            entry("x|n:$hd#2", "Impostor two"),
            entry(null, "Fictive", "News"),
            entry(null, "Fictive", "News"),
            entry("n:" + M3uKey.fingerprint("Fictive", "News") + "#2", "Impostor three"),
        )
        val keys = M3uKey.assign(entries)
        assertEquals(keys.size, keys.toSet().size, "duplicate keys: $keys")
        // The two identical entries swap their numbers when the order flips: they cannot be told apart.
        assertEquals(keys.toSet(), keysReversed(entries).toSet())
        assertEquals(keys.take(4), keysReversed(entries).take(4))
        assertEquals("t:x|n:$hd", keys[0])
    }

    @Test
    fun multiplicityIsCountedOnTheTrimmedTvgId() {
        assertEquals(setOf("x"), M3uKey.sharedTvgIds(listOf(" x ", "x", "  ", "", null, null, "y")))
        assertEquals(listOf("t:z"), keysOf(entry("  ", "A"), entry(" z ", "B"), entry(null, "C")).filter { it.startsWith("t:") })
    }
}
