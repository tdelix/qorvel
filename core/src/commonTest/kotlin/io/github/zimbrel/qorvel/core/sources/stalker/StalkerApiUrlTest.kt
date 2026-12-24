package io.github.zimbrel.qorvel.core.sources.stalker

import kotlin.test.Test
import kotlin.test.assertEquals

/** From what the user copies off a portal to its API address. Fictive hosts only. */
class StalkerApiUrlTest {

    private fun assertUrls(typed: String, vararg expected: String) =
        assertEquals(expected.toList(), stalkerApiUrls(typed), typed)

    @Test
    fun theMinistraInterfaceGivesItsServer() {
        val api = "http://portal.invalid/stalker_portal/server/load.php"
        assertUrls("http://portal.invalid/stalker_portal/c/", api)
        assertUrls("http://portal.invalid/stalker_portal/c", api)
        assertUrls("http://portal.invalid/stalker_portal/c/index.html", api)
        assertUrls("http://portal.invalid/stalker_portal/", api)
        assertUrls("https://portal.invalid:8443/tv/stalker_portal/c/", "https://portal.invalid:8443/tv/stalker_portal/server/load.php")
    }

    @Test
    fun theShortInterfaceGivesThePortalScript() {
        assertUrls("http://portal.invalid:8080/c/", "http://portal.invalid:8080/portal.php")
        assertUrls("http://portal.invalid/tv/c", "http://portal.invalid/tv/portal.php")
    }

    @Test
    fun aWholeApiAddressIsKept() {
        assertUrls("http://portal.invalid/portal.php", "http://portal.invalid/portal.php")
        assertUrls("https://portal.invalid/a/server/load.php", "https://portal.invalid/a/server/load.php")
    }

    @Test
    fun anyOtherFormGivesBothCandidatesInOrder() {
        assertUrls("http://portal.invalid", "http://portal.invalid/stalker_portal/server/load.php", "http://portal.invalid/portal.php")
        assertUrls("http://portal.invalid/tv/", "http://portal.invalid/tv/stalker_portal/server/load.php", "http://portal.invalid/tv/portal.php")
    }

    @Test
    fun anythingElseThanAPlainWebAddressGivesNone() {
        listOf("", "portal", "ftp://portal.invalid/c/", "http://", "http://u:p@portal.invalid/c/", "http://portal.invalid/c/?mac=x", "http://portal.invalid/%20/c/")
            .forEach { assertUrls(it) }
    }
}
