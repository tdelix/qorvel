package io.github.zimbrel.qorvel.core.sources.xtream

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Fictive hosts and credentials only.
class XtreamLinkTest {

    @Test
    fun httpLinkWithPortGivesBaseAndCredentials() {
        val link = parsed("http://$HOST:8080/get.php?username=$USER&password=$PASSWORD&type=m3u_plus&output=ts")

        assertEquals("http://$HOST:8080", link.baseUrl)
        assertEquals(USER, link.username)
        assertEquals(PASSWORD, link.password)
    }

    @Test
    fun httpsLinkWithoutPortIsRecognised() {
        val link = parsed("https://$HOST/get.php?username=$USER&password=$PASSWORD")

        assertEquals("https://$HOST", link.baseUrl)
        assertEquals(USER, link.username)
    }

    @Test
    fun parametersInAnyOrderAreRecognised() {
        val link = parsed("http://$HOST:8080/get.php?type=m3u_plus&password=$PASSWORD&output=m3u8&username=$USER")

        assertEquals("http://$HOST:8080", link.baseUrl)
        assertEquals(USER, link.username)
        assertEquals(PASSWORD, link.password)
    }

    @Test
    fun urlEncodedCredentialsAreDecoded() {
        val link = parsed("http://$HOST/get.php?username=fictive%2Duser&password=p%40ss%26x")

        assertEquals("fictive-user", link.username)
        assertEquals("p@ss&x", link.password)
    }

    @Test
    fun surroundingBlanksAndUpperCaseScriptNameAreTolerated() {
        val link = parsed("  HTTP://$HOST:8080/GET.PHP?username=$USER&password=$PASSWORD \n")

        assertEquals("http://$HOST:8080", link.baseUrl)
    }

    @Test
    fun pathPrefixBeforeGetPhpStaysInTheBase() {
        val link = parsed("http://$HOST:8080/panel/get.php?username=$USER&password=$PASSWORD")

        assertEquals("http://$HOST:8080/panel", link.baseUrl)
    }

    @Test
    fun ordinaryM3uLinksAreNotXtream() {
        assertNull(XtreamLink.parse("http://$HOST/list.m3u"))
        assertNull(XtreamLink.parse("http://$HOST/playlist.m3u8?token=fictive"))
        assertNull(XtreamLink.parse("http://$HOST/list.m3u?username=$USER&password=$PASSWORD"))
        assertNull(XtreamLink.parse("http://$HOST/get.php.m3u?username=$USER&password=$PASSWORD"))
    }

    @Test
    fun getPhpWithoutBothCredentialsIsNotXtream() {
        assertNull(XtreamLink.parse("http://$HOST/get.php?username=$USER"))
        assertNull(XtreamLink.parse("http://$HOST/get.php?password=$PASSWORD"))
        assertNull(XtreamLink.parse("http://$HOST/get.php?username=&password=$PASSWORD"))
        assertNull(XtreamLink.parse("http://$HOST/get.php?username=$USER&password="))
    }

    @Test
    fun otherSchemesMissingSchemeAndNonAddressesAreNotXtream() {
        assertNull(XtreamLink.parse("ftp://$HOST/get.php?username=$USER&password=$PASSWORD"))
        assertNull(XtreamLink.parse("file:///get.php?username=$USER&password=$PASSWORD"))
        assertNull(XtreamLink.parse("$HOST/get.php?username=$USER&password=$PASSWORD"))
        assertNull(XtreamLink.parse("not an address at all"))
        assertNull(XtreamLink.parse(""))
    }

    @Test
    fun toStringNamesNoCredential() {
        val text = parsed("http://$HOST/get.php?username=$USER&password=$PASSWORD").toString()

        assertFalse(text.contains(USER), "leaks the user name")
        assertFalse(text.contains(PASSWORD), "leaks the password")
    }

    @Test
    fun toStringNamesTheHostOnly() {
        val text = parsed("http://$HOST:8080/private-prefix/get.php?username=$USER&password=$PASSWORD").toString()

        assertTrue(text.contains(HOST), text)
        assertFalse(text.contains("private-prefix"), "leaks the path prefix: $text")
        assertFalse(text.contains("8080"), "leaks more than the host: $text")
    }

    private fun parsed(text: String): XtreamLink = assertNotNull(XtreamLink.parse(text), "not recognised")

    private companion object {
        const val HOST = "fictive.example"
        const val USER = "fictiveuser"
        const val PASSWORD = "fictivepass"
    }
}
