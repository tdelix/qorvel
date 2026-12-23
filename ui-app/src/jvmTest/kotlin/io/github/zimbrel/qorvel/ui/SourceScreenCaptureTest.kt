package io.github.zimbrel.qorvel.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.unit.LayoutDirection
import io.github.zimbrel.qorvel.core.model.SourceType
import io.github.zimbrel.qorvel.core.sources.SourceSecrets
import io.github.zimbrel.qorvel.tv.sources.SourceField
import io.github.zimbrel.qorvel.tv.sources.SourceProgress
import io.github.zimbrel.qorvel.tv.sources.SourceState
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking

/** The screens of the sources at 360, 600 and 840 dp, at 130 % text and from right to left, over the real flow. */
class SourceScreenCaptureTest {
    private val support = TestAppData()
    private val flow get() = support.data.sourceFlow

    @AfterTest
    fun stop() = support.close()

    private fun waitFor(condition: (SourceState) -> Boolean) = runBlocking {
        repeat(400) {
            if (condition(flow.state.value)) return@runBlocking flow.state.value
            delay(50)
        }
        error("never: ${flow.state.value}")
    }

    private fun editing(saved: Boolean = false): SourceState.Editing {
        if (saved) runBlocking { support.data.sources.await().add("Salon", null, SourceSecrets.M3u("http://list.example.invalid/a.m3u")) }
        flow.start("")
        val first = waitFor { (it is SourceState.Editing && it.progress == null) || (it is SourceState.Editing && it.failure != null) }
        if (!saved) return first as SourceState.Editing
        // The first saved source opens by itself, and its list cannot be read here: the form is asked for again, beside the saved sources.
        flow.edit()
        return waitFor { it is SourceState.Editing && it.progress == null && it.failure == null && it.saved.isNotEmpty() } as SourceState.Editing
    }

    private fun screen(name: String, width: Int, fontScale: Float = 1f, direction: LayoutDirection = LayoutDirection.Ltr, height: Int = 640) =
        capture(name, width, height, fontScale, direction) { SourceFlowScreen(flow, onSeeChannels = {}) }

    @Test fun emptyFormAt360() { editing(); screen("source-form-360", 360) }

    @Test fun emptyFormAt600WithSavedSources() { editing(saved = true); screen("source-form-600", 600) }

    @Test fun emptyFormAt840WithSavedSources() { editing(saved = true); screen("source-form-840", 840) }

    @Test fun emptyFormAt130PercentText() { editing(); screen("source-form-360-130", 360, fontScale = 1.3f, height = 800) }

    @Test fun emptyFormFromRightToLeft() { editing(); screen("source-form-360-rtl", 360, direction = LayoutDirection.Rtl) }

    @Test
    fun anXtreamAccountTypedHidesItsSecrets() {
        val form = editing().form
        form.type = SourceType.XTREAM
        form[SourceField.SERVER].setTextAndPlaceCursorAtEnd("panel.example.invalid")
        form[SourceField.USERNAME].setTextAndPlaceCursorAtEnd("fictive-user")
        form[SourceField.PASSWORD].setTextAndPlaceCursorAtEnd("fictive-secret")
        screen("source-form-xtream-360", 360)
    }

    @Test
    fun anAddressWithoutAnAnswerIsSaidAndTheEntryStays() {
        val form = editing().form
        form[SourceField.LIST_URL].setTextAndPlaceCursorAtEnd("http://127.0.0.1:1/list.m3u")
        flow.submit()
        waitFor { it is SourceState.Editing && it.failure != null }
        screen("source-form-failed-360", 360, height = 800)
    }

    @Test
    fun aMissingFieldIsSaid() {
        editing()
        flow.submit()
        waitFor { it is SourceState.Editing && it.failure != null }
        screen("source-form-missing-360", 360, height = 700)
    }

    @Test fun theListBeingReceived() = capture("source-receiving-360", 360, 400) { SourceProgressScreen(SourceProgress.Importing(4200), {}, androidx.compose.ui.Modifier) }

    @Test fun theSourceAdded() = capture("source-added-360", 360, 400) { SourceAddedScreen(0, {}, androidx.compose.ui.Modifier) }
}
