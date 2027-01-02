package io.github.zimbrel.qorvel.mobile

import io.github.zimbrel.qorvel.ui.CameraPermission
import org.junit.Assert.assertEquals
import org.junit.Test

/** What Android tells of a question, before it and after. */
class CameraAnswersTest {
    private val answers = CameraAnswers()

    private fun asked(before: Boolean, given: Boolean = false, after: Boolean): CameraPermission {
        answers.asking(before)
        return answers.after(given, after)
    }

    @Test
    fun aFirstNoIsAskedAboutAgainAndASecondOneIsForGood() {
        assertEquals(CameraPermission.REFUSED, asked(before = false, after = true))
        assertEquals("closed without an answer", CameraPermission.REFUSED, asked(before = true, after = true))
        assertEquals(CameraPermission.BLOCKED, asked(before = true, after = false))
    }

    @Test
    fun aQuestionThatWasClosedIsAskedAgainAtTheNextTouch() {
        assertEquals(CameraPermission.REFUSED, asked(before = false, after = false))
        assertEquals(CameraPermission.GIVEN, asked(before = false, given = true, after = false))
    }

    /** It was refused for good before: Android shows nothing, and says no more of it than of a question that was closed. */
    @Test
    fun aTouchThatLeadsToNothingLeadsToTheSettingsNext() {
        assertEquals(CameraPermission.REFUSED, asked(before = false, after = false))
        assertEquals(CameraPermission.BLOCKED, asked(before = false, after = false))
    }

    @Test
    fun anAnswerInBetweenBeginsTheCountAgain() {
        asked(before = false, after = false)
        assertEquals(CameraPermission.REFUSED, asked(before = false, after = true))
        assertEquals(CameraPermission.REFUSED, asked(before = true, after = true))
    }
}
