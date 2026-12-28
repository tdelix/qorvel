package io.github.zimbrel.qorvel.tv

import io.github.zimbrel.qorvel.core.net.NetException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.IOException

/** What the logs say of a failure. Fictive values only. */
class LoggedFailureTest {

    @Test
    fun aStatusAnsweredIsLoggedWithItsClass() {
        assertEquals("HttpStatus HTTP 503", NetException.HttpStatus(503).logged())
    }

    @Test
    fun anyOtherFailureIsLoggedByItsClassAloneNeverItsMessage() {
        val logged = IOException("http://panel.test/live/fictive-user/fictive-pass/1.ts").logged()
        assertEquals("IOException", logged)
        assertFalse(logged.contains("fictive"))
    }
}
