package io.github.zimbrel.qorvel.tv.db

import io.github.zimbrel.qorvel.core.classify.ChannelDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The copy of the iptv-org database, a resource of core, reaches the app with its own list of channels. */
class BundledChannelDatabaseTest {

    @Test
    fun theCopyAndTheListAreReadFromTheClasspathOfTheApp() {
        val database = ChannelDatabase.bundled
        assertTrue("${database.size} channels", database.size > 25_000)
        assertTrue(database.listedChannels.isNotEmpty())
        assertEquals("FR", database.find("TF1.fr@HD", null, null, null)?.country)
    }
}
