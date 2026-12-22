package io.github.zimbrel.qorvel.core.model

import io.github.zimbrel.qorvel.core.sources.xtream.XtreamLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fictive hosts and credentials only.
class SourceAddressTest {

    @Test
    fun hostNamesIpAddressesAndPortsInRangeAreAccepted() {
        listOf(
            "fictive.example", "fictive-1.example:8080", "localhost", "192.0.2.1", "[2001:db8::1]", "[2001:db8::1]:8080",
            "fictive.example:1", "fictive.example:65535",
        ).forEach { assertEquals(it, SourceAddress(it).host) }
    }

    @Test
    fun aHostWithAnEmptyLabelABadPortOrAnEmptyIpv6IsRefused() {
        listOf(
            "", "a..b", ".a", "a.", ".", "fictive.example:0", "fictive.example:65536", "fictive.example:", ":8080",
            "[]", "[:]", "[.]", "[:]:80", "[::]:80",
        ).forEach { refused(it) { SourceAddress(it) } }
    }

    @Test
    fun aHostThatMayCarryACredentialIsRefused() {
        listOf(
            "fictive-user@fictive.example", "fictive.example/fictive-pass", "fictive.example?password=fictive-pass",
            "http://fictive-user:fictive-pass@fictive.example/get.php",
        ).forEach { refused(it) { SourceAddress(it) } }
    }

    @Test
    fun onlyHttpAndHttpsAreAccepted() {
        assertEquals("http", SourceAddress(HOST).scheme)
        assertEquals("https", SourceAddress(HOST, scheme = "https").scheme)
        listOf("", "ftp", "HTTPS", "https:").forEach { scheme ->
            assertFailsWith<IllegalArgumentException> { SourceAddress(HOST, scheme = scheme) }
        }
    }

    @Test
    fun aBasePathIsEmptyOrMadeOfPlainSegments() {
        listOf("", "/panel", "/stalker_portal/server/load.php", "/portal.php", "/a.b/c~d/e-f").forEach {
            assertEquals(it, SourceAddress(HOST, basePath = it).basePath)
        }
        listOf(
            "panel", "/", "/panel/", "/a//b", "//a", "/pa?nel", "/pa#nel", "/pa@nel", "/pa=nel", "/pa%6Eel", "/pa:nel", "/pa nel",
            "/panel\n", "/.", "/..", "/a/../b",
        ).forEach { refused(it) { SourceAddress(HOST, basePath = it) } }
    }

    @Test
    fun theBaseAddressOfAnXtreamLinkSplitsAndJoinsBackTheSame() {
        listOf(
            "http://$HOST" to SourceAddress(HOST),
            "http://$HOST:8080" to SourceAddress("$HOST:8080"),
            "https://$HOST" to SourceAddress(HOST, "https"),
            "https://$HOST/panel" to SourceAddress(HOST, "https", "/panel"),
            "https://$HOST:8443/a/panel" to SourceAddress("$HOST:8443", "https", "/a/panel"),
            "http://[2001:db8::1]:8080" to SourceAddress("[2001:db8::1]:8080"),
        ).forEach { (base, expected) ->
            val link = assertNotNull(XtreamLink.parse("$base/get.php?username=fictive-user&password=fictive-pass"))

            val address = assertNotNull(SourceAddress.parse(link.baseUrl), link.baseUrl)

            assertEquals(expected, address)
            assertEquals(base, address.url)
            assertEquals(link.baseUrl, address.url)
        }
    }

    @Test
    fun parseAnswersNullForAnythingElse() {
        listOf(
            "", HOST, "ftp://$HOST", "http://", "http://$HOST/panel?a=b", "http://$HOST?a=b", "http://fictive-user@$HOST",
            "http://$HOST/pa%20nel", "http://$HOST:99999",
        ).forEach { assertNull(SourceAddress.parse(it), it) }
    }

    @Test
    fun toStringNamesTheHostOnly() {
        listOf("$HOST:8080" to HOST, "[2001:db8::1]:8080" to "[2001:db8::1]").forEach { (host, name) ->
            val text = SourceAddress(host, "https", "/private-prefix").toString()

            assertTrue(name in text, text)
            assertFalse("8080" in text, text)
            assertFalse("private-prefix" in text, text)
        }
    }

    /** [build] fails on [value], which the message does not quote. */
    private fun refused(value: String, build: () -> Unit) {
        val failure = assertFailsWith<IllegalArgumentException>("accepted: $value") { build() }
        if (value.length > 2) assertFalse(value in failure.message.orEmpty(), "the message quotes the value")
    }

    private companion object {
        const val HOST = "fictive.example"
    }
}
