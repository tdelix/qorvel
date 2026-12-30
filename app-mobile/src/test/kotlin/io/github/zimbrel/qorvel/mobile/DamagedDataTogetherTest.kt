package io.github.zimbrel.qorvel.mobile

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import io.github.zimbrel.qorvel.core.db.DriverFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app opened on a damaged database: it says so, and starts over only once the viewer agreed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w360dp-h740dp", application = OpenedAppTest.LocalApplication::class, shadows = [OpenedAppTest.SystemOfTheActivity::class])
class DamagedDataTogetherTest : OpenedAppTest() {
    private val database get() = application.getDatabasePath(DriverFactory.DATABASE_NAME)

    override fun prepare() = Unit

    override fun beforeTheProcess() {
        checkNotNull(database.parentFile).mkdirs()
        database.writeText(DAMAGED)
    }

    private fun shows(text: String) = words().any { text in it }

    /** Short enough to be told by a failure. */
    private fun said(content: String) = content.length to content.take(60)

    private fun touchText(text: String) {
        compose.onNode(hasText(text)).performClick()
        compose.waitForIdle()
    }

    @Test
    fun aDamagedDatabaseIsSaidAndSetAsideOnceTheViewerAgrees() {
        open()
        waitFor("it is said") { shows("is damaged and cannot be read") }
        assertFalse("nothing else shows", shows("Settings"))
        touchText("Start over")
        assertTrue(shows("Start over with empty data?"))
        assertTrue("what becomes of a copy kept before is said", shows("in place of an older copy"))
        touchText("Cancel")
        assertEquals("nothing was touched", said(DAMAGED), said(database.readText()))
        touchText("Start over")
        back()
        assertTrue("Back gives up too", shows("is damaged and cannot be read"))
        touchText("Start over")
        touchText("Start over")
        waitFor("the first opening") { shows("Settings") && !shows("is damaged") }
        assertEquals("the damaged one is kept", said(DAMAGED), said(database.resolveSibling("${database.name}.aside").resolve(database.name).readText()))
        assertTrue(application.engines.isEmpty())
    }

    private companion object {
        val DAMAGED = "no database at all, ".repeat(400)
    }
}
