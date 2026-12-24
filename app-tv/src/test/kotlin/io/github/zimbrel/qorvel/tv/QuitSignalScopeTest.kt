package io.github.zimbrel.qorvel.tv

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

/** The choice to quit belongs to one screen tree: one made in a test, or in a second activity, must not stop what plays in the next. */
@RunWith(RobolectricTestRunner::class)
class QuitSignalScopeTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun mounted(): QuitSignal {
        lateinit var quit: QuitSignal
        Robolectric.buildActivity(ComponentActivity::class.java).setup().get().setContent { quit = currentQuitSignal() }
        compose.waitForIdle()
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
