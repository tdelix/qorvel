package io.github.zimbrel.qorvel.tv

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The choice to quit belongs to one screen tree: one made in a test, or in a second activity, must not stop what plays in the next. */
@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
class QuitSignalScopeTest {

    private fun mounted(): QuitSignal {
        lateinit var quit: QuitSignal
        runComposeUiTest { setContent { quit = currentQuitSignal() } }
        return quit
    }

    @Test
    fun aQuitAskedInOneCompositionIsNotAskedInTheNext() {
        val first = mounted()
        first.ask()
        assertTrue(first.isAsked.value)
        assertFalse("the next composition starts as if nothing was asked", mounted().isAsked.value)
    }
}
