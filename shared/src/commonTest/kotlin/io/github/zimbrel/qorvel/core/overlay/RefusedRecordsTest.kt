package io.github.zimbrel.qorvel.core.overlay

import io.github.zimbrel.qorvel.core.model.SourceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** What no device can keep of what another one writes. Fictive values only. */
class RefusedRecordsTest {
    private fun Map<String, OverlayValue>.of(record: SharedRecord, time: Long = 1) = map { (field, value) -> OverlayField(record.encode(), field, value, Hlc(time, 0, "tv")) }
    private val source = SharedRecord.Source("s")
    private fun held(host: String?, scheme: String = "http", path: String = "") = SourceContent(
        "Fictive", SourceAccess.of(SourceType.XTREAM, host ?: "a.example.invalid", scheme, path, mapOf("username" to "u", "password" to "p")), null, 0, 1, null, 1,
    ).fields()
    private fun refusedOf(fields: List<OverlayField>, record: SharedRecord) = record.encode() in OverlayState().mergedWith(fields, emptyList()).refused(listOf(record.encode()))

    @Test
    fun aSourceNeedsAnAddressThatIsOne() {
        assertFalse(refusedOf(held("a.example.invalid:8080", path = "/panel").of(source), source))
        listOf(held("a/b"), held("user@a.example.invalid"), held("a.example.invalid:0"), held("a.example.invalid", scheme = "ftp"), held("a.example.invalid", path = "/../x")).forEach {
            assertTrue(refusedOf(it.of(source), source), "$it")
        }
        // Not whole yet: nothing is made of it.
        assertFalse(refusedOf((held("a/b") - "name").of(source), source))
    }

    @Test
    fun nothingIsRefusedOfASourceThatIsDeleted() {
        val gone = OverlaySetEntry(OverlayRecord.DeletedSources.encode(), "s", Hlc(2, 0, "tv"), null)
        assertEquals(emptySet(), OverlayState().mergedWith(held("a/b").of(source), listOf(gone)).refused(listOf(source.encode())))
    }

    @Test
    fun aPinIsKeptAsADigest() {
        val profile = SharedRecord.Profile("p")
        fun of(hash: String, salt: String?) = ProfileContent("Fictive", false, null, null, null, null, null, null, null, 1).fields() + mapOf("pin_hash" to OverlayValue.Text(hash)) +
            (if (salt == null) emptyMap() else mapOf("pin_salt" to OverlayValue.Text(salt)))
        assertFalse(refusedOf(of("ab01", "cd").of(profile), profile))
        assertFalse(refusedOf(of("1234", null).of(profile), profile))
        listOf(of("AB", "cd"), of("abc", "cd"), of("ab", ""), of("ab", "xy")).forEach { assertTrue(refusedOf(it.of(profile), profile), "$it") }
    }

    @Test
    fun aGuideNeedsAWebAddressEvenBeforeTheRestCame() {
        val guide = SharedRecord.Guide("g")
        fun refusedAt(url: String) = refusedOf(mapOf(GUIDE_URL to OverlayValue.Text(url)).of(guide), guide)
        listOf("http://example.invalid", "HTTPS://u:p@example.invalid:8443/a b?c=é&d=%20#e", "http://[::1]:80/x", "http://u@mail.invalid:p@example.invalid/x", "http://a/%zz").forEach { assertFalse(refusedAt(it), it) }
        listOf("", "example.invalid", "ftp://example.invalid", "http://", "http:/x", "http://a:b/", "http://a:99999/", "http://a/?x=%zz", "/a", "a:b//c", "http://%zz@a/", "http://a b/", "http://a/" + "x".repeat(GuideAddresses.MAX_LENGTH))
            .forEach { assertTrue(refusedAt(it), it) }
        assertFalse(refusedOf(mapOf(GUIDE_URL to OverlayValue.Cleared).of(guide), guide))
    }
}
